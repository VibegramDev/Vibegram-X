/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.thunderdog.challegram.stt;

import androidx.annotation.Nullable;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;

final class GigaAmEngine extends SttEngine {
  private final OfflineRecognizer recognizer;
  private final TinyAsrEngine tiny;

  GigaAmEngine (File dir, @Nullable File tinyDir) throws IOException {
    if (!SttManager.instance().supportsSherpa()) throw new IOException("Native ONNX runtime required");
    OfflineModelConfig model = new OfflineModelConfig();
    model.setNumThreads(threadCount());
    model.setProvider("cpu");
    OfflineTransducerModelConfig transducer = new OfflineTransducerModelConfig();
    transducer.setEncoder(new File(dir, "encoder.int8.onnx").getAbsolutePath());
    transducer.setDecoder(new File(dir, "decoder.onnx").getAbsolutePath());
    transducer.setJoiner(new File(dir, "joiner.onnx").getAbsolutePath());
    model.setTransducer(transducer);
    model.setTokens(new File(dir, "tokens.txt").getAbsolutePath());
    model.setModelType("nemo_transducer");
    OfflineRecognizerConfig config = new OfflineRecognizerConfig();
    config.setFeatConfig(new FeatureConfig(16000, 64, 0f));
    config.setModelConfig(model);
    config.setDecodingMethod("greedy_search");
    recognizer = new OfflineRecognizer(null, config);
    try {
      tiny = tinyDir == null ? null : new TinyAsrEngine(tinyDir);
    } catch (IOException | RuntimeException | Error e) {
      recognizer.release();
      throw e;
    }
  }

  @Override public void cancel () {
    super.cancel();
    if (tiny != null) tiny.cancel();
  }

  @Override public void resetCancel () {
    super.resetCancel();
    if (tiny != null) tiny.resetCancel();
  }

  @Override public void release () {
    try { recognizer.release(); } finally { if (tiny != null) tiny.release(); }
  }

  @Override String transcribe (float[] samples, int count, @Nullable Listener listener) throws IOException {
    words.clear();
    checkCancelled();
    if (count < 0 || count > samples.length) throw new IOException("Invalid PCM length");
    int[] bounds = splitOnPauses(samples, count, 30);
    StringBuilder text = new StringBuilder();
    boolean hasCompleteTiming = true;
    try {
      for (int i = 1; count > 0 && i < bounds.length; i++) {
        checkCancelled();
        int start = bounds[i - 1], end = bounds[i];
        float[] chunk = start == 0 && end == samples.length ? samples : Arrays.copyOfRange(samples, start, end);
        ArrayList<SttSubtitles.Word> timed = new ArrayList<>();
        OfflineStream stream = recognizer.createStream();
        String part;
        try {
          stream.acceptWaveform(chunk, 16000);
          recognizer.decode(stream);
          OfflineRecognizerResult result = recognizer.getResult(stream);
          part = result.getText().trim();
          SttSubtitles.addWords(timed, result.getTokens(), result.getTimestamps(), result.getDurations(), 0);
        } finally {
          stream.release();
        }
        checkCancelled();
        // A nonempty chunk with inconsistent timing prevents subtitles for the recording.
        if (!join(timed).equals(part)) {
          if (!part.isEmpty()) hasCompleteTiming = false;
          timed.clear();
        } else if (tiny != null && !timed.isEmpty()) {
          if (listener != null) listener.onProgress((start + chunk.length * .5f) / count);
          checkCancelled();
          try {
            tiny.readHints(chunk);
            HybridWords.merge(timed, tiny.words);
            part = join(timed);
          } catch (IOException ignored) {
            checkCancelled(); // Keep the Russian result if the optional second pass failed.
          } finally {
            tiny.words.clear();
          }
        }
        checkCancelled();
        for (SttSubtitles.Word w : timed) {
          words.add(new SttSubtitles.Word(start / 16L + w.startMs, Math.min(end / 16L, start / 16L + w.endMs), w.text));
        }
        if (!part.isEmpty()) {
          if (text.length() > 0) text.append(' ');
          text.append(part);
          if (listener != null) listener.onPartialText(text.toString());
        }
        checkCancelled();
        if (listener != null) listener.onProgress((float) end / count);
      }
      if (count == 0 && listener != null) listener.onProgress(1f);
      checkCancelled();
      if (!hasCompleteTiming) words.clear();
      return text.toString();
    } catch (IOException | RuntimeException | Error e) {
      words.clear();
      throw e;
    }
  }

  private static String join (ArrayList<SttSubtitles.Word> words) {
    StringBuilder text = new StringBuilder();
    for (SttSubtitles.Word word : words) {
      if (text.length() > 0) text.append(' ');
      text.append(word.text);
    }
    return text.toString();
  }

  static int[] splitOnPauses (float[] samples, int length, int maxSeconds) {
    final int frame = 16000 / 50;
    final int frames = length / frame;
    final int maxFrames = maxSeconds * 50;
    if (frames <= maxFrames) {
      return new int[] {0, length};
    }
    float[] rms = new float[frames];
    float maxRms = 0f;
    for (int f = 0; f < frames; f++) {
      double sum = 0;
      for (int i = f * frame, end = i + frame; i < end; i++) {
        sum += samples[i] * samples[i];
      }
      rms[f] = (float) Math.sqrt(sum / frame);
      if (rms[f] > maxRms) {
        maxRms = rms[f];
      }
    }
    final float quiet = percentile(rms, maxRms, .75f) * .15f;

    int[] bounds = new int[frames / Math.max(1, maxFrames * 2 / 5) + 3];
    int count = 0;
    bounds[count++] = 0;
    int start = 0;
    while (frames - start > maxFrames) {
      int from = start + maxFrames * 2 / 5, to = start + maxFrames;
      int cut = -1, bestLength = 0;
      for (int f = from; f < to; ) {
        if (rms[f] < quiet) {
          int end = f;
          while (end < to && rms[end] < quiet) {
            end++;
          }
          if (end - f >= bestLength) { // the later one of equal pauses: longer chunks
            bestLength = end - f;
            cut = (f + end) / 2;
          }
          f = end;
        } else {
          f++;
        }
      }
      if (cut == -1) {
        cut = from;
        for (int f = from; f < to; f++) {
          if (rms[f] < rms[cut]) {
            cut = f;
          }
        }
      }
      bounds[count++] = cut * frame;
      start = cut;
    }
    bounds[count++] = length;
    return java.util.Arrays.copyOf(bounds, count);
  }

  /** Approximate percentile from a histogram over [0, max]: no sorted copy of the values. */
  private static float percentile (float[] values, float max, float fraction) {
    if (max <= 0f) {
      return 0f;
    }
    final int bins = 4096;
    int[] histogram = new int[bins];
    for (float value : values) {
      histogram[Math.min(bins - 1, (int) (value / max * bins))]++;
    }
    int target = (int) (values.length * fraction);
    int seen = 0;
    for (int bin = 0; bin < bins; bin++) {
      seen += histogram[bin];
      if (seen > target) {
        return (bin + .5f) * max / bins;
      }
    }
    return max;
  }
}
