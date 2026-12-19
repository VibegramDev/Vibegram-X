/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.thunderdog.challegram.ui;

import java.util.concurrent.TimeUnit;

final class UpdateReminder {
  private UpdateReminder () { }

  static boolean due (long now, long checked) {
    return checked <= 0 || now < checked || now - checked >= TimeUnit.HOURS.toMillis(6);
  }

  static boolean show (int version, int shownVersion, long now, long shown) {
    return version != shownVersion || now < shown || now - shown >= TimeUnit.DAYS.toMillis(1);
  }
}
