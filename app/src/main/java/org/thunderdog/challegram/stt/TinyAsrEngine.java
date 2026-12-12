/* SPDX-License-Identifier: GPL-3.0-or-later
 * TinyASR, the local recognizer used by Telegram for Android.
 * Uses its whole-file VAD segmentation for both recorded messages and completed dictation.
 */
package org.thunderdog.challegram.stt;

import androidx.annotation.Nullable;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class TinyAsrEngine extends SttEngine {
  // Recognition thread owns handles. UI cancellation only sets SttEngine.cancelled, never frees a running object.
  private long models;
  private final File dir;
  private final VoskShort vosk = new VoskShort();

  TinyAsrEngine (File dir) throws IOException {
    this.dir = dir;
    TinyAsrNative.load();
    models = TinyAsrNative.init(new File(dir, "en-ru-uk.tzf.gz").getAbsolutePath(),
      new File(dir, "silero_vad.onnx.gz").getAbsolutePath(),
      Math.min(4, threadCount()));
    if (models == 0) {
      throw new IOException("TinyASR failed to load");
    }
  }

  @Override
  String transcribe (float[] samples, int count, @Nullable Listener listener) throws IOException {
    words.clear();
    if (models == 0) {
      throw new IOException("TinyASR released");
    }
    checkCancelled();
    if (count < 0 || count > samples.length) throw new IOException("Invalid PCM length");
    if (count == 0) {
      if (listener != null) {
        listener.onProgress(1f);
      }
      return "";
    }
    String languages = TinyAsrLanguages.resolve(
      org.thunderdog.challegram.unsorted.Settings.instance().getSttTinyLanguage());
    try {
      String result = primary(samples, count, languages, listener);
      checkCancelled();
      if (result.isEmpty()) result = recover(samples, count, languages);
      checkCancelled();
      if (listener != null) listener.onProgress(1f);
      checkCancelled();
      return result;
    } catch (JSONException e) {
      words.clear();
      throw new IOException("Invalid TinyASR result", e);
    } catch (IOException | RuntimeException e) {
      words.clear();
      throw e;
    }
  }

  void readHints (float[] samples) throws IOException {
    words.clear();
    checkCancelled();
    try {
      primary(samples, samples.length, "en,ru", null);
    } catch (JSONException e) {
      throw new IOException("Invalid TinyASR hints", e);
    }
  }

  private String primary (float[] samples, int count, String languages, @Nullable Listener listener) throws IOException, JSONException {
    long file = TinyAsrNative.openFile(models, samples, count, languages);
    if (file == 0) {
      throw new IOException("TinyASR failed to create file");
    }
    final long durationMs = count * 1000L / AudioDecoder.SAMPLE_RATE;
    StringBuilder text = new StringBuilder();
    try {
      while (true) {
        checkCancelled();
        byte[] piece = TinyAsrNative.fileNext(file);
        checkCancelled();
        if (piece == null) {
          break;
        }
        JSONArray json = new JSONArray(new String(piece, StandardCharsets.UTF_8));
        for (int i = 0; i < json.length(); i++) {
          JSONObject word = json.getJSONObject(i);
          String value = word.getString("text").trim();
          if (value.isEmpty()) {
            continue;
          }
          double start = word.getDouble("start"), end = word.getDouble("end");
          if (Double.isNaN(start) || Double.isNaN(end) || Double.isInfinite(start) || Double.isInfinite(end)) {
            throw new IOException("Invalid TinyASR word time");
          }
          long fromMs = Math.max(0, Math.min(durationMs, Math.round(start * 1000)));
          long toMs = Math.max(fromMs, Math.min(durationMs, Math.round(end * 1000)));
          if (text.length() > 0 && !word.optBoolean("join", false)) {
            text.append(' ');
          }
          text.append(value);
          words.add(new SttSubtitles.Word(fromMs, toMs, value));
        }
        if (listener != null) {
          listener.onProgress(Math.max(0f, Math.min(.98f, TinyAsrNative.fileProgress(file))));
          if (text.length() > 0) {
            listener.onPartialText(text.toString());
          }
        }
      }
      return text.toString();
    } finally {
      TinyAsrNative.fileFree(file);
    }
  }

  private static final class Pass {
    final StringBuilder text = new StringBuilder();
    final java.util.ArrayList<SttSubtitles.Word> words = new java.util.ArrayList<>();
    int eou = -1;

    void apply (byte[] bytes, int start, int end, int lead) throws JSONException, IOException {
      if (bytes == null) throw new IOException("TinyASR live session failed");
      JSONArray events = new JSONArray(new String(bytes, StandardCharsets.UTF_8));
      for (int i = 0; i < events.length(); i++) {
        JSONObject event = events.getJSONObject(i);
        String type = event.getString("type");
        if (type.equals("eou")) {
          // GOY uses presence, not p > .5. Never infer a pause from file length.
          double at = event.getDouble("at");
          if (at >= 0 && at < 60) eou = (int) (at * 16000);
          continue;
        }
        if (type.equals("replace")) {
          text.setLength(0);
          words.clear();
        } else if (!type.equals("commit")) {
          continue; // partial words do not survive Finish
        }
        JSONArray finalWords = event.getJSONArray("words");
        for (int j = 0; j < finalWords.length(); j++) {
          JSONObject word = finalWords.getJSONObject(j);
          String value = word.getString("text").trim();
          long from = Math.max(start, start - lead + Math.round(16000 * word.getDouble("start")));
          long to = Math.min(end, start - lead + Math.round(16000 * word.getDouble("end")));
          long ms = Math.max(from / 16, words.isEmpty() ? 0 : words.get(words.size()-1).endMs);
          if (value.isEmpty() || to / 16 <= ms) continue;
          if (text.length() > 0 && !word.optBoolean("join", false)) text.append(' ');
          text.append(value);
          words.add(new SttSubtitles.Word(ms, to / 16, value));
        }
      }
    }
  }

  private Pass stream (float[] input, int offset, int start, int lead, String language) throws IOException, JSONException {
    checkCancelled();
    int real = input.length - offset;
    float[] padded = new float[lead + real + 8000];
    System.arraycopy(input, offset, padded, lead, real);
    Pass result = new Pass();
    long session = TinyAsrNative.sessionNew(models, language);
    try {
      for (int i = 0; i < padded.length; i += ShortReply.BLOCK) {
        checkCancelled();
        byte[] events = TinyAsrNative.sessionPush(session, padded, i, Math.min(ShortReply.BLOCK, padded.length-i));
        checkCancelled();
        result.apply(events, start, start + real, lead);
      }
      checkCancelled();
      result.apply(TinyAsrNative.sessionFinish(session), start, start + real, lead);
      checkCancelled();
      return result;
    } finally {
      TinyAsrNative.sessionFree(session);
    }
  }

  private String use (Pass pass) throws IOException {
    checkCancelled();
    words.addAll(pass.words);
    return pass.text.toString();
  }

  private String recover (float[] pcm, int count, String language) throws IOException, JSONException {
    // Only the empty-file path is bounded. Trim silence and the one-bit quantization floor of signed 16-bit audio.
    int n = count;
    while (n > 0 && Math.abs(pcm[n-1]) <= 1f / 32768) {
      if ((n & 16383) == 0) checkCancelled();
      n--;
    }
    if (n == 0 || n > 12 * 16000) return "";
    n = Math.min(count, n + 8000);
    Pass live = stream(ShortReply.level(pcm, 0, n), 0, 0, 0, language);
    if (live.text.length() != 0) return use(live);
    if (live.eou < 0) return "";
    int end = Math.min(count, live.eou + 4800);
    int start = Math.max(0, end - 44800);
    if (language.equals("ru")) {
      String reply = "";
      try {
        reply = ShortReply.accept(vosk.recognize(dir, java.util.Arrays.copyOfRange(pcm, start, end), this));
      } catch (IOException | RuntimeException | LinkageError unavailable) {
        // Missing optional files, unsupported ABI, initialization failure or cancellation.
        checkCancelled();
      }
      checkCancelled();
      if (!reply.isEmpty()) return reply; // no invented Vosk word times
    }
    float[] segment = ShortReply.level(pcm, start, end);
    int onset = ShortReply.onset(segment);
    if (onset < 0) return "";
    // Keep native memory bounded: independent sessions, serialized on the recognition worker.
    java.util.Map<String, Pass> votes = new java.util.HashMap<>();
    for (int lead : new int[]{8000, 12800, 5600}) {
      if (lead == 5600 && votes.isEmpty()) break;
      Pass pass = stream(segment, onset, start + onset, lead, language);
      String key = ShortReply.key(pass.text.toString());
      if (!key.isEmpty()) {
        Pass match = votes.put(key, pass);
        if (match != null) return use(match);
      }
    }
    return "";
  }

  @Override
  public void release () {
    vosk.release();
    if (models != 0) {
      TinyAsrNative.free(models);
      models = 0;
    }
  }
}
