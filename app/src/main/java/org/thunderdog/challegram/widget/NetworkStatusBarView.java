/*
 * This file is a part of Telegram X
 * Copyright © 2014 (tgx-android@pm.me)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * File created on 27/05/2017
 */
package org.thunderdog.challegram.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.BaseActivity;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.config.Config;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.navigation.DrawerController;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.telegram.ConnectionState;
import org.thunderdog.challegram.telegram.GlobalAccountListener;
import org.thunderdog.challegram.telegram.GlobalConnectionListener;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.telegram.TdlibAccount;
import org.thunderdog.challegram.telegram.TdlibContext;
import org.thunderdog.challegram.telegram.TdlibManager;
import org.thunderdog.challegram.telegram.TdlibUi;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.theme.ThemeListenerList;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.navigation.HeaderView;
import org.thunderdog.challegram.unsorted.Size;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.tool.Views;

import me.vkryl.android.AnimatorUtils;
import me.vkryl.android.animator.FactorAnimator;
import me.vkryl.android.widget.FrameLayoutFix;
import me.vkryl.core.lambda.Destroyable;

public class NetworkStatusBarView extends FrameLayoutFix implements Destroyable, Screen.StatusBarHeightChangeListener, GlobalConnectionListener, FactorAnimator.Target, PopupLayout.TouchSectionProvider, Runnable, BaseActivity.ActivityListener, GlobalAccountListener, RootFrameLayout.InsetsChangeListener {
  private final ProgressComponentView progressView;
  private final TextView textView;
  private final LinearLayout statusWrap;

  public NetworkStatusBarView (Context context) {
    super(context);

    // The connection state is shown as a floating pill right below the header instead of the
    // status bar strip, which is hidden by the camera cutout on modern devices.
    setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
    Screen.addStatusBarHeightListener(this);

    int color = Theme.getColor(ColorId.text);

    progressView = new ProgressComponentView(context);
    progressView.initSmall(1f);
    progressView.setProgressColor(color);
    progressView.setLayoutParams(new LinearLayout.LayoutParams(Screen.dp(20f), ViewGroup.LayoutParams.MATCH_PARENT));

    textView = new NoScrollTextView(context);
    textView.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
    textView.setGravity(Gravity.CENTER_VERTICAL);
    textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
    textView.setTextColor(color);

    statusWrap = new PillLayout(context);
    statusWrap.setOrientation(LinearLayout.HORIZONTAL);
    if (Lang.rtl()) {
      statusWrap.addView(textView);
      statusWrap.addView(progressView);
    } else {
      statusWrap.addView(progressView);
      statusWrap.addView(textView);
    }
    statusWrap.setPadding(Screen.dp(14f), 0, Screen.dp(16f), 0);
    statusWrap.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.WRAP_CONTENT, Screen.dp(32f), Gravity.CENTER_HORIZONTAL));

    addView(statusWrap);
    updateOffset();

    TdlibManager.instance().global().addAccountListener(this);
    TdlibManager.instance().global().addConnectionListener(this);
    updateNetworkState(TdlibManager.instance().current());
    setFactor(this.isVisible ? 1f : 0f);

    UI.getContext(getContext()).addActivityListener(this);
  }

  private RootFrameLayout rootView;

  @Override
  protected void onAttachedToWindow () {
    super.onAttachedToWindow();
    rootView = Views.findAncestor(this, RootFrameLayout.class, true);
    if (rootView != null) {
      rootView.addInsetsChangeListener(this);
    }
    checkProxyHint();
  }

  @Override
  protected void onDetachedFromWindow () {
    super.onDetachedFromWindow();
    if (rootView != null) {
      rootView.removeInsetsChangeListener(this);
      rootView = null;
    }
    removeCallbacks(proxyTimer);
    proxyTimerScheduled = false;
  }

  @Override
  public void onInsetsChanged (RootFrameLayout viewGroup, Rect effectiveInsets, Rect effectiveInsetsWithoutIme, Rect systemInsets, Rect systemInsetsWithoutIme, boolean isUpdate) { }

  @Override
  public void onSecondaryInsetsChanged (RootFrameLayout viewGroup, boolean systemGesturesInsetsChanged, boolean displayCutoutInsetsChanged) { }

  private void updateOffset () {
    int top = Screen.getStatusBarHeight() + Size.getHeaderPortraitSize() + Screen.dp(6f);
    setPadding(0, top, 0, 0); // margins are ignored by RootFrameLayout
  }

  @Override
  public void onStatusBarHeightChanged (int newHeight) {
    updateOffset();
  }

  public void addThemeListeners (ThemeListenerList list) {
    list.addThemeColorListener(textView, ColorId.text);
    list.addThemeColorListener(progressView, ColorId.text);
    list.addThemeInvalidateListener(statusWrap);
  }

  public void updateDirection () {
    statusWrap.removeView(textView);
    statusWrap.removeView(progressView);
    if (Lang.rtl()) {
      statusWrap.addView(textView);
      statusWrap.addView(progressView);
    } else {
      statusWrap.addView(progressView);
      statusWrap.addView(textView);
    }
  }

  @Override
  public void onAccountSwitched (TdlibAccount newAccount, TdApi.User profile, int reason, TdlibAccount oldAccount) {
    Tdlib tdlib = newAccount.activeTdlib();
    if (tdlib != null && screenTdlib == null) {
      updateNetworkState(tdlib);
    }
  }

  private @Nullable Tdlib screenTdlib;

  public void setScreenTdlib (@Nullable Tdlib screenTdlib) {
    this.screenTdlib = screenTdlib;
    updateNetworkState(screenTdlib != null ? screenTdlib : TdlibManager.instance().current());
  }

  @Override
  public void performDestroy () {
    TdlibManager.instance().global().removeConnectionListener(this);
    TdlibManager.instance().global().removeAccountListener(this);
    UI.getContext(getContext()).removeActivityListener(this);
    removeCallbacks(this);
    removeCallbacks(proxyTimer);
    Screen.removeStatusBarHeightListener(this);
  }

  private Tdlib tdlib;
  private @ConnectionState int state = ConnectionState.UNKNOWN;

  public void updateText (@StringRes int resId) {
    if (tdlib != null && getVisibilityFactor() > 0f) {
      int stringRes = tdlib.isWaitingForPermission() ?
        R.string.network_WaitingForPermission :
        TdlibUi.stringForConnectionState(state); // FIXME
      if (resId == 0 || resId == stringRes) {
        updateNetworkState(tdlib);
      }
    }
  }

  private void updateNetworkState (final @NonNull Tdlib tdlib) {
    if (this.tdlib != tdlib) {
      resetProxyHint();
    }
    this.tdlib = tdlib;
    this.state = tdlib.connectionState();
    boolean needProgress =
      state != ConnectionState.CONNECTED && !tdlib.isWaitingForNetworkOrPermission();
    progressView.setVisibility(needProgress ? View.VISIBLE : View.GONE);
    checkProxyHint();
    refreshText();
    updateVisible();
  }

  private void refreshText () {
    if (tdlib == null) {
      return;
    }
    CharSequence text = tdlib.connectionStateText();
    if (proxyHintAvailable) {
      text = Lang.getString(R.string.ProxyHintPill, text);
    }
    textView.setText(text);
  }

  // Proxy suggestion: Telegram has been connecting for a while, but the internet itself works.

  private static final long PROXY_HINT_DELAY_MS = 10_000L;

  private boolean proxyTimerScheduled, proxyHintAvailable;

  private final Runnable proxyTimer = this::onProxyTimer;

  private void onProxyTimer () {
    proxyTimerScheduled = false;
    if (canSuggestProxy() && !proxyHintAvailable && isInternetValidated()) {
      proxyHintAvailable = true;
      statusWrap.setClickable(true);
      statusWrap.setOnClickListener(v -> openProxySettings());
      refreshText();
    }
  }

  private boolean canSuggestProxy () {
    return screenTdlib == null && tdlib != null && !tdlib.isWaitingForPermission() && isConnectingState(state);
  }

  private static boolean isConnectingState (@ConnectionState int state) {
    return state == ConnectionState.CONNECTING || state == ConnectionState.CONNECTING_TO_PROXY;
  }

  private void checkProxyHint () {
    if (canSuggestProxy()) {
      if (!proxyTimerScheduled && !proxyHintAvailable) {
        proxyTimerScheduled = true;
        postDelayed(proxyTimer, PROXY_HINT_DELAY_MS);
      }
    } else if (state == ConnectionState.CONNECTED || screenTdlib != null ||
      (tdlib != null && tdlib.isWaitingForPermission())) {
      resetProxyHint();
    } else {
      // Waiting for network / updating: nothing to suggest right now
      removeCallbacks(proxyTimer);
      proxyTimerScheduled = false;
    }
  }

  private void resetProxyHint () {
    removeCallbacks(proxyTimer);
    proxyTimerScheduled = false;
    if (proxyHintAvailable) {
      proxyHintAvailable = false;
      statusWrap.setOnClickListener(null);
      statusWrap.setClickable(false);
    }
  }

  /**
   * Does the internet itself work (the system has validated the active network)? Below API 23 there is no such
   * check: TDLib already reports «waiting for network» without a network, so a long «connecting» is enough.
   */
  private boolean isInternetValidated () {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
      return true;
    }
    try {
      ConnectivityManager cm = (ConnectivityManager) getContext().getSystemService(Context.CONNECTIVITY_SERVICE);
      if (cm == null) {
        return false;
      }
      Network network = cm.getActiveNetwork();
      NetworkCapabilities capabilities = network != null ? cm.getNetworkCapabilities(network) : null;
      return capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    } catch (SecurityException e) {
      // Some Android 11 builds throw here despite ACCESS_NETWORK_STATE
      return false;
    }
  }

  /** The pill itself is the suggestion: a tap opens the proxy settings, no sheet over the chat list. */
  private void openProxySettings () {
    final BaseActivity context = UI.getContext(getContext());
    final ViewController<?> c = context.navigation().getCurrentStackItem();
    if (c == null || tdlib == null || c instanceof org.thunderdog.challegram.ui.SettingsProxyController) {
      return; // already where the user can fix it
    }
    tdlib.ui().openProxySettings(new TdlibContext(context, tdlib), true);
  }

  private boolean ignoreTranslation;

  /**
   * The pill is shown above the chat list and on sign-in screens that track a separate account.
   * Other screens show their own state or keep the space below the header clear.
   */
  private boolean isOnProxyScreen () {
    final BaseActivity context = UI.getContext(getContext());
    if (context == null) {
      return false;
    }
    final DrawerController drawer = context.getDrawer();
    if (drawer != null && drawer.getFactor() > 0f) {
      return true;
    }
    final ViewController<?> c = context.navigation().getCurrentStackItem();
    return c != null && c.getId() != R.id.controller_main &&
      (screenTdlib == null || !c.isUnauthorized());
  }

  public void updateVisible () {
    boolean isKeyboardVisible = UI.getContext(getContext()).isKeyboardVisible();
    if (state != ConnectionState.CONNECTED && isOnProxyScreen()) {
      // The state is shown elsewhere on this screen: hide at once, without the usual delayed fade-out
      isVisible = false;
      forceFactor(0f);
      return;
    }
    setIsVisible(state != ConnectionState.CONNECTED && !isKeyboardVisible && !isOnProxyScreen(), ignoreTranslation = ignoreTranslation || isKeyboardVisible);
  }

  @Override
  public void onConnectionDisplayStatusChanged (Tdlib tdlib, boolean isCurrent) {
    if (screenTdlib != null ? tdlib == screenTdlib : isCurrent) {
      updateNetworkState(tdlib);
    }
  }

  private boolean isVisible;

  private void setIsVisible (boolean isVisible, boolean noDelay) {
    if (this.isVisible != isVisible) {
      this.isVisible = isVisible;
      if (getParent() != null && getMeasuredWidth() != 0 && getMeasuredHeight() != 0) {
        animateFactor(isVisible ? 1f : 0f, noDelay);
      } else {
        forceFactor(isVisible ? 1f : 0f);
      }
    }
  }

  private float factor = -1f, colorFactor = -1f;
  private FactorAnimator animator;

  private void animateFactor (float factor, boolean noDelay) {
    if (animator == null) {
      animator = new FactorAnimator(0, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 180l, this.factor);
    }
    animator.setStartDelay((this.factor != 1f && this.factor != 0f) || noDelay ? 0 : isVisible ? 300l : 1200l);
    animator.animateTo(factor);
  }

  private void forceFactor (float factor) {
    if (animator != null) {
      animator.forceFactor(factor);
    }
    setFactor(factor);
  }

  private void setColorFactor (float factor) {
    if (this.colorFactor != factor) {
      this.colorFactor = factor;
      invalidate();
    }
  }

  private float getVisibilityFactor () {
    return factor;
  }

  private void setFactor (float factor) {
    if (this.factor != factor) {
      this.factor = factor;
      statusWrap.setAlpha(factor);
      statusWrap.setTranslationY(-Screen.dp(10f) * (1f - factor));
      statusWrap.setScaleX(.92f + .08f * factor);
      statusWrap.setScaleY(.92f + .08f * factor);
      setVisibility(factor == 0f ? View.INVISIBLE : View.VISIBLE);
    }
  }

  private void checkLowProfile () {
    // The system status bar stays visible: the state is shown in-app, not over the status bar
  }

  private boolean inLowProfile;

  private void setLowProfile (boolean inLowProfile) {
    if (this.inLowProfile != inLowProfile) {
      this.inLowProfile = inLowProfile;
      if (inLowProfile) {
        run();
      } else {
        removeCallbacks(this);
        BaseActivity context = UI.getContext(getContext());
        if (!context.isWindowModified()) {
          context.setWindowDecorSystemUiVisibility(SYSTEM_UI_FLAG_VISIBLE, false);
        }
      }
    }
  }

  @Override
  public void run () {
    if (inLowProfile) {
      BaseActivity context = UI.getContext(getContext());
      if (!context.isWindowModified()) {
        context.setWindowDecorSystemUiVisibility(SYSTEM_UI_FLAG_LOW_PROFILE, false);
      }
      postDelayed(this, 2500l + (long) ((1f - factor) * 1000f));
    }
  }

  @Override
  public void onFactorChanged (int id, float factor, float fraction, FactorAnimator callee) {
    switch (id) {
      case 0: {
        setFactor(factor);
        break;
      }
      case 1: {
        setColorFactor(factor);
        break;
      }
    }
  }

  @Override
  public void onFactorChangeFinished (int id, float finalFactor, FactorAnimator callee) {
    switch (id) {
      case 0: {
        if (finalFactor == 1f) {
          ignoreTranslation = false;
        }
        break;
      }
    }
  }

  @Override
  public boolean shouldTouchOutside (float x, float y) {
    return true; // y >= Screen.getStatusBarHeight();
  }

  private boolean isPaused;

  private void setIsPaused (boolean isPaused) {
    if (this.isPaused != isPaused) {
      this.isPaused = isPaused;
      checkLowProfile();
    }
  }

  @Override
  public void onActivityPause () {
    setIsPaused(true);
  }

  @Override
  public void onActivityResume () {
    setIsPaused(false);
  }

  @Override
  public void onActivityDestroy () {
    setIsPaused(true);
  }

  @Override
  public void onActivityPermissionResult (int code, boolean granted) { }

  private static class PillLayout extends LinearLayout {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    public PillLayout (Context context) {
      super(context);
      setWillNotDraw(false);
      setElevation(Screen.dp(3f));
      setOutlineProvider(new ViewOutlineProvider() {
        @Override
        public void getOutline (View view, Outline outline) {
          outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), view.getHeight() / 2f);
        }
      });
    }

    @Override
    protected void onDraw (Canvas c) {
      paint.setColor(androidx.core.graphics.ColorUtils.blendARGB(Theme.getColor(ColorId.filling), Theme.getColor(ColorId.text), .14f));
      rect.set(0, 0, getWidth(), getHeight());
      c.drawRoundRect(rect, getHeight() / 2f, getHeight() / 2f, paint);
      paint.setColor(Theme.getColor(ColorId.separator));
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(Screen.dp(.5f));
      rect.inset(Screen.dp(.25f), Screen.dp(.25f));
      c.drawRoundRect(rect, getHeight() / 2f, getHeight() / 2f, paint);
      paint.setStyle(Paint.Style.FILL);
    }
  }
}
