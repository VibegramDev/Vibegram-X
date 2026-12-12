/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.thunderdog.challegram.stt;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.thunderdog.challegram.stt.SttSubtitles.Word;

/** Work on one pause-bounded chunk. Never replace a passage solely because its times overlap. */
final class HybridWords {
  private static final Pattern EN = Pattern.compile("[A-Za-z][A-Za-z0-9.+#'’-]*");
  private static final Pattern TAIL = Pattern.compile("[.,!?:;…]+$");
  private static final Pattern DECIMAL_DIGIT = Pattern.compile("\\p{Nd}");
  private static String bare (Word word) {
    return TAIL.matcher(word.text).replaceFirst("");
  }

  private static int anchor (List<Word> base, Word hint, boolean left) {
    String key = bare(hint).toLowerCase(Locale.ROOT);
    if (!key.matches("[а-яё]+")) return -1;
    int best = -1;
    long distance = 321;
    for (int i = 0; i < base.size(); i++) {
      Word w = base.get(i);
      long delta = Math.abs(w.startMs - hint.startMs);
      if (delta >= distance) continue;
      String actual = bare(w).toLowerCase(Locale.ROOT);
      // A transducer can attach the last syllable of a skipped name to the preceding word.
      if (actual.equals(key) || (left && key.length() >= 5 && actual.startsWith(key) &&
          actual.length() <= key.length() + 2 && actual.matches("[а-яё]+"))) {
        best = i;
        distance = delta;
      }
    }
    return best;
  }

  static void merge (List<Word> base, List<Word> hints) {
    for (int i = 0; i < hints.size();) {
      int begin = i;
      while (i < hints.size() && EN.matcher(bare(hints.get(i))).matches()) i++;
      if (begin == i) { i++; continue; }
      if (begin == 0 || i == hints.size() || i - begin > 8) continue;
      Word first = hints.get(begin), last = hints.get(i - 1);
      if (i - begin == 1 && bare(first).length() < 3) continue;
      int l = anchor(base, hints.get(begin - 1), true), r = anchor(base, hints.get(i), false);
      if (l < 0 || r <= l || r - l - 1 > 2 * (i - begin) + 1) continue;
      Word left = base.get(l), right = base.get(r);
      if (first.startMs <= left.startMs || last.startMs >= right.startMs ||
          first.startMs - left.startMs > 1600 || right.startMs - last.endMs > 650) continue;
      List<Word> gap = base.subList(l + 1, r);
      // GigaAM may omit the start of an English phrase. Its first remaining word
      // may land anywhere inside the phrase, but not before it or beyond it.
      if (!gap.isEmpty() && (gap.get(0).startMs < first.startMs - 400 ||
          gap.get(0).startMs > last.startMs + 400)) continue;
      boolean protectedText = false;
      for (Word w : gap) {
        if (DECIMAL_DIGIT.matcher(w.text).find() || w.startMs > last.endMs + 200 ||
            (w != gap.get(gap.size() - 1) && w.text.matches(".*[.!?]$"))) protectedText = true;
      }
      if (protectedText) continue;
      String suffix = "";
      if (!gap.isEmpty()) {
        Word end = gap.get(gap.size() - 1);
        suffix = end.text.substring(bare(end).length());
      }
      int prefix = bare(hints.get(begin - 1)).length();
      boolean attached = bare(left).length() > prefix;
      if (attached && (!gap.isEmpty() || !bare(left).equals(left.text))) continue;
      List<Word> replacement = new ArrayList<>();
      for (int j = begin; j < i; j++) {
        Word h = hints.get(j);
        replacement.add(new Word(h.startMs, Math.min(h.endMs, right.startMs), j == i - 1 ? bare(h) + suffix : h.text));
      }
      gap.clear();
      base.addAll(l + 1, replacement);
      base.set(l, new Word(left.startMs, Math.min(left.endMs, first.startMs), attached ? left.text.substring(0, prefix) : left.text));
    }
  }
}
