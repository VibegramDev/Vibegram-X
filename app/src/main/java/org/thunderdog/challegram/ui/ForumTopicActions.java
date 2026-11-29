package org.thunderdog.challegram.ui;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.telegram.ForumTopicList;
import org.thunderdog.challegram.telegram.ForumTopicPermissions;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.tool.UI;
import tgx.td.MessageId;

import java.util.List;

import me.vkryl.core.lambda.RunnableData;

/** The same topic actions for the topic list, top tabs and sidebar. */
final class ForumTopicActions {
  private ForumTopicActions () { }

  static boolean canCreate (Tdlib tdlib, TdApi.Chat chat) {
    return chat != null && ForumTopicPermissions.canCreate(tdlib.isBotForum(chat.id), tdlib.canManageBotForumTopics(chat.id),
      tdlib.chatStatus(chat.id), chat.permissions);
  }

  static void show (ViewController<?> owner, ForumTopicList list, TdApi.ForumTopic topic, Runnable onReorder, RunnableData<TdApi.ForumTopic> onDeleted) {
    show(owner, list, topic, onReorder, onDeleted, null);
  }

  static void show (ViewController<?> owner, ForumTopicList list, TdApi.ForumTopic topic, Runnable onReorder, RunnableData<TdApi.ForumTopic> onDeleted, Runnable onSelect) {
    Tdlib tdlib = owner.tdlib();
    TdApi.ForumTopicInfo info = topic.info;
    long chatId = info.chatId;
    int topicId = info.forumTopicId;
    if (!tdlib.isForumChat(chatId) || list.isRemoved(topicId)) return;
    boolean bot = tdlib.isBotForum(chatId);
    boolean editableBot = bot && tdlib.canManageBotForumTopics(chatId);
    TdApi.ChatMemberStatus status = tdlib.chatStatus(chatId);
    ViewController.Options.Builder options = new ViewController.Options.Builder().info(info.name);
    if (ForumTopicPermissions.canPin(bot, editableBot, status, info)) {
      add(options, topic.isPinned ? R.id.btn_unpinTopic : R.id.btn_pinTopic, topic.isPinned ? R.string.UnpinTopic : R.string.PinTopic,
        topic.isPinned ? R.drawable.deproko_baseline_pin_undo_24 : R.drawable.deproko_baseline_pin_24);
      if (onReorder != null && topic.isPinned) {
        add(options, R.id.btn_reorderTopicPins, R.string.vg_ReorderTopicPins, R.drawable.deproko_baseline_pin_24);
      }
    }
    boolean muted = tdlib.forumTopicNeedsMuteIcon(chatId, topic);
    add(options, R.id.btn_notifications, muted ? R.string.Unmute : R.string.Mute,
      muted ? R.drawable.baseline_notifications_off_24 : R.drawable.baseline_notifications_24);
    if (hasUnread(topic, bot)) {
      add(options, R.id.btn_markChatAsRead, R.string.MarkAsRead, R.drawable.baseline_done_all_24);
    }
    if (ForumTopicPermissions.canEdit(bot, editableBot, status, info)) {
      add(options, R.id.btn_editTopic, R.string.EditTopic, R.drawable.baseline_edit_24);
    }
    if (ForumTopicPermissions.canClose(bot, status, info)) {
      add(options, info.isClosed ? R.id.btn_reopenTopic : R.id.btn_closeTopic, info.isClosed ? R.string.ReopenTopic : R.string.CloseTopic,
        R.drawable.baseline_lock_24);
    }
    if (ForumTopicPermissions.canHideGeneral(bot, status, info)) {
      add(options, R.id.btn_toggleGeneralTopic, info.isHidden ? R.string.vg_ShowGeneralTopic : R.string.vg_HideGeneralTopic,
        info.isHidden ? R.drawable.baseline_visibility_24 : R.drawable.baseline_eye_off_24);
    }
    if (ForumTopicPermissions.canDelete(bot, editableBot, status, topic)) {
      add(options, R.id.btn_deleteTopic, R.string.DeleteTopic, R.drawable.baseline_delete_24, ViewController.OptionColor.RED);
    }
    if (onSelect != null) add(options, R.id.btn_selectForumTopics, R.string.vg_SelectForumTopics, R.drawable.baseline_done_all_24);
    owner.showOptions(options.build(), (view, id) -> {
      if (owner.isDestroyed() || list.isRemoved(topicId)) return true;
      if (id == R.id.btn_pinTopic || id == R.id.btn_unpinTopic) {
        tdlib.send(new TdApi.ToggleForumTopicIsPinned(chatId, topicId, id == R.id.btn_pinTopic), tdlib.typedOkHandler());
      } else if (id == R.id.btn_reorderTopicPins && onReorder != null) {
        onReorder.run();
      } else if (id == R.id.btn_selectForumTopics && onSelect != null) {
        onSelect.run();
      } else if (id == R.id.btn_notifications) {
        tdlib.ui().showForumTopicMuteOptions(owner, topic, null);
      } else if (id == R.id.btn_markChatAsRead) {
        markRead(tdlib, topic, bot);
      } else if (id == R.id.btn_editTopic) {
        ForumTopicEditorController.open(owner, tdlib.chat(chatId), info, null);
      } else if (id == R.id.btn_closeTopic || id == R.id.btn_reopenTopic) {
        tdlib.send(new TdApi.ToggleForumTopicIsClosed(chatId, topicId, id == R.id.btn_closeTopic), tdlib.typedOkHandler());
      } else if (id == R.id.btn_toggleGeneralTopic) {
        toggleGeneral(owner, list, info);
      } else if (id == R.id.btn_deleteTopic) {
        owner.showConfirm(Lang.getStringBold(R.string.DeleteTopicConfirm, info.name), Lang.getString(R.string.Delete),
          R.drawable.baseline_delete_24, ViewController.OptionColor.RED, () ->
            tdlib.send(new TdApi.DeleteForumTopic(chatId, topicId), (ok, error) -> UI.post(() -> {
              if (error == null) list.remove(topicId);
              if (!owner.isDestroyed()) {
                if (error != null) UI.showError(error);
                else onDeleted.runWithData(topic);
              }
            })));
      } else {
        return false;
      }
      return true;
    });
  }

  private static void add (ViewController.Options.Builder options, int id, int title, int icon) {
    add(options, id, title, icon, ViewController.OptionColor.NORMAL);
  }

  private static void add (ViewController.Options.Builder options, int id, int title, int icon, int color) {
    options.item(new ViewController.OptionItem(id, Lang.getString(title), color, icon));
  }

  private static long messageToRead (TdApi.ForumTopic topic) {
    TdApi.Message last = topic.lastMessage;
    if (topic.unreadCount <= 0 || last == null || last.sendingState != null || last.id <= topic.lastReadInboxMessageId ||
        last.chatId != topic.info.chatId || !(last.topicId instanceof TdApi.MessageTopicForum) ||
        ((TdApi.MessageTopicForum) last.topicId).forumTopicId != topic.info.forumTopicId) return 0;
    return last.id;
  }

  private static boolean hasUnread (TdApi.ForumTopic topic, boolean bot) {
    return messageToRead(topic) != 0 || !bot && topic.unreadMentionCount > 0;
  }

  private static void markRead (Tdlib tdlib, TdApi.ForumTopic topic, boolean bot) {
    long chatId = topic.info.chatId;
    long last = messageToRead(topic);
    if (last != 0) tdlib.send(new TdApi.ViewMessages(chatId, new long[] {last},
      new TdApi.MessageSourceForumTopicHistory(), true), tdlib.typedOkHandler());
    if (!bot && topic.unreadMentionCount > 0) tdlib.send(new TdApi.ReadAllForumTopicMentions(chatId, topic.info.forumTopicId),
      tdlib.typedOkHandler());
  }

  static void toggleGeneral (ViewController<?> owner, ForumTopicList list, TdApi.ForumTopicInfo info) {
    Tdlib tdlib = owner.tdlib();
    long chatId = info.chatId;
    if (!owner.isDestroyed() && tdlib.isForumChat(chatId) && !list.isRemoved(info.forumTopicId) &&
        ForumTopicPermissions.canHideGeneral(tdlib.isBotForum(chatId), tdlib.chatStatus(chatId), info)) {
      tdlib.send(new TdApi.ToggleGeneralForumTopicIsHidden(chatId, !info.isHidden), tdlib.typedOkHandler());
    }
  }

  enum Batch {
    READ(R.id.btn_markChatAsRead, R.string.MarkAsRead, R.drawable.baseline_done_all_24),
    PIN(R.id.btn_pinTopic, R.string.PinTopic, R.drawable.deproko_baseline_pin_24),
    UNPIN(R.id.btn_unpinTopic, R.string.UnpinTopic, R.drawable.deproko_baseline_pin_undo_24),
    MUTE(R.id.btn_notifications, R.string.Mute, R.drawable.baseline_notifications_off_24),
    UNMUTE(R.id.btn_notifications, R.string.Unmute, R.drawable.baseline_notifications_24),
    HIDE_GENERAL(R.id.btn_toggleGeneralTopic, R.string.vg_HideGeneralTopic, R.drawable.baseline_eye_off_24),
    SHOW_GENERAL(R.id.btn_toggleGeneralTopic, R.string.vg_ShowGeneralTopic, R.drawable.baseline_visibility_24),
    CLOSE(R.id.btn_closeTopic, R.string.vg_CloseForumTopics, R.drawable.baseline_lock_24),
    REOPEN(R.id.btn_reopenTopic, R.string.vg_ReopenForumTopics, R.drawable.baseline_lock_24),
    DELETE(R.id.btn_deleteTopic, R.string.Delete, R.drawable.baseline_delete_24);

    final int id, title, icon;
    Batch (int id, int title, int icon) { this.id = id; this.title = title; this.icon = icon; }

    boolean allowed (Tdlib tdlib, long chatId, List<TdApi.ForumTopic> topics) {
      if (topics.isEmpty() || !tdlib.isForumChat(chatId)) return false;
      boolean bot = tdlib.isBotForum(chatId);
      boolean editableBot = bot && tdlib.canManageBotForumTopics(chatId);
      TdApi.ChatMemberStatus status = tdlib.chatStatus(chatId);
      boolean hasUnread = false, hasMuted = false;
      for (TdApi.ForumTopic topic : topics) {
        TdApi.ForumTopicInfo info = topic.info;
        if (info.chatId != chatId) return false;
        switch (this) {
          case READ: hasUnread |= hasUnread(topic, bot); break;
          case PIN:
          case UNPIN:
            if (topics.size() != 1 || !ForumTopicPermissions.canPin(bot, editableBot, status, info) ||
                topic.isPinned != (this == UNPIN)) return false;
            break;
          case MUTE:
          case UNMUTE:
            hasMuted |= tdlib.forumTopicMuteFor(chatId, topic) > 0;
            break;
          case HIDE_GENERAL:
          case SHOW_GENERAL:
            if (topics.size() != 1 || !ForumTopicPermissions.canHideGeneral(bot, status, info) ||
                info.isHidden != (this == SHOW_GENERAL)) return false;
            break;
          case CLOSE:
          case REOPEN:
            if (!ForumTopicPermissions.canClose(bot, status, info) || info.isClosed != (this == REOPEN)) return false;
            break;
          case DELETE:
            if (!ForumTopicPermissions.canDelete(bot, editableBot, status, topic)) return false;
            break;
        }
      }
      switch (this) {
        case READ: return hasUnread;
        case MUTE: return !hasMuted;
        case UNMUTE: return hasMuted;
        default: return true;
      }
    }

    void send (ViewController<?> owner, ForumTopicList list, long chatId, List<TdApi.ForumTopic> topics) {
      if (owner.isDestroyed() || !allowed(owner.tdlib(), chatId, topics)) return;
      for (TdApi.ForumTopic topic : topics) {
        if (list.isRemoved(topic.info.forumTopicId)) return;
      }
      Tdlib tdlib = owner.tdlib();
      for (TdApi.ForumTopic topic : topics) {
        int topicId = topic.info.forumTopicId;
        switch (this) {
          case READ:
            markRead(tdlib, topic, tdlib.isBotForum(chatId));
            break;
          case PIN:
          case UNPIN:
            tdlib.send(new TdApi.ToggleForumTopicIsPinned(chatId, topicId, this == PIN), tdlib.typedOkHandler());
            break;
          case MUTE:
          case UNMUTE:
            tdlib.ui().setForumTopicMuted(topic, this == MUTE);
            break;
          case HIDE_GENERAL:
          case SHOW_GENERAL:
            toggleGeneral(owner, list, topic.info);
            break;
          case CLOSE:
          case REOPEN:
            tdlib.send(new TdApi.ToggleForumTopicIsClosed(chatId, topicId, this == CLOSE), tdlib.typedOkHandler());
            break;
          case DELETE:
            tdlib.send(new TdApi.DeleteForumTopic(chatId, topicId), (ok, error) -> UI.post(() -> {
              if (error == null) list.remove(topicId);
              else if (!owner.isDestroyed()) UI.showError(error);
            }));
            break;
        }
      }
    }
  }

  static void create (ViewController<?> owner, TdApi.Chat chat, RunnableData<TdApi.ForumTopicInfo> after) {
    if (canCreate(owner.tdlib(), chat)) ForumTopicEditorController.open(owner, chat, null, after);
  }

  static void openCreatedTopic (ViewController<?> owner, TdApi.Chat chat, TdApi.ForumTopicInfo info) {
    TdApi.ForumTopic topic = new TdApi.ForumTopic();
    topic.info = info;
    MessagesController controller = new MessagesController(owner.context(), owner.tdlib());
    MessagesController.Arguments args = new MessagesController.Arguments(null, chat, null, new TdApi.MessageTopicForum(info.forumTopicId),
      (MessageId) null, 0, null);
    controller.setArguments(args.setForumTopic(topic));
    owner.navigateTo(controller);
  }
}
