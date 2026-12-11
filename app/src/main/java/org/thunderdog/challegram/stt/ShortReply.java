/* SPDX-License-Identifier: GPL-3.0-or-later
 * Adapted from GOY Core: internal/audio/agc, internal/speech/stt/{short,retry_linux}.
 */
package org.thunderdog.challegram.stt;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

final class ShortReply {
  static final int BLOCK = 512;
  private static final Set<String> ALLOWED = new HashSet<>(Arrays.asList((
    "да нет ага угу неа не давай давайте конечно хочу надо нужно спасибо " +
    "хорошо ладно можно нельзя точно верно правильно именно нормально окей ок пожалуй может быть " +
    "наверное потом позже стоп хватит").split(" ")));

  static String accept (String raw) {
    String clean = raw.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^а-я]+", " ");
    clean = (" " + clean.trim() + " ").replace(" не а ", " неа ").trim();
    if (clean.isEmpty() || clean.equals("не")) return "";
    String[] words = clean.split(" ");
    if (words.length > 3) return "";
    for (String word : words) if (!ALLOWED.contains(word)) return "";
    return clean;
  }

  static String key (String text) {
    return text.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^\\p{L}\\p{Nd}]+", " ").trim();
  }

  private static double db (float[] samples, int from, int count) {
    double sum = 0;
    for (int i = from; i < from + count; i++) sum += (double) samples[i] * samples[i];
    return 10 * Math.log10(sum / count + 1e-12);
  }

  // Always a fresh envelope. Never apply the gain twice or feed it to Vosk.
  static float[] level (float[] samples, int from, int end) {
    float[] out = new float[end - from];
    double level = -48, gain = Math.pow(10, 1.2);
    for (int i = from; i < end; i += BLOCK) {
      int n = Math.min(BLOCK, end - i);
      double rms = db(samples, i, n);
      level = rms > level ? rms : Math.max(-48, level - 6.0 * n / 16000);
      double next = Math.pow(10, Math.max(0, -24 - level) / 20);
      gain = Math.min(gain, next);
      for (int j = 0; j < n; j++) {
        double x = samples[i+j] * (gain + (next - gain) * (j+1) / n);
        if (Math.abs(x) > .7) x = Math.copySign(.7 + .3 * Math.tanh((Math.abs(x) - .7) / .3), x);
        out[i-from+j] = (float) x;
      }
      gain = next;
    }
    return out;
  }

  static int onset (float[] samples) {
    double[] levels = new double[samples.length / BLOCK];
    if (levels.length == 0) return -1;
    for (int i = 0; i < levels.length; i++) levels[i] = db(samples, i * BLOCK, BLOCK);
    double[] sorted = levels.clone();
    Arrays.sort(sorted);
    double threshold = sorted[sorted.length / 5] + 10;
    for (int i = 0; i < levels.length; i++) {
      if (levels[i] > threshold) return Math.max(0, i * BLOCK - 1600);
    }
    return -1;
  }
}
