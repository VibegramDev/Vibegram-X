#!/usr/bin/env python3
"""Run the production Stars paging methods with controlled TDLib replies and adapter rows."""
import argparse
from pathlib import Path
import subprocess
import tempfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--source-dir', type=Path, default=Path(__file__).resolve().parents[1] /
                    'app/src/main/java/org/thunderdog/challegram/stars')
root = parser.parse_args().source_dir
source = (root / 'StarsTransactions.java').read_text()
retry_method = 'retryPage' if 'public void retryPage (' in source else 'retryFirstPage'
section = source[source.index('  public static final class Section {'):source.rindex('\n}')]
for start, end in [('    /** Filter chips', '    private void setDirection')]:
    section = section[:section.index(start)] + '    private void updateTabs () {}\n' + section[section.index(end):]
java = '''
import java.util.*;
import java.util.function.*;
public class Check {
@interface Nullable {}
@interface NonNull {}
static class ViewPagerTopView {}
static class ViewController<T> { boolean destroyed; boolean isDestroyed() { return destroyed; } }
static class RecyclerView {
  static class OnScrollListener { public void onScrolled(RecyclerView v,int dx,int dy) {} }
  OnScrollListener scroll;
  void addOnScrollListener(OnScrollListener s) { scroll=s; }
  LinearLayoutManager getLayoutManager() { return new LinearLayoutManager(); }
}
static class LinearLayoutManager { int findLastVisibleItemPosition() { return 100; } }
static class SystemClock { static long uptimeMillis() { return 4000; } }
static class StringUtils { static boolean isEmpty(String value) { return value == null || value.isEmpty(); } }
static class UI {
  static void post(Runnable work) { work.run(); }
  static void showError(Object error) {}
}
static class TdApi {
  static class MessageSender {}
  static class StarAmount {}
  static class StarTransaction { String id="txn"; }
  static class TransactionDirection {}
  static class TransactionDirectionIncoming extends TransactionDirection {}
  static class TransactionDirectionOutgoing extends TransactionDirection {}
  record GetStarTransactions(MessageSender sender, String value, TransactionDirection direction, String offset, int limit) {}
}
static class Tdlib {
  final List<TdApi.GetStarTransactions> requests = new ArrayList<>();
  final List<BiConsumer<Result,Object>> replies = new ArrayList<>();
  void send(TdApi.GetStarTransactions request,BiConsumer<Result,Object> cb) { requests.add(request); replies.add(cb); }
  void error(int i) { replies.get(i).accept(null, new Object()); }
  void success(int i,String offset,TdApi.StarTransaction... transactions) { replies.get(i).accept(new Result(offset,transactions),null); }
}
static class Result {
  Result(String nextOffset,TdApi.StarTransaction[] transactions) { this.nextOffset=nextOffset; this.transactions=transactions; }
  String nextOffset; TdApi.StarTransaction[] transactions; TdApi.StarAmount starAmount;
}
static class R {
 static class id { static final int btn_vgStarsTabs=1,btn_vgStarsProgress=2,btn_vgStarsListTop=3,btn_vgStarsListBottom=4,
  btn_vgStarsEmpty=5,btn_vgStarsTransaction=6,btn_vgStarsRetry=7,btn_vgStarsLoadError=8; }
 static class string { static final int vg_StarsTransactions=1,vg_StarsTransactionsEmpty=2,vg_StarsTransactionsLoadError=3,vg_StarsTransactionsRetry=4; }
}
static class M3ButtonView { static final int STYLE_TONAL=1; }
static class ListItem {
  static final int TYPE_HEADER=1,TYPE_CUSTOM=2,TYPE_PROGRESS=3,TYPE_SHADOW_TOP=4,TYPE_SEPARATOR=5,
    TYPE_SHADOW_BOTTOM=6,TYPE_DESCRIPTION_CENTERED=7,TYPE_M3_BUTTON=8;
  int type,id,text;
  ListItem(int t) { this(t,0); }
  ListItem(int t,int i) { this(t,i,0,0); }
  ListItem(int t,int i,int icon,int s) { type=t; id=i; text=s; }
  ListItem setData(Object ignored) { return this; }
  ListItem setIntValue(int ignored) { return this; }
}
static class SettingsAdapter {
  final List<ListItem> items=new ArrayList<>();
  List<ListItem> getItems() { return items; }
  int getItemCount() { return items.size(); }
  int indexOfViewById(int id) { for (int i=0;i<items.size();i++) if(items.get(i).id==id) return i; return -1; }
  void addItems(int i,ListItem... add) { items.addAll(i, Arrays.asList(add)); }
  void removeItem(int i) { items.remove(i); }
  void removeRange(int i,int n) { items.subList(i,i+n).clear(); }
}
interface Balance { void runWithData(TdApi.StarAmount amount); }
static final int PAGE_SIZE=30, VIEW_TABS=1, LIST_TYPE_TRANSACTION=9;
static void check(boolean good,String msg) { if(!good) throw new AssertionError(msg); }
public static void main(String[] args) {
  var owner = new TdApi.MessageSender(); var context=new ViewController<>(); var td = new Tdlib();
  var section=new Section(context,td,owner); var adapter=new SettingsAdapter(); var rv=new RecyclerView();
  section.addItems(adapter.items); section.attach(adapter,rv);
  section.setDirection(2); td.error(0);
  check(adapter.indexOfViewById(R.id.btn_vgStarsProgress)>=0,"stale error cannot replace current spinner");
  td.error(1);
  check(adapter.indexOfViewById(R.id.btn_vgStarsLoadError)>=0 && adapter.indexOfViewById(R.id.btn_vgStarsRetry)>=0,
    "first-page error must present its own message and an explicit retry");
  check(adapter.indexOfViewById(R.id.btn_vgStarsEmpty)<0,"error is not empty history");
  rv.scroll.onScrolled(rv,0,30); section.refresh();
  check(td.requests.size()==2,"scroll and live refresh must not consume explicit retry");
  retry(section); retry(section);
  check(td.requests.size()==3 && td.requests.get(2).offset().isEmpty() && td.requests.get(2).direction() instanceof TdApi.TransactionDirectionOutgoing,
    "retry exactly once from first cursor of active filter");
  td.error(2); retry(section); td.success(3,"next",new TdApi.StarTransaction());
  check(adapter.indexOfViewById(R.id.btn_vgStarsRetry)<0 && adapter.indexOfViewById(R.id.btn_vgStarsTransaction)>=0,"retry recovers history");
  rv.scroll.onScrolled(rv,0,30); td.error(4);
  check(adapter.indexOfViewById(R.id.btn_vgStarsTransaction)>=0,"later error preserves history");
  check(adapter.indexOfViewById(R.id.btn_vgStarsLoadError)>=0 && adapter.indexOfViewById(R.id.btn_vgStarsRetry)>=0,
    "later page must have a retry even when a short list cannot scroll");
  rv.scroll.onScrolled(rv,0,0);
  check(td.requests.size()==5,"layout without scrolling must not spend the retry");
  retry(section); retry(section);
  check(td.requests.size()==6 && td.requests.get(5).offset().equals("next") && td.requests.get(5).direction() instanceof TdApi.TransactionDirectionOutgoing,
    "retry exactly once with the failed cursor and active filter");
  check(adapter.indexOfViewById(R.id.btn_vgStarsTransaction)>=0 && adapter.indexOfViewById(R.id.btn_vgStarsProgress)>=0 && adapter.indexOfViewById(R.id.btn_vgStarsRetry)<0,
    "retry keeps cached rows and replaces the error with progress");
  td.error(5); retry(section);
  check(td.requests.size()==7 && td.requests.get(6).offset().equals("next"),"repeated failure does not advance the cursor");
  td.success(6,"",new TdApi.StarTransaction());
  check(adapter.items.stream().filter(i -> i.id==R.id.btn_vgStarsTransaction).count()==2 &&
    adapter.indexOfViewById(R.id.btn_vgStarsProgress)<0,"page retry appends instead of reloading");
  section.setDirection(0); td.success(7,"");
  check(adapter.indexOfViewById(R.id.btn_vgStarsEmpty)>=0,"successful empty page remains distinct");
  System.out.println("PASS Stars paging: stale callbacks, first and later error/retry, filter and empty history");
}
static void retry(Section s) {
  s.RETRY_PAGE();
}
'''.replace('RETRY_PAGE', retry_method) + section.replace('me.vkryl.core.lambda.RunnableData<TdApi.StarAmount>', 'Balance') + '\n}'
with tempfile.TemporaryDirectory() as d:
    path = Path(d) / 'Check.java'
    path.write_text(java)
    subprocess.run(['java', str(path)], check=True)
for name in ('StarsController', 'BotStarsController'):
    assert f'transactions.{retry_method}()' in (root / f'{name}.java').read_text(), name
