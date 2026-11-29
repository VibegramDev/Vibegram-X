#!/usr/bin/env python3
"""Exercise the production Mini App storage migration with deterministic file failures."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
storage = (root / 'app/src/main/java/org/thunderdog/challegram/webapp/WebAppStorage.java').read_text()
start = storage.index('  private String mergeStorageIds (')
end = storage.index('  /** Registers a storage id', start)
config_start = storage.index('  private static JSONObject readConfig (')
config_end = storage.index('  private static void writeConfig (', config_start)
reader_start = storage.index('  private static JSONObject readJsonFile (')
reader_end = storage.index('  /** Writes through a temporary file', reader_start)

source = r'''
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class StorageMigration {
  static final String CONFIG_EDITED_AT = "edited_at";
  static final String SECURE_FILE_SUFFIX = ".secure";
  static final String ERROR_UNKNOWN = "UNKNOWN";
  static final int MAX_SIZE = 128, MAX_SECURE_FILE_OVERHEAD = 32;
  static File configFile;
  static File[] directory;
  static int writes;
  static boolean deletingFails;

  static final class JSONObject {
    final Map<String, JSONObject> entries = new HashMap<>();
    final long edited;
    JSONObject() { this(0); }
    JSONObject(long edited) { this.edited = edited; }
    JSONObject(String text) throws JSONException {
      this(0);
      if (!text.equals("{}")) throw new JSONException();
    }
    JSONObject optJSONObject(String id) { return entries.get(id); }
    long optLong(String key) { return edited; }
    void remove(String id) { entries.remove(id); }
  }
  static final class StorageException extends Exception {
    StorageException(String error) { super(error); }
  }
  static final class JSONException extends Exception {}
  static final class Log {
    static void w(String s, Object... args) {}
    static void e(String s, Object... args) {}
  }
  static File getConfigFile() { return configFile; }
  static byte[] decrypt(byte[] bytes) { throw new AssertionError("not encrypted"); }
  static File getDirectory() {
    return new File("unused") {
      @Override public File[] listFiles() { return directory; }
    };
  }
  static void writeConfig(JSONObject config) { writes++; }
  static boolean deleteFile(File file) { return !deletingFails && file.delete(); }

  static final class LocalFile extends File {
    boolean failMove;
    LocalFile(File dir, boolean failMove) {
      super(dir, "old_bot.secure");
      this.failMove = failMove;
    }
    @Override public boolean renameTo(File to) { return !failMove && super.renameTo(to); }
  }

  static JSONObject config() {
    var result = new JSONObject(0);
    result.entries.put("primary", new JSONObject(2));
    result.entries.put("old", new JSONObject(1));
    return result;
  }
  static List<String> ids() { return new ArrayList<>(List.of("old", "primary")); }
  static void check(boolean result, String description) {
    if (!result) throw new AssertionError(description);
  }
  void expectFailure(JSONObject config, String description) throws Exception {
    int before = writes;
    try {
      mergeStorageIds(config, ids());
      throw new AssertionError(description + " was reported as successful");
    } catch (StorageException failure) {
      check(ERROR_UNKNOWN.equals(failure.getMessage()), "storage error");
    }
    check(config.entries.containsKey("old") && writes == before, "old index must survive failure");
  }

  void run(File dir) throws Exception {
    var config = config();
    directory = null;
    expectFailure(config, "unreadable directory");

    LocalFile old = new LocalFile(dir, true);
    check(old.createNewFile(), "fixture file created");
    directory = new File[]{old};
    expectFailure(config, "failed rename");
    check(old.isFile(), "failed rename must leave old data intact");

    old.failMove = false;
    check(mergeStorageIds(config, ids()).equals("primary"), "retry returns primary id");
    var primary = new File(dir, "primary_bot.secure");
    check(primary.isFile() && !old.exists(), "retry moves data");
    check(!config.entries.containsKey("old") && writes == 1, "retry persists consolidated index");

    check(old.createNewFile(), "second fixture file created");
    config = config();
    deletingFails = true;
    expectFailure(config, "failed duplicate removal");
    check(primary.isFile() && old.isFile(), "failed removal preserves both copies");
    deletingFails = false;
    mergeStorageIds(config, ids());
    check(primary.isFile() && !old.exists() && !config.entries.containsKey("old"), "duplicate cleanup completes");
    configFile = new File(dir, "config.json");
    check(readConfig() != null, "no index is valid for new storage");
    Files.writeString(configFile.toPath(), "{");
    expectUnreadableConfig("malformed index");
    try (var file = new RandomAccessFile(configFile, "rw")) { file.setLength(0); }
    expectUnreadableConfig("empty index");
    try (var file = new RandomAccessFile(configFile, "rw")) { file.setLength(MAX_SIZE + 1); }
    expectUnreadableConfig("oversized index");
    Files.writeString(configFile.toPath(), "{}");
    check(readConfig() != null, "recovered index can be read again");
    System.out.println("PASS: migration refuses incomplete IO; damaged config never becomes a fresh empty index");
  }
  static void expectUnreadableConfig(String cause) throws Exception {
    try {
      readConfig();
      throw new AssertionError(cause + " masqueraded as an empty index");
    } catch (Exception failure) {
      check(failure instanceof StorageException && ERROR_UNKNOWN.equals(failure.getMessage()), "storage error");
    }
  }
  public static void main(String[] args) throws Exception { new StorageMigration().run(new File(args[0])); }
''' + storage[start:end] + storage[config_start:config_end] + storage[reader_start:reader_end] + '\n}\n'

with tempfile.TemporaryDirectory(prefix='vg-storage-migration-') as work:
    path = Path(work) / 'StorageMigration.java'
    path.write_text(source)
    subprocess.run(['javac', str(path)], check=True)
    subprocess.run(['java', '-cp', work, 'StorageMigration', work], check=True)
