#!/usr/bin/env python3
"""Exercise the production transcription queue, result cache and cancellation without Android or network."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
src = (root / 'app/src/main/java/org/thunderdog/challegram/stt/SttManager.java').read_text()


def region(first, last):
    start = src.index(first)
    return src[start:src.index(last, start)]


java = r'''
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

class TranscriptionProbe {
  @interface Nullable {}
  static final int STATE_NONE = 0, STATE_RUNNING = 1, STATE_DONE = 2, STATE_FAILED = 3;
  static final String KEY = "0:1";
  record SttModel(String id) {}
  static final class SttSubtitles {}
  static final class TdApi {
    record DownloadFile(int fileId, int priority, long offset, long limit, boolean synchronous) {}
    record CancelDownloadFile(int fileId, boolean onlyIfPending) {}
    static final class Error { String message = "fixture download error"; }
    static final class LocalFile {
      boolean isDownloadingActive, isDownloadingCompleted;
      String path = "fixture.ogg";
    }
    static final class File {
      final int id;
      final LocalFile local = new LocalFile();
      File(int id) { this.id = id; }
    }
  }
  static final class Tdlib {
    final ArrayDeque<BiConsumer<TdApi.File, TdApi.Error>> replies = new ArrayDeque<>();
    Object typedOkHandler() { return new Object(); }
    void send(TdApi.DownloadFile a, BiConsumer<TdApi.File, TdApi.Error> handler) { replies.add(handler); }
    void send(TdApi.CancelDownloadFile a, Object b) {}
    void reply(int id, boolean complete) {
      var file = new TdApi.File(id);
      file.local.isDownloadingCompleted = complete;
      replies.remove().accept(complete ? file : null, complete ? null : new TdApi.Error());
    }
  }
  static final class SystemClock { static long uptimeMillis() { return System.nanoTime() / 1_000_000; } }
  static final class AudioDecoder {
    static final int SAMPLE_RATE = 16000;
    static float[] decode(String a, int b, BooleanSupplier cancel) { return new float[2]; }
  }
  static final class Settings {
    static Settings instance() { return new Settings(); }
    float getSttSpeed(String id) { return 1f; }
    void setSttModelId(String id) {}
  }
  static final class Log {
    static final int TAG_VOICE = 0;
    static void i(Object... ignored) {}
    static void w(Object... ignored) {}
  }
  static final class UI {
    static final ConcurrentLinkedQueue<Runnable> callbacks = new ConcurrentLinkedQueue<>();
    static void post(Runnable action) { callbacks.add(action); }
    static void drain() { for (Runnable r; (r = callbacks.poll()) != null; ) r.run(); }
  }
  static final class SttEngine {
    interface Listener { void onProgress(float value); void onPartialText(String value); }
    final CountDownLatch afterGenerationCheck = new CountDownLatch(1);
    final CountDownLatch allowPublish = new CountDownLatch(1);
    final AtomicInteger cancelCount = new AtomicInteger();
    boolean failBeforePublish;
    void resetCancel() {}
    void cancel() { cancelCount.incrementAndGet(); }
    String transcribe(float[] samples, Listener listener) { return "fixture"; }
    SttSubtitles takeSubtitles() {
      afterGenerationCheck.countDown();
      await(allowPublish, "worker was not released");
      if (failBeforePublish) throw new IllegalStateException("fixture failure");
      return new SttSubtitles();
    }
  }
  final SttEngine engine = new SttEngine();
  final Tdlib td = new Tdlib();
  final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
  final CountDownLatch obtainingEngine = new CountDownLatch(1);
  CountDownLatch allowEngine = new CountDownLatch(0);
  boolean isDownloaded(SttModel model) { return true; }
  SttEngine obtainEngine(SttModel model) {
    obtainingEngine.countDown();
    await(allowEngine, "engine load was not released");
    return engine;
  }
  float defaultSpeed(SttModel model) { return 1f; }
  void rememberSpeed(String model, float speed) {}
  void notifyModel(SttModel model) {}
  void notifyTranscription(String key) {}
  void notifyTranscriptionNow(String key) {}
  void notifyThrottled(Transcription item) {}
  void scheduleEngineUnload() {}
  void submitRecognitionTask(boolean urgent, Runnable task) { tasks.add(task); }
  static TranscriptionProbe instance() { throw new AssertionError("fixture has no notification UI"); }
''' + region('  public static final class Transcription {', '  private static volatile SttManager instance;').replace(
    'SttManager.instance()', 'TranscriptionProbe.instance()'
) + region('  /** Finished results kept in memory;', '  private final Context context;') + region(
    '  private final List<TranscriptionListener>', '  /** Model files present'
).replace('  private final List<TranscriptionListener> transcriptionListeners = new ArrayList<>();\n', '') + region(
    '  /** Cached copy of the setting:', '  // Listeners'
) + region('  private final Object transcriptionLock', '  private final Object engineLock') + region(
    '  // Transcription\n', '  // Dictation'
) + region('  public void cancelTranscription (', '  public void setExpanded (') + r'''
  static void check(boolean yes, String message) { if (!yes) throw new AssertionError(message); }
  static void await(CountDownLatch latch, String error) {
    try { check(latch.await(5, TimeUnit.SECONDS), error); }
    catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
  }

  Transcription start(Tdlib tdlib, int id, Runnable onDone) {
    var key = key(0, id);
    check(transcribe(tdlib, new TdApi.File(id), key, 10, onDone), "start rejected");
    var t = peekTranscription(key);
    check(t != null && t.state == STATE_RUNNING, "running transcription is not discoverable");
    return t;
  }

  TranscriptionProbe() { setSelectedModel(new SttModel("fixture")); }

  enum Order { NORMAL, CANCEL_DURING_RESULT, CANCEL_WITH_RESULT_QUEUED, FAILURE, CANCEL_WITH_FAILURE_QUEUED,
               CANCEL_OTHER_MODEL, CANCEL_WHILE_LOADING }

  static void scenario(Order order) throws Exception {
    var probe = new TranscriptionProbe();
    var callbacks = new AtomicInteger();
    var worker = Executors.newSingleThreadExecutor();
    probe.engine.failBeforePublish = order == Order.FAILURE || order == Order.CANCEL_WITH_FAILURE_QUEUED;
    if (order == Order.CANCEL_WHILE_LOADING) probe.allowEngine = new CountDownLatch(1);
    var originalModel = probe.getSelectedModel();
    var t = probe.start(probe.td, 1, callbacks::incrementAndGet);
    probe.td.reply(1, true);
    UI.drain();
    try {
      var done = worker.submit(probe.tasks.remove());
      if (order == Order.CANCEL_WHILE_LOADING) {
        await(probe.obtainingEngine, "worker not loading engine");
        probe.cancelTranscription(KEY);
        probe.allowEngine.countDown();
        done.get(5, TimeUnit.SECONDS);
        check(probe.engine.afterGenerationCheck.getCount() == 1, "cancelled task started processing the result");
      } else {
        await(probe.engine.afterGenerationCheck, "worker not at final publish");
      }
      if (order == Order.CANCEL_DURING_RESULT) probe.cancelTranscription(KEY);
      if (order == Order.CANCEL_OTHER_MODEL) {
        probe.setSelectedModel(new SttModel("other")); // Same file; the user selected a different model.
        var other = probe.start(probe.td, 1, null);
        probe.cancelTranscription(KEY);
        check(other.state == STATE_NONE, "queued model did not cancel");
        check(probe.engine.cancelCount.get() == 0, "cancelling the queued model interrupted the active model for the same file");
        probe.setSelectedModel(originalModel);
      }
      probe.engine.allowPublish.countDown();
      done.get(5, TimeUnit.SECONDS);
      if (order == Order.CANCEL_WITH_RESULT_QUEUED || order == Order.CANCEL_WITH_FAILURE_QUEUED) probe.cancelTranscription(KEY);
      UI.drain();
      if (order == Order.NORMAL || order == Order.CANCEL_OTHER_MODEL) {
        check(probe.peekTranscription(KEY) == t && t.state == STATE_DONE && "fixture".equals(t.text) && callbacks.get() == 1, "normal completion failed");
      } else if (order == Order.FAILURE) {
        check(probe.peekTranscription(KEY) == t && t.state == STATE_FAILED && "fixture failure".equals(t.error) && callbacks.get() == 0, "normal failure not published");
      } else {
        check(t.state == STATE_NONE && t.text == null && t.subtitles == null && callbacks.get() == 0,
              "late publish after UI cancellation: state=" + t.state + " callbacks=" + callbacks.get());
        check(probe.engine.cancelCount.get() == (order == Order.CANCEL_DURING_RESULT ? 1 : 0), "wrong native cancellation count");
      }
    } finally {
      probe.allowEngine.countDown();
      probe.engine.allowPublish.countDown();
      worker.shutdownNow();
    }
  }

  static void resultCacheWithPendingFile() {
    var p = new TranscriptionProbe();
    var pending = p.start(new Tdlib(), 1, null);
    p.engine.allowPublish.countDown();
    for (int id = 2; id <= MAX_TRANSCRIPTIONS + 1; id++) {
      var t = p.start(p.td, id, null);
      p.td.reply(id, id == 2);
      UI.drain();
      if (id == 2) { p.tasks.remove().run(); UI.drain(); }
      check(t.state == (id == 2 ? STATE_DONE : STATE_FAILED), "result not published");
    }
    check(p.peekTranscription(key(0, 2)).state == STATE_DONE, "old result evicted before cache was full");
    int last = MAX_TRANSCRIPTIONS + 2;
    p.start(p.td, last, null);
    p.td.reply(last, false);
    UI.drain();
    check(p.peekTranscription(key(0, 3)) == null, "pending eldest prevented result eviction");
    check(p.peekTranscription(KEY) == pending, "pending download evicted");
    check(p.peekTranscription(key(0, 2)).state == STATE_DONE, "recently read result evicted instead of oldest");
    check(p.peekTranscription(key(0, last)).state == STATE_FAILED, "newest failure not retained");
    var model = p.getSelectedModel();
    p.setSelectedModel(new SttModel("other"));
    p.setSelectedModel(model);
    check(p.peekTranscription(KEY) == pending && p.peekTranscription(key(0, last)) == null, "model switch did not clear only results");
  }

  static void restartAfterCancel() {
    var p = new TranscriptionProbe();
    var old = p.start(p.td, 1, () -> { throw new AssertionError("cancelled callback ran"); });
    p.cancelTranscription(KEY);
    check(old.state == STATE_NONE, "pending download not reset");
    var active = p.start(p.td, 1, null);
    p.td.reply(1, true);
    UI.drain();
    check(p.tasks.isEmpty() && p.peekTranscription(KEY) == active && active.state == STATE_RUNNING, "late download callback affected restart");
    p.td.reply(1, false);
    UI.drain();
    check(p.peekTranscription(KEY) == active && active.state == STATE_FAILED, "restart failure not retained");
  }

  public static void main(String[] args) throws Exception {
    for (Order order : Order.values()) {
      scenario(order);
      System.out.println("PASS " + order);
    }
    restartAfterCancel();
    System.out.println("PASS RESTART_AFTER_CANCEL");
    resultCacheWithPendingFile();
    System.out.println("PASS RESULT_CACHE_WITH_PENDING_FILE");
  }
}
'''
with tempfile.TemporaryDirectory() as temp:
    p = Path(temp) / 'TranscriptionProbe.java'
    p.write_text(java)
    subprocess.run(['javac', str(p)], check=True)
    subprocess.run(['java', '-cp', temp, 'TranscriptionProbe'], check=True, timeout=15)
