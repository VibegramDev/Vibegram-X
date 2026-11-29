#!/usr/bin/env python3
"""Execute the production forum action menu against generated TDLib DTOs and a recording transport."""
from pathlib import Path
import re
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
base = root / 'app/src/main/java/org/thunderdog/challegram'
package = 'org.thunderdog.challegram'
cp = root / 'tdlib/build/intermediates/javac/latestRelease/compileLatestReleaseJavaWithJavac/classes'
assert (cp / 'org/drinkless/tdlib/TdApi.class').is_file()
td_classes = root / 'vkryl/td/build/intermediates/built_in_kotlinc/latestRelease/compileLatestReleaseKotlin/classes'
assert (td_classes / 'tgx/td/MessageId.class').is_file()
cp = f'{cp}:{td_classes}'
source = base / 'ui/ForumTopicActions.java'
permissions = base / 'telegram/ForumTopicPermissions.java'
resources = {'id': {'btn_selectForumTopics'}}
for group, key in re.findall(r'R\.(\w+)\.(\w+)', source.read_text()):
    resources.setdefault(group, set()).add(key)
constants = '\n'.join(
    'public static final class ' + kind + ' {' + '\n'.join(f'public static final int {v} = {1000 + i};' for i, v in enumerate(sorted(values))) + '}'
    for kind, values in resources.items()
)
files = {
    'R.java': 'package ' + package + '; public class R {' + constants + '}',
    'core/Lang.java': '''package org.thunderdog.challegram.core;
    public class Lang {
      public static String getString(int code, Object... args) { return "text"; }
      public static String getStringBold(int code, Object... args) { return "text"; }
    }''',
    'tool/UI.java': '''package org.thunderdog.challegram.tool;
    import org.drinkless.tdlib.TdApi;
    public class UI { public static void post(Runnable r){r.run();} public static void showError(TdApi.Error e){} }''',
    'telegram/ForumTopicList.java': '''package org.thunderdog.challegram.telegram;
    public class ForumTopicList {
      int deleted;
      public boolean isRemoved(int id){return deleted==id;}
      public void remove(int id){deleted=id;}
    }''',
    'telegram/Tdlib.java': '''package org.thunderdog.challegram.telegram;
    import org.drinkless.tdlib.TdApi;
    import org.thunderdog.challegram.navigation.ViewController;
    public class Tdlib {
      public final java.util.List<TdApi.Function<?>> requests=new java.util.ArrayList<>();
      public TdApi.ChatMemberStatus status;
      public boolean bot, editable, forum = true;
      public int chatMute;
      public TdApi.Function<?> last;
      private ResultHandler<?> next;
      public boolean isForumChat(long id){return forum;}
      public boolean isBotForum(long id){return bot;}
      public boolean canManageBotForumTopics(long id){return editable;}
      public TdApi.ChatMemberStatus chatStatus(long id){return status;}
      public TdApi.Chat chat(long id){var c=new TdApi.Chat();c.id=id;return c;}
      public int chatMuteFor(long id){return chatMute;}
      public int forumTopicMuteFor(long id,TdApi.ForumTopic t){
        return t.notificationSettings==null||t.notificationSettings.useDefaultMuteFor ? chatMute : t.notificationSettings.muteFor;
      }
      public boolean forumTopicNeedsMuteIcon(long id,TdApi.ForumTopic t){return forumTopicMuteFor(id,t)>0;}
      private final TdlibUi ui=new TdlibUi(this);
      public TdlibUi ui(){return ui;}
      public interface ResultHandler<T> {void handle(T value,TdApi.Error error);}
      public <T extends TdApi.Object> void send(TdApi.Function<T> f,ResultHandler<T> handler){requests.add(f);last=f;next=handler;}
      public ResultHandler<TdApi.Ok> typedOkHandler(){return (v,e)->{};}
      @SuppressWarnings("unchecked") public void answer(TdApi.Object value,TdApi.Error error){
        ((ResultHandler<TdApi.Object>)next).handle(value,error);
      }
    }''',
    'navigation/ViewController.java': '''package org.thunderdog.challegram.navigation;
    import java.util.*;
    import org.thunderdog.challegram.telegram.Tdlib;
    public class ViewController<T> {
      public interface OptionDelegate {boolean onOption(Object view, int id);}
      public interface Input {boolean accept(Field field,String name);}
      public static class Field {public void setInErrorState(boolean value) {}}
      public static class OptionColor {public static final int NORMAL=0, RED=1;}
      public record OptionItem(int id,CharSequence name,int color,int icon) {
        public static class Builder {
          int id; CharSequence name;
          public Builder id(int id){this.id=id;return this;}
          public Builder name(CharSequence s){name=s;return this;}
          public OptionItem build(){return new OptionItem(id,name,0,0);}
        }
      }
      public static class Options {
        public final List<OptionItem> items=new ArrayList<>();
        public static class Builder {
          private final Options options = new Options();
          public Builder info(CharSequence title){return this;}
          public Builder item(OptionItem item){options.items.add(item);return this;}
          public Options build(){return options;}
        }
      }
      public final Tdlib tdlib = new Tdlib();
      public OptionDelegate click;
      public Options last;
      public Runnable confirm;
      public Input input;
      public boolean destroyed,focused=true;
      public Tdlib tdlib(){return tdlib;}
      public boolean isFocused(){return focused;}
      public boolean isDestroyed(){return destroyed;}
      public void showOptions(Options o,OptionDelegate d){last=o;click=d;}
      public void showConfirm(CharSequence text,CharSequence label,int icon,int color,Runnable confirm){this.confirm=confirm;}
      public void openInputAlert(CharSequence title,CharSequence placeholder,int done,int cancel,CharSequence value,Input callback,boolean hide){input=callback;}
      public boolean has(int id){return last.items.stream().anyMatch(x->x.id==id);}
      public void tap(int id){if(!has(id)||!click.onOption(null,id))throw new AssertionError("unable to choose " + id);}
      public void runOnUiThreadOptional(Runnable r){if(!destroyed)r.run();}
      public Object context(){return null;}
      public boolean navigateTo(ViewController<?> c){return true;}
    }''',
    'ui/ForumTopicEditorController.java': """package org.thunderdog.challegram.ui;
    import org.drinkless.tdlib.TdApi;
    import org.thunderdog.challegram.navigation.ViewController;
    import me.vkryl.core.lambda.RunnableData;
    public class ForumTopicEditorController {
      static TdApi.ForumTopicInfo opened;
      static void open(ViewController<?> owner,TdApi.Chat chat,TdApi.ForumTopicInfo info,RunnableData<TdApi.ForumTopicInfo> after){opened=info;}
    }""",
    'ui/MessagesController.java': '''package org.thunderdog.challegram.ui;
    import org.drinkless.tdlib.TdApi;
    import org.thunderdog.challegram.navigation.ViewController;
    import org.thunderdog.challegram.telegram.Tdlib;
    public class MessagesController extends ViewController<Object> {
      public MessagesController(Object context,Tdlib tdlib){}
      public static class Arguments {public Arguments(Object... args) {} public Arguments setForumTopic(TdApi.ForumTopic t){return this;}}
      public void setArguments(Arguments a){}
    }''',
    'ui/CheckForumTopicDispatch.java': '''package org.thunderdog.challegram.ui;
    import org.drinkless.tdlib.TdApi.*;
    import org.thunderdog.challegram.R;
    import org.thunderdog.challegram.navigation.ViewController;
    import org.thunderdog.challegram.telegram.ForumTopicList;
    public final class CheckForumTopicDispatch {
      static void check(boolean b,String info){ if(!b)throw new AssertionError(info); }
      public static void main(String[] args){
        var c=new ViewController<>(); var d=c.tdlib; var l=new ForumTopicList();
        d.status=new ChatMemberStatusCreator();
        var t=new ForumTopic(); t.info=new ForumTopicInfo(); t.info.chatId=-17; t.info.forumTopicId=7; t.info.name="Title";
        t.lastMessage=new Message(); t.lastMessage.chatId=-17; t.lastMessage.id=17L<<20; t.lastMessage.topicId=new MessageTopicForum(8);
        t.unreadCount=1;
        int[] reorder={0}, deleted={0};
        ForumTopicActions.show(c,l,t,()->reorder[0]++, ignored->deleted[0]++);
        check(!c.has(R.id.btn_markChatAsRead),"never mark an unrelated topic's message as read");
        check(!c.has(R.id.btn_reorderTopicPins),"no reorder from a nonpinned topic");
        c.tap(R.id.btn_pinTopic);
        var pin=(ToggleForumTopicIsPinned)d.last;
        check(pin.chatId==-17&&pin.forumTopicId==7&&pin.isPinned,"pin target from the selected topic");
        c.tap(R.id.btn_closeTopic);
        var close=(ToggleForumTopicIsClosed)d.last;
        check(close.chatId==-17&&close.forumTopicId==7&&close.isClosed,"close the topic, not the entire group");
        t.lastMessage.topicId=new MessageTopicForum(7); t.isPinned=true;
        ForumTopicActions.show(c,l,t,()->reorder[0]++, ignored->deleted[0]++);
        c.tap(R.id.btn_reorderTopicPins); check(reorder[0]==1,"reorder needs explicit click");
        c.tap(R.id.btn_markChatAsRead);
        var read=(ViewMessages)d.last;
        check(read.chatId==-17&&read.messageIds.length==1&&read.messageIds[0]==17L<<20&&read.forceRead&&read.source instanceof MessageSourceForumTopicHistory,"topic-scoped view/read");
        t.unreadCount=0; t.unreadMentionCount=2;
        ForumTopicActions.show(c,l,t,null,ignored->{});
        c.tap(R.id.btn_markChatAsRead);
        check(d.last instanceof ReadAllForumTopicMentions rm && rm.chatId==-17 && rm.forumTopicId==7,"mark remaining mentions only in the selected group topic");
        d.bot=true; d.requests.clear();
        check(!ForumTopicActions.Batch.READ.allowed(d,-17,java.util.List.of(t)),"TDLib cannot read mentions in bot topics");
        ForumTopicActions.Batch.READ.send(c,l,-17,java.util.List.of(t));
        check(d.requests.isEmpty(),"unsupported bot mention read not dispatched");
        d.bot=false; t.unreadMentionCount=0; t.unreadCount=1;
        c.tap(R.id.btn_editTopic);
        check(ForumTopicEditorController.opened==t.info,"editor opens for the selected topic");
        var t2=new ForumTopic();t2.info=new ForumTopicInfo();t2.info.chatId=-17;t2.info.forumTopicId=9;
        var both=java.util.Arrays.asList(t,t2);
        check(ForumTopicActions.Batch.UNPIN.allowed(d,-17,java.util.List.of(t)),"one selected pinned topic can be unpinned");
        check(!ForumTopicActions.Batch.PIN.allowed(d,-17,both) && !ForumTopicActions.Batch.UNPIN.allowed(d,-17,both),"no ambiguous pin action in a multiple selection");
        ForumTopicActions.Batch.UNPIN.send(c,l,-17,java.util.List.of(t));
        check(d.last instanceof ToggleForumTopicIsPinned unpin && unpin.forumTopicId==7 && !unpin.isPinned,"selection unpins only topic 7");
        t.notificationSettings=new ChatNotificationSettings(); t.notificationSettings.muteFor=333;
        t.notificationSettings.soundId=77; t.notificationSettings.showPreview=true;
        t2.notificationSettings=new ChatNotificationSettings(); t2.notificationSettings.useDefaultMuteFor=true;
        d.requests.clear();
        check(ForumTopicActions.Batch.UNMUTE.allowed(d,-17,both) && !ForumTopicActions.Batch.MUTE.allowed(d,-17,both),"a mixed selection offers Unmute");
        ForumTopicActions.Batch.UNMUTE.send(c,l,-17,both);
        check(d.requests.size()==2,"unmute all selected topics");
        check(d.requests.get(0) instanceof SetForumTopicNotificationSettings nm && nm.chatId==-17 && nm.forumTopicId==7 && nm.notificationSettings.muteFor==0 && nm.notificationSettings.soundId==77 && nm.notificationSettings.showPreview && t.notificationSettings.muteFor==333,"copy notification settings, preserve other fields");
        d.chatMute=400;
        ForumTopicActions.Batch.UNMUTE.send(c,l,-17,both);
        check(d.last instanceof SetForumTopicNotificationSettings nf && nf.forumTopicId==9 && !nf.notificationSettings.useDefaultMuteFor && nf.notificationSettings.muteFor==0,"unmute overrides an inherited mute");
        d.chatMute=0;t.notificationSettings.muteFor=0;
        check(ForumTopicActions.Batch.MUTE.allowed(d,-17,both),"mute when every selected topic is audible");
        ForumTopicActions.Batch.MUTE.send(c,l,-17,both);
        check(d.last instanceof SetForumTopicNotificationSettings pm && pm.forumTopicId==9 && pm.notificationSettings.muteFor==Integer.MAX_VALUE && !pm.notificationSettings.useDefaultMuteFor,"mute selected topics indefinitely");
        check(ForumTopicActions.Batch.CLOSE.allowed(d,-17,both),"can close a same-chat selection of open topics");
        check(!ForumTopicActions.Batch.REOPEN.allowed(d,-17,both),"do not reopen open topics");
        t2.info.isClosed=true;
        check(!ForumTopicActions.Batch.CLOSE.allowed(d,-17,both) && !ForumTopicActions.Batch.REOPEN.allowed(d,-17,both),"no ambiguous close on mixed states");
        t2.info.chatId=-18;
        check(!ForumTopicActions.Batch.DELETE.allowed(d,-17,both),"never batch operations across chats");
        t2.info.chatId=-17;t2.info.isGeneral=true;
        check(!ForumTopicActions.Batch.DELETE.allowed(d,-17,both),"do not delete a selection including General");
        check(ForumTopicActions.Batch.READ.allowed(d,-17,both),"known unread target allows marking selection read");
        ForumTopicActions.show(c,l,t,null,ignored->deleted[0]++);
        c.tap(R.id.btn_deleteTopic);
        check(!(d.last instanceof DeleteForumTopic),"no deletion until confirmation");
        c.confirm.run();
        check(((DeleteForumTopic)d.last).forumTopicId==7,"delete only the selected topic");
        d.answer(null,new org.drinkless.tdlib.TdApi.Error());
        check(!l.isRemoved(7)&&deleted[0]==0,"error does not remove the row");
        d.answer(new Ok(),null);
        check(l.isRemoved(7)&&deleted[0]==1,"published deletion after Ok");
        t.info.forumTopicId=1;t.info.isGeneral=true;t.info.isHidden=true;
        check(ForumTopicActions.Batch.SHOW_GENERAL.allowed(d,-17,java.util.List.of(t)) && !ForumTopicActions.Batch.SHOW_GENERAL.allowed(d,-17,both),"show General only when it is the sole selection");
        ForumTopicActions.show(c,l,t,null,ignored->{});
        check(!c.has(R.id.btn_deleteTopic)&&!c.has(R.id.btn_closeTopic),"restricted actions on hidden General");
        c.tap(R.id.btn_toggleGeneralTopic);
        var visible=(ToggleGeneralForumTopicIsHidden)d.last;
        check(visible.chatId==-17&&!visible.isHidden,"unhide General");
        ForumTopicActions.toggleGeneral(c,l,t.info);
        check(d.last instanceof ToggleGeneralForumTopicIsHidden,"General swipe and menu share a dispatcher");
        var beforeBot=d.last;
        d.bot=true;
        ForumTopicActions.toggleGeneral(c,l,t.info);
        check(d.last==beforeBot,"never change General visibility in bot forums");
        d.bot=false;
        d.bot=true;d.editable=true;t.info.isGeneral=false;t.info.isHidden=false;
        ForumTopicActions.show(c,l,t,null,ignored->{});
        check(!c.has(R.id.btn_toggleGeneralTopic)&&!c.has(R.id.btn_closeTopic)&&c.has(R.id.btn_editTopic),"bots support edit but no group-only toggles");
      }
    }'''
}
ui_source = (base / 'telegram/TdlibUi.java').read_text()
ui_methods = '\n'.join(match.group() for match in re.finditer(
    r'^  (?:public void (?:setForumTopicMuted)|private (?:(?:static TdApi\.ChatNotificationSettings copyOf)|(?:void applyForumTopicMute)))\s*\(.*?^  }',
    ui_source, re.S | re.M))
files['telegram/TdlibUi.java'] = '''package org.thunderdog.challegram.telegram;
    import org.drinkless.tdlib.TdApi;
    import org.thunderdog.challegram.navigation.ViewController;
    public class TdlibUi {
      private @interface Nullable {}
      private static final int MUTE_FOREVER=Integer.MAX_VALUE;
      private final Tdlib tdlib;
      public TdlibUi(Tdlib tdlib){this.tdlib=tdlib;}
      public void showForumTopicMuteOptions(ViewController<?> c,TdApi.ForumTopic t,Runnable after){}
''' + ui_methods + '\n}'
with tempfile.TemporaryDirectory() as tmp:
    temp = Path(tmp)
    folder = temp / package.replace('.', '/')
    for path, text in files.items():
        f = folder / path
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(text)
    callback = root / 'vkryl/core/src/main/java/me/vkryl/core/lambda/RunnableData.java'
    subprocess.run(['javac', '-cp', str(cp), '-d', tmp, str(source), str(permissions), str(callback),
                    *map(str, folder.rglob('*.java'))], check=True)
    subprocess.run(['java', '-cp', f'{tmp}:{cp}', package + '.ui.CheckForumTopicDispatch'], check=True)
print('PASS: exact pin, reorder, read, editor, batch rights, confirmation, deletion, General and bot requests')
