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

/** Pixel geometry for the native overview's bottom-edge and selection transitions. */
public final class WebAppTabMotion {
  private WebAppTabMotion () { }

  public static float slideTop (float top, float bottom, float progress) {
    return top + (bottom - top) * (1f - progress);
  }

  public static float expandEdge (float edge, float windowEdge, float progress) {
    return edge + (windowEdge - edge) * progress;
  }
}
