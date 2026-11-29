#!/usr/bin/env python3
"""Exercise production STT completion at the worker-success / UI-cancel boundary."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
source = (root / 'app/src/main/java/org/thunderdog/challegram/stt/SttManager.java').read_text()
a = source.index('  private void onDownloadFinished (')
b = source.index('  /** Deletes the model', a)
start = source.index('  public boolean isDownloaded (')
end = source.index('  public boolean isDownloading (', start)
program = r'''
import java.io.*;
import java.nio.file.*;
import java.util.*;

public class SttDownloadCompletion {
  static @interface Nullable {}
  static class SttModel {
    record FileSpec(String name, long size) {}
    final FileSpec[] files = {new FileSpec("fixture.bin", 1)};
    final String id;
    SttModel(String id) { this.id = id; }
  }
  static class DownloadTask { final SttModel model; boolean cancelled; DownloadTask(SttModel model) { this.model = model; } }
  final Map<String, DownloadTask> downloads = new HashMap<>(), stoppingDownloads = new HashMap<>();
  final Map<String, Float> downloadProgress = new HashMap<>();
  final Map<String, Boolean> downloadedCache = new HashMap<>(), partialCache = new HashMap<>();
  final Set<String> restartAfterStop = new HashSet<>(), pendingDeletes = new HashSet<>();
  SttModel selected;
  int selections, deletes, restarts;
  static int toasts;
  static File fixtures;

  File getModelDir(SttModel model) { return new File(fixtures, model.id); }
''' + source[start:end] + r'''
  void notifyModel(SttModel model) {}
  SttModel getSelectedModel() { return selected; }
  void setSelectedModel(SttModel model) { selected = model; selections++; }
  void deleteFilesWhenStopped(SttModel model) { deletes++; }
  void download(SttModel model) { restarts++; }
  static class UI { static void showToast(Object text, int duration) { toasts++; } }
  static class Lang { static String getString(int key, String arg) { return arg; } }
  static class Strings { static String buildSize(long n) { return Long.toString(n); } }
  static class R { static class string { static int vg_SttNoSpace, vg_SttDownloadFailed; } }
  static class android { static class widget { static class Toast { static int LENGTH_LONG, LENGTH_SHORT; } } }
''' + source[a:b] + r'''
  static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

  DownloadTask begin(String id) {
    var task = new DownloadTask(new SttModel(id));
    downloads.put(id, task);
    downloadProgress.put(id, .9f);
    return task;
  }

  static void finishFile(SttModel model) throws IOException {
    Path folder = Files.createDirectory(fixtures.toPath().resolve(model.id));
    Files.write(folder.resolve(model.files[0].name), new byte[1]);
  }

  public static void main(String[] args) throws IOException {
    fixtures = new File(args[0]);
    var normal = new SttDownloadCompletion();
    var correct = normal.begin("normal");
    check(!normal.isDownloaded(correct.model), "download not yet on disk");
    finishFile(correct.model);
    normal.onDownloadFinished(correct, true, 0);
    check(normal.selected == correct.model && normal.selections == 1 && normal.downloadProgress.isEmpty(),
          "successful active download should select a first model and clear progress");
    check(normal.isDownloaded(correct.model), "successful active download must refresh the file cache");
    var next = normal.begin("other");
    normal.onDownloadFinished(next, true, 0);
    check(normal.selected == correct.model && normal.selections == 1, "do not replace a selected model");

    var cancel = new SttDownloadCompletion();
    var cancelled = cancel.begin("cancel");
    // The worker has finished and posted a successful callback, but Cancel is handled first on the UI thread.
    cancel.cancelDownload(cancelled.model);
    cancel.onDownloadFinished(cancelled, true, 0);
    check(cancel.selected == null && cancel.selections == 0, "late success selected a cancelled download");
    check(cancel.stoppingDownloads.isEmpty() && cancel.downloadProgress.isEmpty(), "cancel cleanup did not finish");

    var delete = new SttDownloadCompletion();
    var deleting = delete.begin("delete");
    delete.cancelDownload(deleting.model);
    // The selected model switches off and the real delete path keeps the caches false
    // while the recognition queue waits to close the native engine and delete the files.
    delete.pendingDeletes.add(deleting.model.id);
    delete.downloadedCache.put(deleting.model.id, false);
    delete.partialCache.put(deleting.model.id, false);
    finishFile(deleting.model);
    delete.onDownloadFinished(deleting, true, 0);
    check(delete.selected == null && delete.selections == 0 && delete.deletes == 1,
          "late success selected a model pending deletion or did not queue deletion");
    check(!delete.isDownloaded(deleting.model) && !delete.hasPartialDownload(deleting.model),
          "completion exposed a model while its files were still pending deletion");

    var partial = new SttDownloadCompletion();
    var pending = partial.begin("partial");
    partial.cancelDownload(pending.model);
    partial.pendingDeletes.add(pending.model.id);
    partial.downloadedCache.put(pending.model.id, false);
    partial.partialCache.put(pending.model.id, false);
    Files.createFile(Files.createDirectory(fixtures.toPath().resolve(pending.model.id)).resolve("fixture.bin.part"));
    partial.onDownloadFinished(pending, false, 0);
    check(!partial.isDownloaded(pending.model) && !partial.hasPartialDownload(pending.model),
          "late failure exposed a partial download pending deletion");
    partial.restartAfterStop.add(pending.model.id);
    partial.cancelDownload(pending.model);
    check(!partial.restartAfterStop.contains(pending.model.id) && !partial.hasPartialDownload(pending.model),
          "cancelling a queued restart exposed a partial download pending deletion");

    var retry = new SttDownloadCompletion();
    var superseded = retry.begin("retry");
    retry.cancelDownload(superseded.model);
    retry.restartAfterStop.add(superseded.model.id);
    retry.onDownloadFinished(superseded, true, 0);
    check(retry.selected == null && retry.restarts == 1, "queued retry not restored after late success");
    check(toasts == 0, "unexpected failure toast");
    System.out.println("PASS active completion, cancel, pending deletion and retry before late STT success");
  }
}
'''
with tempfile.TemporaryDirectory() as work:
    path = Path(work)/'SttDownloadCompletion.java'
    path.write_text(program)
    subprocess.run(['javac', str(path)], check=True)
    subprocess.run(['java', '-cp', work, 'SttDownloadCompletion', work], check=True)
