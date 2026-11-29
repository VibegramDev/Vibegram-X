#!/usr/bin/env python3
"""Execute production notification decision and proxy selector with controlled state."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1] / 'app/src/main/java/org/thunderdog/challegram'
td = (root / 'telegram/Tdlib.java').read_text()
selector = (root / 'telegram/TdlibRouteSelector.java').read_text().split('public class TdlibRouteSelector', 1)[1]
start = td.index('  boolean isForumTopicNotificationMuted (')
filter_method = td[start:td.index('\n  }', start)+4]
old_filter = 'int notificationGroupId, int notificationId' in filter_method
notification_source = (root / 'telegram/TdlibNotificationHelper.java').read_text()
start = notification_source.index('  private TdApi.Notification[] filterForumTopicNotifications (')
notification_filter = notification_source[start:notification_source.index('\n  }', start)+4]
java = '''
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
class Check {
  public static void main(String[] args) {
    var td = new Tdlib();
    require(td.isForumTopicNotificationMuted(1L,3,false,4,5), "unknown topic must not be announced");
    require(td.topics.requested == 1 && td.topics.clientRemovals == 0,"request settings without a late RemoveNotification");
    td.topics.muted = false;
    require(!td.isForumTopicNotificationMuted(1L,3,false,4,5), "known unmuted topic must be announced");
    td.topics.muted = true;
    require(td.isForumTopicNotificationMuted(1L,3,false,4,5), "known muted topic remains hidden");
    require(!td.isForumTopicNotificationMuted(1L,3,true,4,5), "mention policy remains delegated to existing settings");
    var selector = new TdlibRouteSelector(td, Settings.PROXY_ID_UNKNOWN);
    var suggested = new ArrayList<Settings.Proxy>();
    selector.findBestRoute(suggested::add);
    require(td.probed.equals(List.of(7)), "resolver probes only configured proxy, never direct");
    selector.markAsSuccessful(Settings.PROXY_ID_NONE); // direct check from settings finishes concurrently
    td.pong.accept(15);
    require(suggested.size()==1 && suggested.get(0).id==7, "direct ping cannot make direct selectable");
    var helper = new NotificationHelper(td);
    var group = new TdApi.NotificationGroupType();
    var push = new TdApi.Notification(10, new TdApi.NotificationTypeNewPushMessage());
    var message = new TdApi.Notification(11, new TdApi.NotificationTypeNewMessage(new TdApi.Message(200L,new TdApi.MessageTopicForum(3))));
    require(helper.filterForumTopicNotifications(group,200L,1,new TdApi.Notification[]{push}).length == 0, "unknown supergroup push lacks a topic");
    td.supergroup = new TdApi.Supergroup(true);
    require(helper.filterForumTopicNotifications(group,200L,1,new TdApi.Notification[]{push,message}).length == 0, "forum push and muted topic are both suppressed");
    td.topics.muted = false;
    require(Arrays.equals(helper.filterForumTopicNotifications(group,200L,1,new TdApi.Notification[]{push,message}),new TdApi.Notification[]{message}), "known unmuted full message is kept");
    td.supergroup = new TdApi.Supergroup(false);
    require(helper.filterForumTopicNotifications(group,200L,1,new TdApi.Notification[]{push}).length == 1, "non-forum supergroup push is unchanged");
    require(helper.filterForumTopicNotifications(group,1L,1,new TdApi.Notification[]{push}).length == 1, "private push is unchanged");
    System.out.println("PASS forum cold cache, push preview filter and proxy candidate policy");
  }
  static void require(boolean value, String reason) { if(!value) throw new AssertionError(reason); }
}
@interface NonNull {}
@interface Nullable {}
interface RunnableData<T> { void runWithData(T value); }
abstract class CancellableRunnable implements Runnable { public abstract void act(); public void run() { act(); } }
class IntSet extends HashSet<Integer> { boolean has(int value) { return contains(value); } }
class CancellationSignal { boolean canceled; void cancel(){canceled=true;} boolean isCanceled(){return canceled;} }
class TdApi {
  record RemoveNotification(int group,int id){} record SetAlarm(double delay){}
  static class Obj { int getConstructor(){return 0;} }
  static class NotificationGroupType extends Obj {}
  static class NotificationGroupTypeMentions extends NotificationGroupType { static final int CONSTRUCTOR=1; }
  static class NotificationTypeNewPushMessage extends Obj { static final int CONSTRUCTOR=2; int getConstructor(){return CONSTRUCTOR;} }
  static class NotificationTypeNewMessage extends Obj {
    static final int CONSTRUCTOR=3; int getConstructor(){return CONSTRUCTOR;}
    final Message message; NotificationTypeNewMessage(Message m){ message=m; }
  }
  static class MessageTopicForum extends Obj {
    static final int CONSTRUCTOR=4; int getConstructor(){return CONSTRUCTOR;}
    final int forumTopicId; MessageTopicForum(int id){forumTopicId=id;}
  }
  static class Message {
    final long chatId; final Obj topicId; boolean containsUnreadMention;
    Message(long id, Obj topic){chatId=id;topicId=topic;}
  }
  static class Notification { final int id; final Obj type; Notification(int id,Obj type){this.id=id;this.type=type;} }
  static class Supergroup { final boolean isForum; Supergroup(boolean forum){isForum=forum;} }
}
class ChatId { static boolean isSupergroup(long id){return id==200L;} }
class TDLib { static class Tag { static void notifications(String s, Object... args){} } }
class TdlibForumTopicManager {
  record Key(long chat,int topic) {}
  Boolean muted;
  int requested, clientRemovals;
  Boolean isNotificationMuted(Key key,boolean mention) { return muted != null && mention ? Boolean.FALSE : muted; }
  void requestNotificationSettings(Key key) { requested++; }
}
class Settings {
  static final int PROXY_ID_NONE=0,PROXY_ID_UNKNOWN=-1,PROXY_TIME_UNSET=-2;
  static Settings instance() { return new Settings(); }
  List<Proxy> getAvailableProxies() { return new ArrayList<>(List.of(new Proxy(7))); }
  static class Proxy implements Comparable<Proxy> {
    final int id;
    long successfulConnectionsCount,lastConnectionTime,pingMs;
    Proxy(int i){id=i;}
    static Proxy noProxy(boolean ignored){return new Proxy(0);}
    boolean hasPong(){return id==0;}
    int defaultOrder(){return id;}
    public int compareTo(Proxy o){return Integer.compare(id,o.id);}
  }
}
class Tdlib {
  final TdlibForumTopicManager topics=new TdlibForumTopicManager();
  boolean isForumChatVisible(long chatId){return false;}
  final List<Integer> probed=new ArrayList<>();
  TdApi.Supergroup supergroup;
  TdApi.Supergroup chatToSupergroup(long id){return supergroup;}
  LongConsumer pong;
  void pingProxy(Settings.Proxy proxy,LongConsumer cb){ probed.add(proxy.id); pong=cb; }
  void sendOptional(Object request, Consumer<Object> cb) {}
  Tdlib client(){return this;}
  Object okHandler(){return null;}
  void send(Object request,Object handler){topics.clientRemovals++;}
''' + filter_method + '\n}\nclass NotificationHelper {\n  final Tdlib tdlib; NotificationHelper(Tdlib t){tdlib=t;} boolean isScreenInteractive(){return true;}\n' + notification_filter.replace('private TdApi.Notification[]', 'TdApi.Notification[]') + '\n}\nclass TdlibRouteSelector' + selector
if not old_filter:
    java = java.replace(',false,4,5)', ',false)').replace(',true,4,5)', ',true)')
if 'boolean allowDirect, int failedProxyId' in selector:
    java = java.replace('new TdlibRouteSelector(td, Settings.PROXY_ID_UNKNOWN)', 'new TdlibRouteSelector(td, false, Settings.PROXY_ID_UNKNOWN)')
with tempfile.TemporaryDirectory() as d:
    path = Path(d) / 'Check.java'
    path.write_text(java)
    subprocess.run(['java', str(path)], check=True)
assert 'val settings = entry.value?.notificationSettings ?: return null' in (root / 'telegram/TdlibForumTopicManager.kt').read_text()
proxy_settings = (root / 'ui/SettingsProxyController.java').read_text()
assert 'pingProxy(noProxy, true);' in proxy_settings, 'opening Settings must still check direct latency'
assert 'PROXY_FLAG_SWITCH_ALLOW_DIRECT' not in td + proxy_settings, 'old installations must not retain allow-direct behavior'
assert 'if (!routeSelector.isCanceled() && isConnectingOrUpdating() && !suggestedProxy.isDirect())' in td
