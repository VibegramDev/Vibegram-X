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

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import org.thunderdog.challegram.BaseActivity;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.loader.AvatarReceiver;
import org.thunderdog.challegram.theme.M3;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.Drawables;
import org.thunderdog.challegram.tool.Paints;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.util.text.Counter;
import org.thunderdog.challegram.util.text.TextColorSet;
import org.thunderdog.challegram.widget.M3BottomScrimView;
import org.thunderdog.challegram.widget.MainNavigationBar;

/** One native circle, reused by the dock and the composer; no window-level overlay. */
public final class WebAppTabButton extends View implements WebAppTabs.Button {
  private final BaseActivity activity;
  private final AvatarReceiver avatarReceiver;
  private final Counter counter;
  private final Drawable icon, ripple;
  private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF rect = new RectF();
  private @Nullable WebAppTab tab;
  private int accountId = -1, badgeCount = -1;
  private boolean hidden;
  private final me.vkryl.android.animator.FactorAnimator appearanceAnimator;

  public WebAppTabButton (BaseActivity activity) {
    super(activity);
    this.activity = activity;
    appearanceAnimator = new me.vkryl.android.animator.FactorAnimator(0,
      (id, factor, fraction, callee) -> applyAppearance(factor),
      me.vkryl.android.AnimatorUtils.DECELERATE_INTERPOLATOR, 180L, 1f);
    avatarReceiver = new AvatarReceiver(this);
    icon = Drawables.get(getResources(), R.drawable.vg_bot_webview_20);
    counter = new Counter.Builder().textSize(11f).colorSet(new TextColorSet() {
      @Override public int defaultTextColor () { return M3.onPrimary(); }
      @Override public int backgroundColor (boolean pressed) { return M3.primary(); }
      @Override public int outlineColor (boolean pressed) { return getColor(); }
    }).callback(this).build();
    ripple = Theme.transparentRoundSelector(MainNavigationBar.getBarHeight() / 2f);
    ripple.setCallback(this);
    int inset = getInset(), size = MainNavigationBar.getBarHeight();
    ripple.setBounds(inset, inset, inset + size, inset + size);
    setOnClickListener(v -> {
      if (tab != null) {
        if (WebAppTabs.contains(tab)) tab.restoreFromTab();
      } else {
        WebAppTabs.open(activity, accountId, this, true);
      }
    });
    setOnLongClickListener(v -> {
      WebAppTabs.open(activity, accountId, this, true);
      return true;
    });
    ViewCompat.replaceAccessibilityAction(this,
      AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_DISMISS,
      Lang.getString(R.string.vg_Close), (view, arguments) -> {
        if (tab == null || !WebAppTabs.contains(tab)) return false;
        tab.closeFromTab(false);
        return true;
      });
  }

  /** A non-null tab is opened directly; a null tab represents a group, with this badge only. */
  public void bind (int accountId, @Nullable WebAppTab tab, int badgeCount) {
    if (this.accountId == accountId && this.tab == tab && this.badgeCount == badgeCount) return;
    this.accountId = accountId;
    this.tab = tab;
    this.badgeCount = badgeCount;
    avatarReceiver.requestUser(tab != null ? tab.tdlib() : null,
      tab != null ? tab.getTabBotUserId() : 0L, AvatarReceiver.Options.NONE);
    counter.setCount(badgeCount, false, false);
    refreshContentDescription();
    invalidate();
  }

  public void refreshContentDescription () {
    setContentDescription(tab != null ? tab.getTabTitle() :
      Lang.plural(R.string.vg_BotMoreTabs, Math.max(0, badgeCount - 1), "Mini Apps"));
  }
  @Override public View getView () { return this; }
  static int getShadowInset () {
    return Screen.dp(12f);
  }
  // Shadow margins overlap adjacent buttons and must not intercept their taps.
  @Override public boolean onTouchEvent (MotionEvent event) {
    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
      int inset = getInset();
      if (event.getX() < inset || event.getX() >= getWidth() - inset ||
          event.getY() < inset || event.getY() >= getHeight() - inset) return false;
    }
    return super.onTouchEvent(event);
  }

  // Keep the 56dp surface, antialiased edge and 6dp shadow blur inside the View clip.
  @Override public int getInset () { return getShadowInset(); }
  @Override public float getRadius () { return MainNavigationBar.getBarHeight() / 2f; }
  @Override public int getColor () { return M3.surfaceContainer(); }
  @Nullable WebAppTab getTab () { return tab; }
  void animateAppearance () {
    appearanceAnimator.forceFactor(0f);
    appearanceAnimator.animateTo(1f);
  }
  private void applyAppearance (float factor) {
    setAlpha(hidden ? 0f : factor);
    setScaleX(.6f + .4f * factor);
    setScaleY(.6f + .4f * factor);
  }
  @Override public void setHidden (boolean hidden) {
    this.hidden = hidden;
    applyAppearance(appearanceAnimator.getFactor());
    setEnabled(!hidden);
  }
  @Override protected void onAttachedToWindow () { super.onAttachedToWindow(); avatarReceiver.attach(); }
  @Override protected void onDetachedFromWindow () { avatarReceiver.detach(); super.onDetachedFromWindow(); }
  public void performDestroy () { appearanceAnimator.cancel(); avatarReceiver.destroy(); }

  @Override protected void onDraw (Canvas c) {
    int inset = getInset(), size = MainNavigationBar.getBarHeight();
    rect.set(inset, inset, inset + size, inset + size);
    M3BottomScrimView.drawShadow(c, shadowPaint, rect, getRadius(), 1f);
    c.drawRoundRect(rect, getRadius(), getRadius(), Paints.fillingPaint(getColor()));
    if (!avatarReceiver.isEmpty()) {
      int avatarSize = MainNavigationBar.getAvatarSize();
      int left = (int) (rect.centerX() - avatarSize / 2f);
      int top = (int) (rect.centerY() - avatarSize / 2f);
      avatarReceiver.setBounds(left, top, left + avatarSize, top + avatarSize);
      avatarReceiver.draw(c);
    } else {
      c.save();
      c.scale(1.2f, 1.2f, rect.centerX(), rect.centerY());
      Drawables.drawCentered(c, icon, rect.centerX(), rect.centerY(), Paints.getPorterDuffPaint(M3.onSurfaceVariant()));
      c.restore();
    }
    ripple.draw(c);
    if (badgeCount > 0) {
      counter.draw(c, rect.centerX() + Screen.dp(10f) * (Lang.rtl() ? -1 : 1),
        rect.centerY() - Screen.dp(8f), Lang.rtl() ? Gravity.RIGHT : Gravity.LEFT, 1f);
    }
  }
  @Override protected void drawableStateChanged () { super.drawableStateChanged(); ripple.setState(getDrawableState()); }
  @Override public void drawableHotspotChanged (float x, float y) {
    super.drawableHotspotChanged(x, y);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) ripple.setHotspot(x, y);
  }
  @Override public void jumpDrawablesToCurrentState () { super.jumpDrawablesToCurrentState(); ripple.jumpToCurrentState(); }
  @Override protected boolean verifyDrawable (@NonNull Drawable who) { return who == ripple || super.verifyDrawable(who); }
}
