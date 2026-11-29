package org.thunderdog.challegram.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.component.sticker.StickerSmallView;
import org.thunderdog.challegram.component.sticker.TGStickerObj;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.data.AvatarPlaceholder;
import org.thunderdog.challegram.data.TopicIcon;
import org.thunderdog.challegram.loader.ComplexReceiver;
import org.thunderdog.challegram.loader.gif.GifFile;
import org.thunderdog.challegram.navigation.BackHeaderButton;
import org.thunderdog.challegram.navigation.HeaderButton;
import org.thunderdog.challegram.navigation.HeaderView;
import org.thunderdog.challegram.navigation.Menu;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.support.ViewSupport;
import org.thunderdog.challegram.telegram.ForumTopicPermissions;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.Keyboard;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.widget.EmojiLayout;
import org.thunderdog.challegram.widget.MaterialEditTextGroup;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import me.vkryl.android.ViewUtils;
import me.vkryl.android.text.CodePointCountFilter;
import me.vkryl.core.lambda.RunnableData;

/** Uses TGX's controls and emoji loader; all changes are local until Done. */
final class ForumTopicEditorController extends ViewController<Void> implements Menu {
  private final ViewController<?> owner;
  private final TdApi.Chat chat;
  private final ForumTopicEditorState state;
  private final RunnableData<TdApi.ForumTopicInfo> onCreated;
  private final List<StickerSmallView> iconCells = new ArrayList<>();
  private MaterialEditTextGroup title;
  private IconPreview preview;
  private LinearLayout iconGrid;
  private TextView iconsStatus, resetIcon, cycleColor;
  private HeaderButton done;
  private boolean submitting, loadingIcons;

  static void open (ViewController<?> owner, TdApi.Chat chat, TdApi.ForumTopicInfo info, RunnableData<TdApi.ForumTopicInfo> onCreated) {
    if (chat != null && !owner.isDestroyed()) {
      owner.navigateTo(new ForumTopicEditorController(owner, chat, info, onCreated));
    }
  }

  private ForumTopicEditorController (ViewController<?> owner, TdApi.Chat chat, TdApi.ForumTopicInfo info, RunnableData<TdApi.ForumTopicInfo> onCreated) {
    super(owner.context(), owner.tdlib());
    this.owner = owner;
    this.chat = chat;
    this.state = new ForumTopicEditorState(chat.id, info);
    this.onCreated = onCreated;
  }

  @Override public int getId () { return R.id.controller_forumTopicEditor; }
  @Override public CharSequence getName () { return Lang.getString(state.original == null ? R.string.NewTopic : R.string.EditTopic); }
  @Override protected int getBackButton () { return BackHeaderButton.TYPE_BACK; }
  @Override protected int getMenuId () { return R.id.menu_forumTopicEditor; }
  @Override public boolean allowMenuReuse () { return false; }

  @Override public void fillMenuItems (int id, HeaderView header, LinearLayout menu) {
    done = header.addDoneButton(menu, this);
    done.setContentDescription(Lang.getString(R.string.Done));
    done.setEnabled(!submitting);
  }

  @Override public void onMenuItemPressed (int id, View view) {
    if (id == R.id.menu_btn_done) submit();
  }

  @Override
  protected View onCreateView (Context context) {
    ScrollView scroll = new ScrollView(context);
    scroll.setFillViewport(true);
    ViewSupport.setThemedBackground(scroll, ColorId.filling, this);
    LinearLayout form = new LinearLayout(context);
    form.setOrientation(LinearLayout.VERTICAL);
    form.setPadding(Screen.dp(16), Screen.dp(12), Screen.dp(16), Screen.dp(12));
    form.setFocusableInTouchMode(true);
    scroll.addView(form);

    preview = new IconPreview(context);
    LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(Screen.dp(64), Screen.dp(64));
    previewParams.gravity = Gravity.CENTER_HORIZONTAL;
    form.addView(preview, previewParams);
    addThemeInvalidateListener(preview);

    title = new MaterialEditTextGroup(context, tdlib);
    title.applyRtl(Lang.rtl());
    title.addThemeListeners(this);
    title.setHint(R.string.TopicNameHint);
    title.setText(state.name);
    title.getEditText().setSingleLine(true);
    title.getEditText().setFilters(new InputFilter[] {new CodePointCountFilter(128)});
    title.getEditText().setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
    title.getEditText().setOnEditorActionListener((v, action, event) -> {
      if (action != EditorInfo.IME_ACTION_DONE) return false;
      Keyboard.hide(v);
      return true;
    });
    title.getEditText().addTextChangedListener(watch(s -> {
      state.name = s;
      title.setInErrorState(false);
      preview.update();
    }));
    form.addView(title);

    if (state.canEditIcon()) {
      if (state.original == null) {
        cycleColor = action(form, R.string.vg_ChangeTopicColor, () -> {
          state.cycleColor();
          preview.update();
        });
      }
      resetIcon = action(form, R.string.ResetTopicIcon, () -> selectEmoji(0));
      if (tdlib.hasPremium()) {
        action(form, R.string.vg_MoreTopicEmoji, () -> {
          if (submitting) return;
          Keyboard.hide(title.getEditText());
          navigateTo(new CustomEmojiPicker(context(), tdlib, this::selectEmoji));
        });
      }
      iconsStatus = action(form, R.string.vg_LoadingTopicIcons, this::loadDefaultIcons);
      iconGrid = new LinearLayout(context);
      iconGrid.setOrientation(LinearLayout.VERTICAL);
      form.addView(iconGrid);
      loadDefaultIcons();
    }
    updateIconViews();
    return scroll;
  }

  private TextView action (LinearLayout form, int label, Runnable callback) {
    TextView row = new TextView(form.getContext());
    row.setText(Lang.getString(label));
    row.setTextSize(16);
    row.setGravity(Gravity.CENTER);
    row.setMinHeight(Screen.dp(48));
    row.setTextColor(Theme.getColor(ColorId.textNeutral));
    addThemeTextColorListener(row, ColorId.textNeutral);
    ViewUtils.setBackground(row, Theme.fillingSelector(ColorId.filling));
    row.setOnClickListener(v -> callback.run());
    form.addView(row, new LinearLayout.LayoutParams(-1, -2));
    return row;
  }

  private void loadDefaultIcons () {
    if (loadingIcons || submitting) return;
    loadingIcons = true;
    iconsStatus.setText(Lang.getString(R.string.vg_LoadingTopicIcons));
    iconsStatus.setEnabled(false);
    tdlib.send(new TdApi.GetForumTopicDefaultIcons(), (result, error) -> runOnUiThreadOptional(() -> {
      loadingIcons = false;
      if (error != null) {
        iconsStatus.setText(Lang.getString(R.string.FirebaseErrorResolveTryAgain));
        iconsStatus.setEnabled(true);
        return;
      }
      iconsStatus.setVisibility(View.GONE);
      if (result == null) return;
      state.setDefaultIcons(result.stickers);
      final int columns = 6;
      LinearLayout row = null;
      int i = 0;
      for (Map.Entry<Long, TdApi.Sticker> entry : state.defaultIcons.entrySet()) {
        if (i++ % columns == 0) {
          row = new LinearLayout(context());
          row.setGravity(Gravity.CENTER_HORIZONTAL);
          iconGrid.addView(row, new LinearLayout.LayoutParams(-1, Screen.dp(46)));
        }
        long id = entry.getKey();
        TdApi.Sticker sticker = entry.getValue();
        StickerSmallView cell = new StickerSmallView(context()) {
          @Override public boolean onTouchEvent (MotionEvent event) {
            // A selection grid, not the sticker send/preview surface.
            if (!isEnabled()) return false;
            switch (event.getActionMasked()) {
              case MotionEvent.ACTION_DOWN: setPressed(true); return true;
              case MotionEvent.ACTION_UP:
                if (isPressed()) performClick();
                setPressed(false); return true;
              case MotionEvent.ACTION_CANCEL: setPressed(false); return true;
              case MotionEvent.ACTION_MOVE:
                if (event.getX() < 0 || event.getY() < 0 || event.getX() >= getWidth() || event.getY() >= getHeight()) setPressed(false);
                return true;
              default: return true;
            }
          }
          @Override protected void onAttachedToWindow () { super.onAttachedToWindow(); attach(); }
          @Override protected void onDetachedFromWindow () { detach(); super.onDetachedFromWindow(); }
        };
        TGStickerObj icon = new TGStickerObj(tdlib, sticker, null, sticker.fullType);
        icon.setPreviewOptimizationMode(GifFile.OptimizationMode.EMOJI_PREVIEW);
        cell.setSticker(icon);
        cell.setContentDescription(sticker.emoji == null || sticker.emoji.isEmpty() ?
          Lang.getString(R.string.format_topicIconNumber, i) : sticker.emoji);
        cell.setOnClickListener(v -> selectEmoji(id));
        iconCells.add(cell);
        row.addView(cell, new LinearLayout.LayoutParams(0, -1, 1));
      }
      if (row != null && i % columns != 0) {
        row.addView(new View(context()), new LinearLayout.LayoutParams(0, -1, columns - i % columns));
      }
      updateIconViews();
    }));
  }

  private void selectEmoji (long id) {
    if (!isDestroyed() && !submitting && state.selectEmoji(id, tdlib.hasPremium())) updateIconViews();
  }

  private void updateIconViews () {
    preview.update();
    if (resetIcon != null) resetIcon.setVisibility(state.customEmojiId == 0 ? View.GONE : View.VISIBLE);
    if (cycleColor != null) cycleColor.setVisibility(state.customEmojiId == 0 ? View.VISIBLE : View.GONE);
    int i = 0;
    for (long id : state.defaultIcons.keySet()) {
      StickerSmallView cell = iconCells.get(i++);
      cell.setChosen(id == state.customEmojiId);
      cell.setSelected(id == state.customEmojiId);
    }
  }

  private void submit () {
    if (!isFocused() || submitting) return;
    if (!state.validName()) {
      title.setInErrorState(true);
      title.getEditText().requestFocus();
      Keyboard.show(title.getEditText());
      return;
    }
    if (state.original == null ? !ForumTopicActions.canCreate(tdlib, tdlib.chat(chat.id)) :
        !tdlib.isForumChat(chat.id) || tdlib.topics().list(chat.id).isRemoved(state.original.forumTopicId) ||
        !ForumTopicPermissions.canEdit(tdlib.isBotForum(chat.id), tdlib.canManageBotForumTopics(chat.id), tdlib.chatStatus(chat.id), state.original)) {
      UI.showToast(R.string.vg_ForumTopicEditUnavailable, android.widget.Toast.LENGTH_SHORT);
      return;
    }
    Keyboard.hide(title.getEditText());
    if (state.original == null) {
      setSubmitting(true);
      tdlib.send(state.createRequest(), (info, error) -> runOnUiThreadOptional(() -> complete(info, error)));
    } else {
      TdApi.EditForumTopic request = state.editRequest();
      if (request == null) { navigateBack(); return; }
      setSubmitting(true);
      tdlib.send(request, (ok, error) -> runOnUiThreadOptional(() -> complete(null, error)));
    }
  }

  private void setSubmitting (boolean value) {
    submitting = value;
    if (done != null) done.setEnabled(!value);
    title.getEditText().setEnabled(!value);
  }

  private void complete (TdApi.ForumTopicInfo info, TdApi.Error error) {
    setSubmitting(false);
    if (!isFocused()) return;
    if (error != null) { UI.showError(error); return; }
    if (navigateBack() && info != null && onCreated != null) {
      owner.addOneShotFocusListener(() -> UI.post(() -> {
        if (!owner.isDestroyed() && owner.isFocused()) onCreated.runWithData(info);
      }));
    }
  }

  @Override
  public void destroy () {
    if (preview != null) preview.destroyIcon();
    for (StickerSmallView cell : iconCells) cell.performDestroy();
    iconCells.clear();
    super.destroy();
  }

  private static TextWatcher watch (RunnableData<String> onChanged) {
    return new TextWatcher() {
      @Override public void beforeTextChanged (CharSequence s, int start, int count, int after) { }
      @Override public void onTextChanged (CharSequence s, int start, int before, int count) { onChanged.runWithData(s.toString()); }
      @Override public void afterTextChanged (Editable s) { }
    };
  }

  private final class IconPreview extends View {
    private final ComplexReceiver receiver = new ComplexReceiver(this);
    private TopicIcon icon;
    private AvatarPlaceholder placeholder;
    private long loadedId;

    IconPreview (Context context) { super(context); }

    void update () {
      TdApi.ForumTopicInfo info = new TdApi.ForumTopicInfo();
      info.name = state.name.trim();
      info.isGeneral = state.original != null && state.original.isGeneral;
      info.icon = state.icon();
      if (icon == null || loadedId != state.customEmojiId) {
        if (icon != null) icon.performDestroy();
        loadedId = state.customEmojiId;
        icon = new TopicIcon(tdlib, info, Screen.dp(40), () -> { icon.requestFiles(receiver); invalidate(); });
        icon.requestFiles(receiver);
      }
      String letter = TopicIcon.letter(info);
      placeholder = new AvatarPlaceholder(24, new AvatarPlaceholder.Metadata(TopicIcon.accentColor(info),
        new org.thunderdog.challegram.util.text.Letters(letter != null ? letter : "#")), null);
      invalidate();
    }

    @Override protected void onAttachedToWindow () { super.onAttachedToWindow(); receiver.attach(); }
    @Override protected void onDetachedFromWindow () { receiver.detach(); super.onDetachedFromWindow(); }
    @Override protected void onDraw (Canvas canvas) {
      if (icon == null) return;
      int x = getWidth() / 2, y = getHeight() / 2, r = Screen.dp(20);
      if (icon.hasDrawable(receiver)) icon.draw(canvas, receiver, x - r, y - r, x + r, y + r);
      else placeholder.draw(canvas, x, y);
    }
    void destroyIcon () {
      if (icon != null) icon.performDestroy();
      receiver.performDestroy();
    }
  }

  private static final class CustomEmojiPicker extends ViewController<Void> {
    private final RunnableData<Long> onPick;
    private EmojiLayout emoji;
    private boolean chosen;

    CustomEmojiPicker (Context context, Tdlib tdlib, RunnableData<Long> onPick) {
      super(context, tdlib);
      this.onPick = onPick;
    }

    @Override public int getId () { return R.id.controller_forumTopicEmoji; }
    @Override public CharSequence getName () { return Lang.getString(R.string.ChangeTopicIcon); }
    @Override protected int getBackButton () { return BackHeaderButton.TYPE_BACK; }
    @Override protected View onCreateView (Context context) {
      emoji = new EmojiLayout(context);
      emoji.initForTopicIcon(this, new EmojiLayout.Listener() {
        @Override public void onEnterCustomEmoji (TGStickerObj sticker) {
          long id = sticker.getCustomEmojiId();
          if (chosen || !isFocused() || id == 0 || !tdlib.hasPremium()) return;
          if (navigateBack()) {
            chosen = true;
            onPick.runWithData(id);
          }
        }
      });
      return emoji;
    }
    @Override public void destroy () { if (emoji != null) emoji.destroy(); super.destroy(); }
  }
}
