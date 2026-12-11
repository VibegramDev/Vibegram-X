#!/usr/bin/env python3
"""Compile the dependency-free production policy, not a Python copy of it."""
from pathlib import Path
import subprocess, tempfile
ROOT = Path(__file__).resolve().parents[1]
source = ROOT / 'app/src/main/java/org/thunderdog/challegram/webapp/WebAppButtonLayout.java'
assert source.exists(), 'Per-app dock/overflow and composer-circle policy is missing'
HARNESS = r'''
package org.thunderdog.challegram.webapp;
public final class MiniAppButtonLayoutTest {
  static int checks;
  static void eq(int got, int expected, String message) {
    checks++;
    if(got != expected) throw new AssertionError(message+": "+got+" != "+expected);
  }
  public static void main(String[] args) {
    for (int count=0;count<=5;count++) {
      for(int width=0;width<=1000;width++) {
        int expected=0;
        for(int slots=1;slots<=count;slots++) if(220+slots*(54+8)<=width) expected=slots;
        int slots=WebAppButtonLayout.dockSlots(count,width,220,54,8);
        eq(slots,expected,"dock capacity, count="+count+", width="+width);
        int individual=WebAppButtonLayout.individualCount(count,slots);
        int overflow=WebAppButtonLayout.overflowCount(count,slots);
        eq(individual,slots==count?count:Math.max(0,slots-1),"individual buttons");
        eq(overflow,slots==0?0:count-individual,"overflow excludes visible apps");
        if(slots>0) eq(individual+(overflow>0?1:0),slots,"slot accounting");
      }
      eq(WebAppButtonLayout.composerSpace(false,count,54,8),count==0?0:62,"phone composer");
      eq(WebAppButtonLayout.composerSpace(true,count,54,8),0,"no duplicate tablet circle");
    }
    eq(WebAppButtonLayout.dockSlots(1,282,220,54,8),1,"exact one-slot boundary");
    eq(WebAppButtonLayout.dockSlots(5,406,220,54,8),3,"two avatars and overflow");
    eq(WebAppButtonLayout.overflowCount(5,3),3,"hidden count is not total five");
    eq(WebAppButtonLayout.dockSlots(5,530,220,54,8),5,"all five fit");
    System.out.println("PASS "+checks+" production Mini App button layout checks");
  }
}
'''
with tempfile.TemporaryDirectory(prefix='miniapp-buttons-') as d:
    d=Path(d); h=d/'MiniAppButtonLayoutTest.java';h.write_text(HARNESS)
    subprocess.run(['javac','-d',str(d),str(source),str(h)],check=True)
    subprocess.run(['java','-cp',str(d),'org.thunderdog.challegram.webapp.MiniAppButtonLayoutTest'],check=True)
