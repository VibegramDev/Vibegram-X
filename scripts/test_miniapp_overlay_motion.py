#!/usr/bin/env python3
"""Compile and exercise the production, Android-free Mini App transition math."""
from pathlib import Path
import os, subprocess, tempfile
root=Path(__file__).resolve().parents[1]
source=root/'app/src/main/java/org/thunderdog/challegram/webapp/WebAppTabMotion.java'
java='''
import org.thunderdog.challegram.webapp.WebAppTabMotion;
public final class MiniAppMotionTest {
  static int checks;
  static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
  static boolean near(float a,float b){return Math.abs(a-b)<.03f;}
  public static void main(String[] args){
    for(float height:new float[]{480,640,800,1024,2152})
    for(float top:new float[]{-300,0,24,120,400}){
      float bottom=height+24;
      float previous=bottom;
      for(int step=0;step<=100;step++){
        float p=step/100f,y=WebAppTabMotion.slideTop(top,bottom,p);
        check(y<=previous+.01f,"Entry must move up continuously");previous=y;
        if(step==0)check(near(y,bottom),"Entry starts below the window");
        if(step==100)check(near(y,top),"Entry ends at stack position");
        float other=WebAppTabMotion.slideTop(top,bottom,1f-p);
        check(other>=top-.01f&&other<=bottom+.01f,"Other cards exit downward during selection");
      }
      for(float width:new float[]{320,600,1080}){
        float initialLeft=24,initialRight=width-24,initialBottom=top+height*.75f;
        float lastWidth=initialRight-initialLeft,lastHeight=initialBottom-top;
        for(int step=0;step<=100;step++){
          float p=step/100f;
          float l=WebAppTabMotion.expandEdge(initialLeft,0,p),r=WebAppTabMotion.expandEdge(initialRight,width,p);
          float t=WebAppTabMotion.expandEdge(top,0,p),b=WebAppTabMotion.expandEdge(initialBottom,height,p);
          check(r-l>=lastWidth-.01f&&b-t>=lastHeight-.01f,"Selected card must grow, not only center");lastWidth=r-l;lastHeight=b-t;
          if(step==0)check(near(l,initialLeft)&&near(r,initialRight)&&near(t,top)&&near(b,initialBottom),"Selection starts at the tapped window");
          if(step==100)check(near(l,0)&&near(t,0)&&near(r,width)&&near(b,height),"Selection fills the window");
        }
      }
    }
    System.out.println("PASS "+checks+" bottom-slide and fullscreen-selection checks");
  }
}
'''
with tempfile.TemporaryDirectory(prefix='miniapp-motion-',dir=os.environ.get('TMPDIR')) as tmp:
 p=Path(tmp);(p/'MiniAppMotionTest.java').write_text(java)
 subprocess.run(['javac','-d',str(p),str(source),str(p/'MiniAppMotionTest.java')],check=True)
 subprocess.run(['java','-cp',str(p),'MiniAppMotionTest'],check=True)
