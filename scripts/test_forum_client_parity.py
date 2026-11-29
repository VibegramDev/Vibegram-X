#!/usr/bin/env python3
"""Contract checks for the two forum flows, using production Java methods and a mocked TDLib boundary."""
import unittest

from test_bot_forum_routing import SRC, execute, method


class ForumClientParity(unittest.TestCase):
    def test_server_topic_layout_is_the_default_without_overwriting_local_choice(self):
        layout = method('telegram/TdlibSettingsManager.java', 'public int getForumView')
        result = execute('''
public class Probe {
  static final int FORUM_VIEW_TABS=1, FORUM_VIEW_TOPICS=2, FORUM_VIEW_SIDE_TABS=3;
  int local;
  TdApi.Supergroup group;
  TdApi.UserTypeBot bot;
  static class TdApi {
    static class Supergroup {boolean isForum, hasForumTabs, hasForumSidebar;}
    static class UserTypeBot {boolean hasTopics, hasTopicSidebar;}
  }
  final Probe tdlib=this;
  TdApi.Supergroup chatToSupergroup(long id){return group;}
  TdApi.UserTypeBot chatBotType(long id){return bot;}
  int getForumViewPreference(long id){return local;}
  ''' + layout + '''
  void check(int layout, String description) {
    if (getForumView(19)!=layout) throw new AssertionError(description);
  }
  public static void main(String[] args) {
    Probe p = new Probe();
    p.group = new TdApi.Supergroup(); p.group.isForum = true;
    p.check(FORUM_VIEW_TOPICS,"ordinary forum defaults to the list");
    p.group.hasForumTabs=true; p.check(FORUM_VIEW_TABS,"administrator's top-tabs flag was ignored");
    p.group.hasForumTabs=false; p.group.hasForumSidebar=true;
    p.check(FORUM_VIEW_SIDE_TABS,"sidebar forum uses a sidebar");
    p.local=FORUM_VIEW_TOPICS; p.check(FORUM_VIEW_TOPICS,"do not overwrite the user's list preference");
    p.group=null; p.bot=new TdApi.UserTypeBot(); p.bot.hasTopics=true;
    p.check(FORUM_VIEW_TOPICS,"bot also respects explicit list preference");
    p.local=0; p.check(FORUM_VIEW_TABS,"bot defaults to tabs");
    p.bot.hasTopicSidebar=true; p.check(FORUM_VIEW_SIDE_TABS,"sidebar bot uses a sidebar");
    p.local=FORUM_VIEW_TABS; p.check(FORUM_VIEW_TABS,"explicit top tabs override sidebar");
    p.local=0; p.bot.hasTopics=false; p.check(FORUM_VIEW_TOPICS,"no sidebar outside a bot forum");
  }
}
''')
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_first_tab_labels_the_action_the_bot_actually_supports(self):
        top = method('ui/ForumTopicTabs.java', 'private List<ViewPagerTopView.Item> buildTopItems')
        side = method('ui/ForumTopicTabs.java', 'private List<TopicSideTabsView.Tab> buildSideTabs')
        top = top[:top.index('    for (TdApi.ForumTopic')] + '    return items;\n  }'
        side = side[:side.index('    boolean noAnimations')] + '    return tabs;\n  }'
        result = execute('''import java.util.*;
public class Probe {
  static class R {
    static class string { static final int NewTopic=1, DirectMessagesAll=2; }
    static class drawable { static final int baseline_add_comment_24=1, baseline_forum_24=2; }
  }
  static class Lang {static String getString(int id){return id==1?"New topic":"All";}}
  static class ViewPagerTopView {static class Item {
    String label;
    Item(int icon){} Item(String text){label=text;}
    Item setAccessibilityLabel(String s){label=s;return this;}
  }}
  static class TopicSideTabsView {static class Tab {
    String label;
    Tab(int id,String label,Object a,Object b,Object c,int d,int e,int f,Object g,String h){this.label=label;}
  }}
  List<Object> topics=List.of();
  Object newSideTabName(String s){return s;}
  boolean isBotForum, editable;
  boolean canCreateBotTopics(){return isBotForum && editable;}
  ''' + top + side + '''
  void expect(String label) {
    if (!label.equals(buildTopItems().get(0).label) || !label.equals(buildSideTabs().get(0).label))
      throw new AssertionError("first tab should be " + label + " for bot=" + isBotForum + ", editable=" + editable);
  }
  public static void main(String[] args){
    var p=new Probe(); p.expect("All");
    p.isBotForum=true; p.expect("All");
    p.editable=true; p.expect("New topic");
  }
}
''')
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_forum_disabled_update_never_replaces_a_different_screen(self):
        changed = method('ui/ForumTopicsController.java', 'public void onSupergroupUpdated')
        result = execute('''import java.util.*;
public class Probe {
  static class TdApi { static class Supergroup {
    long id; boolean isForum;
    Supergroup(long id,boolean forum){this.id=id;isForum=forum;}
  }}
  static class ChatId { static long toSupergroupId(long id){return -id;} }
  final long chatId=-19;
  static class Chat { long id=-19; }
  final Chat chat=new Chat();
  boolean knownIsForum=true, destroyed=false, focused=false;
  boolean isDestroyed(){return destroyed;}
  boolean isFocused(){return focused;}
  final ArrayDeque<Runnable> tasks=new ArrayDeque<>();
  final List<Runnable> listeners=new ArrayList<>();
  class Lib { Lib ui(){return this;} void post(Runnable r){tasks.add(r);} void openChat(Object o,long id,Object p){changes++;} }
  static class TdlibUi { static class ChatOpenParameters { Object keepStack(){return this;} } }
  final Lib tdlib=new Lib();
  int changes;
  void navigateBack(){changes++;}
  void openWithoutTopics(){ if(focused && !destroyed && !knownIsForum) changes++; }
  void addOneShotFocusListener(Runnable next){listeners.add(next);}
  void drain(){while(!tasks.isEmpty())tasks.remove().run();}
  void focus(){focused=true; for(Runnable r:listeners)r.run(); listeners.clear(); drain();}
  ''' + changed + '''
  public static void main(String[] args){
    Probe hidden=new Probe(); hidden.onSupergroupUpdated(new TdApi.Supergroup(19,false)); hidden.drain();
    if(hidden.changes!=0) throw new AssertionError("disabling a forum navigated away from an unrelated screen");
    hidden.focus(); if(hidden.changes!=1)throw new AssertionError("the same owner must switch once when visible");
    Probe canceled=new Probe(); canceled.onSupergroupUpdated(new TdApi.Supergroup(19,false)); canceled.drain();
    canceled.onSupergroupUpdated(new TdApi.Supergroup(19,true));canceled.drain();canceled.focus();
    if(canceled.changes!=0)throw new AssertionError("a re-enabled forum should keep its list");
  }
}
''')
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_forward_to_a_regular_forum_waits_for_explicit_topic(self):
        fn = method('ui/ShareController.java', 'private boolean toggleCheckedImpl')
        result = execute('''import java.util.*;
public class Probe {
  static class View {}
  static class TGFoundChat {
    final long id; TGFoundChat(long id){this.id=id;} long getAnyId(){return id;}
  }
  interface RunnableBool { void runWithBool(boolean b); }
  static class ChatId {
    static boolean isUserChat(long id){return id>0;}
    static boolean isSupergroup(long id){return id<0;}
    static long toSupergroupId(long id){return -id;}
  }
  static class IdSet extends HashSet<Long> { boolean has(long id){return contains(id);} void append(long id){add(id);} }
  static class Lib {
    boolean isForum(long id){return id==-19;}
    boolean isBotForum(long id){return id==10;}
    boolean isForumChat(long id){return isForum(id)||isBotForum(id);}
    Lib cache(){return this;} long chatUserId(long id){return id;}
    void userFull(long id, java.util.function.Consumer<Object> cb){cb.accept(null);}
    void supergroupFull(long id, java.util.function.Consumer<Object> cb){cb.accept(null);}
  }
  static final int MODE_MESSAGES=1;
  int mode=MODE_MESSAGES; Object messageProperties=new Object();
  boolean isSent, isConfirmingSend;
  boolean isDestroyed(){return false;}
  final Popup popupLayout=new Popup();
  static class Popup { boolean isWindowHidden(){return false;} }
  final Lib tdlib = new Lib();
  final Map<Long,TGFoundChat> selectedChats=new HashMap<>();
  final Map<Long,Long> selectedForumTopics=new HashMap<>();
  final IdSet lockedChatIds=new IdSet(), selectedChatIds=new IdSet();
  Object forumTopicPicker;
  boolean hasSelectedAnything;
  boolean isChecked(long id){return selectedChats.containsKey(id);}
  boolean hasVoiceOrVideoMessageContent(){return false;}
  boolean showErrorMessage(View v,long id,boolean also){return false;}
  void checkAbilityToSend(){} void updateHeader(){}
  long pending;
  void showForumTopicPicker(TGFoundChat chat,RunnableBool after){pending=chat.id;}
  ''' + fn + '''
  static void expect(boolean pass,String why) {if(!pass)throw new AssertionError(why);}
  public static void main(String[] args) {
    Probe p=new Probe();
    RunnableBool noSelection=b->{throw new AssertionError("recipient committed before choosing a topic");};
    expect(!p.toggleCheckedImpl(new View(),new TGFoundChat(-19),noSelection,false),"forum must wait for topic");
    expect(!p.isChecked(-19) && !p.hasSelectedAnything && p.pending==-19,"regular forum was not pending");
    expect(!p.toggleCheckedImpl(new View(),new TGFoundChat(10),noSelection,false),"bot must wait for topic");
    expect(!p.isChecked(10) && p.pending==10,"bot forum was not pending");
    expect(p.toggleCheckedImpl(new View(),new TGFoundChat(71),null,false) && p.isChecked(71),"ordinary chat must still select immediately");
  }
}
''')
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_open_forum_suppresses_messages_from_both_topics_of_only_that_dialog(self):
        # Reuse the TDLib notification stub from the focused-topic regression. Replace the
        # fixture's state predicate, but execute our actual filter and visibility methods.
        from pathlib import Path
        template_path = Path(__file__).with_name('test_bot_forum_routing.py')
        marker = "        result = execute('''import java.util.*;"
        stub = 'import java.util.*;' + template_path.read_text().split(marker, 1)[1].split('  static class Lib {', 1)[0]
        tracking = method('telegram/Tdlib.java', 'public void trackVisibleForumChat')
        visible = method('telegram/Tdlib.java', 'boolean isForumChatVisible')
        registry = 'final class VisibleForumChats' + (SRC / 'telegram/VisibleForumChats.java').read_text().split('final class VisibleForumChats', 1)[1]
        result = execute(stub + '''  static class Lib {
    private final VisibleForumChats visibleForumChats=new VisibleForumChats();
    boolean isForum(long chatId){return chatId==-19 || chatId==-20;}
    boolean isBotForum(long chatId){return chatId==10;}
    boolean isForumChat(long chatId){return isForum(chatId)||isBotForum(chatId);}
    boolean isForumTopicNotificationMuted(long chat,int topic,boolean mention){return topic==100 && !mention;}
    TdApi.Supergroup chatToSupergroup(long chat){var g=new TdApi.Supergroup();g.isForum=isForum(chat);return g;}
    ''' + tracking + '\n' + visible + '''
  }
  final Lib tdlib = new Lib();
  boolean screenIsOn = true;
  boolean isScreenInteractive(){return screenIsOn;}
  ''' + method('telegram/TdlibNotificationHelper.java', 'private TdApi.Notification[] filterForumTopicNotifications') + '''
  void expect(long chat,int expected,TdApi.Notification... list) {
    var filtered=filterForumTopicNotifications(new TdApi.NotificationGroupType(),chat,55,list);
    if(filtered.length!=expected) throw new AssertionError("dialog "+chat+": expected "+expected+" notifications but got "+filtered.length);
  }
  static TdApi.Notification note(int id,long chat,int topic){return new TdApi.Notification(id,new TdApi.NotificationTypeNewMessage(new TdApi.Message(chat,topic,false)));}
  public static void main(String[] args){
    for(long chat:new long[]{-19,10}) {
      Probe p=new Probe(); Object owner=new Object(); p.tdlib.trackVisibleForumChat(owner,chat);
      p.expect(chat,0,note(1,chat,77),note(2,chat,78),note(3,chat,0),new TdApi.Notification(4,new TdApi.NotificationTypeNewPushMessage()));
      p.expect(-20,2,note(1,-20,77),note(2,-20,78),note(3,-20,100));
      p.screenIsOn=false;
      p.expect(chat,2,note(1,chat,77),note(2,chat,78));
      p.screenIsOn=true; p.tdlib.trackVisibleForumChat(owner,0);
      p.expect(chat,2,note(1,chat,77),note(2,chat,78));
    }
  }
}
''' + registry)
        self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == '__main__':
    unittest.main()
