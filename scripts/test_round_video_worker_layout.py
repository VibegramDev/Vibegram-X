#!/usr/bin/env python3
"""Replay the worker-thread geometry read that crashed the TDLib message loader."""
from pathlib import Path
import re
import subprocess
import tempfile

BASE = Path(__file__).resolve().parents[1] / 'app/src/main/java/org/thunderdog/challegram'


def method(path, signature):
    text = (BASE / path).read_text()
    start = text.index(signature)
    end = text.index('\n  }', start) + len('\n  }')
    return text[start:end]


widget = 'widget/CollapseListView.java'
field = re.search(r'^  private (?:volatile )?int (?:lastHeight|totalVisualHeight);$', (BASE / widget).read_text(), re.M)
assert field is not None, 'missing height snapshot field in the production widget'
source = '''import java.util.*;
public class Probe {
  private static final Thread main = Thread.currentThread();
  private interface TotalHeightChangeListener { void onTotalHeightChanged(Probe list); }
  private TotalHeightChangeListener heightChangeListener;
  static class Item { boolean allowCollapse() { return true; } }
  static class Visibility { float factor = 1; float getFactor() { return factor; } float getFloatValue() { return factor; } }
  static class View {
    static final int VISIBLE=0, GONE=8;
    int visibility;
    static void uiOnly() {
      if (Thread.currentThread() != main) throw new AssertionError("worker used the UI");
    }
    int getVisibility() { return visibility; }
    void setVisibility(int v) { uiOnly(); visibility=v; }
    void setTranslationY(float y) { uiOnly(); }
    void setAlpha(float a) { uiOnly(); }
    int getMeasuredHeight() { return 400; }
    int getPaddingBottom() { return 30; }
    Object getWindowToken() { return this; }
  }
  static class Entry {
    final int height=33;
    final Item item=new Item();
    final Visibility isVisible=new Visibility();
    final View view=new View(), shadowView=new View();
  }
  private final List<Entry> entries=List.of(new Entry(),new Entry());
  private final Visibility globalVisibility=new Visibility();
  private final View messagesView=new View();
  private static class HeaderView { static int getPlayerSize() { return 10; } }
  private static class UI { static boolean inUiThread() { return Thread.currentThread()==main; } }
  int notifications;
  int geometryReads;
  public int getTopOffset() { return getTotalVisualHeight(); }
  public int getFloatingComposerTop(View view) { View.uiOnly(); geometryReads++; return 300; }
  ''' + field.group() + '\n  ' + method(widget, 'private void updatePositions ()') + '\n  ' \
    + method(widget, 'public int getTotalVisualHeight ()') + '\n  ' \
    + method(widget, 'private void notifyTotalHeightChanged (int height)') + '\n  ' \
    + method('ui/MessagesController.java', 'public int getExpandedRoundMaxHeight ()') + '''
  public static void main(String[] args) throws Exception {
    Probe bar=new Probe();
    bar.globalVisibility.factor=0;
    bar.heightChangeListener=p-> {
      if (Thread.currentThread()!=main) throw new AssertionError("worker height read fired the UI callback");
      p.notifications++;
    };
    if (bar.getTotalVisualHeight()!=0) throw new AssertionError("initial height");
    // Actual positions sum to 33px; truncating each of 16.5px separately gives 32px.
    bar.globalVisibility.factor=.5f;
    bar.updatePositions();
    Thread loader = new Thread(() -> {
      if (bar.getTotalVisualHeight()!=33) throw new AssertionError("read must equal rendered height");
      if (bar.getExpandedRoundMaxHeight()!=-1) throw new AssertionError("worker must not read the composer geometry");
    }, "TDLib fixture worker");
    Throwable[] error={null};
    loader.setUncaughtExceptionHandler((thread,failure)->error[0]=failure);
    loader.start(); loader.join();
    if(error[0]!=null) throw new AssertionError("round preload without UI access",error[0]);
    if(bar.notifications!=1 || bar.geometryReads!=0) throw new AssertionError("worker read mutated UI state");
    if(bar.getExpandedRoundMaxHeight()!=257 || bar.geometryReads!=1 || bar.notifications!=1)
      throw new AssertionError("UI expansion must still honour the current top bar, player and composer");
    bar.globalVisibility.factor=0;
    bar.updatePositions();
    if(bar.getTotalVisualHeight()!=0 || bar.notifications!=2) throw new AssertionError("UI collapse was not published");
    System.out.println("PASS: round preload worker is read-only; UI layout and height callbacks preserved");
  }
}
'''
with tempfile.TemporaryDirectory() as scratch:
    path = Path(scratch)/'Probe.java'
    path.write_text(source)
    subprocess.run(['java', str(path)], check=True, timeout=30)
