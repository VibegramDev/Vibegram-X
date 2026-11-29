#!/usr/bin/env python3
"""Exercise the production STT downloader on local files without network access."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
src = (root / 'app/src/main/java/org/thunderdog/challegram/stt/SttManager.java').read_text()
executor = next(line for line in src.splitlines() if 'private final ExecutorService downloadExecutor =' in line)
start = src.index('  private static class NoSpaceException')
end = src.index('  private static String sha256', start)
code = r'''
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

class ModelProbe {
  static class SttModel {
    final String id;
    final FileSpec[] files;
    SttModel(String id) { this.id = id; this.files = new FileSpec[]{new FileSpec(id)}; }
    long totalSize() { return 8; }
    static class FileSpec {
      final String url;
      final String name = "model", sha256 = null;
      final long size = 8;
      FileSpec(String id) { url = "https://fixture.invalid/" + id; }
    }
  }
  static class DownloadTask {
    final SttModel model;
    boolean cancelled;
    DownloadTask(String id) { model = new SttModel(id); }
  }
  static class SystemClock { static long uptimeMillis() { return 0; } }
  static class UI { static void post(Runnable r) {} }
  interface Listener { void onModelDownloadProgress(SttModel model); }
  final List<Listener> modelListeners = new ArrayList<>();
  final Map<String, DownloadTask> downloads = new HashMap<>();
  final Map<String, Float> downloadProgress = new HashMap<>();

  final Path root;
  final long capacity;
  final Map<String, Reply> replies = new HashMap<>();
  static ModelProbe active;

  ModelProbe(Path root, long capacity) throws IOException {
    this.root = Files.createDirectory(root);
    this.capacity = capacity;
    active = this;
  }

  long usable() throws IOException {
    long used = 0;
    try (var files = Files.walk(root)) {
      for (Path p : files.filter(Files::isRegularFile).toList()) used += Files.size(p);
    }
    return capacity - used;
  }

  File getModelsDir() { return withQuota(root); }
  File getModelDir(SttModel model) { return withQuota(root.resolve(model.id)); }
  File withQuota(Path path) {
    return new File(path.toString()) {
      @Override public long getUsableSpace() {
        try { return usable(); } catch (IOException e) { throw new UncheckedIOException(e); }
      }
    };
  }
  String sha256(File f) { throw new AssertionError("unexpected checksum request"); }

  static class Reply {
    final int status, bytes;
    final String range;
    final CountDownLatch opened = new CountDownLatch(1);
    Reply waitFor;
    boolean closed;
    Reply(int status, int bytes, String range) {
      this.status = status; this.bytes = bytes; this.range = range;
    }
  }
  static class Conn extends HttpURLConnection {
    final Reply reply;
    Conn(URL url) {
      super(url);
      if (!"fixture.invalid".equals(url.getHost())) throw new AssertionError("unexpected host");
      reply = Objects.requireNonNull(active.replies.get(url.getPath().substring(1)));
    }
    @Override public int getResponseCode() throws IOException {
      reply.opened.countDown();
      if (reply.waitFor != null) {
        try { reply.waitFor.opened.await(2, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
      }
      return reply.status;
    }
    @Override public void disconnect() { reply.closed = true; }
    @Override public void connect() {}
    @Override public boolean usingProxy() { return false; }
    @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[reply.bytes]); }
    @Override public String getHeaderField(String name) {
      return "Content-Range".equalsIgnoreCase(name) ? reply.range : null;
    }
  }
''' + executor + '\n' + src[start:end] + r'''
  static void check(boolean ok, String message) {
    if (!ok) throw new AssertionError(message);
  }

  void runResponse(Reply reply, boolean expectedSuccess, int previous) throws IOException {
    DownloadTask task = new DownloadTask("test");
    Path dir = Files.createDirectories(root.resolve("test"));
    Path file = dir.resolve("model"), part = dir.resolve("model.part");
    Files.deleteIfExists(file);
    Files.write(part, new byte[previous]);
    replies.put("test", reply);
    boolean ok = true;
    try { downloadFiles(task); } catch (IOException e) { ok = false; }
    check(ok == expectedSuccess && (!Files.exists(part) || Files.size(part) <= 8)
          && (!ok || Files.size(file) == 8) && reply.closed,
          "unexpected response status=" + reply.status + " bytes=" + reply.bytes + " previous=" + previous);
  }

  long runDownload(String id) throws IOException {
    try { downloadFiles(new DownloadTask(id)); return 0; }
    catch (NoSpaceException e) { return e.missingBytes; }
  }

  void runTwo(long missing) throws Exception {
    Reply first = new Reply(200, 8, null), second = new Reply(200, 8, null);
    if (missing > 0) first.waitFor = second;
    replies.put("first", first);
    replies.put("second", second);
    try {
      var a = downloadExecutor.submit(() -> runDownload("first"));
      check(first.opened.await(5, TimeUnit.SECONDS), "first model did not reach the connection");
      var b = downloadExecutor.submit(() -> runDownload("second"));
      check(a.get(5, TimeUnit.SECONDS) == 0 && first.closed, "first model failed");
      long actual = b.get(5, TimeUnit.SECONDS);
      check(actual == missing, "two model downloads breached disk reserve: available="
            + usable() + " actual missing=" + actual + " expected missing=" + missing);
      check(usable() >= SPACE_RESERVE && (missing == 0 ? second.closed : !Files.exists(root.resolve("second"))),
            "quota or connection assertion failed");
    } finally {
      downloadExecutor.shutdownNow();
    }
  }

  public static void main(String[] args) throws Exception {
    Path path = Path.of(args[0]);
    URL.setURLStreamHandlerFactory(protocol -> new URLStreamHandler() {
      @Override protected URLConnection openConnection(URL url) { return new Conn(url); }
    });
    ModelProbe responses = new ModelProbe(path.resolve("responses"), SPACE_RESERVE + 8);
    responses.runResponse(new Reply(200, 9, null), false, 0);
    responses.runResponse(new Reply(200, 8, null), true, 0);
    responses.runResponse(new Reply(206, 5, "bytes 3-7/8"), true, 3);
    responses.runResponse(new Reply(206, 5, "bytes 0-4/8"), false, 3);
    responses.runResponse(new Reply(200, 8, null), true, 3);
    responses.runResponse(new Reply(404, 0, null), false, 0);
    responses.runResponse(new Reply(200, 2, null), false, 0);
    System.out.println("PASS bounded download, resume, ignored Range, short and error responses");
    new ModelProbe(path.resolve("exact"), SPACE_RESERVE + 16).runTwo(0);
    new ModelProbe(path.resolve("limited"), SPACE_RESERVE + 12).runTwo(4);
    System.out.println("PASS model queue at exact capacity and rejection below shared reserve");
  }
}
'''
with tempfile.TemporaryDirectory() as d:
    f = Path(d) / 'ModelProbe.java'
    f.write_text(code)
    subprocess.run(['javac', str(f)], check=True)
    subprocess.run(['java', '-cp', d, 'ModelProbe', d], check=True, timeout=20)
