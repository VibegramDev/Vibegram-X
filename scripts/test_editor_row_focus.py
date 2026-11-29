#!/usr/bin/env python3
"""Exercise the production row-to-editor lookup with a minimal RecyclerView fixture."""
from pathlib import Path
import re
import subprocess
import tempfile

SRC = Path(__file__).resolve().parents[1] / 'app/src/main/java/org/thunderdog/challegram/ui'


def method(source, name):
    match = re.search(r'(?m)^  (?:public |private )[^\n]+\b' + name + r' \([^\n]*\) \{', source)
    if not match:
        return None
    start = match.end() - 1
    depth = 0
    for index in range(start, len(source)):
        if source[index] == '{':
            depth += 1
        elif source[index] == '}':
            depth -= 1
            if depth == 0:
                return source[match.start():index+1]
    raise AssertionError('unterminated method: ' + name)


adapter = (SRC / 'SettingsAdapter.java').read_text()
checklist = (SRC / 'CreateChecklistController.java').read_text()
poll = (SRC / 'CreatePollController.java').read_text()
lookup = method(adapter, 'findAttachedEditTextGroup')
focus = method(adapter, 'focusEditText')
if lookup and focus:
    assert not method(checklist, 'requestFocus') and not method(poll, 'requestFocus'), 'controllers still implement focus independently'
    assert 'adapter.findAttachedEditTextGroup(getRecyclerView(), emojiTargetItem)' in checklist, 'emoji uses a separate row lookup'
    for source, expected in ((checklist, 5), (poll, 4)):
        assert source.count('adapter.focusEditText(getRecyclerView(), ') == expected, 'lost an editor focus call site'
    production = f'''
      static class Adapter {{
        ListItem item;
        int indexOfView(ListItem x) {{ return x == item ? 0 : RecyclerView.NO_POSITION; }}
        {lookup}
        {focus}
      }}
      void apply(ListItem item) {{ adapter.focusEditText(recycler, item); }}
    '''
else:
    old = method(checklist, 'requestFocus')
    assert old and method(poll, 'requestFocus'), 'no production focus code to run'
    production = f'''
      static class Adapter {{
        ListItem item;
        int indexOfView(ListItem x) {{ return x == item ? 0 : RecyclerView.NO_POSITION; }}
      }}
      {old}
      void apply(ListItem item) {{ requestFocus(item); }}
    '''

fixture = '''
public class EditorFocusTest {
  @interface Nullable {}
  static class ListItem {}
  static class View {
    Object tag;
    Object getTag() { return tag; }
  }
  static class ViewGroup extends View {
    View child;
    View getChildAt(int idx) { return child; }
  }
  static class MaterialEditTextGroup extends View {
    View field = new View();
    View getEditText() { return field; }
  }
  static class Keyboard {
    static View last;
    static void show(View input) { last = input; }
  }
  static class RecyclerView {
    static final int NO_POSITION = -1;
    static class ViewHolder {
      final View itemView;
      ViewHolder(View row) { itemView = row; }
    }
    static class LayoutManager {
      View row;
      View findViewByPosition(int pos) { return pos == 0 ? row : null; }
    }
    LayoutManager manager = new LayoutManager();
    Adapter adapter;
    LayoutManager getLayoutManager() { return manager; }
    Adapter getAdapter() { return adapter; }
    ViewHolder findViewHolderForAdapterPosition(int pos) {
      View row = manager == null ? null : manager.findViewByPosition(pos);
      return row == null ? null : new ViewHolder(row);
    }
  }
  final RecyclerView recycler = new RecyclerView();
  final Adapter adapter = new Adapter();
  RecyclerView getRecyclerView() { return recycler; }
  static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
  // PRODUCTION
  void run() {
    ListItem item = new ListItem();
    adapter.item = item;
    recycler.adapter = adapter;
    ViewGroup row = new ViewGroup();
    row.tag = item;
    MaterialEditTextGroup group = new MaterialEditTextGroup();
    row.child = group;
    recycler.manager.row = row;
    apply(item);
    check(Keyboard.last == group.field, "attached editor was not focused");
    row.tag = new ListItem();
    Keyboard.last = null;
    apply(item);
    check(Keyboard.last == null, "focused a recycled row bound to a different item");
    row.tag = item;
    recycler.adapter = new Adapter();
    apply(item);
    check(Keyboard.last == null, "a row owned by another adapter was focused");
    recycler.adapter = adapter;
    row.child = new View();
    apply(item);
    check(Keyboard.last == null, "non-editor row was focused");
    row.child = null;
    apply(item);
    check(Keyboard.last == null, "childless row was focused");
    apply(new ListItem());
    check(Keyboard.last == null, "absent item was focused");
    recycler.manager.row = null;
    apply(item);
    check(Keyboard.last == null, "unattached row was focused");
    recycler.manager = null;
    apply(item);
    check(Keyboard.last == null, "unlaid-out list was focused");
    System.out.println("PASS: shared editor lookup focuses only the exact attached edit field");
  }
  public static void main(String[] args) { new EditorFocusTest().run(); }
}
'''.replace('// PRODUCTION', production)
with tempfile.TemporaryDirectory(prefix='editor-focus-') as path:
    java = Path(path) / 'EditorFocusTest.java'
    java.write_text(fixture)
    subprocess.run(['javac', '-d', path, str(java)], check=True)
    subprocess.run(['java', '-cp', path, 'EditorFocusTest'], check=True)
