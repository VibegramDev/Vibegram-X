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
 * File created on 19/10/2016
 */
package org.thunderdog.challegram.component.attach;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Build;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.collection.LongSparseArray;

import com.google.android.gms.maps.MapsInitializer;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.BaseActivity;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.U;
import org.thunderdog.challegram.component.chat.InputView;
import org.thunderdog.challegram.config.Config;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.data.InlineResult;
import org.thunderdog.challegram.data.TD;
import org.thunderdog.challegram.component.sticker.TGStickerObj;
import org.thunderdog.challegram.data.TGUser;
import org.thunderdog.challegram.loader.ImageFile;
import org.thunderdog.challegram.loader.ImageGalleryFile;
import org.thunderdog.challegram.mediaview.AvatarPickerMode;
import org.thunderdog.challegram.mediaview.MediaViewController;
import org.thunderdog.challegram.navigation.ActivityResultHandler;
import org.thunderdog.challegram.navigation.BackHeaderButton;
import org.thunderdog.challegram.navigation.BackListener;
import org.thunderdog.challegram.navigation.CounterHeaderView;
import org.thunderdog.challegram.navigation.HeaderView;
import org.thunderdog.challegram.navigation.NavigationController;
import org.thunderdog.challegram.navigation.TooltipOverlayView;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.support.RippleSupport;
import org.thunderdog.challegram.telegram.RightId;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.telegram.TdlibUi;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.ColorState;
import org.thunderdog.challegram.theme.M3;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.theme.ThemeChangeListener;
import org.thunderdog.challegram.theme.ThemeListenerList;
import org.thunderdog.challegram.theme.ThemeManager;
import org.thunderdog.challegram.tool.Fonts;
import org.thunderdog.challegram.tool.Intents;
import org.thunderdog.challegram.tool.Keyboard;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.tool.Views;
import org.thunderdog.challegram.ui.CreatePollController;
import org.thunderdog.challegram.ui.MessagesController;
import org.thunderdog.challegram.ui.SetSenderController;
import org.thunderdog.challegram.unsorted.Settings;
import org.thunderdog.challegram.util.HapticMenuHelper;
import org.thunderdog.challegram.util.Permissions;
import org.thunderdog.challegram.widget.EmojiLayout;
import org.thunderdog.challegram.widget.MainNavigationBar;
import org.thunderdog.challegram.widget.NoScrollTextView;
import org.thunderdog.challegram.widget.PopupLayout;
import org.thunderdog.challegram.widget.RootFrameLayout;
import org.thunderdog.challegram.widget.SendButton;
import org.thunderdog.challegram.widget.M3Sheets;
import org.thunderdog.challegram.widget.ShadowView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import me.vkryl.android.AnimatorUtils;
import me.vkryl.android.DeviceUtils;
import me.vkryl.android.ViewUtils;
import me.vkryl.android.animator.FactorAnimator;
import me.vkryl.android.widget.FrameLayoutFix;
import me.vkryl.core.ColorUtils;
import me.vkryl.core.StringUtils;
import me.vkryl.core.lambda.Destroyable;
import tgx.td.Td;
import tgx.td.TdConstants;

public class MediaLayout extends FrameLayoutFix implements
  MediaBottomBar.Callback, BaseActivity.PopupAnimatorOverride, EmojiLayout.Listener,
  View.OnClickListener, BaseActivity.ActivityListener, ActivityResultHandler, /*ActivityResultCancelHandler,*/ BackListener,
  PopupLayout.AnimatedPopupProvider, PopupLayout.DismissListener, FactorAnimator.Target, ThemeChangeListener, Lang.Listener, Destroyable, PopupLayout.TouchDownInterceptor, RootFrameLayout.MarginModifier {

  private interface MediaCallback { }

  public interface MediaGalleryCallback extends MediaCallback {
    void onSendVideo (ImageGalleryFile file, boolean isFirst);
    void onSendPhoto (ImageGalleryFile file, boolean isFirst);
  }

  public static final long REVEAL_DURATION = 220l;
  public static final long REVEAL_HIDE_DURATION = 285l;

  public static final int MODE_DEFAULT = 0;
  public static final int MODE_LOCATION = 1;
  public static final int MODE_GALLERY = 2;
  public static final int MODE_CUSTOM_POPUP = 3;
  public static final int MODE_AVATAR_PICKER = 4;
  public static final int MODE_CUSTOM_ADAPTER = 5;

  private int mode;
  private @AvatarPickerMode int avatarPickerMode = AvatarPickerMode.NONE;
  private @Nullable MediaCallback callback;

  // Data
  private boolean noMediaAccess;
  private @Nullable MessagesController target;

  // Children
  private MediaBottomBaseController<?>[] controllers;
  private @Nullable MediaBottomBar bottomBar;
  private @Nullable ShadowView shadowView;
  private MediaBottomBaseController<?> currentController;

  private View customBottomBar;

  private final ThemeListenerList themeListeners = new ThemeListenerList();

  private final ViewController<?> parent;

  public MediaLayout (ViewController<?> context) {
    super(context.context());
    this.parent = context;
  }

  private int extraBottomInset, extraBottomInsetWithoutIme;

  private void setExtraBottomInset (int extraBottomInset, int extraBottomInsetWithoutIme) {
    if (this.extraBottomInset != extraBottomInset || this.extraBottomInsetWithoutIme != extraBottomInsetWithoutIme) {
      this.extraBottomInset = extraBottomInset;
      this.extraBottomInsetWithoutIme = extraBottomInsetWithoutIme;
      if (bottomBar != null) {
        bottomBar.setBottomInset(extraBottomInsetWithoutIme);
      }
      if (captionView != null) {
        measureCaptionEmojiPanel();
        updateBarPosition();
      }
      for (MediaBottomBaseController<?> controller : controllers) {
        if (controller != null) {
          controller.setBottomInset(extraBottomInset, extraBottomInsetWithoutIme);
        }
      }
    }
  }

  @Override
  public void onApplyMarginInsets (View child, LayoutParams params, Rect legacyInsets, Rect insets, Rect insetsWithoutIme) {
    Views.setMargins(params, legacyInsets.left, legacyInsets.top, legacyInsets.right, 0);
    setExtraBottomInset(insets.bottom, insetsWithoutIme.bottom);
  }

  public Tdlib tdlib () {
    return parent.tdlib();
  }

  /**
   * @return true if the screen this layout was opened from is the given stack item, directly or as a page of it
   * (a chat inside the topic tabs of a forum, of a bot with topics or of channel direct messages: the stack item is the tabs screen).
   */
  public boolean isOpenedFrom (@Nullable ViewController<?> stackItem) {
    return stackItem != null && (stackItem == parent || stackItem == parent.getParentOrSelf());
  }

  public void initDefault (MessagesController target) {
    init(MODE_DEFAULT, target);
  }

  public int getMode () {
    return mode;
  }

  public int getAvatarPickerMode () {
    return avatarPickerMode;
  }

  private boolean singleMediaMode;

  public void setSingleMediaMode (boolean singleMediaMode) {
    this.singleMediaMode = singleMediaMode;
  }

  public boolean inSingleMediaMode () {
    return singleMediaMode || avatarPickerMode != AvatarPickerMode.NONE || mode == MODE_AVATAR_PICKER;
  }

  public void setAvatarPickerMode (@AvatarPickerMode int avatarPickerMode) {
    this.avatarPickerMode = avatarPickerMode;
  }

  private boolean rtl, needVote, needChecklist;

  /** Logical index of the "Checklist" item of the attach menu (after "Poll"/"Inline bot"). */
  private static final int CHECKLIST_INDEX = 5;

  /** Position in the bottom bar of the attach menu item with the given logical index (items are reversed in RTL). */
  private int toBarIndex (int logicalIndex) {
    return rtl && mode != MODE_CUSTOM_ADAPTER && controllers != null ? controllers.length - logicalIndex - 1 : logicalIndex;
  }

  private ItemsAdapter itemsAdapter;

  public void setItemsAdapter (ItemsAdapter itemsAdapter) {
    this.itemsAdapter = itemsAdapter;
  }

  public interface ItemsAdapter {
    MediaBottomBar.BarItem[] getBottomBarItems ();
    int getDefaultItemIndex ();
    MediaBottomBaseController<?> createControllerForIndex(int index);
    boolean needBottomBar ();
  }

  public void init (int mode, MessagesController target) {
    this.mode = mode;
    this.target = target;
    this.rtl = Lang.rtl();
    this.needVote = false;
    this.needChecklist = false;
    final MediaBottomBar.BarItem[] items;
    final int index;

    switch (mode) {
      case MODE_LOCATION: {
        items = new MediaBottomBar.BarItem[] {
          new MediaBottomBar.BarItem(R.drawable.baseline_location_on_24, R.string.Location)
        };
        index = 0;
        break;
      }
      case MODE_AVATAR_PICKER:
      case MODE_GALLERY: {
        items = new MediaBottomBar.BarItem[] {
          new MediaBottomBar.BarItem(R.drawable.baseline_location_on_24, R.string.Gallery)
        };
        index = 0;
        break;
      }
      case MODE_CUSTOM_ADAPTER: {
        items = itemsAdapter.getBottomBarItems();
        index = itemsAdapter.getDefaultItemIndex();
        if (itemsAdapter.needBottomBar()) {
          mode = MODE_DEFAULT;
        }
        break;
      }
      default: {
        this.needVote = tdlib().canSendPolls(getTargetChatId());
        this.needChecklist = tdlib().canSendChecklists(getTargetChatId());
        List<MediaBottomBar.BarItem> itemList = new ArrayList<>(6);
        itemList.add(new MediaBottomBar.BarItem(R.drawable.baseline_person_24, R.string.AttachContact));
        itemList.add(new MediaBottomBar.BarItem(R.drawable.baseline_insert_drive_file_24, R.string.File));
        itemList.add(new MediaBottomBar.BarItem(R.drawable.baseline_image_24, R.string.Gallery));
        itemList.add(new MediaBottomBar.BarItem(R.drawable.baseline_location_on_24, R.string.Location));
        itemList.add(needVote ?
          new MediaBottomBar.BarItem(R.drawable.baseline_poll_24, R.string.CreatePoll) :
          new MediaBottomBar.BarItem(R.drawable.deproko_baseline_bots_24, R.string.InlineBot)
        );
        if (needChecklist) {
          itemList.add(new MediaBottomBar.BarItem(R.drawable.baseline_checklist_24, R.string.AttachChecklist));
        }
        if (rtl) {
          Collections.reverse(itemList);
        }
        items = itemList.toArray(new MediaBottomBar.BarItem[0]);
        // Gallery
        index = rtl ? items.length - 1 - 2 : 2;
        mode = MODE_DEFAULT;
        break;
      }
    }

    controllers = new MediaBottomBaseController<?>[items.length];

    if (mode == MODE_DEFAULT) {
      bottomBar = new MediaBottomBar(getContext());
      bottomBar.setBottomInset(extraBottomInsetWithoutIme);
      bottomBar.setItems(items, index);
      bottomBar.setCallback(this);
      shadowView = new ShadowView(getContext());
      shadowView.setSimpleTopShadow(true);
      themeListeners.addThemeInvalidateListener(bottomBar);
      FrameLayoutFix.LayoutParams params = FrameLayoutFix.newParams(shadowView.getLayoutParams());
      params.bottomMargin = bottomBar.getLayoutParams().height;
      params.gravity = Gravity.BOTTOM;
      shadowView.setLayoutParams(params);
      themeListeners.addThemeInvalidateListener(shadowView);
    }

    currentController = getControllerForIndex(index);
    View controllerView = currentController.getValue();
    if (currentController != null) {
      setAllowSpoiler(currentController.allowSpoiler());
    }

    addView(controllerView);
    if (mode == MODE_DEFAULT) {
      addView(bottomBar);
      addView(shadowView);
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && false) { // FIXME
      setElevation(Screen.dp(10f));
      setTranslationZ(Screen.dp(1f));
      setOutlineProvider(new android.view.ViewOutlineProvider() {
        @RequiresApi(Build.VERSION_CODES.LOLLIPOP)
        @Override
        public void getOutline (View view, android.graphics.Outline outline) {
          int top = currentController.getCurrentHeight() + (int) currentController.getValue().getTranslationY();
          int bottom = getMeasuredHeight();

          int left = 0;
          int right = getMeasuredWidth();

          outline.setRect(left, top, right, bottom);
        }
      });
    }

    setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL));

    ThemeManager.instance().addThemeListener(this);
    Lang.addLanguageListener(this);
  }

  public void initCustom () {
    mode = MODE_CUSTOM_POPUP;
    controllers = new MediaBottomBaseController<?>[1];
    currentController = getControllerForIndex(0);
    View controllerView = currentController.getValue();

    addView(controllerView);

    if (mode == MODE_DEFAULT) {
      setCustomBottomBar(currentController.createCustomBottomBar());
    }

    setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL));
    ThemeManager.instance().addThemeListener(this);
    Lang.addLanguageListener(this);
  }

  public void setCustomBottomBar (View bottomBar) {
    addView(customBottomBar = bottomBar);
    themeListeners.addThemeInvalidateListener(customBottomBar);
    customBottomBar.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
    customBottomBar.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.EXACTLY);
  }

  public View getCustomBottomBar () {
    return customBottomBar;
  }

  @Override
  public void onLanguagePackEvent (int event, int arg1) {
    if (Lang.hasDirectionChanged(event, arg1)) {
      // TODO checkRtl();
    }
  }

  @Override
  public boolean needsTempUpdates () {
    return true;
  }

  @Override
  public void onThemeColorsChanged (boolean areTemp, ColorState state) {
    themeListeners.onThemeColorsChanged(areTemp);
    applyCaptionColors();
    if (headerView != null) {
      MediaBottomBaseController<?> c = getCurrentController();
      if (c != null) {
        headerView.resetColors(c, null);
      }
    }
  }

  public void setCallback (@NonNull MediaCallback callback) {
    this.callback = callback;
  }

  public boolean inSpecificMode () {
    return mode != MODE_DEFAULT;
  }

  public void onConfirmExit (boolean isExitingSelection) {
    if (isExitingSelection) {
      cancelMultiSelection();
    } else {
      hide(false);
    }
  }

  @Override
  public boolean onBackPressed (boolean fromTop, boolean commit) {
    if (captionEmojiShown) {
      if (commit) {
        closeCaptionEmojiPanel(false);
      }
      return true;
    }
    MediaBottomBaseController<?> c = getCurrentController();
    if (c.isAnimating()) {
      return true;
    }
    if (c.performOnBackPressed(fromTop, commit)) {
      return true;
    }
    if (counterView != null && counterView.isEnabled()) {
      if (commit) {
        if (!c.showExitWarning(false, commit)) {
          cancelMultiSelection();
        }
      }
      return true;
    }
    if (c.isExpanded()) {
      if (commit) {
        c.collapseToStart();
      }
      return true;
    }
    return c.showExitWarning(false, commit);
  }

  public long getTargetChatId () {
    return target != null ? target.getChatId() : 0;
  }

  @Nullable
  public TdApi.MessageTopic getTargetTopicId () {
    return target != null ? target.getMessageTopicId() : null;
  }

  public boolean areScheduledOnly () {
    return target != null && target.areScheduledOnly();
  }

  public MessagesController getTarget () {
    return target;
  }

  public int getCurrentContentWidth () {
    return bottomBar != null ? bottomBar.getCurrentBarWidth() : M3Sheets.width(Screen.currentWidth());
  }

  @Override
  protected void onMeasure (int widthMeasureSpec, int heightMeasureSpec) {
    // M3 bottom sheet width: up to 640dp, centered with 56dp side margins in wider windows (M3Sheets).
    super.onMeasure(M3Sheets.measureSpec(widthMeasureSpec), heightMeasureSpec);
  }

  public HeaderView getHeaderView () {
    if (headerView == null) {
      prepareHeader();
    }
    return headerView;
  }

  private MediaBottomBaseController<?> getControllerForIndex (int index) {
    MediaBottomBaseController<?> c = controllers[index];
    if (c == null) {
      c = createControllerForIndex(index);
      c.attachToThemeListeners(themeListeners);
      c.setBottomInset(extraBottomInsetWithoutIme, extraBottomInsetWithoutIme);
      controllers[index] = c;
    }
    return c;
  }

  public MediaBottomBaseController<?> createControllerForIndex (int index) {
    switch (mode) {
      case MODE_LOCATION: {
        return new MediaBottomLocationController(this);
      }
      case MODE_AVATAR_PICKER:
      case MODE_GALLERY: {
        MediaBottomGalleryController c = new MediaBottomGalleryController(this);
        c.setArguments(new MediaBottomGalleryController.Arguments(mode == MODE_GALLERY || (mode == MODE_AVATAR_PICKER && avatarPickerMode == AvatarPickerMode.NONE)));
        return c;
      }
      case MODE_CUSTOM_ADAPTER: {
        return itemsAdapter.createControllerForIndex(index);
      }
    }
    if (rtl) {
      index = controllers.length - index - 1;
    }
    switch (index) {
      case 0: return new MediaBottomContactsController(this);
      case 1: return new MediaBottomFilesController(this);
      case 2: return new MediaBottomGalleryController(this);
      case 3: return new MediaBottomLocationController(this);
      case 4: return new MediaBottomInlineBotsController(this);
      default: throw new IllegalArgumentException("Unknown index passed: " + index);
    }
  }

  private MediaBottomBaseController<?> getCurrentController () {
    return bottomBar != null ? controllers[bottomBar.getCurrentIndex()] : controllers[0];
  }

  private boolean disallowGallerySystemPicker;

  public void setDisallowGallerySystemPicker (boolean disallowGallerySystemPicker) {
    this.disallowGallerySystemPicker = disallowGallerySystemPicker;
  }

  public boolean isDisallowGallerySystemPicker () {
    return disallowGallerySystemPicker;
  }

  // Setters

  public void setNoMediaAccess () {
    noMediaAccess = true;
  }

  // Interaction

  public void preload (Runnable after, long timeout) {
    getCurrentController().preload(after, timeout);
  }

  private PopupLayout popupLayout;

  public void show () {
    show(false);
  }

  public void show (boolean overlayStatusBar) {
    popupLayout = new PopupLayout(getContext());
    popupLayout.setTouchDownInterceptor(this);
    popupLayout.setActivityListener(this);
    popupLayout.setHideKeyboard();
    popupLayout.setDismissListener(this);
    popupLayout.setNeedRootInsets();
    popupLayout.setOverlayStatusBar(overlayStatusBar);
    popupLayout.init(true);
    popupLayout.showAnimatedPopupView(this, this);
  }

  @Override
  public boolean onBackgroundTouchDown (PopupLayout popupLayout, MotionEvent e) {
    MediaBottomBaseController<?> c = getCurrentController();
    return c != null && c.showExitWarning(false, true);
  }

  @Override
  public void prepareShowAnimation () {

  }

  private PopupLayout openingPopup;

  @Override
  public void launchShowAnimation (PopupLayout openingPopup) {
    this.openingPopup = openingPopup;
    createCustomShowAnimator().start();
  }

  private PopupLayout pendingPopup;

  @Override
  public boolean launchHideAnimation (PopupLayout popup, FactorAnimator ignored) {
    pendingPopup = popup;
    Animator animator = createCustomHideAnimator();
    if (animator != null) {
      animator.start();
      return true;
    } else {
      pendingPopup = null;
    }
    return false;
  }

  private boolean hideCircular;
  private boolean hidden;

  public void setForceHidden () {
    if (!hidden) {
      hidden = true;
      onCurrentColorChanged();
    }
  }

  public boolean isHidden () {
    return hidden;
  }

  public void forceHide () {
    if (!hidden) {
      hidden = true;
      popupLayout.hideWindow(false);
    }
  }

  public void hide (boolean multi) {
    if (hidden) {
      return;
    }
    setForceHidden();
    hideCircular = multi;

    popupLayout.hideWindow(true);
  }

  public boolean isVisible () {
    return popupLayout != null && !popupLayout.isWindowHidden();
  }

  // Callbacks

  @Override
  public void onActivityResult (int requestCode, int resultCode, Intent data) {
    if (requestCode == Intents.ACTIVITY_RESULT_MANAGE_STORAGE) {
      onActivityPermissionResult(Intents.ACTIVITY_RESULT_MANAGE_STORAGE, UI.getContext(getContext()).permissions().canManageStorage());
      return;
    }

    ViewController<?> c = getCurrentController();
    if (c instanceof ActivityResultHandler) {
      ((ActivityResultHandler) c).onActivityResult(requestCode, resultCode, data);
    }
  }

  @Override
  public void onActivityPause () {
    getCurrentController().onActivityPause();
  }

  @Override
  public void onActivityResume () {
    getCurrentController().onActivityResume();
  }

  @Override
  public void onActivityDestroy () {
    for (MediaBottomBaseController<?> controller : controllers) {
      if (controller != null) {
        controller.onActivityDestroy();
      }
    }
  }

  private boolean ignorePermissions;

  @Override
  public void onActivityPermissionResult (int code, boolean granted) {
    switch (code) {
      case BaseActivity.REQUEST_FINE_LOCATION: {
        if (granted) {
          MediaBottomLocationController c = (MediaBottomLocationController) getControllerForIndex(inSpecificMode() ? 0 : toBarIndex(3));
          c.onLocationPermissionOk();
        } else {
          ViewController<?> c = UI.getCurrentStackItem(getContext());
          if (c != null) {
            c.openMissingLocationPermissionAlert(false);
          }
        }
        break;
      }
      case BaseActivity.REQUEST_USE_CAMERA: {
        if (granted) {
          openCamera();
        } else {
          ViewController<?> c = UI.getCurrentStackItem(getContext());
          if (c != null) {
            c.openMissingCameraPermissionAlert();
          }
        }
        break;
      }
      case Intents.ACTIVITY_RESULT_MANAGE_STORAGE:
      case BaseActivity.REQUEST_READ_STORAGE: {
        if (requestedPermissionIndex == 1) {
          if (granted) {
            if (bottomBar != null) {
              bottomBar.setSelectedIndex(toBarIndex(1));
            }
          } else {
            ViewController<?> c = UI.getCurrentStackItem(getContext());
            if (c != null) {
              c.openMissingStoragePermissionAlert();
            }
          }
        }
        break;
      }
    }
    requestedPermissionIndex = -1;
  }

  private MediaBottomBaseController<?> from;
  private View fromView, toView;
  private int fromHeight, toHeight;
  private float fromY;

  private int requestedPermissionIndex = -1;

  @Override
  public boolean onBottomPrepareSectionChange (int fromIndex, int toIndex, boolean ignorePermissionsRequest) {
    if (counterFactor != 0f || (counterAnimator != null && counterAnimator.isAnimating()) || getCurrentController().isAnimating()) {
      return false;
    }

    // Items of the attach menu are reversed in RTL: switch over the logical index,
    // the same one createControllerForIndex uses.
    final int logicalIndex = rtl && this.mode != MODE_CUSTOM_ADAPTER ? controllers.length - toIndex - 1 : toIndex;
    switch (logicalIndex) {
      case 3: {
        boolean googleMapsInstalled;
        try {
          MapsInitializer.initialize(getContext());
          googleMapsInstalled = DeviceUtils.isApplicationInstalled(getContext(), U.PACKAGE_GOOGLE_MAPS, false);
        } catch (Throwable t) {
          googleMapsInstalled = false;
        }
        if (!googleMapsInstalled) {
          ViewController<?> c = UI.getCurrentStackItem(getContext());
          if (c != null) {
            c.openMissingGoogleMapsAlert();
          } else {
            UI.showToast(R.string.NoGoogleMaps, Toast.LENGTH_LONG);
          }
          return false;
        }
        break;
      }
      case 1: {
        if (!ignorePermissionsRequest && UI.getContext(getContext()).permissions().requestReadExternalStorage(Permissions.ReadType.ALL, grantType -> {
          // ignore grantType
          if (bottomBar != null) {
            bottomBar.setSelectedIndex(toIndex, true);
          }
        })) {
          return false;
        }
        break;
      }
      case CHECKLIST_INDEX: {
        if (needChecklist) {
          if (target != null && target.isFocused()) {
            if (!tdlib().hasPremium()) {
              final int itemIndex = toIndex;
              target.context().tooltipManager().builder(bottomBar)
                .locate((targetView, outRect) -> bottomBar.getItemIconBounds(itemIndex, outRect))
                .icon(R.drawable.baseline_warning_24)
                .controller(target)
                .show(tdlib(), Lang.getMarkdownString(target, R.string.ChecklistPremium))
                .hideDelayed();
            } else if (target.openChecklistCreation(null)) {
              hide(false);
            }
          }
          return false;
        }
        break;
      }
      case 4: {
        if (needVote) {
          if (target != null && target.isFocused()) {
            long chatId = getTargetChatId();
            if (chatId != 0) {
              CreatePollController c = new CreatePollController(target.context(), target.tdlib());
              c.setArguments(new CreatePollController.Args(
                chatId,
                target.getMessageTopicId(),
                target.getInputSuggestedPostInfo(null),
                target
              ));
              parent.navigateTo(c);
              hide(false);
            }
          }
          return false;
        }
        break;
      }
    }

    setNeedSpoiler(false);

    MediaBottomBaseController<?> to;

    from = controllers[fromIndex];
    fromHeight = from.getCurrentHeight();
    fromView = from.getValue();
    fromY = fromView.getTranslationY();

    to = getControllerForIndex(toIndex);
    toView = to.getValue();
    toHeight = to.getStartHeight();
    toView.setTranslationY(toHeight);
    if (to.isPaused()) {
      to.onActivityResume();
    }

    addView(toView, 1);

    return true;
  }

  public interface MediaViewArgumentsEditor {
    MediaViewController.Args edit (MediaViewController.Args args);
  }

  private MediaViewArgumentsEditor mediaViewControllerArgumentsEditor;

  public void setMediaViewControllerArgumentsEditor (MediaViewArgumentsEditor mediaViewControllerArgumentsEditor) {
    this.mediaViewControllerArgumentsEditor = mediaViewControllerArgumentsEditor;
  }

  public MediaViewController.Args prepareMediaViewArguments (MediaViewController.Args args) {
    if (mediaViewControllerArgumentsEditor != null) {
      return mediaViewControllerArgumentsEditor.edit(args);
    }

    return args;
  }

  @Override
  public void onBottomSectionChanged (int index) {
    removeView(fromView);
    from.resetState();
    from.onActivityPause();
    currentController = controllers[index];
    controllers[index].onCompleteShow(false);
    onCurrentColorChanged();
    if (mode == MODE_DEFAULT && target != null) {
      target.setBroadcastAction(controllers[index].getBroadcastingAction());
    }
  }

  @Override
  public void onBottomFactorChanged (float factor) {
    fromView.setTranslationY(fromY + Math.round((float) fromHeight * factor));
    toView.setTranslationY(toHeight - Math.round(toHeight * factor));
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
      invalidateOutline();
    }
    onCurrentColorChanged();
  }

  @Override
  public void onBottomTopRequested (int currentIndex) {
    if (controllers[currentIndex] != null) {
      controllers[currentIndex].expandFully();
    }
  }

  private void onCurrentColorChanged () {
    if (Config.USE_CUSTOM_NAVIGATION_COLOR && bottomBar != null) {
      UI.getContext(getContext()).setCustomNavigationColor(bottomBar::getCurrentColor, isDestroyed ? 0f : bottomBarFactor * (1f - counterFactor), hidden || (popupLayout != null && popupLayout.isWindowHidden()) || isCounterVisible);
    }
  }

  // Animation

  private boolean bottomBarAnimating;
  private float bottomBarFactor = 1f;

  public void setBottomBarFactor (float factor) {
    if (bottomBarFactor != factor) {
      this.bottomBarFactor = factor;
      updateBarPosition();
    }
  }

  private int getBottomBarHeight () {
    return customBottomBar != null ? customBottomBar.getMeasuredHeight() : MediaBottomBar.getBarHeight() + extraBottomInsetWithoutIme;
  }

  public int getCurrentBottomBarHeight () {
    return (int) ((float) getBottomBarHeight() * Math.max(bottomBarFactor, counterFactor));
  }

  private void updateBarPosition () {
    int height = getBottomBarHeight();
    // With the caption pill the bar does not stay under the selection: it goes away and the pill takes its place.
    float factor = selectionOnTop ? bottomBarFactor * (1f - counterFactor) : Math.max(bottomBarFactor, counterFactor);
    float y = height - (int) ((float) height * factor);
    if (!inSpecificMode() || mode == MODE_AVATAR_PICKER || mode == MODE_CUSTOM_ADAPTER) {
      if (bottomBar != null) {
        if (currentController != null) {
          currentController.onUpdateBottomBarFactor(bottomBarFactor, counterFactor, y);
        }
        bottomBar.setTranslationY(y);
        onCurrentColorChanged();
      }
      if (currentController != null && mode == MODE_AVATAR_PICKER) {
        currentController.onUpdateBottomBarFactor(bottomBarFactor, counterFactor, y);
      }
      if (customBottomBar != null) {
        customBottomBar.setTranslationY(y);
        onCurrentColorChanged();
      }
      if (shadowView != null) {
        shadowView.setTranslationY(y);
      }
    }
    updateCaptionPosition();
  }

  private ValueAnimator bottomBarAnimator;
  private boolean isCounterVisible;

  public void animateBottomFactor (float toFactor) {
    if (bottomBarAnimating) {
      bottomBarAnimating = false;
      if (bottomBarAnimator != null) {
        bottomBarAnimator.cancel();
        bottomBarAnimator = null;
      }
    }
    if (bottomBarFactor == toFactor) {
      getCurrentController().onBottomBarAnimationComplete();
      return;
    }
    bottomBarAnimating = true;
    final float fromFactor = bottomBarFactor;
    final float factorDiff = toFactor - fromFactor;
    bottomBarAnimator = AnimatorUtils.simpleValueAnimator();
    bottomBarAnimator.addUpdateListener(animation -> {
      if (bottomBarAnimating) {
        float factor = AnimatorUtils.getFraction(animation);
        setBottomBarFactor(fromFactor + factorDiff * factor);
        getCurrentController().onBottomBarAnimationFraction(factor);
      }
    });
    bottomBarAnimator.addListener(new AnimatorListenerAdapter() {
      @Override
      public void onAnimationEnd (Animator animation) {
        bottomBarAnimating = false;
        getCurrentController().onBottomBarAnimationComplete();
      }
    });
    bottomBarAnimator.setInterpolator(AnimatorUtils.DECELERATE_INTERPOLATOR);
    bottomBarAnimator.setDuration(REVEAL_DURATION);
    bottomBarAnimator.start();
  }

  public void showBottomBar () {
    animateBottomFactor(1f);
  }

  public void hideBottomBar () {
    animateBottomFactor(0f);
  }

  private boolean hideCollapsed;

  public void hideBottomBarAndDismiss () {
    hideCollapsed = true;
    hide(false);
  }

  private int currentStartHeight;

  private void prepareRevealAnimation () {
    currentStartHeight = currentController.getStartHeight();
    currentController.getValue().setTranslationY(currentStartHeight);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
      invalidateOutline();
    }
    setBottomBarFactor(0f);
    if (currentController.opensExpanded()) {
      prepareHeader();
      setHeaderFactor(0f);
    }
  }

  private boolean isRevealed;

  public boolean isRevealed () {
    return isRevealed;
  }

  private void setRevealFactor (float factor) {
    if (popupLayout != null) {
      popupLayout.setRevealFactor(factor);
    }
    setBottomBarFactor(factor);
    if (currentController.opensExpanded()) {
      setHeaderFactor(factor);
    }
    currentController.getValue().setTranslationY(currentStartHeight - (int) ((float) currentStartHeight * factor));
  }

  public void onContentHeightChanged () {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
      invalidateOutline();
    }
  }

  // Popup animation

  @Override
  public boolean shouldOverrideHideAnimation () {
    return true;
  }

  @Override
  public Animator createCustomHideAnimator () {
    Animator.AnimatorListener endListener = new AnimatorListenerAdapter() {
      @Override
      public void onAnimationEnd (Animator animation) {
        getCurrentController().onBottomBarAnimationComplete();
        if (pendingPopup != null) {
          pendingPopup.onCustomHideAnimationComplete();
        }
      }
    };
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && hideCircular) {
      int cx = getMeasuredWidth() - (int) ((float) sendButton.getMeasuredWidth() * .5f);
      int cy = getMeasuredHeight() - (int) ((float) sendButton.getMeasuredHeight() * .5f);
      if (headerFactor != 0f) {
        setContentVisible(true);
      }
      float startRadius = (float) Math.hypot(getMeasuredWidth(), getMeasuredHeight());
      Animator animator = android.view.ViewAnimationUtils.createCircularReveal(this, cx, cy, startRadius, 0f);
      /*animator.setInterpolator(new Interpolator() {
        @Override
        public float getInterpolation (float input) {
          float interpolation = Anim.DECELERATE_INTERPOLATOR.getInterpolation(input);
          if (pendingPopup != null) {
            pendingPopup.setRevealFactor(Utils.floatRange(1f - interpolation));
          }
          return interpolation;
        }
      });*/
      animator.setInterpolator(AnimatorUtils.DECELERATE_INTERPOLATOR);
      animator.setDuration(REVEAL_HIDE_DURATION);
      animator.addListener(endListener);
      if (pendingPopup != null) {
        pendingPopup.animateRevealFactor(0f);
      }
      return animator;
    }

    ValueAnimator animator = AnimatorUtils.simpleValueAnimator();
    animator.setDuration(REVEAL_DURATION);
    final float fromFactor = bottomBarFactor;
    final float factorDiff = -bottomBarFactor;

    final float fromCounterFactor = counterFactor;
    final float counterFactorDiff = -counterFactor;

    final float fromHeadFactor = headerFactor;
    final float headFactorDiff = -headerFactor;
    animator.addUpdateListener(animation -> {
      float factor = AnimatorUtils.getFraction(animation);
      bottomBarFactor = fromFactor + factorDiff * factor;
      if (fromCounterFactor != 0f) {
        __setCounterFactor(fromCounterFactor + counterFactorDiff * factor);
      }
      updateBarPosition();
      setHeaderFactor(fromHeadFactor + headFactorDiff * factor);
      getCurrentController().onBottomBarAnimationFraction(factor);
      pendingPopup.setRevealFactor(1f - factor);
    });
    animator.addListener(endListener);
    animator.setInterpolator(AnimatorUtils.DECELERATE_INTERPOLATOR);
    getCurrentController().onBottomBarAnimationStart(true);
    return animator;
  }

  private boolean ignoreHeaderStyles;

  @Override
  public void modifyBaseHideAnimator (final ValueAnimator animator) {
    if (hideCollapsed || headerFactor != 0f) {
      animator.setInterpolator(AnimatorUtils.DECELERATE_INTERPOLATOR);
      animator.setDuration(REVEAL_DURATION);
    } else {
      animator.setInterpolator(AnimatorUtils.DECELERATE_INTERPOLATOR);
      animator.setDuration(REVEAL_HIDE_DURATION);
      if (headerFactor != 0f && hideCircular) {
        ignoreHeaderStyles = true;
        animator.addUpdateListener(animation -> setHeaderFactor(AnimatorUtils.getFraction(animation)));
      }
    }
  }

  @Override
  public boolean shouldOverrideShowAnimation () {
    return true;
  }

  @Override
  public Animator createCustomShowAnimator () {
    ValueAnimator animator = AnimatorUtils.simpleValueAnimator();
    animator.setDuration(REVEAL_DURATION);
    animator.setInterpolator(AnimatorUtils.DECELERATE_INTERPOLATOR);
    animator.addUpdateListener(animation -> setRevealFactor(AnimatorUtils.getFraction(animation)));
    animator.addListener(new AnimatorListenerAdapter() {
      @Override
      public void onAnimationEnd (Animator animation) {
        if (openingPopup != null) {
          openingPopup.onCustomShowComplete();
        }
        isRevealed = true;
        final MediaBottomBaseController<?> controller = getCurrentController();
        if (controller.opensExpanded()) {
          setContentVisible(controller.getCurrentHeight() < controller.getMaxHeight());
        }
        controller.onCompleteShow(true);
        /*if (Views.HARDWARE_LAYER_ENABLED) {
          NavigationController c = UI.getNavigation();
          if (c != null) {
            Views.setLayerType(c.getWrap(), origLayerType1);
          }
          Views.setLayerType(this, origLayerType2);
        }*/
      }
    });
    prepareRevealAnimation();
    return animator;
  }

  @Override
  public void modifyBaseShowAnimator (ValueAnimator animator) {
    animator.setDuration(REVEAL_DURATION);
    animator.setInterpolator(AnimatorUtils.DECELERATE_INTERPOLATOR);
  }

  private ViewController.CameraOpenOptions cameraOpenOptions;

  public void hidePopupAndOpenCamera (ViewController.CameraOpenOptions params) {
    this.cameraOpenOptions = params;
    forceHide();
  }

  // Popup

  @Override
  public void onPopupDismiss (PopupLayout popup) {
    if (cameraOpenOptions != null) {
      if (parent != null && (parent instanceof MessagesController || mode == MODE_AVATAR_PICKER) && !parent.isDestroyed()) {
        parent.openInAppCamera(cameraOpenOptions);
      }
    }
    performDestroy();
  }

  private boolean isDestroyed;

  @Override
  public void performDestroy () {
    if (isDestroyed) {
      return;
    }
    setContentVisible(true);
    isDestroyed = true;
    if (captionView != null) {
      captionView.performDestroy();
    }
    if (captionEmojiPanel != null) {
      captionEmojiPanel.destroy();
    }
    onCurrentColorChanged();
    for (ViewController<?> controller : controllers) {
      if (controller != null) {
        removeView(controller.getValue());
        if (!controller.isDestroyed())
          controller.destroy();
      }
    }
    if (showKeyboardOnHide && target != null) {
      target.showKeyboard();
    }
    if (sendButton != null) {
      sendButton.destroySlowModeCounterController();
    }
    ThemeManager.instance().removeThemeListener(this);
    Lang.removeLanguageListener(this);
    if (target != null) {
      target.setBroadcastAction(TdApi.ChatActionCancel.CONSTRUCTOR);
    }
  }

  // Callbacks

  private boolean showKeyboardOnHide;
  private @Nullable PendingAttachmentSend pendingAttachmentSend;

  private final class PendingAttachmentSend implements MessagesController.AttachmentSendCallback {
    private final PopupLayout pickerPopup = popupLayout;
    private final @Nullable PopupLayout previewPopup;
    private final boolean multi;
    private final @Nullable Runnable onDispatched;

    private PendingAttachmentSend (@Nullable PopupLayout previewPopup, boolean multi, @Nullable Runnable onDispatched) {
      this.previewPopup = previewPopup;
      this.multi = multi;
      this.onDispatched = onDispatched;
    }

    @Override
    public boolean isCurrent () {
      return pendingAttachmentSend == this && popupLayout == pickerPopup && !hidden && !isDestroyed &&
        !pickerPopup.isWindowHidden() && pickerPopup.isBoundWindowShowing() &&
        (previewPopup == null || (!previewPopup.isWindowHidden() && previewPopup.isBoundWindowShowing()));
    }

    @Override
    public void onFinished (boolean dispatched) {
      if (pendingAttachmentSend != this) {
        return;
      }
      try {
        if (dispatched && isCurrent()) {
          if (previewPopup != null) {
            forceHide();
            ((MediaViewController) previewPopup.getBoundController()).forceClose();
          } else {
            hide(multi);
          }
          if (onDispatched != null) {
            onDispatched.run();
          }
        }
      } finally {
        pendingAttachmentSend = null;
      }
    }
  }

  private @Nullable PendingAttachmentSend startAttachmentSend (@Nullable PopupLayout previewPopup, boolean multi, @Nullable Runnable onDispatched) {
    if (pendingAttachmentSend != null || popupLayout == null) {
      return null;
    }
    PendingAttachmentSend attempt = new PendingAttachmentSend(previewPopup, multi, onDispatched);
    pendingAttachmentSend = attempt;
    if (!attempt.isCurrent()) {
      pendingAttachmentSend = null;
      return null;
    }
    return attempt;
  }

  public void chooseInlineBot (TGUser user) {
    if (user.getUser() != null && target != null) {
      target.onUsernamePick(Td.primaryUsername(user.getUser()));
    }
    showKeyboardOnHide = true;
    hide(false);
  }

  public void chooseInlineBot (String username) {
    if (target != null) {
      target.onUsernamePick(username);
    }
    showKeyboardOnHide = true;
    hide(false);
  }

  public void pickDateOrProceed (TdlibUi.SimpleSendCallback sendCallback) {
    if (pendingAttachmentSend != null) {
      return;
    }
    if (target != null && target.areScheduledOnly()) {
      tdlib().ui().showScheduleOptions(target, getTargetChatId(), false, sendCallback, null, null);
    } else {
      if (showSlowModeRestriction(sendButton)) {
        return;
      }
      sendCallback.onSendRequested(Td.newSendOptions(), false);
    }
  }

  public void sendContact (TGUser user) {
    pickDateOrProceed((sendOptions, disableMarkdown) -> {
      if (target != null) {
        target.sendContact(user.getUser(), true, sendOptions);
      }
      hide(false);
    });
  }

  public void sendContacts (LongSparseArray<TGUser> users, TdApi.MessageSendOptions options) {
    if (users == null || users.size() == 0)
      return;
    if (target != null) {
      int size = users.size();
      if (size > 0) {
        for (int i = 0; i < size; i++) {
          TGUser user = users.valueAt(i);
          target.sendContact(user.getUser(), i == 0, options);
        }
      }
    }
    hide(true);
  }

  public void sendFilesMixed (View view, List<String> files, ArrayList<MediaBottomFilesController.MusicEntry> musicFiles, TdApi.MessageSendOptions options, boolean isMultiSend) {
    if (pendingAttachmentSend != null || ((files == null || files.isEmpty()) && (musicFiles == null || musicFiles.isEmpty())))
      return;
    if (files != null && !files.isEmpty()) {
      if (target != null && target.showFilesRestriction(view, files, null)) {
        return;
      }
    }
    if (musicFiles != null && !musicFiles.isEmpty()) {
      if (target != null && target.showRestriction(view, RightId.SEND_AUDIO)) {
        return;
      }
    }
    boolean needGroupMedia;
    if (isMultiSend) {
      needGroupMedia = this.needGroupMedia;
      Settings.instance().setNeedGroupMedia(needGroupMedia);
    } else {
      needGroupMedia = !Settings.instance().rememberAlbumSetting() || Settings.instance().needGroupMedia();
    }
    List<String> filePaths = files != null ? files : Collections.emptyList();
    int musicCount = musicFiles != null ? musicFiles.size() : 0;
    boolean isRestricted = target != null && target.showSingleMessageRestriction(
      view, filePaths, null, musicCount, needGroupMedia, options
    );
    if (isRestricted) {
      return;
    }
    if (target != null) {
      PendingAttachmentSend attempt = startAttachmentSend(null, isMultiSend, null);
      if (attempt == null) {
        return;
      }
      if (files != null && !files.isEmpty()) {
        target.sendFiles(view, files, musicFiles, needGroupMedia, true, options, attempt);
      } else {
        target.sendMusic(view, musicFiles, needGroupMedia, true, options, attempt);
      }
    } else {
      hide(isMultiSend);
    }
  }

  public void sendFile (View v, String file) {
    List<String> files = Collections.singletonList(file);
    if (target != null && target.showFilesRestriction(v, files, null)) {
      return;
    }
    pickDateOrProceed((sendOptions, disableMarkdown) ->
      sendFilesMixed(v, files, null, sendOptions, false)
    );
  }

  public void sendMusic (View view, MediaBottomFilesController.MusicEntry musicFile) {
    if (target != null && target.showRestriction(view, RightId.SEND_AUDIO)) {
      return;
    }
    pickDateOrProceed((sendOptions, disableMarkdown) -> {
      if (target != null) {
        PendingAttachmentSend attempt = startAttachmentSend(null, false, null);
        if (attempt != null) {
          target.sendMusic(view, Collections.singletonList(musicFile), needGroupMedia, true, sendOptions, attempt);
        }
      } else {
        hide(false);
      }
    });
  }

  public void sendImage (ImageFile image, boolean isRemote) {
    pickDateOrProceed((sendOptions, disableMarkdown) -> {
      if (isRemote) {
        long queryId;
        String id;
        if (image instanceof MediaImageFile) {
          queryId = ((MediaImageFile) image).getQueryId();
          id = ((MediaImageFile) image).getResultId();
        } else {
          throw new IllegalArgumentException("image.getType() == " + image.getType());
        }
        if (target != null) {
          target.sendInlineQueryResult(queryId, id, true, false, sendOptions);
        }
      } else {
      /*if (target != null) {
        target.onSendPaths(new String[]{image.getFilePath()}, false);
      }*/
      }
      hide(false);
    });
  }

  public boolean sendPhotosOrVideos (View view, ArrayList<ImageFile> images, boolean areRemote, TdApi.MessageSendOptions options, boolean disableMarkdown, boolean asFiles, boolean disableAnimation) {
    if (pendingAttachmentSend != null) {
      return false;
    }
    if (mode == MODE_AVATAR_PICKER) {
      parent.context().forceCloseCamera();
    }

    if (images == null || images.isEmpty()) {
      return false;
    }
    // ArrayList<String> results = new ArrayList<>(images.size());
    if (areRemote) {
      if (target != null) {
        CharSequence text = target.tdlib().getInlineRestrictionText(target.getChat());
        if (target.showRestriction(view, text)) {
          return false;
        }
        if (images.size() > 1 && target.showSingleMessageRestriction(view, options)) {
          return false;
        }
      }
      boolean first = true;
      for (ImageFile rawFile : images) {
        String resultId;
        long queryId;
        if (rawFile instanceof MediaImageFile) {
          MediaImageFile imageFile = (MediaImageFile) rawFile;
          queryId = imageFile.getQueryId();
          resultId = imageFile.getResultId();
        } else {
          continue;
        }
        if (target != null) {
          target.sendInlineQueryResult(queryId, resultId, first, false, options);
        }
        first = false;
      }
    } else {
      ArrayList<ImageGalleryFile> galleryFiles = new ArrayList<>(images.size());

      if (target != null) {
        boolean havePhotos = false;
        boolean haveVideos = false;
        for (ImageFile rawFile : images) {
          if (!(rawFile instanceof ImageGalleryFile)) {
            throw new IllegalArgumentException("rawFile instanceof " + rawFile.getClass().getName());
          }
          ImageGalleryFile galleryFile = (ImageGalleryFile) rawFile;
          if (galleryFile.isVideo()) {
            haveVideos = true;
          } else {
            havePhotos = true;
          }
          if (havePhotos && haveVideos) {
            break;
          }
        }
        if (target.showPhotoVideoRestriction(view, havePhotos && !asFiles, haveVideos) ||
          (havePhotos && asFiles && target.showRestriction(view, RightId.SEND_DOCS))) {
          return false;
        }
        // Photos sent as files are documents, apart from the videos
        boolean isSeveralMessages =
          (images.size() > 1 && (!needGroupMedia || (asFiles && havePhotos && haveVideos))) ||
          images.size() > TdConstants.MAX_MESSAGE_GROUP_SIZE;
        if (isSeveralMessages && target.showSingleMessageRestriction(view, options)) {
          return false;
        }
      }
      for (ImageFile rawFile : images) {
        ImageGalleryFile galleryFile = (ImageGalleryFile) rawFile;
        if (galleryFile.getFilePath() != null) {
          galleryFiles.add(galleryFile);
        }
      }

      if (target != null) {
        PopupLayout previewPopup = null;
        if (disableAnimation) {
          // Capture the preview from its send button, not whichever popup is on top at completion.
          previewPopup = Views.findAncestor(view, PopupLayout.class, false);
          if (previewPopup == null || !(previewPopup.getBoundController() instanceof MediaViewController)) {
            return false;
          }
          MediaViewController preview = (MediaViewController) previewPopup.getBoundController();
          MediaViewController.Args args = preview.getArguments();
          // Camera previews rely on the synchronous delegate marking the media as sent for file cleanup.
          if (preview.isFromCamera() || args == null || args.hasFlag(MediaViewController.Args.FLAG_DELETE_FILE_ON_EXIT)) {
            return false;
          }
        }
        PendingAttachmentSend attempt = startAttachmentSend(previewPopup, true,
          callback instanceof MediaGalleryCallback ? () -> notifyGalleryCallback(images) : null);
        if (attempt == null) {
          return false;
        }
        Settings.instance().setNeedGroupMedia(needGroupMedia);
        target.sendPickedPhotosAndVideos(galleryFiles.toArray(new ImageGalleryFile[0]), needGroupMedia, options,
          disableMarkdown, asFiles, false, allowSpoiler && needSpoiler, getCaptionText(),
          selectionOnTop ? captionComposerText : null, attempt);
        return false; // The accepted callback closes the captured preview.
      }
      notifyGalleryCallback(images);
    }

    if (disableAnimation) {
      forceHide();
    } else {
      hide(true);
    }
    return true;
  }

  private void notifyGalleryCallback (ArrayList<ImageFile> images) {
    if (callback instanceof MediaGalleryCallback) {
      MediaGalleryCallback galleryCallback = (MediaGalleryCallback) callback;
      boolean first = true;
      for (ImageFile image : images) {
        ImageGalleryFile galleryFile = (ImageGalleryFile) image;
        if (galleryFile.isVideo()) {
          galleryCallback.onSendVideo(galleryFile, first);
        } else {
          galleryCallback.onSendPhoto(galleryFile, first);
        }
        first = false;
      }
    }
  }

  public void sendVenue (MediaLocationData place) {
    pickDateOrProceed((sendOptions, disableMarkdown) -> {
      if (target != null) {
        target.send(place.convertToInputMessage(), true, sendOptions, null);
      }
      // TODO reveal hide animation
      hide(false);
    });
  }

  public void sendLocation (double latitude, double longitude, double accuracy, int heading, int livePeriod) {
    pickDateOrProceed((sendOptions, disableMarkdown) -> {
      if (target != null) {
        TdApi.Location location = new TdApi.Location(latitude, longitude, accuracy);
        if (inSpecificMode()) {
          target.sendPickedLocation(location, sendOptions);
        } else if (livePeriod != 0) {
          target.send(new TdApi.InputMessageLiveLocation(new TdApi.LiveLocation(location, livePeriod, heading, 0)), true, sendOptions, null);
        } else {
          target.send(new TdApi.InputMessageLocation(location), true, sendOptions, null);
        }
      }
      hide(false);
      // TODO reveal hide animation
    });
  }

  public void openCamera () {
    hide(false);
    UI.openCameraDelayed(UI.getContext(getContext()));
  }

  public void openGallery (boolean sendAsFile) {
    hide(false);
    UI.openGalleryDelayed(UI.getContext(getContext()), sendAsFile);
  }

  private TooltipOverlayView.TooltipInfo tooltipInfo;

  @Override
  public void onClick (View v) {
    int viewId = v.getId();
    if (viewId == R.id.btn_send) {
      pickDateOrProceed((sendOptions, disableMarkdown) ->
        getCurrentController().onMultiSendPress(v, sendOptions, false)
      );
    } else if (viewId == R.id.btn_spoiler) {
      if (allowSpoiler) {
        setNeedSpoiler(!needSpoiler);
        if (needSpoiler) {
          tooltipInfo = UI.getContext(getContext()).tooltipManager().builder(v)
            .icon(R.drawable.baseline_whatshot_24)
            .offset(rect -> rect.offset(0, Screen.dp(12f))).show(tdlib(), R.string.MediaSpoilerHint).hideDelayed();
        } else {
          if (tooltipInfo != null) {
            tooltipInfo.hideNow();
            tooltipInfo = null;
          }
        }
      }
    } else if (viewId == R.id.btn_mosaic) {
      setNeedGroupMedia(!needGroupMedia, true);
    } else if (viewId == R.id.btn_close) {
      if (!getCurrentController().showExitWarning(true, true)) {
        cancelMultiSelection();
      }
    }
  }

  public void cancelMultiSelection () {
    animateCounterFactor(0f);
    getCurrentController().onCancelMultiSelection();
  }

  // Counter

  private CounterHeaderView counterView;
  private SendButton sendButton;
  private HapticMenuHelper sendMenu;
  private BackHeaderButton closeButton;
  private TextView counterHintView;
  private ImageView groupMediaView, hotMediaView;

  private float groupMediaFactor;
  private boolean needGroupMedia, needSpoiler;
  private FactorAnimator groupMediaAnimator;
  private static final int ANIMATOR_GROUP_MEDIA = 1;

  private void setGroupMediaFactor (float factor) {
    if (this.groupMediaFactor != factor) {
      this.groupMediaFactor = factor;
      groupMediaView.setColorFilter(ColorUtils.fromToArgb(Theme.getColor(ColorId.icon), Theme.getColor(ColorId.iconActive), factor));
    }
  }

  public final void setNeedGroupMedia (boolean needGroupMedia, boolean animated) {
    if (this.needGroupMedia != needGroupMedia) {
      this.needGroupMedia = needGroupMedia;
      Settings.instance().setNeedGroupMedia(needGroupMedia);
      themeListeners.removeThemeListenerByTarget(groupMediaView);
      themeListeners.addThemeFilterListener(groupMediaView, needGroupMedia ? ColorId.iconActive : ColorId.icon);
      checkCounterHintText();
      if (animated) {
        if (groupMediaAnimator == null) {
          groupMediaAnimator = new FactorAnimator(ANIMATOR_GROUP_MEDIA, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 180l, this.groupMediaFactor);
        }
        groupMediaAnimator.animateTo(needGroupMedia ? 1f : 0f);
      } else {
        if (groupMediaAnimator != null) {
          groupMediaAnimator.forceFactor(0f);
        }
        setGroupMediaFactor(needGroupMedia ? 1f : 0f);
      }
    }
  }

  private void prepareCounter () {
    if (counterView == null && bottomBar != null) {
      FrameLayoutFix.LayoutParams params;
      params = FrameLayoutFix.newParams(ViewGroup.LayoutParams.WRAP_CONTENT, Screen.dp(53f), Gravity.LEFT | Gravity.TOP);
      params.leftMargin = Screen.dp(56f + 18f);
      params.rightMargin = Screen.dp(56f);
      counterView = new CounterHeaderView(getContext());
      counterView.setFactorChangeListener(v -> checkCounterHint());
      counterView.initDefault(ColorId.text);
      themeListeners.addThemeInvalidateListener(counterView);
      counterView.setSuffix(Lang.plural(R.string.SelectedSuffix, 1), false);
      counterView.setLayoutParams(params);
      bottomBar.addView(counterView);

      needGroupMedia = !Settings.instance().rememberAlbumSetting() || Settings.instance().needGroupMedia();

      params = FrameLayoutFix.newParams(ViewGroup.LayoutParams.WRAP_CONTENT, Screen.dp(53f), Gravity.LEFT | Gravity.TOP);
      params.leftMargin = Screen.dp(56f + 18f);
      params.rightMargin = Screen.dp(56f);
      params.topMargin = Screen.dp(28f);
      counterHintView = new NoScrollTextView(getContext());
      counterHintView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
      counterHintView.setTextColor(Theme.textDecentColor());
      themeListeners.addThemeTextDecentColorListener(counterView);
      counterHintView.setTypeface(Fonts.getRobotoRegular());
      counterHintView.setEllipsize(TextUtils.TruncateAt.END);
      counterHintView.setSingleLine(true);
      counterHintView.setLayoutParams(params);
      counterHintView.setText(Lang.getString(needGroupMedia ? R.string.AsOneMessage : R.string.AsSeparateMessages));
      groupMediaFactor = needGroupMedia ? 1f : 0f;
      bottomBar.addView(counterHintView);

      sendButton = new SendButton(getContext(), R.drawable.deproko_baseline_send_24) {
        @Override
        public boolean onTouchEvent (MotionEvent e) {
          return isEnabled() && Views.isValid(this) && super.onTouchEvent(e);
        }
      };
      sendButton.setId(R.id.btn_send);
      sendButton.getSlowModeCounterController(tdlib()).setCurrentChat(getTargetChatId());
      themeListeners.addThemeFilterListener(sendButton, ColorId.chatSendButton);
      sendButton.setLayoutParams(FrameLayoutFix.newParams(Screen.dp(55f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.RIGHT));
      Views.setClickable(sendButton);
      sendButton.setOnClickListener(this);
      bottomBar.addView(sendButton);

      sendMenu = new HapticMenuHelper(list -> {
        final TdApi.Chat chat = getTargetChat();
        List<HapticMenuHelper.MenuItem> items = tdlib().ui().fillDefaultHapticMenu(getTargetChatId(), false, getCurrentController().canRemoveMarkdown(), true);
        if (items == null)
          items = new ArrayList<>();
        getCurrentController().addCustomItems(sendButton, items);
        if (chat != null && chat.messageSenderId != null) {
          items.add(0, MediaLayout.createHapticSenderItem(tdlib(), chat));
        }
        return !items.isEmpty() ? items : null;
      }, (menuItem, parentView, item) -> {
        final int menuItemId = menuItem.getId();
        if (menuItemId == R.id.btn_openSendersMenu) {
          openSetSenderPopup();
        } else if (menuItemId == R.id.btn_sendNoMarkdown) {
          pickDateOrProceed((sendOptions, disableMarkdown) ->
            getCurrentController().onMultiSendPress(sendButton, sendOptions, true)
          );
        } else if (menuItemId == R.id.btn_sendNoSound) {
          pickDateOrProceed((sendOptions, disableMarkdown) ->
            getCurrentController().onMultiSendPress(sendButton, sendOptions, false)
          );
        } else if (menuItemId == R.id.btn_sendOnceOnline) {
          getCurrentController().onMultiSendPress(sendButton, Td.newSendOptions(new TdApi.MessageSchedulingStateSendWhenOnline()), false);
        } else if (menuItemId == R.id.btn_sendScheduled) {
          if (target != null) {
            tdlib().ui().pickSchedulingState(target,
              schedule ->
                getCurrentController().onMultiSendPress(sendButton, Td.newSendOptions(schedule), false),
              getTargetChatId(), false, false, null, null
            );
          }
        }
        return true;
      }, themeListeners, null).attachToView(sendButton);

      params = FrameLayoutFix.newParams(Screen.dp(55f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.RIGHT);
      params.rightMargin = Screen.dp(55f);
      hotMediaView = new ImageView(getContext()) {
        @Override
        public boolean onTouchEvent (MotionEvent e) {
          return isEnabled() && Views.isValid(this) && super.onTouchEvent(e);
        }
      };
      hotMediaView.setOnClickListener(this);
      hotMediaView.setId(R.id.btn_spoiler);
      hotMediaView.setScaleType(ImageView.ScaleType.CENTER);
      hotMediaView.setImageResource(R.drawable.baseline_whatshot_24);
      hotMediaView.setAlpha(allowSpoiler ? 1f : 0f);
      hotMediaView.setColorFilter(Theme.getColor(needSpoiler ? ColorId.iconActive : ColorId.icon));
      themeListeners.addThemeFilterListener(hotMediaView, needSpoiler ? ColorId.iconActive : ColorId.icon);
      hotMediaView.setLayoutParams(params);
      bottomBar.addView(hotMediaView);

      params = FrameLayoutFix.newParams(Screen.dp(55f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.RIGHT);
      params.rightMargin = allowSpoiler ? Screen.dp(55f) + Screen.dp(48f) : Screen.dp(55f);
      groupMediaView = new ImageView(getContext()) {
        @Override
        public boolean onTouchEvent (MotionEvent e) {
          return isEnabled() && Views.isValid(this) && super.onTouchEvent(e);
        }
      };
      groupMediaView.setOnClickListener(this);
      groupMediaView.setId(R.id.btn_mosaic);
      groupMediaView.setScaleType(ImageView.ScaleType.CENTER);
      groupMediaView.setImageResource(R.drawable.deproko_baseline_mosaic_group_24);
      int colorId = needGroupMedia ? ColorId.iconActive : ColorId.icon;
      groupMediaView.setColorFilter(Theme.getColor(colorId));
      themeListeners.addThemeFilterListener(groupMediaView, colorId);
      groupMediaView.setLayoutParams(params);
      bottomBar.addView(groupMediaView);

      closeButton = new BackHeaderButton(getContext()) {
        @Override
        public boolean onTouchEvent (MotionEvent e) {
          return (e.getAction() != MotionEvent.ACTION_DOWN || isEnabled()) && super.onTouchEvent(e);
        }
      };
      closeButton.setId(R.id.btn_close);
      RippleSupport.setTransparentSelector(closeButton);
      closeButton.setButtonFactor(BackHeaderButton.TYPE_CLOSE);
      closeButton.setOnClickListener(this);
      closeButton.setColor(Theme.iconColor());
      themeListeners.addThemeColorListener(closeButton, ColorId.icon);
      closeButton.setLayoutParams(FrameLayoutFix.newParams(Screen.dp(56f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.LEFT));
      bottomBar.addView(closeButton);

      counterView.setAlpha(0f);
      sendButton.setAlpha(0f);
      closeButton.setAlpha(0f);
      counterHintView.setAlpha(0f);
      groupMediaView.setAlpha(0f);
      hotMediaView.setAlpha(0f);

      setCounterEnabled(false);
    }
    prepareCaptionField();
    placeSelectionViews(needCaptionField());
    // No need to reset, right?
    // setNeedSpoiler(false);
    setAllowSpoiler(getCurrentController().allowSpoiler());
    hotMediaView.setAlpha(counterFactor * (allowSpoiler ? 1f : 0f));
    if (counterView != null) {
      counterView.setTranslationY(0f);
      checkSuffix(false);
      // setNeedGroupMedia(TGSettingsManager.instance().needGroupMedia(), false);
    }
  }

  // Caption

  /**
   * Selection of photos and videos in the gallery, in the style of the chat composer: the selection row (close,
   * counter, grouping, spoiler) becomes the top row of the sheet, and the bottom bar gives way to a floating pill with
   * the caption field and the send button (surfaceContainerHigh, radius and margins of the main screen bar). While the
   * field is focused, the pill goes up above the keyboard. Other tabs keep the selection row in the bottom bar.
   */
  private FrameLayoutFix captionPill;
  private InputView captionView;
  private @Nullable TdApi.FormattedText captionComposerText;
  private ImageView captionEmojiButton;
  private @Nullable EmojiLayout captionEmojiPanel;
  private boolean captionEmojiShown;
  private final M3.RoleShape captionBackground = new M3.RoleShape(M3.SURFACE_CONTAINER_HIGH);
  private FrameLayoutFix selectionHeader;
  private final M3.RoleShape selectionHeaderBackground = new M3.RoleShape(M3.SURFACE_CONTAINER_LOW);
  private boolean selectionOnTop;

  private boolean needCaptionField () {
    return target != null && bottomBar != null && !inSpecificMode() && currentController instanceof MediaBottomGalleryController;
  }

  private void prepareCaptionField () {
    if (captionPill != null || !needCaptionField()) {
      return;
    }
    float radius = MainNavigationBar.getBarRadius();

    captionPill = new FrameLayoutFix(getContext());
    captionBackground.setRadii(radius, radius);
    ViewUtils.setBackground(captionPill, captionBackground);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
      // Floats over the grid as the dock floats over the chat list (level 2: it rests on the sheet).
      captionPill.setOutlineProvider(new android.view.ViewOutlineProvider() {
        @Override
        public void getOutline (View view, android.graphics.Outline outline) {
          outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), Math.min(radius, view.getHeight() / 2f));
        }
      });
      captionPill.setElevation(Screen.dp(M3.ELEVATION_LEVEL2));
    }
    FrameLayoutFix.LayoutParams params = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
    params.leftMargin = params.rightMargin = MainNavigationBar.getBarMargin();
    captionPill.setLayoutParams(params);
    captionPill.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
      if (bottom - top != oldBottom - oldTop) {
        // Taller field (several lines): the last row of the grid stays above it.
        currentController.updateExtraSpacingDecoration();
        updateCaptionPosition();
      }
    });

    captionView = new InputView(getContext(), tdlib(), parent);
    captionView.setId(R.id.input);
    captionView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f);
    captionView.setTypeface(Fonts.getRobotoRegular());
    captionView.setHint(Lang.getString(R.string.AddCaption));
    captionView.setGravity(Gravity.CENTER_VERTICAL | (Lang.rtl() ? Gravity.RIGHT : Gravity.LEFT));
    captionView.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
    captionView.setMaxLines(5);
    captionView.setMaxCodePointCount(tdlib().maxCaptionLength());
    captionView.setNoPersonalizedLearning(Settings.instance().needsIncognitoMode(tdlib().chat(getTargetChatId())));
    captionView.setMinHeight(MainNavigationBar.getBarHeight());
    captionView.setBackground(null);
    int buttonSize = MainNavigationBar.getBarHeight();
    int verticalPadding = Screen.dp(14f);
    captionView.setPadding(buttonSize, verticalPadding, buttonSize, verticalPadding);
    captionView.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    captionView.setOnFocusChangeListener((v, hasFocus) -> updateBarPosition());
    captionView.setOnTouchListener((v, event) -> {
      if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
        closeCaptionEmojiPanel(false);
      }
      return false;
    });
    captionComposerText = target.getComposerTextForCaption();
    if (captionComposerText != null) {
      captionView.setInput(TD.toCharSequence(captionComposerText), false, false);
      captionView.setSelection(captionView.length());
    }
    captionPill.addView(captionView);

    captionEmojiButton = new ImageView(getContext());
    captionEmojiButton.setId(R.id.btn_caption_emoji);
    captionEmojiButton.setScaleType(ImageView.ScaleType.CENTER);
    RippleSupport.setTransparentSelector(captionEmojiButton);
    captionEmojiButton.setLayoutParams(FrameLayoutFix.newParams(buttonSize, buttonSize,
      Gravity.BOTTOM | (Lang.rtl() ? Gravity.RIGHT : Gravity.LEFT)));
    captionEmojiButton.setOnClickListener(v -> {
      if (captionEmojiShown) {
        closeCaptionEmojiPanel(true);
      } else {
        openCaptionEmojiPanel();
      }
    });
    updateCaptionEmojiButton();
    captionPill.addView(captionEmojiButton);
    captionPill.setVisibility(View.GONE);
    addView(captionPill);

    selectionHeader = new FrameLayoutFix(getContext());
    selectionHeader.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, HeaderView.getSize(false), Gravity.TOP));
    ViewUtils.setBackground(selectionHeader, selectionHeaderBackground);
    // Part of the sheet: taps between its buttons must not reach the photos under it.
    selectionHeader.setClickable(true);
    selectionHeader.setVisibility(View.GONE);
    addView(selectionHeader);

    applyCaptionColors();
  }

  /** Puts the selection row at the top of the sheet and the send button into the caption pill, or back into the bar. */
  private void placeSelectionViews (boolean onTop) {
    if (counterView == null || selectionHeader == null || selectionOnTop == onTop) {
      return;
    }
    selectionOnTop = onTop;
    if (!onTop) {
      closeCaptionEmojiPanel(false);
      if (captionView.hasFocus()) {
        Keyboard.hide(captionView);
        captionView.clearFocus();
      }
    }
    ViewGroup rowParent = onTop ? selectionHeader : bottomBar;
    for (View view : new View[] {counterView, counterHintView, hotMediaView, groupMediaView, closeButton}) {
      Views.removeFromParent(view);
      rowParent.addView(view);
    }
    Views.setRightMargin(hotMediaView, getSelectionRowEnd());
    Views.setRightMargin(groupMediaView, getSelectionRowEnd() + (allowSpoiler ? Screen.dp(48f) : 0));
    Views.removeFromParent(sendButton);
    if (onTop) {
      int size = MainNavigationBar.getBarHeight();
      sendButton.setLayoutParams(FrameLayoutFix.newParams(size, size, Gravity.BOTTOM | (Lang.rtl() ? Gravity.LEFT : Gravity.RIGHT)));
      captionPill.addView(sendButton);
    } else {
      sendButton.setLayoutParams(FrameLayoutFix.newParams(Screen.dp(55f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.RIGHT));
      bottomBar.addView(sendButton);
    }
    bottomBar.setOverlayFactor(onTop ? 0f : counterFactor);
  }

  /** End inset of the grouping and spoiler buttons: room for the send button only when it is in the same row. */
  private int getSelectionRowEnd () {
    return selectionOnTop ? Screen.dp(4f) : Screen.dp(55f);
  }

  private void applyCaptionColors () {
    if (captionView != null) {
      captionView.setTextColor(M3.onSurface());
      captionView.setHintTextColor(M3.onSurfaceVariant());
      captionEmojiButton.setColorFilter(M3.onSurfaceVariant());
      captionBackground.invalidateSelf();
      selectionHeaderBackground.invalidateSelf();
    }
  }

  private void updateCaptionEmojiButton () {
    captionEmojiButton.setImageResource(captionEmojiShown ? R.drawable.baseline_keyboard_24 : R.drawable.baseline_emoticon_outline_24);
    captionEmojiButton.setContentDescription(Lang.getString(captionEmojiShown ? R.string.vg_CaptionKeyboard : R.string.EmojiHeader));
  }

  private int captionEmojiHeight () {
    // Keep the editor and selection row available even in a short window.
    final int maxHeight = getHeight() > 0 ? getHeight() / 2 : Keyboard.getSize();
    return Math.min(Keyboard.getSize(), maxHeight);
  }

  private void measureCaptionEmojiPanel () {
    if (captionEmojiPanel != null) {
      int height = captionEmojiHeight() + extraBottomInsetWithoutIme;
      if (captionEmojiPanel.getLayoutParams().height != height) {
        captionEmojiPanel.getLayoutParams().height = height;
        captionEmojiPanel.requestLayout();
      }
      captionEmojiPanel.setExtraBottomInset(extraBottomInsetWithoutIme, extraBottomInsetWithoutIme);
    }
  }

  private void openCaptionEmojiPanel () {
    if (!selectionOnTop || !isCounterVisible) {
      return;
    }
    if (captionEmojiPanel == null) {
      captionEmojiPanel = new EmojiLayout(getContext());
      captionEmojiPanel.initWithMediasEnabled(parent, false, this, parent, false);
      captionEmojiPanel.setNoInlineSearch();
      captionEmojiPanel.setAllowPremiumFeatures(tdlib().isSelfChat(getTargetChatId()));
      captionEmojiPanel.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM));
      addView(captionEmojiPanel, indexOfChild(captionPill));
    }
    captionView.requestFocus();
    Keyboard.hide(captionView);
    captionEmojiShown = true;
    measureCaptionEmojiPanel();
    captionEmojiPanel.setVisibility(View.VISIBLE);
    captionEmojiPanel.onTextChanged(captionView.getText());
    updateCaptionEmojiButton();
    updateCaptionPosition();
    currentController.updateExtraSpacingDecoration();
  }

  private void closeCaptionEmojiPanel (boolean showKeyboard) {
    if (!captionEmojiShown) {
      return;
    }
    captionEmojiShown = false;
    captionEmojiPanel.setVisibility(View.GONE);
    updateCaptionEmojiButton();
    updateCaptionPosition();
    currentController.updateExtraSpacingDecoration();
    if (showKeyboard) {
      Keyboard.show(captionView);
    }
  }

  @Override
  public long getOutputChatId () {
    return getTargetChatId();
  }

  @Override
  public boolean isEmojiInputEmpty () {
    return captionView == null || captionView.length() == 0;
  }

  @Override
  public void onEnterEmoji (String emoji) {
    if (captionEmojiShown) {
      captionView.onEmojiSelected(emoji);
      captionEmojiPanel.onTextChanged(captionView.getText());
    }
  }

  @Override
  public void onEnterCustomEmoji (TGStickerObj sticker) {
    if (captionEmojiShown) {
      captionView.onCustomEmojiSelected(sticker);
      captionEmojiPanel.onTextChanged(captionView.getText());
    }
  }

  @Override
  public void onDeleteEmoji () {
    if (captionEmojiShown && !isEmojiInputEmpty()) {
      captionView.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL));
      captionEmojiPanel.onTextChanged(captionView.getText());
    }
  }

  @Override
  protected void onSizeChanged (int w, int h, int oldw, int oldh) {
    super.onSizeChanged(w, h, oldw, oldh);
    if (captionEmojiShown) {
      measureCaptionEmojiPanel();
      updateCaptionPosition();
    }
  }

  private int getCaptionKeyboardLift () {
    if (captionView == null || counterFactor == 0f) {
      return 0;
    }
    int ime = captionView.hasFocus() ? Math.max(0, extraBottomInset - extraBottomInsetWithoutIme) : 0;
    return captionEmojiShown ? Math.max(ime, captionEmojiHeight()) : ime;
  }

  private void updateCaptionPosition () {
    if (captionPill == null) {
      return;
    }
    boolean visible = counterFactor > 0f && selectionOnTop;
    captionPill.setVisibility(visible ? View.VISIBLE : View.GONE);
    selectionHeader.setVisibility(visible ? View.VISIBLE : View.GONE);
    if (!visible) {
      return;
    }
    // In place of the bottom bar: the bar margin above the navigation bar (or the keyboard), slides in with the selection.
    float y = -extraBottomInsetWithoutIme - MainNavigationBar.getBarMargin() - getCaptionKeyboardLift();
    captionPill.setTranslationY(y + Screen.dp(16f) * (1f - counterFactor));
    captionPill.setAlpha(counterFactor);
    selectionHeader.setAlpha(counterFactor);
    updateSelectionHeaderPosition();
  }

  /**
   * Keeps the selection row on top of the sheet while it is dragged, expanded or opened: the row extends the sheet
   * upwards, so the photos do not move under the finger. On a sheet expanded to full screen it covers the app bar.
   */
  private void updateSelectionHeaderPosition () {
    if (selectionHeader == null || selectionHeader.getVisibility() != View.VISIBLE || currentController == null) {
      return;
    }
    float top = Math.max(0, currentController.getSheetTop() - selectionHeader.getLayoutParams().height);
    if (selectionHeader.getTranslationY() != top) {
      selectionHeader.setTranslationY(top);
    }
    float radius = M3Sheets.radius() * (1f - headerFactor);
    selectionHeaderBackground.setRadii(radius, 0);
  }

  /** How much the top corners of the grid are straightened: by the app bar, or by the selection row above the grid. */
  public float getSheetCornerFactor () {
    return Math.max(headerFactor, selectionOnTop ? counterFactor : 0f);
  }

  // The sheet moves in many ways (drag, open and close animations, height changes of the controller): the selection
  // row follows it right before each frame instead of being moved from the drawing pass.
  private final ViewTreeObserver.OnPreDrawListener selectionHeaderTracker = () -> {
    updateSelectionHeaderPosition();
    return true;
  };

  @Override
  protected void onAttachedToWindow () {
    super.onAttachedToWindow();
    getViewTreeObserver().addOnPreDrawListener(selectionHeaderTracker);
  }

  @Override
  protected void onDetachedFromWindow () {
    super.onDetachedFromWindow();
    getViewTreeObserver().removeOnPreDrawListener(selectionHeaderTracker);
  }

  /** Space the selection takes at the bottom of the grid: the bar, or the caption pill with its margins. */
  public int getSelectionBottomSpace () {
    if (selectionOnTop && captionPill != null) {
      return Math.max(captionPill.getHeight(), MainNavigationBar.getBarHeight()) + MainNavigationBar.getBarMargin() * 2 +
        (captionEmojiShown ? captionEmojiHeight() : 0);
    }
    return MediaBottomBar.getBarHeight();
  }

  /**
   * Caption with its formatting and custom emoji, as the composer text taken as a caption: markdown is parsed when
   * sending (ImageGalleryFile#getCaption, unless sent without markdown).
   */
  @Nullable
  private TdApi.FormattedText getCaptionText () {
    if (captionView == null || !selectionOnTop) {
      return null;
    }
    TdApi.FormattedText text = captionView.getOutputText(false);
    return StringUtils.isEmptyOrBlank(text.text) ? null : text;
  }

  private boolean allowSpoiler;

  public boolean allowSpoiler () {
    return allowSpoiler;
  }

  public boolean needSpoiler () {
    return needSpoiler;
  }

  private void setAllowSpoiler (boolean allowSpoiler) {
    if (this.allowSpoiler != allowSpoiler) {
      this.allowSpoiler = allowSpoiler;
      if (allowSpoiler) {
        setNeedSpoiler(false);
      }
      if (hotMediaView != null) {
        hotMediaView.setAlpha(allowSpoiler ? counterFactor : 0f);
      }
      if (groupMediaView != null) {
        Views.setRightMargin(groupMediaView, getSelectionRowEnd() + (allowSpoiler ? Screen.dp(48f) : 0));
      }
    }
  }

  public void setNeedSpoiler (boolean needSpoiler) {
    if (this.needSpoiler != needSpoiler) {
      this.needSpoiler = needSpoiler;
      if (hotMediaView != null) {
        hotMediaView.setColorFilter(Theme.getColor(needSpoiler ? ColorId.iconActive : ColorId.icon));
        themeListeners.removeThemeListenerByTarget(hotMediaView);
        themeListeners.addThemeFilterListener(hotMediaView, needSpoiler ? ColorId.iconActive : ColorId.icon);
      }
    }
  }

  public boolean showCaptionAboveMedia () {
    return false; // TODO
  }

  public void setShowCaptionAboveMedia (boolean showCaptionAboveMedia) {
    // TODO
  }

  private @Nullable TdApi.Chat getTargetChat () {
    MessagesController c = getTarget();
    TdApi.Chat chat = null;
    if (c != null) {
      chat = c.getChat();
    }
    return chat;
  }

  private void checkSuffix (boolean animate) {
    MediaBottomBaseController<?> c = getCurrentController();
    if (c instanceof MediaBottomGalleryController) {
      MediaBottomGalleryController gallery = (MediaBottomGalleryController) c;
      int photosCount = 0, videosCount = 0, otherCount = 0;
      ArrayList<ImageFile> imageFiles = gallery.getSelectedMediaItems(false);
      if (imageFiles != null && !imageFiles.isEmpty()) {
        for (ImageFile imageFile : imageFiles) {
          if (imageFile.isWebp() || !(imageFile instanceof ImageGalleryFile)) {
            otherCount++;
            break;
          }
          ImageGalleryFile galleryFile = (ImageGalleryFile) imageFile;
          if (galleryFile.isVideo()) {
            videosCount++;
            if (photosCount > 0) {
              break;
            }
          } else {
            photosCount++;
            if (videosCount > 0) {
              break;
            }
          }
        }
        if (otherCount > 0 || (photosCount > 0 && videosCount > 0)) {
          int count = (otherCount + photosCount + videosCount);
          counterView.setSuffix(Lang.plural(R.string.AttachMediasSuffix, count), animate);
        } else if (videosCount > 0) {
          counterView.setSuffix(Lang.plural(R.string.AttachVideosSuffix, videosCount), animate);
        } else {
          counterView.setSuffix(Lang.plural(R.string.AttachPhotosSuffix, photosCount), animate);
        }
        return;
      }
    }
    counterView.setSuffix(Lang.plural(R.string.SelectedSuffix, Math.max(1, counterView.getCounter())), animate);
  }

  private void setCounterEnabled (boolean enabled) {
    if (counterView != null && counterView.isEnabled() != enabled) {
      counterView.setEnabled(enabled);
      groupMediaView.setEnabled(enabled);
      sendButton.setEnabled(enabled);
      closeButton.setEnabled(enabled);
    }
  }

  private float counterFactor;
  private FactorAnimator counterAnimator;
  private boolean counterAnimateOnlyPosition;


  @Override
  public void onFactorChanged (int id, float factor, float fraction, FactorAnimator callee) {
    switch (id) {
      case ANIMATOR_COUNTER: {
        setCounterFactor(factor);
        break;
      }
      case ANIMATOR_GROUP_MEDIA: {
        setGroupMediaFactor(factor);
        break;
      }
    }
  }

  @Override
  public void onFactorChangeFinished (int id, float finalFactor, FactorAnimator callee) {
    switch (id) {
      case ANIMATOR_COUNTER: {
        if (finalFactor == 0f && counterAnimateOnlyPosition) {
          setCounterFactorInternal(0f);
        }
        break;
      }
    }
  }

  private void checkCounterHintText () {
    if (counterView == null || counterHintView == null) {
      return;
    }
    if (needGroupMedia) {
      int count = (int) Math.ceil((float) counterView.getCounter() / (float) TdConstants.MAX_MESSAGE_GROUP_SIZE);
      if (count > 1) {
        counterHintView.setText(Lang.plural(R.string.AsXMessages, count));
      } else {
        counterHintView.setText(Lang.getString(R.string.AsOneMessage));
      }
    } else {
      counterHintView.setText(Lang.getString(R.string.AsSeparateMessages));
    }
  }

  private void checkCounterHint () {
    if (counterView != null) {
      float translateFactor = counterView.getMultipleFactor();
      if (translateFactor > 0f && (counterFactor == 0f || !getCurrentController().supportsMediaGrouping())) {
        translateFactor = 0f;
      }
      hotMediaView.setAlpha(counterFactor * (allowSpoiler ? 1f : 0f));
      float alpha = counterFactor * translateFactor;
      groupMediaView.setAlpha(alpha);
      counterHintView.setAlpha(alpha);
      counterView.setTranslationY(-Screen.dp(9f) * translateFactor);
    }
  }

  private void setCounterFactorInternal (float factor) {
    if (bottomBar != null) {
      bottomBar.setOverlayFactor(selectionOnTop ? 0f : factor);
    }
    if (counterView != null) {
      counterView.setAlpha(factor);
      sendButton.setAlpha(factor);
      closeButton.setAlpha(factor);
      checkCounterHint();
    }
    setCounterEnabled(factor != 0f);
  }

  public float getCounterFactor () {
    return counterFactor;
  }

  public boolean needSelectionSpacing () {
    return addExtraSpacing;
  }

  private void __setCounterFactor (float factor) {
    if (this.counterFactor != factor) {
      this.counterFactor = factor;
      hotMediaView.setAlpha(factor * (allowSpoiler ? 1f : 0f));
      setAddExtraSpacing(factor == 1f);
    }
  }

  private boolean addExtraSpacing;

  private void setAddExtraSpacing (boolean add) {
    if (this.addExtraSpacing != add) {
      this.addExtraSpacing = add;
      if (currentController != null) {
        currentController.updateExtraSpacingDecoration();
      }
    }
  }

  private void setCounterFactor (float factor) {
    if (counterFactor != factor) {
      __setCounterFactor(factor);
      if (selectionOnTop && currentController != null) {
        currentController.invalidateSheetOutline();
      }
      if (!counterAnimateOnlyPosition || bottomBarFactor != 0f) {
        setCounterFactorInternal(factor);
      }
      updateBarPosition();
    }
  }

  private static final int ANIMATOR_COUNTER = 0;

  private void animateCounterFactor (final float toFactor) {
    isCounterVisible = toFactor == 1f;
    if (toFactor == 0f && captionView != null) {
      closeCaptionEmojiPanel(false);
      if (captionView.hasFocus()) {
        Keyboard.hide(captionView);
        captionView.clearFocus();
      }
    }
    onCurrentColorChanged();
    if (counterAnimator == null) {
      counterAnimator = new FactorAnimator(ANIMATOR_COUNTER, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 200l, this.counterFactor);
    } else {
      counterAnimator.cancel();
    }
    counterAnimateOnlyPosition = bottomBarFactor == 0f;
    if (bottomBar != null) {
      bottomBar.prepareOverlayAnimation();
    }
    if (counterAnimateOnlyPosition && toFactor == 1f) {
      setCounterFactorInternal(1f);
    }
    counterAnimator.animateTo(toFactor);
  }

  public void setCounter (int count) {
    if (inSingleMediaMode()) {
      return;
    }

    boolean init = counterFactor == 0f && count == 1;
    if (init) {
      prepareCounter();
    }
    animateCounterFactor(count > 0 ? 1f : 0f);
    if (counterView != null) {
      if (init) {
        counterView.initCounter(count, false);
        checkSuffix(false);
      } else if (count != 0) {
        counterView.setCounter(count);
      }
    }
    if (!init && count > 0) {
      checkSuffix(true);
      checkCounterHintText();
    }
  }

  public void clearCounter () {
    animateCounterFactor(0f);
    getCurrentController().onCancelMultiSelection();
  }

  // HeaderView

  private float headerFactor;
  private @Nullable HeaderView headerView;
  private int lastHeaderIndex = -1;

  public void prepareHeader () {
    int index = bottomBar != null ? bottomBar.getCurrentIndex() : 0;
    MediaBottomBaseController<?> c = getCurrentController();

    if (headerView == null) {
      headerView = new HeaderView(getContext()) {
        @Override
        public boolean onTouchEvent (MotionEvent e) {
          super.onTouchEvent(e);
          return true;
        }
      };
      headerView.initWithSingleController(getCurrentController(), true);
      headerView.setAlpha(0f);
      headerView.setTranslationY(-HeaderView.getSize(false) - headerView.getFilling().getExtraHeight());
      addView(headerView);
      if (selectionHeader != null) {
        // The selection row stays above the app bar of the expanded sheet: it takes its place while photos are selected.
        selectionHeader.bringToFront();
      }
      lastHeaderIndex = index;
    }

    if (lastHeaderIndex != index) {
      headerView.setTitle(getCurrentController());
      lastHeaderIndex = index;
    }
  }

  public float getHeaderFactor () {
    return headerFactor;
  }

  public void setHeaderFactor (float factor) {
    if (this.headerFactor != factor) {
      this.headerFactor = factor;
      if (headerView != null && !ignoreHeaderStyles) {
        headerView.setAlpha(factor);
        int offsetY = HeaderView.getSize(false) + headerView.getFilling().getExtraHeight();
        headerView.setTranslationY(-offsetY + (int) ((float) offsetY * factor));
      }
      if (currentController != null) {
        currentController.invalidateSheetOutline();
      }
    }
  }

  private boolean visible = true;

  public void setContentVisible (boolean visible) {
    if (this.visible != visible) {
      this.visible = visible;
      NavigationController c = UI.getNavigation();
      if (c != null) {
        c.getValue().setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
      }
    }
  }

  public @Nullable MessagesController parentMessageController () {
    return (parent instanceof MessagesController) ? (MessagesController) parent : null;
  }

  public boolean needCameraButton () {
    // Vibegram X: in a chat the camera is always here, the composer has no camera button.
    return mode == MODE_AVATAR_PICKER || parent instanceof MessagesController;
  }

  public int getCameraButtonOffset () {
    return Screen.dp(60);
  }

  public static HapticMenuHelper.MenuItem createHapticSenderItem (Tdlib tdlib, @NonNull TdApi.Chat chat) {
    final long senderId = Td.getSenderId(chat.messageSenderId);

    if (senderId == chat.id) {
      return new HapticMenuHelper.MenuItem(R.id.btn_openSendersMenu, Lang.getString(R.string.SendAs), tdlib.getMessageSenderTitle(chat.messageSenderId), R.drawable.dot_baseline_acc_anon_24);
    } else if (senderId == tdlib.myUserId()) {
      return new HapticMenuHelper.MenuItem(R.id.btn_openSendersMenu, Lang.getString(R.string.SendAs), tdlib.getMessageSenderTitle(chat.messageSenderId), R.drawable.dot_baseline_acc_personal_24);
    } else {
      return new HapticMenuHelper.MenuItem(R.id.btn_openSendersMenu, Lang.getString(R.string.SendAs), tdlib.getMessageSenderTitle(chat.messageSenderId), 0, tdlib, chat.messageSenderId, false);
    }
  }

  private void openSetSenderPopup () {
    TdApi.Chat chat = getTargetChat();
    if (chat == null) return;

    tdlib().send(new TdApi.GetChatAvailableMessageSenders(getTargetChatId()), (result, error) -> {
      UI.post(() -> {
        if (result != null) {
          final SetSenderController c = new SetSenderController(getContext(), tdlib());
          c.setArguments(new SetSenderController.Args(chat, result.senders, chat.messageSenderId));
          c.setDelegate(this::setNewMessageSender);
          c.show();
        }
      });
    });
  }

  private void setNewMessageSender (TdApi.ChatMessageSender sender) {
    tdlib().send(new TdApi.SetChatMessageSender(getTargetChatId(), sender.sender), tdlib().typedOkHandler());
  }

  public boolean showSlowModeRestriction (View v) {
    CharSequence restriction = tdlib().getSlowModeRestrictionText(getTargetChatId());
    if (restriction != null) {
      parent.context().tooltipManager()
        .builder(v)
        .controller(parent)
        .show(parent.tdlib(), restriction).hideDelayed();
      return true;
    }

    return false;
  }


  /* * */

  private MediaBottomFilesController.Delegate filesControllerDelegate;

  public void setFilesControllerDelegate (MediaBottomFilesController.Delegate filesControllerDelegate) {
    this.filesControllerDelegate = filesControllerDelegate;
  }

  @NonNull
  public MediaBottomFilesController.Delegate getFilesControllerDelegate () {
    if (filesControllerDelegate == null) {
      filesControllerDelegate = new MediaBottomFilesController.Delegate() {
        @Override
        public boolean showRestriction (View view, int rightId) {
          return (target != null && target.showRestriction(view, rightId));
        }

        @Override
        public void onFilesSelected (ArrayList<InlineResult<?>> results, boolean needShowKeyboard) {
          if (target != null && target.isFocused()) {
            target.setFilesToAttach(results, needShowKeyboard);
            hide(false);
          }
        }
      };
    }

    return filesControllerDelegate;
  }
}
