#!/usr/bin/env python3
"""Exercise the actual blocked-list page callback and adapter row identity on the JVM."""
from pathlib import Path
import subprocess
import sys
import tempfile


CONTROLLER = Path('app/src/main/java/org/thunderdog/challegram/ui/SettingsBlockedController.java')


def method(source: str, start: str, end: str) -> str:
    a = source.index(start)
    return source[a:source.index(end, a)]


def main():
    text = Path(sys.argv[1]).read_text() if len(sys.argv) > 1 else (Path(__file__).resolve().parents[1] / CONTROLLER).read_text()
    production = '\n'.join((
        method(text, '  private void loadMore ()', '\n  @Override\n  public void onResult'),
        method(text, '  public void onResult (', '\n  private static TGUser parseSender'),
        method(text, '  private void addSenders (', '\n  @Override\n  public void onUserUpdated'),
    ))
    source = r'''
import java.util.*;

public final class BlockedListPageProbe {
  static final class TdApi {
    abstract static class Object { abstract int getConstructor(); }
    static final class Error extends Object { int getConstructor() { return 0; } }
    static final class MessageSenders extends Object {
      static final int CONSTRUCTOR = 1;
      final int totalCount;
      final MessageSender[] senders;
      MessageSenders(int count, MessageSender... senders) { this.totalCount = count; this.senders = senders; }
      int getConstructor() { return CONSTRUCTOR; }
    }
    static final class MessageSender {
      final long chatId, userId;
      MessageSender(long chatId, long userId) { this.chatId = chatId; this.userId = userId; }
    }
    static final class GetBlockedMessageSenders {
      final int offset;
      GetBlockedMessageSenders(Object list, int offset, int limit) { this.offset = offset; }
    }
  }
  static final class TGUser {
    final TdApi.MessageSender sender;
    TGUser(TdApi.MessageSender sender) { this.sender = sender; }
    long getChatId() { return sender.chatId; }
    long getUserId() { return sender.userId; }
  }
  static final class ListItem {
    static final int TYPE_USER = 1;
    long id;
    ListItem(int type, int viewId, int icon, int label) {}
    ListItem setLongId(long id) { this.id = id; return this; }
  }
  static final class R { static final class id { static final int user = 1; } }
  static final class ArrayUtils { static void ensureCapacity(List<ListItem> items, int n) {} }
  static final class Adapter {
    final List<ListItem> items = new ArrayList<>();
    int notified;
    List<ListItem> getItems() { return items; }
    void notifyItemRangeInserted(int first, int count) { notified += count; }
  }
  final class FakeTdlib {
    final Deque<Runnable> uiQueue = new ArrayDeque<>();
    final List<Integer> requests = new ArrayList<>();
    FakeTdlib client() { return this; }
    FakeTdlib ui() { return this; }
    void send(TdApi.GetBlockedMessageSenders request, BlockedListPageProbe receiver) { requests.add(request.offset); }
    void post(Runnable action) { uiQueue.add(action); }
    void drain() { while (!uiQueue.isEmpty()) uiQueue.removeFirst().run(); }
  }
  final FakeTdlib tdlib = new FakeTdlib();
  final Adapter adapter = new Adapter();
  final ArrayList<TGUser> senders = new ArrayList<>();
  int loadOffset = 20;
  boolean canLoadMore = true;
  boolean isLoadingMore;
  boolean destroyed;
  boolean isDestroyed() { return destroyed; }
  TdApi.Object getArgumentsStrict() { return null; }
  void runOnUiThreadOptional(Runnable action) { tdlib.ui().post(() -> { if (!isDestroyed()) action.run(); }); }
  static TGUser parseSender(FakeTdlib tdlib, TdApi.MessageSender sender, ArrayList<TGUser> senders) { return new TGUser(sender); }
  int indexOfSender(long id) {
    for (int i = 0; i < senders.size(); i++) if (senders.get(i).getChatId() == id) return i;
    return -1;
  }
  static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }

  public static void main(String[] args) {
    BlockedListPageProbe p = new BlockedListPageProbe();
    switch (args[0]) {
      case "retry":
        p.loadMore();
        p.loadMore();
        require(p.tdlib.requests.equals(List.of(20)), "two requests for one in-flight page");
        p.onResult(new TdApi.Error());
        p.tdlib.drain();
        p.loadMore();
        require(p.tdlib.requests.equals(List.of(20, 20)), "a failed page cannot be retried at the same offset");
        require(p.senders.isEmpty() && p.adapter.notified == 0, "error modified displayed rows");
        break;
      case "empty":
        p.loadMore();
        p.onResult(new TdApi.MessageSenders(50));
        p.tdlib.drain();
        require(!p.isLoadingMore && !p.canLoadMore, "empty successful page leaves the load latch stuck");
        p.loadMore();
        require(p.tdlib.requests.equals(List.of(20)) && p.adapter.notified == 0, "empty success did not end pagination");
        break;
      case "append":
        var prior = new TdApi.MessageSender(17L, 17L);
        p.senders.add(new TGUser(prior));
        p.adapter.items.add(new ListItem(ListItem.TYPE_USER, R.id.user, 0, 0).setLongId(17L));
        p.loadMore();
        p.onResult(new TdApi.MessageSenders(100, prior, new TdApi.MessageSender(-1000000000017L, 0L)));
        p.tdlib.drain();
        require(p.senders.size() == 2 && p.adapter.notified == 1, "duplicate logical sender appended");
        p.loadMore();
        require(p.tdlib.requests.equals(List.of(20, 22)), "offset did not count both raw results");
        require(p.adapter.items.get(1).id == p.senders.get(1).getChatId(), "paginated blocked chat has a different ID from its model row");
        break;
      case "destroyed":
        p.loadMore();
        p.onResult(new TdApi.MessageSenders(50, new TdApi.MessageSender(25L, 25L)));
        p.destroyed = true;
        p.tdlib.drain();
        require(p.senders.isEmpty() && p.adapter.notified == 0 && p.loadOffset == 20, "destroyed controller accepted late page");
        break;
      default: throw new AssertionError("unknown case");
    }
    System.out.println("PASS: " + args[0]);
  }
''' + production + '\n}\n'
    result = 0
    with tempfile.TemporaryDirectory(prefix='vg-blocked-list-') as folder:
        path = Path(folder) / 'BlockedListPageProbe.java'
        path.write_text(source)
        subprocess.run(['javac', str(path)], check=True)
        for case in ('retry', 'empty', 'append', 'destroyed'):
            run = subprocess.run(['java', '-cp', folder, 'BlockedListPageProbe', case])
            result |= int(run.returncode != 0)
    return result


if __name__ == '__main__':
    sys.exit(main())
