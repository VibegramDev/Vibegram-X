#!/usr/bin/env python3
"""Run tablet pane teardown methods without a display; no assertion about process PSS."""
from pathlib import Path
import re
import subprocess
import tempfile

source = (Path(__file__).resolve().parents[1] /
          'app/src/main/java/org/thunderdog/challegram/navigation/TabletNavigationLayout.java').read_text()


def method(name):
    found = re.search(r'^  (?:private )?void ' + name + r' \(\) \{\n.*?^  \}', source, re.M | re.S)
    assert found, name
    return found[0]


fixture = '''
public final class TabletSnapshotLifetime {
  static class Node {
    Node getValue() { return this; }
    void removeView(Node view) {}
    void detachControllerTitle(Node controller) {}
    void removeDestroyListener(Node node) {}
    void performDestroy() {}
    void setAlpha(float value) {}
    void setScaleX(float value) {}
    void setScaleY(float value) {}
  }
  static class Views {
    static void setLayerType(Node view, int type) {}
  }
  static class ValueAnimator {
    boolean cancelled;
    void cancel() { cancelled = true; }
  }
  static final int LAYER_TYPE_NONE = 0;
  Node main = new Node(), master = new Node(), masterHeader = new Node();
  Node folderRail, paneContent = new Node(), paneHeader = new Node();
  Object paneGhostBuffer = new Object(), paneGhost = paneGhostBuffer;
  ValueAnimator paneAnimator = new ValueAnimator();
  float paneGhostAlpha = 1;
  int listWidth = 900;
  TabletSnapshotLifetime navigation = this;
  void cancelDetailAnimation() {}
  void clearSection() {}
  void leaveTransformModes(Node header, Node owner) {}
  void removeView(Node view) {}
  void updateTabletSelection() {}
  void invalidate() {}

  public static void main(String[] args) {
    TabletSnapshotLifetime split = new TabletSnapshotLifetime();
    Object reusable = split.paneGhostBuffer;
    split.cancelPaneAnimation();
    if (split.paneGhost != null || split.paneGhostBuffer != reusable)
      throw new AssertionError("ordinary section transitions must keep reusing the buffer in split mode");
    split.paneGhost = reusable;
    ValueAnimator active = split.paneAnimator = new ValueAnimator();
    split.clearMain();
    if (!active.cancelled || split.paneGhost != null || split.main != null || split.listWidth != 0)
      throw new AssertionError("leaving split mode must cancel its animation and remove the master");
    if (split.paneGhostBuffer != null)
      throw new AssertionError("leaving split mode still retains the unused snapshot allocation");
    split.clearMain();
  }
'''
with tempfile.TemporaryDirectory() as tmp:
    java = Path(tmp) / 'TabletSnapshotLifetime.java'
    java.write_text(fixture + '\n'.join(map(method, ('cancelPaneAnimation', 'resetPane', 'clearMain'))) + '\n}\n')
    subprocess.run(['javac', str(java)], check=True)
    subprocess.run(['java', '-cp', tmp, java.stem], check=True)
print('PASS: tablet teardown releases the snapshot, in-pane transition cancellation keeps reuse')