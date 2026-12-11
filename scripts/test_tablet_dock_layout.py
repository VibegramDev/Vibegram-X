#!/usr/bin/env python3
"""JVM regression for a compact tablet dock beside Mini Apps.

The compatibility fallback permits running the same assertions on the pre-fix
revision and demonstrates the missing minimum-width constraint as an assertion,
not a javac error. Android geometry is checked by the separate instrumentation.
"""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
POLICY = ROOT / 'app/src/main/java/org/thunderdog/challegram/navigation/TabletLayoutPolicy.java'
JAVA = r'''
import org.thunderdog.challegram.navigation.TabletLayoutPolicy;
public final class TabletDockPolicyProbe {
  static int checks;
  static int resolve(int width, float density, int list, int rail, int minimum) throws Exception {
    try {
      return (Integer) TabletLayoutPolicy.class.getMethod("masterWidth", int.class, float.class,
        int.class, int.class, int.class).invoke(null, width, density, list, rail, minimum);
    } catch (NoSuchMethodException beforeFix) {
      return TabletLayoutPolicy.masterWidth(width, density, list, rail);
    }
  }
  static void check(boolean value, String message) {
    checks++;
    if (!value) throw new AssertionError(message);
  }
  public static void main(String[] args) throws Exception {
    for (float density : new float[]{1f, 2.4375f, 3f}) {
      int width = Math.round(850f * density);
      int list = TabletLayoutPolicy.chatListWidth(width, density, 850);
      // Same three 74dp items, 2dp ends, 56dp Mini Apps, 8dp gap, 12dp margins.
      int dock = Math.round(74f * density) * 3 + Math.round(2f * density) * 2;
      int group = dock + Math.round(56f * density) + Math.round(8f * density) + Math.round(12f * density) * 2;
      int master = resolve(width, density, list, 0, group);
      check(master >= group, "Tablet pane must fit the unscaled phone dock plus Mini Apps: " + master + " < " + group);
      check(master <= width - Math.round(360f * density), "Detail pane below its existing minimum");
      int rail = Math.round(72f * density);
      master = resolve(width, density, list, rail, group + rail);
      check(master - rail >= group, "Folder rail stole the dock's required width");
      int narrow = Math.round(700f * density);
      list = TabletLayoutPolicy.chatListWidth(narrow, density, 700);
      check(resolve(narrow, density, list, rail, group + rail) == 0, "Use single pane rather than clip the dock in a narrow split");
      int phoneList = TabletLayoutPolicy.chatListWidth(Math.round(1080f * density), density, 400);
      check(resolve(Math.round(1080f * density), density, phoneList, 0, group) == 0, "Landscape phone entered split");
      check(resolve(width, density, 0, rail, group + rail) == 0, "No chat list means no tablet master");
      for (int dp : new int[]{700, 850, 1200, 1800}) {
        width = Math.round(dp * density);
        list = TabletLayoutPolicy.chatListWidth(width, density, dp);
        check(resolve(width, density, list, rail, 0) == TabletLayoutPolicy.masterWidth(width, density, list, rail), "Existing policy changed without a dock minimum");
      }
    }
    System.out.println("PASS " + checks + " tablet dock width checks");
  }
}
'''

with tempfile.TemporaryDirectory(prefix='tablet-dock-') as tmp:
    tmp = Path(tmp)
    probe = tmp / 'TabletDockPolicyProbe.java'
    probe.write_text(JAVA)
    subprocess.run(['javac', '-d', str(tmp), str(POLICY), str(probe)], check=True)
    subprocess.run(['java', '-cp', str(tmp), 'TabletDockPolicyProbe'], check=True)
