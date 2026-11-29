#!/usr/bin/env python3
"""Exercise the production notification filter and forward recipient dispatch on a small JVM fixture."""
from pathlib import Path
import subprocess
import tempfile
import unittest

SRC = Path(__file__).resolve().parents[1] / 'app/src/main/java/org/thunderdog/challegram'


def method(file, signature, indent='  '):
    text = (SRC / file).read_text()
    start = text.index(signature)
    end = text.index('\n' + indent + '}', start) + len(indent) + 2
    return text[start:end].replace('@Nullable ', '')


def execute(source):
    with tempfile.TemporaryDirectory() as tmp:
        main = Path(tmp) / 'Probe.java'
        main.write_text(source)
        return subprocess.run(['java', str(main)], text=True, capture_output=True, timeout=30)


class BotForumRouting(unittest.TestCase):
    def test_forward_picker_uses_the_full_forum_list(self):
        share = 'ui/ShareController.java'
        controller = 'ui/ForumTopicsController.java'
        launch = method(share, 'private void showForumTopicPicker')
        self.assertNotIn('isKnownEmpty()', launch, 'even an empty bot forum needs an explicit choice')
        picker = (SRC / share).read_text().split('private final class ForumTopicPicker', 1)[1]
        picker = picker.split('private static final boolean OPEN_KEYBOARD_WITH_AUTOSCROLL', 1)[0]
        self.assertIn('new ForumTopicsController(', picker)
        self.assertNotIn('OptionsLayout', picker)
        self.assertIn('showFadingPopupView(view)', picker)
        create = method(controller, 'protected View onCreateView')
        self.assertIn('return pickerMode() ? wrapRecipientPicker(contentView) : contentView', create)
        self.assertIn('TGChat.newForumTopic', (SRC / controller).read_text())
        search = method(controller, 'private void updateTopicSearchRows')
        self.assertIn('ForumTopicSearch.matches(pickerMode() ? topicList.items() : allTopics', search,
                      'newer hidden topics must mask stale remote matches before visibility filtering')

    def test_forward_picker_inherits_share_dialog_presentation(self):
        share = 'ui/ShareController.java'
        picker = (SRC / share).read_text().split('private final class ForumTopicPicker', 1)[1]
        picker = picker.split('private static final boolean OPEN_KEYBOARD_WITH_AUTOSCROLL', 1)[0]
        show = picker.split('void show ()', 1)[1].split('private void select', 1)[0]
        self.assertIn('View view = controller.getValue()', show)
        self.assertIn('if (isDialog)', show, 'use the actual share presentation, not a separate breakpoint')
        self.assertIn('new M3DialogFrame(context(), view, Screen.dp(DIALOG_MAX_HEIGHT))', show)
        self.assertIn('dialog.setTag(controller)', show, 'route root and IME insets to the dialog frame')
        self.assertIn('view = dialog', show)
        self.assertIn('showFadingPopupView(view)', show)

    def test_active_forum_is_filtered_but_other_chats_still_notify(self):
        helper = 'telegram/TdlibNotificationHelper.java'
        signature = 'private TdApi.Notification[] filterForumTopicNotifications'
        result = execute('''import java.util.*;
public class Probe {
  static class TdApi {
    static class NotificationGroupType { int getConstructor() { return 0; } }
    static class NotificationGroupTypeMentions { static final int CONSTRUCTOR=1; }
    static class Notification { final int id; final Type type; Notification(int id, Type t){this.id=id;type=t;} }
    static abstract class Type { abstract int getConstructor(); }
    static class NotificationTypeNewMessage extends Type {
      static final int CONSTRUCTOR=2;
      Message message; NotificationTypeNewMessage(Message m){message=m;}
      int getConstructor(){return CONSTRUCTOR;}
    }
    static class NotificationTypeNewPushMessage extends Type {
      static final int CONSTRUCTOR=3;
      int getConstructor(){return CONSTRUCTOR;}
    }
    static class MessageTopicForum {
      static final int CONSTRUCTOR=4; int forumTopicId; MessageTopicForum(int id){forumTopicId=id;}
      int getConstructor(){return CONSTRUCTOR;}
    }
    static class Message {
      long chatId; MessageTopicForum topicId; boolean containsUnreadMention;
      Message(long chat,int topic,boolean mention){chatId=chat; topicId=topic!=0?new MessageTopicForum(topic):null; containsUnreadMention=mention;}
    }
    static class Supergroup { boolean isForum; }
  }
  static class TDLib { static class Tag { static void notifications(String msg,Object... fields) {} } }
  static class ChatId { static boolean isSupergroup(long chat){ return chat<0; } }
  static class Lib {
    int visible=77;
    boolean isForumChatVisible(long chat){return chat==10 && visible!=0;}
    boolean isBotForum(long chat){return chat==10;}
    boolean isForumTopicNotificationMuted(long chat,int topic,boolean mention){return topic==100 && !mention;}
    TdApi.Supergroup chatToSupergroup(long chat){return null;}
  }
  final Lib tdlib = new Lib();
  boolean isScreenInteractive(){return true;}
  ''' + method(helper, signature) + '''
  void assertIds(long chat, int[] expects, TdApi.Notification... list) {
    var filtered=FILTER(new TdApi.NotificationGroupType(),chat,55,list);
    int[] got=Arrays.stream(filtered).mapToInt(n->n.id).toArray();
    if (!Arrays.equals(expects,got)) throw new AssertionError("expected " + Arrays.toString(expects) + ", got " + Arrays.toString(got));
  }
  static TdApi.Notification note(int id,long chat,int topic,boolean mention){return new TdApi.Notification(id,new TdApi.NotificationTypeNewMessage(new TdApi.Message(chat,topic,mention)));}
  public static void main(String[] args) {
    Probe p=new Probe();
    p.assertIds(10,new int[]{},note(1,10,77,true),note(2,10,78,false),note(3,10,100,false),note(4,10,100,true),note(5,10,0,false));
    p.assertIds(11,new int[]{6},note(6,11,77,false));
    p.assertIds(10,new int[]{},new TdApi.Notification(7,new TdApi.NotificationTypeNewPushMessage()));
    p.tdlib.visible=0;
    p.assertIds(10,new int[]{1,7},note(1,10,77,false),new TdApi.Notification(7,new TdApi.NotificationTypeNewPushMessage()));
    p.assertIds(-20,new int[]{},new TdApi.Notification(7,new TdApi.NotificationTypeNewPushMessage()));
  }
}
'''.replace('FILTER', signature.split()[-1]))
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_forward_to_bot_waits_for_topic_selection(self):
        result = execute('''import java.util.*;
public class Probe {
  static class View {}
  static class TGFoundChat { long getAnyId(){return 10;} }
  interface RunnableBool { void runWithBool(boolean b); }
  static class ChatId { static boolean isUserChat(long id){return true;} static boolean isSupergroup(long id){return false;} static long toSupergroupId(long id){return id;} }
  static class SetOfIds extends HashSet<Long> { boolean has(long id){return contains(id);} void append(long id){add(id);} }
  static class MapOfIds<T> extends HashMap<Long,T> {}
  static class Lib {
    boolean isForumChat(long id){return id==10;}
    Lib cache(){return this;} long chatUserId(long id){return id;}
    void userFull(long id, java.util.function.Consumer<Object> cb){cb.accept(null);}
    void supergroupFull(long id, java.util.function.Consumer<Object> cb){cb.accept(null);}
  }
  static final int MODE_MESSAGES=1;
  int mode=MODE_MESSAGES; Object messageProperties=new Object();
  final Lib tdlib=new Lib();
  final MapOfIds<TGFoundChat> selectedChats=new MapOfIds<>(); final MapOfIds<Long> selectedForumTopics=new MapOfIds<>();
  final SetOfIds lockedChatIds=new SetOfIds(), selectedChatIds=new SetOfIds();
  boolean hasSelectedAnything,isSent,isConfirmingSend;
  Object forumTopicPicker;
  boolean isDestroyed(){return false;}
  static class Popup { boolean isWindowHidden(){return false;} }
  final Popup popupLayout=new Popup();
  boolean isChecked(long id){return selectedChats.containsKey(id);}
  boolean hasVoiceOrVideoMessageContent(){return false;}
  boolean showErrorMessage(View v,long id,boolean also){return false;}
  void checkAbilityToSend(){} void updateHeader(){}
  void showForumTopicPicker(long id){throw new AssertionError("wrong picker");}
  long pickerChatId; RunnableBool pending;
  void showForumTopicPicker(TGFoundChat chat,RunnableBool after){pickerChatId=chat.getAnyId();pending=after;}
  ''' + method('ui/ShareController.java', 'private boolean toggleCheckedImpl') + '''
  public static void main(String[] args) {
    Probe p=new Probe();
    boolean result=p.toggleCheckedImpl(new View(), new TGFoundChat(), b->{throw new AssertionError("selected before choosing a topic");}, true);
    if (result || p.isChecked(10) || p.pickerChatId!=10 || p.pending==null || p.hasSelectedAnything) throw new AssertionError("bot forward bypassed topic selection");
  }
}
''')
        self.assertEqual(result.returncode, 0, result.stderr)


    def test_visibility_on_switch_pause_lock_and_close(self):
        manager = 'component/chat/MessagesManager.java'
        registry = (SRC / 'telegram/VisibleForumChats.java').read_text().split('final class VisibleForumChats', 1)[1]
        result = execute('''import java.util.IdentityHashMap;
import java.util.Map;
public class Probe {
  static class TdApi {
    static class MessageTopic {}
    static class MessageTopicForum extends MessageTopic { int forumTopicId; MessageTopicForum(int id){forumTopicId=id;} }
  }
  static class Log { static final int TAG_MESSAGES_LOADER=0; static boolean isEnabled(int f){return false;} static void i(int f,String m,Object... a){} }
  final VisibleForumChats registry=new VisibleForumChats();
  final class Lib { void trackVisibleForumChat(Object owner,long chat){registry.set(owner,chat);} }
  final class Controller {
    boolean locked,preview,forceTouch;
    Controller context(){return this;}
    boolean isPasscodeShowing(){return locked;}
    boolean inPreviewMode(){return preview;}
    boolean isInForceTouchMode(){return forceTouch;}
  }
  final class Loader {
    TdApi.MessageTopic topic=new TdApi.MessageTopicForum(77);
    long chatId=10; long getChatId(){return chatId;}
    TdApi.MessageTopic getPositionTopicId(){return topic;}
  }
  final Lib tdlib=new Lib(); final Loader loader=new Loader(); final Controller controller=new Controller();
  boolean parentPaused,parentFocused,parentHidden,isFocused;
  boolean inSpecialMode(){return false;}
  void setFocused(boolean value){isFocused=value;}
  ''' + '\n'.join(method(manager, name) for name in ('private void checkFocus', 'private void updateVisibleForumChat', 'public void setParentFocused', 'public void setParentPaused', 'public void setParentHidden')) + '''
  void expect(boolean active,String stage){
    if(registry.contains(10)!=active || registry.contains(11)) throw new AssertionError(stage);
  }
  public static void main(String[] args){
    Probe p=new Probe(); p.setParentFocused(true); p.expect(true,"focused");
    p.setParentPaused(true); p.expect(false,"background"); p.setParentPaused(false); p.expect(true,"resumed");
    p.controller.locked=true; p.checkFocus(); p.expect(false,"passcode"); p.controller.locked=false; p.checkFocus();
    p.setParentHidden(true); p.expect(false,"hidden"); p.setParentHidden(false); p.expect(true,"shown");
    p.loader.topic=null; p.updateVisibleForumChat(true); p.expect(true,"forum viewed as a chat without a topic");
    p.controller.preview=true; p.checkFocus(); p.expect(false,"preview"); p.controller.preview=false;
    p.controller.forceTouch=true; p.checkFocus(); p.expect(false,"force touch"); p.controller.forceTouch=false; p.checkFocus(); p.expect(true,"restored");
    Object other=new Object(); p.registry.set(other,11); p.setParentFocused(false);
    if(p.registry.contains(10) || !p.registry.contains(11)) throw new AssertionError("closed one of two controllers");
    p.registry.set(other,0); p.expect(false,"controllers closed");
  }
}
''' + 'final class VisibleForumChats' + registry)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_selected_forum_topic_is_used_and_cancellation_leaves_chat_unselected(self):
        share = 'ui/ShareController.java'
        result = execute('''import java.util.*;
public class Probe {
  static class TdApi {
    static class MessageTopic {}
    static class MessageTopicForum extends MessageTopic { int id; MessageTopicForum(int id){this.id=id;} }
    static class ForumTopicInfo { int forumTopicId; ForumTopicInfo(int id){forumTopicId=id;} }
    static class ForumTopic { ForumTopicInfo info; ForumTopic(int id){info=new ForumTopicInfo(id);} }
  }

  static class TGFoundChat { final long id; TGFoundChat(long id){this.id=id;} long getAnyId(){return id;} }
  static class Ids extends HashSet<Long> { void append(long id){add(id);} }
  interface RunnableBool { void runWithBool(boolean b); }
  static class Lib {
    boolean isBotForum(long id){return id==10;}
    boolean isForumChat(long id){return id==10||id==11;}
  }
  static class Adapter { int indexOfViewByLongId(long id){return 0;} void notifyItemChanged(int i){} }
  final Lib tdlib=new Lib(); final Adapter adapter=new Adapter();
  final Map<Long,Long> selectedForumTopics=new HashMap<>(); final Map<Long,TGFoundChat> selectedChats=new HashMap<>();
  final Ids selectedChatIds=new Ids();
  boolean hasSelectedAnything,isSent,isConfirmingSend,blocked;
  ForumTopicPicker forumTopicPicker;
  final Popup popupLayout=new Popup(false);
  boolean isDestroyed(){return false;}
  boolean isChecked(long id){return selectedChats.containsKey(id);}

  boolean showErrorMessage(Object anchor,long id,boolean includeTitle){return false;}
  void checkAbilityToSend(){} void updateHeader(){}
  class Popup {
    final boolean child; boolean hidden;
    Popup(boolean child){this.child=child;}
    boolean isWindowHidden(){return hidden;}
    void hideWindow(boolean animated){hidden=true; if(child)forumTopicPicker=null;}
  }
  class ForumTopicPicker {
    final long chatId; final TGFoundChat chat; final Popup popup=new Popup(true);
    final TopicsController controller=new TopicsController();
    ForumTopicPicker(long id){chatId=id;chat=new TGFoundChat(id);}
    final RunnableBool after=yes->{if(!yes)throw new AssertionError("incorrect callback");};
    ''' + method(share, 'private void select (int topicId)', '    ') + '''
  }
  class TopicsController {
    TdApi.ForumTopic recipientTopic(int id){return id==42||id==1 ? new TdApi.ForumTopic(id) : null;}
    boolean canPickTopic(TdApi.ForumTopicInfo info){return !blocked;}
  }
  ''' + method(share, 'private @Nullable TdApi.MessageTopic getMessageTopicForChat') + method(share, 'private void selectForumRecipient') + '''
  void expectTopic(long chat,int expected){
    var topic=getMessageTopicForChat(chat);
    int actual=topic instanceof TdApi.MessageTopicForum ? ((TdApi.MessageTopicForum)topic).id : 0;
    if(actual!=expected) throw new AssertionError("wrong outgoing topic: "+actual);
  }
  public static void main(String[] args){
    for(long chat:new long[]{10,11}) {
      Probe p=new Probe();
      var cancelled=p.forumTopicPicker=p.new ForumTopicPicker(chat);
      cancelled.popup.hideWindow(true); cancelled.select(42);
      if(!p.selectedChats.isEmpty()) throw new AssertionError("stale tap accepted after Back");
      p.expectTopic(chat,0);
      p.forumTopicPicker=p.new ForumTopicPicker(chat); p.forumTopicPicker.select(99);
      if(!p.selectedChats.isEmpty()) throw new AssertionError("deleted topic selected");
      p.blocked=true; p.forumTopicPicker.select(42);
      if(!p.selectedChats.isEmpty()) throw new AssertionError("closed topic selected without permission");
      p.blocked=false; p.forumTopicPicker.select(42);
      if(!p.isChecked(chat) || p.forumTopicPicker!=null || !p.selectedChatIds.contains(chat)) throw new AssertionError("recipient not committed");
      p.expectTopic(chat,42);
    }
    Probe p=new Probe();
    p.forumTopicPicker=p.new ForumTopicPicker(11); p.forumTopicPicker.select(0);
    if(!p.selectedChats.isEmpty()) throw new AssertionError("a regular group fell back to General");
    p.forumTopicPicker.select(1); p.expectTopic(11,1);
    p.forumTopicPicker=p.new ForumTopicPicker(10); p.forumTopicPicker.select(0);
    if(!p.isChecked(10)) throw new AssertionError("new bot conversation was not selected");
    p.expectTopic(10,0);
  }
}
''')
        self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == '__main__':
    unittest.main()
