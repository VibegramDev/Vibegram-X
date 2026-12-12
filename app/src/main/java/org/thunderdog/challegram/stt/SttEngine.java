/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.thunderdog.challegram.stt;

import androidx.annotation.Nullable;

import org.thunderdog.challegram.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

public abstract class SttEngine {
  public interface Listener {
    /** @param progress 0..1 of the whole message */
    void onProgress (float progress);
    /** Text recognized so far. */
    void onPartialText (String text);
  }

  protected volatile boolean cancelled;

  // Vibegram X: words with their times for the subtitles of a round video
  protected final java.util.ArrayList<SttSubtitles.Word> words = new java.util.ArrayList<>();

  /** Subtitles of the last {@link #transcribe} call, null when the engine gives no times. Recognition thread. */
  public @Nullable SttSubtitles takeSubtitles () {
    SttSubtitles subtitles = SttSubtitles.build(words);
    words.clear();
    return subtitles;
  }

  public final String transcribe (float[] samples, @Nullable Listener listener) throws IOException {
    return transcribe(samples, samples.length, listener);
  }

  abstract String transcribe (float[] samples, int count, @Nullable Listener listener) throws IOException;

  final void checkCancelled () throws IOException {
    if (cancelled) throw new IOException("Cancelled");
  }

  public void cancel () {
    cancelled = true;
  }

  public void resetCancel () {
    cancelled = false;
  }

  /** Recognition thread only. */
  public abstract void release ();

  private static int cachedThreads;

  /**
   * Number of performance cores: cores whose max frequency is above the slowest cluster.
   */
  static synchronized int threadCount () {
    if (cachedThreads != 0) {
      return cachedThreads;
    }
    int cores = Runtime.getRuntime().availableProcessors();
    int[] freqs = new int[cores];
    int min = Integer.MAX_VALUE, known = 0;
    for (int i = 0; i < cores; i++) {
      try (BufferedReader reader = new BufferedReader(new FileReader("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq"))) {
        freqs[i] = Integer.parseInt(reader.readLine().trim());
        min = Math.min(min, freqs[i]);
        known++;
      } catch (Throwable ignored) { }
    }
    int fast = 0;
    if (known == cores) {
      for (int freq : freqs) {
        if (freq > min) {
          fast++;
        }
      }
    }
    if (fast == 0) {
      // all cores are the same (or unknown): leave one for the UI
      fast = cores > 4 ? cores - 1 : cores;
    }
    cachedThreads = Math.max(2, Math.min(8, fast));
    Log.i(Log.TAG_VOICE, "STT: %d cores, %d threads", cores, cachedThreads);
    return cachedThreads;
  }

  public static SttEngine create (SttModel model, File dir) throws IOException {
    if (model == SttModel.TINY) return new TinyAsrEngine(dir);
    if (model == SttModel.GIGA) return new GigaAmEngine(dir, null);
    if (model == SttModel.HYBRID) {
      return new GigaAmEngine(new File(dir.getParentFile(), SttModel.GIGA.id), new File(dir.getParentFile(), SttModel.TINY.id));
    }
    throw new IOException("Unknown speech model");
  }
}
