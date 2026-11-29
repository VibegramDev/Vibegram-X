package org.thunderdog.challegram.ui;

import org.drinkless.tdlib.TdApi;

import java.util.LinkedHashMap;
import java.util.Map;

/** Draft of an explicit topic creation or edit. Updates only fields the user actually changed. */
final class ForumTopicEditorState {
  private static final int[] COLORS = {0x6FB9F0, 0xFFD67E, 0xCB86DB, 0x8EEE98, 0xFF93B2, 0xFB6F5F};
  final long chatId;
  final TdApi.ForumTopicInfo original;
  final Map<Long, TdApi.Sticker> defaultIcons = new LinkedHashMap<>();
  String name;
  int color;
  long customEmojiId;

  ForumTopicEditorState (long chatId, TdApi.ForumTopicInfo original) {
    this.chatId = chatId;
    this.original = original;
    this.name = original == null ? "" : original.name;
    this.color = original == null ? COLORS[(int) (Math.random() * COLORS.length)] :
      original.icon != null ? original.icon.color : COLORS[0];
    this.customEmojiId = originalEmojiId();
  }

  boolean canEditIcon () { return original == null || !original.isGeneral; }

  void cycleColor () {
    if (original != null || customEmojiId != 0) return;
    for (int i = 0; i < COLORS.length; i++) {
      if (color == COLORS[i]) {
        color = COLORS[(i + 1) % COLORS.length];
        return;
      }
    }
  }

  static long emojiId (TdApi.Sticker sticker) {
    return sticker.fullType instanceof TdApi.StickerFullTypeCustomEmoji ?
      ((TdApi.StickerFullTypeCustomEmoji) sticker.fullType).customEmojiId : 0;
  }

  void setDefaultIcons (TdApi.Sticker[] stickers) {
    defaultIcons.clear();
    for (TdApi.Sticker sticker : stickers) {
      long id = emojiId(sticker);
      if (id != 0 && !defaultIcons.containsKey(id)) defaultIcons.put(id, sticker);
    }
  }

  boolean selectEmoji (long id, boolean hasPremium) {
    if (!canEditIcon() || (id != 0 && !hasPremium && !defaultIcons.containsKey(id))) return false;
    customEmojiId = id;
    return true;
  }

  boolean validName () {
    String trimmed = name.trim();
    return !trimmed.isEmpty() && trimmed.codePointCount(0, trimmed.length()) <= 128;
  }

  TdApi.ForumTopicIcon icon () { return new TdApi.ForumTopicIcon(color, customEmojiId); }

  TdApi.CreateForumTopic createRequest () { return new TdApi.CreateForumTopic(chatId, name.trim(), false, icon()); }

  TdApi.EditForumTopic editRequest () {
    String title = name.trim();
    if (title.equals(original.name)) title = "";
    boolean editIcon = canEditIcon() && customEmojiId != originalEmojiId();
    return title.isEmpty() && !editIcon ? null : new TdApi.EditForumTopic(chatId, original.forumTopicId, title, editIcon, editIcon ? customEmojiId : 0);
  }

  private long originalEmojiId () {
    return original != null && original.icon != null ? original.icon.customEmojiId : 0;
  }
}
