#!/usr/bin/env python3
"""Use the real STT worker and trim logic with a controllable engine."""
from pathlib import Path
import subprocess
import tempfile

src = (Path(__file__).resolve().parents[1] /
       'app/src/main/java/org/thunderdog/challegram/stt/SttManager.java').read_text()


def region(first, last):
    start = src.index(first)
    return src[start:src.index(last, start)]


java = r'''
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

class EngineTrimProbe {
  @interface Nullable {}
  static class Transcription {}
  static class Log {
    static final int TAG_VOICE = 0;
    static void e(Object... args) { throw new AssertionError("recognition worker failed", (Throwable) args[1]); }
    static void i(Object... args) {}
  }
  final AtomicInteger releases = new AtomicInteger();
  class SttEngine {
    void release() { releases.incrementAndGet(); }
  }
''' + region('  private final ExecutorService recognitionExecutor', '\n  // UI thread') + region(
    '  private volatile @Nullable SttEngine engine;', '  private SttManager ('
) + region('  private void submitRecognitionTask (', '  // Transcription') + region(
    '  /** The app went to the background or the system is low on memory:',
    '  /**\n   * Milliseconds of recognition'
) + r'''
  static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }

  static void await(CountDownLatch latch) {
    try { check(latch.await(5, TimeUnit.SECONDS), "worker latch timed out"); }
    catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
  }

  void load() { engine = new SttEngine(); engineModelId = "fixture"; }
  void drain() throws Exception { recognitionExecutor.submit(() -> {}).get(5, TimeUnit.SECONDS); }

  void exercise(String scenario) throws Exception {
    boolean busy = scenario.startsWith("BUSY");
    boolean loading = scenario.equals("BUSY_LOADING");
    var started = new CountDownLatch(1);
    var resume = new CountDownLatch(1);
    var order = new ArrayList<String>();
    try {
      if (busy) {
        submitRecognitionTask(false, () -> {
          if (!loading) load();
          started.countDown();
          await(resume);
          if (loading) load();
        });
        await(started);
        submitRecognitionTask(false, () -> {
          if (engine != null && releases.get() == 0) order.add("normal");
        });
      } else if (scenario.equals("IDLE_LOADED")) {
        submitRecognitionTask(false, this::load);
        drain();
      }
      unloadEngineIfIdle("trim memory fixture");
      if (busy) {
        submitRecognitionTask(true, () -> {
          if (engine != null && releases.get() == 0) order.add("urgent");
        });
        unloadEngineIfIdle("repeated trim while busy");
        check(releases.get() == 0, "engine released while recognition was active");
      }
      resume.countDown();
      drain();
      check(!busy || order.equals(List.of("urgent", "normal")), "pressure interrupted or reordered recognition: " + order);
      if (scenario.equals("IDLE_EMPTY")) {
        check(releases.get() == 0 && engine == null, "trim released a nonexistent model");
      } else {
        check(releases.get() == 1 && engine == null, "model still resident after trim and recognition drain: " + scenario);
        unloadEngineIfIdle("another trim");
        drain();
        check(releases.get() == 1, "trim released a model twice");
        submitRecognitionTask(false, this::load);
        drain();
        check(releases.get() == 1 && engine != null, "stale trim unloaded a later model");
      }
    } finally {
      resume.countDown();
      recognitionExecutor.shutdownNow();
    }
  }

  public static void main(String[] args) throws Exception {
    for (String scenario : new String[] {"IDLE_EMPTY", "IDLE_LOADED", "BUSY_LOADED", "BUSY_LOADING"}) {
      new EngineTrimProbe().exercise(scenario);
      System.out.println("PASS " + scenario);
    }
  }
}
'''
with tempfile.TemporaryDirectory() as temp:
    path = Path(temp) / 'EngineTrimProbe.java'
    path.write_text(java)
    subprocess.run(['javac', str(path)], check=True)
    subprocess.run(['java', '-cp', temp, 'EngineTrimProbe'], check=True, timeout=20)
