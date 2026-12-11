/*
 * This file is a part of Vibegram X, a fork of Telegram X
 * Based on BottomSheetTabs from Telegram for Android (https://github.com/DrKLO/Telegram), GPL-2.0-or-later.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package org.thunderdog.challegram.webapp;

/** Pixel geometry shared by the dock and the phone composer. No Android dependencies. */
public final class WebAppButtonLayout {
  private WebAppButtonLayout () { }

  public static int dockSlots (int count, int availableWidth, int dockWidth, int size, int gap) {
    if (count <= 0 || size <= 0 || gap < 0 || availableWidth <= dockWidth) return 0;
    return Math.min(count, Math.max(0, (availableWidth - dockWidth) / (size + gap)));
  }

  public static int individualCount (int count, int slots) {
    return slots >= count ? count : Math.max(0, slots - 1);
  }

  public static int overflowCount (int count, int slots) {
    return slots <= 0 ? 0 : count - individualCount(count, slots);
  }

  public static int composerSpace (boolean tablet, int count, int size, int gap) {
    return tablet || count <= 0 ? 0 : size + gap;
  }
}
