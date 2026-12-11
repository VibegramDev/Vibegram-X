/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.thunderdog.challegram.stt;
public final class TinyAsrLanguages {
  private TinyAsrLanguages () { }
  public static String resolve (int mode) {
    switch (mode) {
      case 1: return "ru";
      case 2: return "en";
      case 3: return "uk";
      default: return "ru";
    }
  }
}
