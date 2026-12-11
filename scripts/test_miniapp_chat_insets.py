#!/usr/bin/env python3
"""Exercise production bottom-inset dispatch, independently of Android UI."""
from pathlib import Path
import subprocess,tempfile,os
root=Path(__file__).resolve().parents[1]
nav=(root/'app/src/main/java/org/thunderdog/challegram/navigation/NavigationController.java').read_text()
a=nav.index('  public void applyBottomInset (');b=nav.index('\n  private void setBottomInset',a)
dispatch=nav.index('  public void dispatchSystemInsets (',b)
method=nav[a:b]+nav[dispatch:nav.index('\n  }',dispatch)+4]
harness=r'''
class MiniAppInsetsTest {
 static class View {}
 static class Tdlib {int id(){return 0;}}
 static class ViewController<T> {int ime,normal;boolean force;Tdlib tdlib(){return new Tdlib();}boolean supportsBottomInset(){return true;}boolean isTopLevelDestination(){return false;}View getValue(){return new View();}void setBottomInset(int i,int n){ime=i;normal=n;}boolean isInForceTouchMode(){return force;}}
 static class MessagesController extends ViewController<Object> {}
 static class MainController extends ViewController<Object> {int getTabletSectionNavigationInset(){return 80;}}
 static class Layout {MainController getMain(){return new MainController();}}
 static class Rect {int left,top,right,bottom;Rect(int b){bottom=b;}}
 static class ViewGroup {static class MarginLayoutParams {}}
 void setBottomInset(int ime,int normal){bottomInset=ime;bottomInsetWithoutIme=normal;}
 static class Views {static void setMargins(Object p,int a,int b,int c,int d){}static void setPaddingBottom(Object o,int i){}}
 static class Host {int getSectionNavigationInset(){return 80;}}
 static class WebAppTabs {static int count;static int getStripHeight(int id){return count==0?0:68+(count>1?8:0);}}
 boolean split;int bottomInset,bottomInsetWithoutIme;Layout tabletLayout=new Layout();Host persistentBarHost;
 boolean isTabletSplit(){return split;}boolean isTabletMaster(Object o){return split&&o instanceof MainController;}boolean isTabletSection(Object o){return false;}
 METHOD
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 public static void main(String[] args) {
  int cases=0;
  for(boolean tablet:new boolean[]{false,true})for(int count:new int[]{0,1,3})for(int keyboard:new int[]{24,350})for(boolean force:new boolean[]{false,true}) {
   MiniAppInsetsTest n=new MiniAppInsetsTest();n.split=tablet;WebAppTabs.count=count;
   n.dispatchSystemInsets(new View(),new ViewGroup.MarginLayoutParams(),new Rect(0),new Rect(keyboard),new Rect(24));
   MessagesController chat=new MessagesController();chat.force=force;n.applyBottomInset(chat);
   check(chat.ime==keyboard&&chat.normal==24,"composer circle must not add vertical Mini App inset: tablet="+tablet+", count="+count+", force="+force+", actual="+chat.ime+"/"+chat.normal);
   MainController main=new MainController();n.applyBottomInset(main);
   check(main.normal==24,"composer circle moved the dock");
   cases++;
  }
  System.out.println("PASS "+cases+" production phone/tablet/IME Mini App insets");
 }
}
'''.replace(' METHOD',method)
with tempfile.TemporaryDirectory(prefix='miniapp-insets-',dir=os.environ.get('TMPDIR')) as tmp:
 p=Path(tmp);(p/'MiniAppInsetsTest.java').write_text(harness)
 subprocess.run(['javac',str(p/'MiniAppInsetsTest.java')],check=True)
 subprocess.run(['java','-cp',str(p),'MiniAppInsetsTest'],check=True)
