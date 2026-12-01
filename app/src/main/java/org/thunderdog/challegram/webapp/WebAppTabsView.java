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
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.BaseActivity;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.navigation.DrawerController;
import org.thunderdog.challegram.navigation.NavigationController;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.telegram.GlobalAccountListener;
import org.thunderdog.challegram.telegram.TdlibAccount;
import org.thunderdog.challegram.telegram.TdlibManager;
import org.thunderdog.challegram.theme.ColorState;
import org.thunderdog.challegram.theme.M3;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.theme.ThemeChangeListener;
import org.thunderdog.challegram.theme.ThemeManager;
import org.thunderdog.challegram.tool.Drawables;
import org.thunderdog.challegram.tool.Paints;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.Views;
import org.thunderdog.challegram.unsorted.Settings;
import org.thunderdog.challegram.util.text.Counter;
import org.thunderdog.challegram.util.text.Text;
import org.thunderdog.challegram.util.text.TextColorSet;
import org.thunderdog.challegram.widget.M3BottomScrimView;
import org.thunderdog.challegram.widget.MainNavigationBar;
import org.thunderdog.challegram.widget.RootFrameLayout;

import java.util.List;

import me.vkryl.android.AnimatorUtils;
import me.vkryl.android.animator.BoolAnimator;
import me.vkryl.android.animator.FactorAnimator;
import me.vkryl.android.widget.FrameLayoutFix;
import me.vkryl.core.MathUtils;

/**
 * Minimized mini apps of the current account: a floating button with their number at the start of
 * the dock (the dock moves aside, so both stay centered together), in the bottom end corner of
 * other screens, above their floating container. Chats show the same button among their own
 * floating buttons. A tap reopens the only app or shows all of them, a long press always shows all
 * of them.
 */
@SuppressLint("ViewConstructor")
public final class WebAppTabsView extends View implements
  RootFrameLayout.MarginModifier,
  FactorAnimator.Target,
  WebAppTabs.Listener,
  WebAppTabs.Button,
  GlobalAccountListener,
  ThemeChangeListener,
  Lang.Listener,
  ViewTreeObserver.OnPreDrawListener {

  /** Corner radius of the cards in the overlay of all tabs. */
  static final float CARD_RADIUS = 18f;

  /** Room around the button for its shadow. */
  private static final float SHADOW_PADDING = 8f;
  private static final float ICON_SCALE = 1.2f;
  private static final float BADGE_OFFSET_X = 10f, BADGE_OFFSET_Y = 8f;

  /** Close icon, bot name and expand icon of the cards in the overlay of all tabs. */
  static final class CardHeader {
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
  private final BoolAnimator visibleAnimator;
  private final Counter counter;
  private final Drawable icon;
  private final Drawable ripple;
  private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF rect = new RectF();
  private final Rect rippleBounds = new Rect();
  private final int[] dockLocation = new int[2], parentLocation = new int[2];

  private int accountId = -1;
  private int count;
  private float dockAlpha = 1f;
  private int legacyRightInset, legacyLeftInset, bottomMargin;
  private boolean isContentCovered, isOnScreen, isHidden;
  private @Nullable ViewController<?> screen;

  WebAppTabsView (BaseActivity activity) {
    super(activity);
    this.activity = activity;
    this.visibleAnimator = new BoolAnimator(0, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 180L);
    this.icon = Drawables.get(getResources(), R.drawable.vg_bot_webview_20);
    // The colors of the unread badge of the dock, in the primary role: the number is no alert
    this.counter = new Counter.Builder()
      .textSize(11f)
      .colorSet(new TextColorSet() {
        @Override
        public int defaultTextColor () {
          return M3.onPrimary();
        }

        @Override
        public int backgroundColor (boolean isPressed) {
          return M3.primary();
        }

        @Override
        public int outlineColor (boolean isPressed) {
          return getColor();
        }
      })
      .callback(this)
      .build();
    final int padding = getInset();
    ripple = Theme.transparentRoundSelector(MainNavigationBar.getBarHeight() / 2f);
    ripple.setCallback(this);
    rippleBounds.set(padding, padding, padding + MainNavigationBar.getBarHeight(),
      padding + MainNavigationBar.getBarHeight());
    ripple.setBounds(rippleBounds);

    setOnClickListener(v -> WebAppTabs.open(activity, accountId, this, false));
    setOnLongClickListener(v -> {
      WebAppTabs.open(activity, accountId, this, true);
      return true;
    });
    updateAccessibilityActions();
    setVisibility(View.GONE);
    final int size = MainNavigationBar.getBarHeight() + padding * 2;
    setLayoutParams(FrameLayoutFix.newParams(size, size, Gravity.BOTTOM | Gravity.RIGHT));
  }

  // WebAppTabs.Button

  @Override
  public View getView () {
    return this;
  }

  @Override
  public int getInset () {
    return Screen.dp(SHADOW_PADDING);
  }

  @Override
  public float getRadius () {
    return MainNavigationBar.getBarHeight() / 2f;
  }

  @Override
  public int getColor () {
    return M3.surfaceContainer();
  }

  @Override
  public void setHidden (boolean isHidden) {
    if (this.isHidden != isHidden) {
      this.isHidden = isHidden;
      updateVisibility(false);
    }
  }

  // Lifecycle

  @Override
  protected void onAttachedToWindow () {
    super.onAttachedToWindow();
    WebAppTabs.addListener(this);
    TdlibManager.instance().global().addAccountListener(this);
    ThemeManager.instance().addThemeListener(this);
    Lang.addLanguageListener(this);
    getViewTreeObserver().addOnPreDrawListener(this);
    setAccountId(activity.hasTdlib() ? activity.currentTdlib().id() : -1);
  }

  @Override
  protected void onDetachedFromWindow () {
    super.onDetachedFromWindow();
    WebAppTabs.removeListener(this);
    TdlibManager.instance().global().removeAccountListener(this);
    ThemeManager.instance().removeThemeListener(this);
    Lang.removeLanguageListener(this);
    getViewTreeObserver().removeOnPreDrawListener(this);
    setScreen(null);
  }

  @Override
  public void onAccountSwitched (
    TdlibAccount newAccount,
    TdApi.User profile,
    int reason,
    TdlibAccount oldAccount
  ) {
    setAccountId(newAccount.id);
  }

  @Override
  public boolean needsTempUpdates () {
    return true;
  }

  @Override
  public void onThemeColorsChanged (boolean areTemp, @Nullable ColorState state) {
    invalidate();
  }

  @Override
  public void onTabsChanged (int accountId) {
    if (this.accountId == accountId) {
      updateCount(true);
    }
  }

  @Override
  public void onLanguagePackEvent (int event, int arg1) {
    if (event != Lang.EVENT_DATE_FORMAT_CHANGED) {
      updateLayoutParams();
      updateContentDescription();
      updateAccessibilityActions();
    }
  }

  private void setAccountId (int accountId) {
    if (this.accountId != accountId) {
      this.accountId = accountId;
      updateCount(false);
    }
  }

  private void updateCount (boolean animated) {
    count = WebAppTabs.count(accountId);
    if (count > 0) {
      counter.setCount(count, false, animated && visibleAnimator.getFloatValue() > 0f);
    }
    updateContentDescription();
    updateVisibility(animated);
  }

  private void updateContentDescription () {
    List<WebAppTab> tabs = WebAppTabs.list(accountId);
    if (tabs.isEmpty()) {
      setContentDescription(null);
      return;
    }
    String title = tabs.get(0).getTabTitle().toString();
    setContentDescription(tabs.size() > 1 ?
      Lang.plural(R.string.vg_BotMoreTabs, tabs.size() - 1, title) : title);
  }

  // Placement

  @Override
  public boolean onPreDraw () {
    NavigationController navigation = activity.navigation();
    ViewController<?> current = navigation != null ? navigation.getCurrentStackItem() : null;
    setScreen(current);
    setContentCovered(checkContentCovered());
    View dock = current != null ? current.getMiniAppsDock() : null;
    if (dock != null && dock.isShown()) {
      placeNextToDock(dock);
    } else {
      setDockAlpha(1f);
      setTranslationX(0f);
      setTranslationY(-getScreenInset(navigation, current));
    }
    return true;
  }

  /** Centered on the dock vertically, at its start; the button fades with it. */
  private void placeNextToDock (View dock) {
    View parent = (View) getParent();
    dock.getLocationInWindow(dockLocation);
    parent.getLocationInWindow(parentLocation);
    final int size = MainNavigationBar.getBarHeight();
    final int gap = MainNavigationBar.getDockButtonGap();
    final float dockLeft = dockLocation[0] - parentLocation[0];
    final float left = Lang.rtl() ? dockLeft + dock.getWidth() + gap : dockLeft - gap - size;
    final float centerY = dockLocation[1] - parentLocation[1] + dock.getHeight() / 2f;
    setTranslationX(left - getInset() - getLeft());
    setTranslationY(centerY - (getTop() + getHeight() / 2f));
    float alpha = 1f;
    View view = dock;
    while (view != null && view != parent) {
      alpha *= view.getAlpha();
      ViewParent viewParent = view.getParent();
      view = viewParent instanceof View ? (View) viewParent : null;
    }
    setDockAlpha(alpha);
  }

  private void setDockAlpha (float alpha) {
    if (this.dockAlpha != alpha) {
      this.dockAlpha = alpha;
      applyVisibilityFactor();
    }
  }

  /** Room the screen keeps at its bottom; the main screen of the tablet split is the left pane. */
  private static int getScreenInset (
    @Nullable NavigationController navigation,
    @Nullable ViewController<?> screen
  ) {
    if (screen == null ||
      (navigation.getTabletDetailScreenLeft() > 0 && navigation.isTabletMaster(screen))) {
      return 0;
    }
    return screen.getMiniAppsButtonInset();
  }

  private void setScreen (@Nullable ViewController<?> screen) {
    if (this.screen != screen) {
      this.screen = screen;
      boolean isOnScreen = screen != null && !screen.hasOwnMiniAppsButton();
      if (this.isOnScreen != isOnScreen) {
        this.isOnScreen = isOnScreen;
        updateVisibility(true);
      }
    }
  }

  /**
   * The button belongs to the content, but lies above it in the root view: it must not stay on top
   * of the drawer and the recorder of voice and video messages, which are inside the content, nor
   * of the camera, which slides the content away and then removes it.
   */
  private boolean checkContentCovered () {
    DrawerController drawer = activity.getDrawer();
    View contentView = activity.getContentView();
    return (drawer != null && drawer.getShowFactor() > 0f) ||
      activity.getRecordAudioVideoController().isOpen() ||
      contentView.getParent() == null ||
      contentView.getTranslationY() != 0f;
  }

  private void setContentCovered (boolean isCovered) {
    if (this.isContentCovered != isCovered) {
      this.isContentCovered = isCovered;
      cancelLongPress();
      setPressed(false);
      updateVisibility(false);
    }
  }

  private void updateVisibility (boolean animated) {
    boolean isVisible = count > 0 && isOnScreen && !isContentCovered && !isHidden;
    if (isVisible) {
      setVisibility(View.VISIBLE);
    }
    visibleAnimator.setValue(isVisible, animated);
    if (!isVisible && !animated) {
      setVisibility(View.GONE);
    }
    updateMiniAppsButtonOffset(isVisible);
  }

  /** The FAB of the screen stands above the button. */
  private void updateMiniAppsButtonOffset (boolean isVisible) {
    NavigationController navigation = activity.navigation();
    if (navigation != null) {
      navigation.setMiniAppsButtonOffset(isVisible ? MainNavigationBar.getBarTotalHeight() : 0);
    }
  }

  @Override
  public void onApplyMarginInsets (
    View child,
    FrameLayout.LayoutParams params,
    Rect legacyInsets,
    Rect insets,
    Rect insetsWithoutIme
  ) {
    // The keyboard covers the button
    boolean edgeToEdge = Settings.instance().useEdgeToEdge();
    legacyLeftInset = legacyInsets.left;
    legacyRightInset = legacyInsets.right;
    bottomMargin = (edgeToEdge ? insetsWithoutIme.bottom : legacyInsets.bottom) +
      MainNavigationBar.getBarBottomMargin() - getInset();
    applyLayoutParams(params);
  }

  private void updateLayoutParams () {
    FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) getLayoutParams();
    if (params != null) {
      applyLayoutParams(params);
      setLayoutParams(params);
    }
  }

  /** In the bottom end corner, as far from the edges as the dock and the floating composer. */
  private void applyLayoutParams (FrameLayout.LayoutParams params) {
    final boolean rtl = Lang.rtl();
    final int margin = MainNavigationBar.getBarMargin() - getInset();
    params.gravity = Gravity.BOTTOM | (rtl ? Gravity.LEFT : Gravity.RIGHT);
    Views.setMargins(params,
      rtl ? legacyLeftInset + margin : 0,
      0,
      rtl ? 0 : legacyRightInset + margin,
      bottomMargin
    );
  }

  // Animation

  @Override
  public void onFactorChanged (int id, float factor, float fraction, FactorAnimator callee) {
    applyVisibilityFactor();
  }

  private void applyVisibilityFactor () {
    final float factor = visibleAnimator.getFloatValue();
    final float scale = MathUtils.fromTo(.6f, 1f, factor);
    setAlpha(MathUtils.clamp(factor) * dockAlpha);
    setScaleX(scale);
    setScaleY(scale);
  }

  /** A dock faded out (search) takes the button with it, touches go through then. */
  @Override
  public boolean dispatchTouchEvent (MotionEvent event) {
    return dockAlpha > 0f && super.dispatchTouchEvent(event);
  }

  @Override
  public void onFactorChangeFinished (int id, float finalFactor, FactorAnimator callee) {
    if (finalFactor == 0f) {
      setVisibility(View.GONE);
    }
  }

  // Drawing

  @Override
  protected void onDraw (Canvas c) {
    final int padding = getInset();
    final int size = MainNavigationBar.getBarHeight();
    final float radius = getRadius();
    rect.set(padding, padding, padding + size, padding + size);
    M3BottomScrimView.drawShadow(c, shadowPaint, rect, radius, 1f);
    c.drawRoundRect(rect, radius, radius, Paints.fillingPaint(getColor()));
    ripple.draw(c);

    final float centerX = rect.centerX(), centerY = rect.centerY();
    c.save();
    c.scale(ICON_SCALE, ICON_SCALE, centerX, centerY);
    Drawables.drawCentered(c, icon, centerX, centerY,
      Paints.getPorterDuffPaint(M3.onSurfaceVariant()));
    c.restore();

    // Like the unread badge of the dock: its start cap at the top end corner of the icon
    final boolean rtl = Lang.rtl();
    counter.draw(c,
      centerX + Screen.dp(BADGE_OFFSET_X) * (rtl ? -1 : 1),
      centerY - Screen.dp(BADGE_OFFSET_Y),
      rtl ? Gravity.RIGHT : Gravity.LEFT,
      1f
    );
  }

  @Override
  protected void drawableStateChanged () {
    super.drawableStateChanged();
    ripple.setState(getDrawableState());
  }

  @Override
  public void drawableHotspotChanged (float x, float y) {
    super.drawableHotspotChanged(x, y);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
      ripple.setHotspot(x, y);
    }
  }

  @Override
  public void jumpDrawablesToCurrentState () {
    super.jumpDrawablesToCurrentState();
    ripple.jumpToCurrentState();
  }

  @Override
  protected boolean verifyDrawable (@NonNull Drawable who) {
    return who == ripple || super.verifyDrawable(who);
  }

  // Accessibility: a click opens the apps, dismiss closes the newest one

  private void updateAccessibilityActions () {
    ViewCompat.replaceAccessibilityAction(
      this,
      AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_DISMISS,
      Lang.getString(R.string.vg_Close),
      (view, arguments) -> closeFrontTab()
    );
  }

  private boolean closeFrontTab () {
    List<WebAppTab> tabs = WebAppTabs.list(accountId);
    if (tabs.isEmpty()) {
      return false;
    }
    tabs.get(0).closeFromTab(false);
    return true;
  }
}
