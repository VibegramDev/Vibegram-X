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

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import org.thunderdog.challegram.BaseActivity;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.navigation.DrawerController;
import org.thunderdog.challegram.ui.MainController;
import org.thunderdog.challegram.theme.ColorState;
import org.thunderdog.challegram.theme.ThemeChangeListener;
import org.thunderdog.challegram.theme.ThemeManager;
import org.thunderdog.challegram.tool.Drawables;
import org.thunderdog.challegram.tool.Paints;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.util.text.Text;
import org.thunderdog.challegram.util.text.TextColorSet;
import org.thunderdog.challegram.widget.MainNavigationBar;

import java.util.List;

import me.vkryl.android.AnimatorUtils;
import me.vkryl.android.animator.BoolAnimator;
import me.vkryl.android.animator.FactorAnimator;
import me.vkryl.android.widget.FrameLayoutFix;
import me.vkryl.core.MathUtils;

/** Separate Mini App circles alongside the main dock, clipped and animated with its screen. */
@SuppressLint("ViewConstructor")
public final class WebAppTabsView extends FrameLayoutFix implements
  FactorAnimator.Target, WebAppTabs.Listener, ThemeChangeListener, Lang.Listener,
  ViewTreeObserver.OnPreDrawListener {
  static final float CARD_RADIUS = 18f;
  static final class CardHeader {
    private static final float CLOSE_SIZE = 48f;
    /** Icons are centered at the pill's ends, like the buttons of the composer. */
    private static final float CLOSE_ICON_X = 28f;
    private static final float EXPAND_ICON_X = 28f;
    private static final float TITLE_X = 60f;
    /** Room for the icons on both sides of the title. */
    private static final float TITLE_PADDING = 100f;
    private static final float TITLE_TEXT_SIZE = 17f;

    private static final TextColorSet WHITE = () -> Color.WHITE;
    private static final TextColorSet BLACK = () -> Color.BLACK;

    private final View view;
    private final Drawable closeIcon, expandIcon;
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private int iconColor;

    CardHeader (View view) {
      this.view = view;
      this.closeIcon = Drawables.get(view.getResources(), R.drawable.baseline_close_24);
      this.expandIcon = Drawables.get(view.getResources(), R.drawable.baseline_keyboard_arrow_up_24);
    }

    @Nullable Text buildTitle (@Nullable String title, float cardWidth) {
      int maxWidth = (int) cardWidth - Screen.dp(TITLE_PADDING);
      if (TextUtils.isEmpty(title) || maxWidth <= 0) {
        return null;
      }
      return new Text.Builder(title, maxWidth, Paints.robotoStyleProvider(TITLE_TEXT_SIZE), WHITE)
        .view(view)
        .allBold()
        .singleLine()
        .build();
    }

    static boolean isInsideClose (RectF card, float x) {
      int size = Screen.dp(CLOSE_ICON_X * 2f);
      return Lang.rtl() ? x > card.right - size : x < card.left + size;
    }

    static void getCloseBounds (RectF card, float centerY, Rect out) {
      int size = Screen.dp(CLOSE_SIZE);
      int centerX = Lang.rtl() ? (int) card.right - Screen.dp(CLOSE_ICON_X) : (int) card.left + Screen.dp(CLOSE_ICON_X);
      int left = centerX - size / 2;
      out.set(left, (int) (centerY - size / 2f), left + size, (int) (centerY + size / 2f));
    }

    void draw (Canvas c, RectF card, float centerY, @Nullable Text title, int contentColor, float alpha, float expandAlpha) {
      final boolean rtl = Lang.rtl();
      if (iconColor != contentColor || iconPaint.getColorFilter() == null) {
        iconColor = contentColor;
        iconPaint.setColorFilter(Paints.getColorFilter(contentColor));
      }
      iconPaint.setAlpha((int) (255f * alpha));
      float closeX = rtl ? card.right - Screen.dp(CLOSE_ICON_X) : card.left + Screen.dp(CLOSE_ICON_X);
      Drawables.drawCentered(c, closeIcon, closeX, centerY, iconPaint);
      if (expandAlpha > 0f) {
        iconPaint.setAlpha((int) (255f * expandAlpha));
        float expandX = rtl ? card.left + Screen.dp(EXPAND_ICON_X) : card.right - Screen.dp(EXPAND_ICON_X);
        Drawables.drawCentered(c, expandIcon, expandX, centerY, iconPaint);
      }
      if (title != null) {
        int x = rtl ?
          (int) (card.right - Screen.dp(TITLE_X)) - title.getWidth() :
          (int) (card.left + Screen.dp(TITLE_X));
        int y = (int) (centerY - title.getHeight() / 2f);
        title.draw(c, x, y, contentColor == Color.WHITE ? WHITE : BLACK, alpha);
      }
    }
  }

  private final BaseActivity activity;
  private final MainController owner;
  private final BoolAnimator visibleAnimator;
  private final int[] dockLocation = new int[2], parentLocation = new int[2];
  private int count = -1, slots = -1;
  private boolean aboveDock;
  private boolean isOnScreen, isContentCovered;
  private float dockAlpha = 1f;

  public WebAppTabsView (BaseActivity activity, MainController owner) {
    super(activity);
    this.activity = activity;
    this.owner = owner;
    visibleAnimator = new BoolAnimator(0, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 180L);
    setClipChildren(false);
    setClipToPadding(false);
    setLayoutParams(FrameLayoutFix.newParams(0, MainNavigationBar.getBarHeight() + getInset() * 2, Gravity.TOP | Gravity.LEFT));
    setVisibility(View.GONE);
  }
  public int getInset () { return WebAppTabButton.getShadowInset(); }

  @Override protected void onAttachedToWindow () {
    super.onAttachedToWindow();
    slots = -1; // The registry can change while detached, even at the same count.
    WebAppTabs.addListener(this);
    ThemeManager.instance().addThemeListener(this);
    Lang.addLanguageListener(this);
    getViewTreeObserver().addOnPreDrawListener(this);
    // A new persistent layer has no measured width during attach. Resolve its
    // slots in onPreDraw, after layout, rather than briefly replacing them by zero.
  }
  @Override protected void onDetachedFromWindow () {
    WebAppTabs.removeListener(this);
    ThemeManager.instance().removeThemeListener(this);
    Lang.removeLanguageListener(this);
    getViewTreeObserver().removeOnPreDrawListener(this);
    // The persistent dock is reparented on section/Chats transitions, not hidden.
    // Keep its appearance factor; onPreDraw checks actual visibility after attach.
    super.onDetachedFromWindow();
  }
  @Override public void onTabsChanged (int accountId) {
    if (owner.tdlib().id() == accountId) updateButtons(true);
  }
  @Override public boolean needsTempUpdates () { return true; }
  @Override public void onThemeColorsChanged (boolean areTemp, @Nullable ColorState state) {
    for (int i = 0; i < getChildCount(); i++) getChildAt(i).invalidate();
  }
  @Override public void onLanguagePackEvent (int event, int arg1) {
    if (event != Lang.EVENT_DATE_FORMAT_CHANGED) {
      slots = -1;
      for (int i = 0; i < getChildCount(); i++) ((WebAppTabButton) getChildAt(i)).refreshContentDescription();
    }
  }

  private void updateButtons (boolean animated) {
    int newCount = WebAppTabs.count(owner.tdlib().id());
    int newSlots = newCount > 0 ? owner.getMiniAppsDockSlots() : 0;
    aboveDock = newCount > 0 && newSlots == 0;
    if (aboveDock) newSlots = 1;
    if (!animated && count == newCount && slots == newSlots) return;
    List<WebAppTab> tabs = WebAppTabs.list(owner.tdlib().id());
    java.util.ArrayList<WebAppTab> previousTabs = new java.util.ArrayList<>(getChildCount());
    for (int i = 0; i < getChildCount(); i++) previousTabs.add(((WebAppTabButton) getChildAt(i)).getTab());
    int previousCount = count;
    count = tabs.size();
    while (getChildCount() > newSlots) {
      WebAppTabButton button = (WebAppTabButton) getChildAt(getChildCount() - 1);
      removeView(button);
      button.performDestroy();
    }
    int size = MainNavigationBar.getBarHeight(), step = size + MainNavigationBar.getDockButtonGap();
    while (getChildCount() < newSlots) addView(new WebAppTabButton(activity));
    int individual = WebAppButtonLayout.individualCount(count, newSlots);
    for (int i = 0; i < newSlots; i++) {
      WebAppTabButton button = (WebAppTabButton) getChildAt(i);
      int physicalIndex = Lang.rtl() ? newSlots - 1 - i : i;
      FrameLayoutFix.LayoutParams p = FrameLayoutFix.newParams(size + getInset() * 2, size + getInset() * 2, Gravity.TOP | Gravity.LEFT);
      p.leftMargin = physicalIndex * step;
      ViewGroup.LayoutParams current = button.getLayoutParams();
      if (!(current instanceof FrameLayoutFix.LayoutParams) || ((FrameLayoutFix.LayoutParams) current).leftMargin != p.leftMargin || current.width != p.width) button.setLayoutParams(p);
      WebAppTab tab = i < individual ? tabs.get(i) : null;
      button.bind(owner.tdlib().id(), tab, i < individual ? 0 : WebAppButtonLayout.overflowCount(count, newSlots));
      // The group may already be visible while another app is open. Animate the returning
      // app itself, not only the transition between an empty and a non-empty registry.
      if (animated && (tab != null ? !previousTabs.contains(tab) : count > previousCount))
        button.animateAppearance();
    }
    slots = newSlots;
    int width = slots == 0 ? 0 : slots * step - MainNavigationBar.getDockButtonGap() + getInset() * 2;
    ViewGroup.LayoutParams params = getLayoutParams();
    if (params.width != width) { params.width = width; setLayoutParams(params); }
    updateVisibility(animated);
  }

  @Override public boolean onPreDraw () {
    updateButtons(false);
    View dock = findDock();
    setOnScreen(dock != null);
    DrawerController drawer = activity.getDrawer();
    View content = activity.getContentView();
    boolean covered = (drawer != null && drawer.getShowFactor() > 0f) ||
      activity.getRecordAudioVideoController().isOpen() || content.getParent() == null || content.getTranslationY() != 0f;
    if (isContentCovered != covered) {
      isContentCovered = covered;
      updateVisibility(!covered);
    }
    if (dock != null) placeNextToDock(dock);
    return true;
  }
  private @Nullable View findDock () {
    // Never use the incoming stack top to hide an outgoing screen's dock buttons.
    View dock = owner.getMiniAppsDock();
    return dock != null && dock.isShown() ? dock : null;
  }
  private void placeNextToDock (View dock) {
    View parent = (View) getParent();
    dock.getLocationInWindow(dockLocation);
    parent.getLocationInWindow(parentLocation);
    float dockLeft = dockLocation[0] - parentLocation[0];
    int gap = MainNavigationBar.getDockButtonGap();
    // Narrow windows keep one reachable button above the dock, without shifting the bar.
    float left = aboveDock ? Math.max(MainNavigationBar.getBarMargin(), dockLeft) : dockLeft - gap - (getLayoutParams().width - getInset() * 2);
    float centerY = dockLocation[1] - parentLocation[1] + dock.getHeight() / 2f;
    if (aboveDock) centerY -= dock.getHeight() + gap;
    setTranslationX(left - getInset() - getLeft());
    setTranslationY(centerY - (getTop() + getHeight() / 2f));
    float alpha = 1f;
    for (View v = dock; v != null && v != parent; ) {
      alpha *= v.getAlpha();
      ViewParent p = v.getParent();
      v = p instanceof View ? (View) p : null;
    }
    if (dockAlpha != alpha) { dockAlpha = alpha; applyVisibilityFactor(); }
  }
  private void setOnScreen (boolean onScreen) {
    if (isOnScreen != onScreen) {
      isOnScreen = onScreen;
      updateVisibility(onScreen);
    }
  }
  private void updateVisibility (boolean animated) {
    boolean visible = slots > 0 && isOnScreen && !isContentCovered;
    if (visible) setVisibility(View.VISIBLE);
    visibleAnimator.setValue(visible, animated);
    if (!visible && !animated) setVisibility(View.GONE);
  }
  private void applyVisibilityFactor () {
    float factor = visibleAnimator.getFloatValue();
    setAlpha(MathUtils.clamp(factor) * dockAlpha);
    setScaleX(MathUtils.fromTo(.6f, 1f, factor));
    setScaleY(MathUtils.fromTo(.6f, 1f, factor));
  }
  @Override public void onFactorChanged (int id, float factor, float fraction, FactorAnimator callee) { applyVisibilityFactor(); }
  @Override public void onFactorChangeFinished (int id, float factor, FactorAnimator callee) { if (factor == 0f) setVisibility(View.GONE); }
  @Override public boolean dispatchTouchEvent (MotionEvent event) {
    return visibleAnimator.getValue() && dockAlpha > 0f && findDock() != null && super.dispatchTouchEvent(event);
  }
  public void performDestroy () {
    for (int i = 0; i < getChildCount(); i++) ((WebAppTabButton) getChildAt(i)).performDestroy();
  }
}
