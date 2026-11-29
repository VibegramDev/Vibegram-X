package org.thunderdog.challegram.telegram;

import org.drinkless.tdlib.TdApi;

import tgx.td.MessageId;

/** Rights for forum actions; the server makes the final decision on mutations. */
public final class ForumTopicPermissions {
  private ForumTopicPermissions () { }

  public static boolean canManage (boolean bot, boolean editableBot, TdApi.ChatMemberStatus status) {
    if (bot) return editableBot;
    if (status instanceof TdApi.ChatMemberStatusCreator) return true;
    if (!(status instanceof TdApi.ChatMemberStatusAdministrator)) return false;
    TdApi.ChatAdministratorRights rights = ((TdApi.ChatMemberStatusAdministrator) status).rights;
    return rights != null && rights.canManageTopics;
  }

  public static boolean canCreate (boolean bot, boolean editableBot, TdApi.ChatMemberStatus status, TdApi.ChatPermissions defaults) {
    if (canManage(bot, editableBot, status)) return true;
    if (bot) return false;
    if (status instanceof TdApi.ChatMemberStatusRestricted) {
      TdApi.ChatMemberStatusRestricted member = (TdApi.ChatMemberStatusRestricted) status;
      return member.isMember && member.permissions != null && member.permissions.canCreateTopics;
    }
    return (status instanceof TdApi.ChatMemberStatusMember || status instanceof TdApi.ChatMemberStatusAdministrator) &&
      defaults != null && defaults.canCreateTopics;
  }

  private static boolean owns (TdApi.ChatMemberStatus status, TdApi.ForumTopicInfo info) {
    return !info.isGeneral && info.isOutgoing && (status instanceof TdApi.ChatMemberStatusMember ||
      status instanceof TdApi.ChatMemberStatusAdministrator ||
      status instanceof TdApi.ChatMemberStatusRestricted && ((TdApi.ChatMemberStatusRestricted) status).isMember);
  }

  public static boolean canEdit (boolean bot, boolean editableBot, TdApi.ChatMemberStatus status, TdApi.ForumTopicInfo info) {
    return canManage(bot, editableBot, status) || !bot && owns(status, info);
  }

  public static boolean canPin (boolean bot, boolean editableBot, TdApi.ChatMemberStatus status, TdApi.ForumTopicInfo info) {
    return !info.isHidden && canManage(bot, editableBot, status);
  }

  public static boolean canClose (boolean bot, TdApi.ChatMemberStatus status, TdApi.ForumTopicInfo info) {
    return !bot && !info.isHidden && canEdit(false, false, status, info);
  }

  public static boolean canHideGeneral (boolean bot, TdApi.ChatMemberStatus status, TdApi.ForumTopicInfo info) {
    return !bot && info.isGeneral && canManage(false, false, status);
  }

  public static boolean canDelete (boolean bot, boolean editableBot, TdApi.ChatMemberStatus status, TdApi.ForumTopic topic) {
    TdApi.ForumTopicInfo info = topic.info;
    if (info.isGeneral) return false;
    if (bot) return editableBot;
    if (status instanceof TdApi.ChatMemberStatusCreator) return true;
    if (status instanceof TdApi.ChatMemberStatusAdministrator) {
      TdApi.ChatAdministratorRights rights = ((TdApi.ChatMemberStatusAdministrator) status).rights;
      if (rights != null && rights.canDeleteMessages) return true;
    }
    // A topic's server ID is its start message ID. The topic summary does not include album size.
    TdApi.Message last = topic.lastMessage;
    if (!owns(status, info) || last == null || last.chatId != info.chatId || info.forumTopicId <= 0) return false;
    long distance = MessageId.toServerMessageId(last.id) - info.forumTopicId;
    if (distance < 0 || distance > 1) return false;
    if (info.creatorId instanceof TdApi.MessageSenderUser && last.senderId instanceof TdApi.MessageSenderUser) {
      return ((TdApi.MessageSenderUser) info.creatorId).userId == ((TdApi.MessageSenderUser) last.senderId).userId;
    }
    return info.creatorId instanceof TdApi.MessageSenderChat && last.senderId instanceof TdApi.MessageSenderChat &&
      ((TdApi.MessageSenderChat) info.creatorId).chatId == ((TdApi.MessageSenderChat) last.senderId).chatId;
  }
}
