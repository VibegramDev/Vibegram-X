#!/usr/bin/env python3
"""Compile both production restore paths; neither may change the caller chat."""
from pathlib import Path
import subprocess, tempfile, os
root=Path(__file__).resolve().parents[1]
source=(root/'app/src/main/java/org/thunderdog/challegram/webapp/WebAppController.java').read_text()
start=source.index('  public void restoreFromTab () {')
overload=source.index('  public void restoreFromTab (boolean animated) {',start)
end=source.index('\n  @Override',overload)
method=source[start:end].replace('  @Override\n','').replace('WebAppController', 'RestoreContextTest')
harness=r'''
import java.util.*;
class RestoreContextTest {
 static class View {static final int VISIBLE=0;}
 static class ViewController<T> {}
 static class MessagesController extends ViewController<Object> {long id;MessagesController(long id){this.id=id;}long getChatId(){return id;}}
 static class Navigation {ViewController<?> current;ViewController<?> getCurrentStackItem(){return current;}}
 static class Context {Navigation nav=new Navigation();Navigation navigation(){return nav;}void letsRememberAboutThisWindow(Object p){}}
 static class Args {boolean needsContext;long botUserId=7;}
 static class ChatId {static long fromUserId(long x){return x;}}
 static class WebAppTabs {static int removes;static void remove(Object o){removes++;}}
 static class Sheet {boolean isPaneSheet;List<Runnable> posted=new ArrayList<>();void postDelayed(Runnable r,long d){posted.add(r);}void flush(){for(Runnable r:new ArrayList<>(posted))r.run();posted.clear();}}
 static class Popup {boolean shown;void setVisibility(int v){shown=v==View.VISIBLE;}}
 static class Bridge {boolean visible;void onVisibilityChanged(boolean v){visible=v;}}
 static class WebView {void onResume(){}}
 static class Tdlib {Context ctx;Tdlib(Context c){ctx=c;}Tdlib ui(){return this;}void openPrivateChat(Object c,long id,Object o){ctx.nav.current=new MessagesController(id);}}
 static class Animator {boolean animating;void cancel(){animating=false;}void setValue(boolean b,boolean animated){animating=animated;}}
 static final List<RestoreContextTest> openControllers=new ArrayList<>();
 Object nativeScreen;
 void minimize(boolean animated){ if(!isClosing && !isMinimized){isMinimized=true;popupLayout.shown=false;} }
 static final long CONTEXT_OPEN_DELAY=220;
 static final int POSITION_FULLSCREEN=2;
 boolean isMinimized=true,isClosing,isOrientationLocked,isFullscreen;
 float sheetTop,hiddenTop=900,fromTop,toTop;int restingPosition,targetPosition;
 ViewController<?> paneScreen;
 Context ctx=new Context();Args args=new Args();Tdlib tdlib=new Tdlib(ctx);
 Popup popupLayout=new Popup();Bridge bridge=new Bridge();Sheet sheetLayout=new Sheet();WebView webView=new WebView();
 Animator positionAnimator=new Animator(),headerAnimator=new Animator();
 Context context(){return ctx;}Args getArgumentsStrict(){return args;}
 void setOrientationLockFlag(boolean b){}void applyPosition(){}void animatePosition(int p){positionAnimator.animating=true;}
 float getPositionTop(int p){return p==POSITION_FULLSCREEN?0:42;}
 void updateHeaderAppearance(){}void onPositionAnimationFinished(){}boolean isDestroyed(){return false;}
 METHOD
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 public static void main(String[] args){
  int count=0;
  for(boolean animated:new boolean[]{false,true})for(boolean needs:new boolean[]{false,true})for(boolean locked:new boolean[]{false,true}){
   RestoreContextTest c=new RestoreContextTest();c.args.needsContext=needs;c.isOrientationLocked=locked;c.positionAnimator.animating=true;
   MessagesController host=new MessagesController(991);c.ctx.nav.current=host;
   c.restoreFromTab(animated);c.sheetLayout.flush();
   check(c.ctx.nav.current==host,"restore navigated from caller chat to bot");check(c.paneScreen==host,"paneScreen must follow current caller");
   check(c.popupLayout.shown&&c.bridge.visible&&!c.isMinimized,"sheet not resumed");
   check(c.positionAnimator.animating==animated,"Overview must not start a second entrance");
   if(!animated)check(c.sheetTop==42&&c.fromTop==42&&c.toTop==42&&!c.headerAnimator.animating,"Handoff geometry/header not settled");
   c.isMinimized=true;c.restoreFromTab(animated);c.sheetLayout.flush();check(c.ctx.nav.current==host,"second minimize/restore changed caller");count++;
  }
  for(boolean animated:new boolean[]{false,true}){
   RestoreContextTest c=new RestoreContextTest();c.isClosing=true;c.restoreFromTab(animated);check(!c.popupLayout.shown,"closing sheet reopened");
   c=new RestoreContextTest();c.isMinimized=false;c.restoreFromTab(animated);check(!c.popupLayout.shown,"non-minimized sheet reopened");count+=2;
  }
  RestoreContextTest c=new RestoreContextTest();c.restoreFromTab();check(c.positionAnimator.animating,"Direct dock button lost ordinary entrance");count++;
  RestoreContextTest a=new RestoreContextTest(), b=new RestoreContextTest(), unrelated=new RestoreContextTest();
  b.ctx=a.ctx;b.tdlib=a.tdlib;b.isMinimized=false;b.sheetLayout.isPaneSheet=true;b.popupLayout.shown=true;
  unrelated.isMinimized=false;unrelated.sheetLayout.isPaneSheet=true;
  openControllers.addAll(Arrays.asList(a,b,unrelated));a.restoreFromTab(false);
  check(b.isMinimized && !b.popupLayout.shown && a.popupLayout.shown && !unrelated.isMinimized,"wrong pane after switch");count++;
  System.out.println("PASS "+count+" production Mini App caller-context and animation-handoff cases");
 }
}
'''.replace(' METHOD',method)
with tempfile.TemporaryDirectory(prefix='miniapp-context-',dir=os.environ.get('TMPDIR')) as tmp:
 p=Path(tmp);(p/'RestoreContextTest.java').write_text(harness)
 subprocess.run(['javac',str(p/'RestoreContextTest.java')],check=True)
 subprocess.run(['java','-cp',str(p),'RestoreContextTest'],check=True)
