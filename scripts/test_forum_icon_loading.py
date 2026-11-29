#!/usr/bin/env python3
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/org/thunderdog/challegram'


class ForumIconLoadingTest(unittest.TestCase):
    def test_inflight_emoji_requested_again_after_tdlib_restart(self):
        with tempfile.TemporaryDirectory() as work:
            dest = Path(work)
            stubs = {
                'org.drinkless.tdlib.TdApi': '''public class TdApi {
                  public static class Object { }
                  public static class Error extends Object { public final int code; public Error(int c, String s) { code=c; } }
                  public static class Sticker extends Object { public final long id; public final int format=0; public Sticker(long id) { this.id=id; } }
                  public static class Stickers extends Object { public final Sticker[] stickers; public Stickers(Sticker... values) { stickers=values; } }
                  public static class GetCustomEmojiStickers extends Object { public final long[] ids; public GetCustomEmojiStickers(long[] ids) { this.ids=ids; } }
                }''',
                'org.thunderdog.challegram.telegram.Tdlib': '''import org.drinkless.tdlib.TdApi;
                import java.util.ArrayDeque;
                import java.util.function.BiConsumer;
                public class Tdlib {
                  Tdlib listeners() { return this; } void addCleanupListener(CleanupStartupDelegate d) { }
                  final ArrayDeque<Runnable> waiting = new ArrayDeque<>();
                  final ArrayDeque<BiConsumer<TdApi.Stickers,TdApi.Error>> sent = new ArrayDeque<>();
                  Tdlib ui() { return this; }
                  void postDelayed(Runnable job,long delay) { waiting.add(job); }
                  void send(TdApi.GetCustomEmojiStickers request,BiConsumer<TdApi.Stickers,TdApi.Error> cb) { sent.add(cb); }
                  void reply(TdApi.Stickers stickers,int error) { sent.remove().accept(stickers,error==0?null:new TdApi.Error(error,"test")); }
                }''',
                'android.os.SystemClock': 'public class SystemClock { public static long now; public static long elapsedRealtime() { return now; } }',
                'tgx.td.Td': '''import org.drinkless.tdlib.TdApi; public class Td {
                  public static boolean isAnimated(int format) { return false; }
                  public static long customEmojiId(TdApi.Sticker sticker) { return sticker.id; }
                }''',
                'tgx.td.TdConstants': 'public class TdConstants { public static final int MAX_CUSTOM_EMOJI_COUNT_PER_REQUEST=2; }',
                'me.vkryl.core.collection.LongSet': '''public class LongSet extends java.util.HashSet<Long> {
                  public LongSet(long[] ids) { for (long id:ids) add(id); }
                }''',
                'org.thunderdog.challegram.telegram.TdlibThread': 'public @interface TdlibThread {}',
                'org.thunderdog.challegram.util.BatchOperationHandler': '''public class BatchOperationHandler {
                  final Runnable work; public BatchOperationHandler(Runnable r, long delay) { work=r; }
                  public void performOperation() { work.run(); }
                }''',
                'me.vkryl.core.reference.ReferenceList': 'public class ReferenceList<T> extends java.util.ArrayList<T> {}',
                'me.vkryl.core.reference.ReferenceMap': '''public class ReferenceMap<K,V> {
                  final java.util.Map<K,ReferenceList<V>> map = new java.util.HashMap<>();
                  public ReferenceMap(boolean b) {} public void add(K k,V v) { map.computeIfAbsent(k,x->new ReferenceList<>()).add(v); }
                  public void remove(K k,V v) { if(map.containsKey(k))map.get(k).remove(v); }
                  public ReferenceList<V> removeAll(K k) { return map.remove(k); }
                }''',
            }
            for annotation in ('Nullable', 'NonNull', 'UiThread'):
                stubs['androidx.annotation.' + annotation] = 'public @interface ' + annotation + ' {}'
            stubs['org.thunderdog.challegram.telegram.Probe'] = '''import org.drinkless.tdlib.TdApi;
                import java.util.Collection;
                public class Probe extends TdlibDataManager<Long,TdApi.Object,Probe.Entry> {
                  static class Entry extends AbstractEntry<Long,TdApi.Object> { Entry(Long k, TdApi.Object v, TdApi.Error e) { super(k,v,e); } }
                  Probe() { super(new Tdlib()); }
                  protected Entry newEntry(Long k,TdApi.Object v,TdApi.Error e) { return new Entry(k,v,e); }
                  int requestCount, generation;
                  protected void requestData(int g, Collection<Long> keys) { if (!keys.contains(77L)) throw new AssertionError(keys); requestCount++; generation=g; }
                  public static void main(String[] args) {
                    Probe p = new Probe(); int[] callbacks={0};
                    p.findOrPostponeRequest(77L,(m,e)->callbacks[0]++); p.performPostponedRequests();
                    if (p.requestCount!=1) throw new AssertionError("initial request");
                    int previous=p.generation;
                    p.onPerformRestart(); p.onPerformStartup(true);
                    if (p.requestCount!=2 || p.generation==previous) throw new AssertionError("restarted client never retried in-flight emoji");
                    p.processData(previous,77L,new TdApi.Object());
                    if (callbacks[0]!=0 || p.find(77L)!=null) throw new AssertionError("stale response overwrote current request");
                    p.processData(p.generation,77L,new TdApi.Object());
                    if (callbacks[0]!=1 || p.find(77L).isNotFound()) throw new AssertionError("visible icon not notified once");
                    testStickerRetry();
                  }

                  static void testStickerRetry() {
                    Tdlib api=new Tdlib(); TdlibEmojiManager manager=new TdlibEmojiManager(api);
                    int[] received={0}, errors={0};
                    TdlibEmojiManager.Watcher watcher=(source,e)->{ if (e.isNotFound()) errors[0]++; else received[0]++; };
                    manager.findOrPostponeRequest(7L, watcher);
                    manager.performPostponedRequests(); api.reply(null,500);
                    if (received[0]!=0 || errors[0]!=0 || api.waiting.size()!=1) throw new AssertionError("500 dropped the watcher");
                    api.waiting.remove().run(); api.reply(new TdApi.Stickers(new TdApi.Sticker(7L)),0);
                    if (received[0]!=1 || manager.find(7L).isNotFound()) throw new AssertionError("retry never painted icon");

                    manager.findOrPostponeRequest(8L, watcher);
                    manager.performPostponedRequests(); api.reply(new TdApi.Stickers(),0);
                    if (errors[0]!=1 || !api.waiting.isEmpty() || !manager.findOrPostponeRequest(8L,watcher).isNotFound())
                      throw new AssertionError("absent emoji should be cached without retry");

                    manager.findOrPostponeRequest(9L, watcher);
                    manager.performPostponedRequests(); api.reply(null,408);
                    api.waiting.remove().run(); api.reply(null,408);
                    api.waiting.remove().run(); api.reply(null,408);
                    if (errors[0]!=2 || !api.waiting.isEmpty() || manager.findOrPostponeRequest(9L,watcher)==null)
                      throw new AssertionError("transient failure budget or cache incorrect");
                    android.os.SystemClock.now=30_000L;
                    if (manager.findOrPostponeRequest(9L,watcher)!=null) throw new AssertionError("stale error blocks retry");
                    manager.performPostponedRequests(); api.reply(new TdApi.Stickers(new TdApi.Sticker(9L)),0);
                    if (received[0]!=2) throw new AssertionError("reopening topic did not resolve emoji");
                  }
                }'''
            sources = [SRC / 'telegram' / n for n in ('TdlibDataManager.java', 'TdlibEmojiManager.java', 'CleanupStartupDelegate.java')]
            for name, text in stubs.items():
                pkg, simple = name.rsplit('.', 1)
                f = dest.joinpath(*pkg.split('.'), simple + '.java')
                f.parent.mkdir(parents=True, exist_ok=True)
                f.write_text('package ' + pkg + ';\n' + text)
                sources.append(f)
            result = subprocess.run(['javac', '-d', str(dest), *map(str, sources)], text=True, capture_output=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            result = subprocess.run(['java', '-cp', str(dest), 'org.thunderdog.challegram.telegram.Probe'], text=True, capture_output=True)
            self.assertEqual(result.returncode, 0, result.stderr)

    def test_rows_header_and_filter_keep_placeholder_until_image_exists(self):
        for name in ('component/dialogs/ChatView.java', 'component/chat/ChatHeaderView.java', 'util/TopicIconModifier.java'):
            with self.subTest(name=name):
                self.assertIn('.hasDrawable(', (SRC / name).read_text())
        icon = (SRC / 'data/TopicIcon.java').read_text()
        self.assertIn('!receiver.getPreviewReceiver(0).needPlaceholder()', icon)

    def test_side_tabs_request_files_when_uncached_emoji_metadata_arrives(self):
        owner = (SRC / 'ui/ForumTopicTabs.java').read_text()
        view = (SRC / 'widget/TopicSideTabsView.java').read_text()
        self.assertIn('sideTabs.onEmojiMediaChanged(text, specificMedia)', owner)
        self.assertIn('text.invalidateMediaContent(view.receiver, media)', view)
        self.assertIn('view.requestEmojiFiles()', view)

if __name__ == '__main__':
    unittest.main()
