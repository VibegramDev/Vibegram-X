#!/usr/bin/env python3
"""Exercise topic rights with the generated TDLib objects, and all three UI entry points."""
from pathlib import Path
import subprocess
import tempfile
from test_bot_forum_routing import method

root = Path(__file__).resolve().parents[1]
base = root / 'app/src/main/java/org/thunderdog/challegram'
classpath = root / 'tdlib/build/intermediates/javac/latestRelease/compileLatestReleaseJavaWithJavac/classes'
assert (classpath / 'org/drinkless/tdlib/TdApi.class').is_file()
td_classes = root / 'vkryl/td/build/intermediates/built_in_kotlinc/latestRelease/compileLatestReleaseKotlin/classes'
assert (td_classes / 'tgx/td/MessageId.class').is_file()
classpath = f'{classpath}:{td_classes}'
java = '''
package org.thunderdog.challegram.telegram;
import org.drinkless.tdlib.TdApi.*;
import org.drinkless.tdlib.TdApi;
import java.util.*;
public final class CheckForumTopicActions {
  static void check(boolean value, String name) {
    if (!value) throw new AssertionError(name);
  }
  static void eq(int[] actual, int... expected) {
    if (!Arrays.equals(actual, expected)) throw new AssertionError(Arrays.toString(actual) + " / " + Arrays.toString(expected));
  }
  static class Picker {
    TdApi.ChatMemberStatus status;
    boolean isBotForum;
    long chatId = -125;
    final Picker tdlib = this;
    TdApi.ChatMemberStatus chatStatus(long id) {return status;}
    ''' + method('ui/ForumTopicsController.java', 'boolean canPickTopic') + '''
  }
  public static void main(String[] args) {
    ForumTopic t = new ForumTopic(); t.info = new ForumTopicInfo();
    t.info.chatId = -125; t.info.forumTopicId = 5;
    ChatPermissions chat = new ChatPermissions(); chat.canCreateTopics = true;
    ChatMemberStatusRestricted restricted = new ChatMemberStatusRestricted();
    restricted.isMember = true; restricted.permissions = new ChatPermissions();
    check(!ForumTopicPermissions.canCreate(false, false, restricted, chat), "restricted member cannot borrow the default chat permission");
    restricted.permissions.canCreateTopics = true;
    check(ForumTopicPermissions.canCreate(false, false, restricted, chat), "restricted member with explicit create rights");
    restricted.isMember = false;
    check(!ForumTopicPermissions.canCreate(false, false, restricted, chat), "a nonmember cannot create");
    check(ForumTopicPermissions.canCreate(false, false, new ChatMemberStatusMember(), chat), "member app uses chat permissions");
    check(ForumTopicPermissions.canCreate(true, true, null, null), "explicit creation in a writable bot forum");
    check(!ForumTopicPermissions.canCreate(true, false, new ChatMemberStatusCreator(), chat), "restricted bot never borrows group rights");

    var admin = new ChatMemberStatusAdministrator(); admin.rights = new ChatAdministratorRights();
    admin.rights.canManageTopics = true;
    check(ForumTopicPermissions.canPin(false, false, admin, t.info), "manager can pin an open topic");
    check(!ForumTopicPermissions.canDelete(false, false, admin, t), "manage and delete are separate rights");
    admin.rights.canManageTopics = false; admin.rights.canDeleteMessages = true;
    check(ForumTopicPermissions.canDelete(false, false, admin, t), "deleting does not require canManageTopics");
    check(!ForumTopicPermissions.canEdit(false, false, admin, t.info), "delete rights do not grant edit");
    var member = new ChatMemberStatusMember(); t.info.isOutgoing = true;
    check(ForumTopicPermissions.canEdit(false, false, member, t.info), "topic author can edit");
    check(ForumTopicPermissions.canClose(false, member, t.info), "topic author can close/reopen own topic");
    var picker = new Picker();
    t.info.isClosed = true;
    picker.status = new ChatMemberStatusLeft();
    check(!picker.canPickTopic(t.info), "a former member cannot forward to their closed topic");
    picker.status = member;
    check(picker.canPickTopic(t.info), "current author can forward to their closed topic");
    t.info.isOutgoing = false;
    picker.status = new ChatMemberStatusAdministrator();
    check(!picker.canPickTopic(t.info), "missing administrator rights cannot crash or authorize a closed topic");
    t.info.isOutgoing = true;
    t.info.isClosed = false;
    check(!ForumTopicPermissions.canPin(false, false, member, t.info), "topic author cannot pin without management rights");
    check(!ForumTopicPermissions.canDelete(false, false, member, t), "unknown last message cannot grant owner delete");
    t.lastMessage = new Message(); t.lastMessage.chatId = t.info.chatId; t.lastMessage.id = 5L << 20;
    t.lastMessage.senderId = new MessageSenderUser(123); t.info.creatorId = new MessageSenderUser(123);
    check(ForumTopicPermissions.canDelete(false, false, member, t), "author can delete the topic containing only its start message");
    t.lastMessage.id = 6L << 20;
    check(ForumTopicPermissions.canDelete(false, false, member, t), "author can delete a topic with their one immediately following message");
    t.lastMessage.id = 7L << 20;
    check(!ForumTopicPermissions.canDelete(false, false, member, t), "unknown intermediate messages cannot grant owner delete");
    t.lastMessage.id = (5L << 20) + 1;
    check(!ForumTopicPermissions.canDelete(false, false, member, t), "a local TDLib message ID cannot establish a server message distance");
    t.lastMessage.id = 6L << 20;
    t.lastMessage.senderId = new MessageSenderUser(124);
    check(!ForumTopicPermissions.canDelete(false, false, member, t), "author cannot delete topic with another sender");
    check(ForumTopicPermissions.canEdit(true, true, null, t.info) && ForumTopicPermissions.canDelete(true, true, null, t), "bot management with server capability");
    check(!ForumTopicPermissions.canClose(true, admin, t.info) && !ForumTopicPermissions.canEdit(true, false, null, t.info), "bot cannot be closed; capability controls editing");
    t.info.isGeneral = true; t.info.isHidden = true; admin.rights.canManageTopics = true;
    check(!picker.canPickTopic(t.info), "hidden topics cannot receive a forward");
    picker.isBotForum = true; t.info.isHidden = false;
    check(!picker.canPickTopic(t.info), "the bot has no General destination");
    t.info.isHidden = true;
    check(ForumTopicPermissions.canHideGeneral(false, admin, t.info), "manager can show the hidden General topic");
    check(!ForumTopicPermissions.canHideGeneral(true, admin, t.info), "no General visibility toggle for bots");
    check(!ForumTopicPermissions.canPin(false, false, admin, t.info) && !ForumTopicPermissions.canClose(false, admin, t.info), "unhide before pin/reopen");
    check(!ForumTopicPermissions.canDelete(false, false, admin, t) && !ForumTopicPermissions.canDelete(true, true, admin, t), "General cannot be deleted");
  }
}
'''
with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    harness = tmp / 'CheckForumTopicActions.java'
    harness.write_text(java)
    sources = base / 'telegram/ForumTopicPermissions.java'
    assert sources.is_file(), 'Topic owner, pin, delete and hidden General rules must be shared by all layouts'
    subprocess.run(['javac', '-cp', str(classpath), '-d', str(tmp), str(sources), str(harness)], check=True)
    subprocess.run(['java', '-cp', f'{tmp}:{classpath}', 'org.thunderdog.challegram.telegram.CheckForumTopicActions'], check=True)

actions = (base / 'ui/ForumTopicActions.java').read_text()
lst = (base / 'ui/ForumTopicsController.java').read_text()
tabs = (base / 'ui/ForumTopicTabs.java').read_text()
side = (base / 'widget/TopicSideTabsView.java').read_text()
assert 'ForumTopicActions.show(' in lst and 'ForumTopicActions.show(' in tabs
assert 'onPagerItemLongClick' in tabs and 'onTabLongClick' in side
assert 'new TdApi.ToggleGeneralForumTopicIsHidden' in actions
assert 'new TdApi.MessageSourceForumTopicHistory()' in actions
assert 'ForumTopicEditorController.open' in actions
assert 'TopicActions.openCreatedTopic' in lst and 'TopicActions.create(' in tabs
messages = (base / 'ui/MessagesController.java').read_text()
assert 'onForumTopicInfoChanged (TdApi.ForumTopicInfo info)' in messages, 'focused topic must receive live rename and close/reopen updates'
assert 'applyForumTopicState(ForumTopicState.withInfo' in messages
assert 'showStandaloneForumTopicActions();' in messages, 'standalone topic must not fall back to whole-group options'
print('PASS: forum permissions, General, action sources, icon identifiers, all layouts')
