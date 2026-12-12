/*
 * Vibegram X: model downloads, the selected model and the transcription queue.
 */
package org.thunderdog.challegram.stt;

import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Build;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.Log;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.tool.Strings;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.unsorted.AppContext;
import org.thunderdog.challegram.unsorted.Settings;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SttManager {
  public interface ModelListener {
    void onModelStateChanged (SttModel model);

    /** Only the download percentage of the model changed. */
    default void onModelDownloadProgress (SttModel model) {
      onModelStateChanged(model);
    }
  }

  public interface TranscriptionListener {
    void onTranscriptionStateChanged (String key);
  }

  public static final int STATE_NONE = 0;
  public static final int STATE_RUNNING = 1;
  public static final int STATE_DONE = 2;
  public static final int STATE_FAILED = 3;

  /** Longest voice message or video note that is recognized: 16 kHz samples of 20 minutes take ~77 MB. */
  public static final int MAX_VOICE_SECONDS = 20 * 60;
  /** Longest video whose audio track is recognized. */
  public static final int MAX_VIDEO_SECONDS = 5 * 60;

  // ABI

  private static volatile Boolean supported;

  // Android's ARM translator on an x86 emulator crashes in ORT's static CPU initializer,
  // before JNI can report an error. Only load sherpa for a native ABI, not a translated one.
  public boolean supportsSherpa () {
    if (Build.VERSION.SDK_INT < 21) return false;
    String path = context.getApplicationInfo().nativeLibraryDir;
    String first = Build.SUPPORTED_ABIS[0];
    return path != null && ((first.equals("arm64-v8a") && path.endsWith("/arm64")) ||
      (first.equals("x86_64") && path.endsWith("/x86_64")));
  }

  /** Local ASR ships for arm64 and x86_64. */
  public static boolean isSupported () {
    Boolean result = supported;
    if (result == null) {
      boolean ok = false;
      String[] abis = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP ? Build.SUPPORTED_ABIS : new String[] {Build.CPU_ABI};
      for (String abi : abis) {
        if ("arm64-v8a".equals(abi) || "x86_64".equals(abi)) {
          ok = true;
          break;
        }
      }
      // a 32-bit APK split on a 64-bit phone runs as a 32-bit process without the arm64 libraries
      String arch = System.getProperty("os.arch");
      ok = ok && arch != null && (arch.equals("aarch64") || arch.startsWith("arm64") || arch.equals("x86_64"));
      supported = result = ok;
    }
    return result;
  }

  public static final class Transcription {
    final String cacheKey;
    public volatile int state;
    public volatile @Nullable String text;
    /** Timed phrases of the finished text, shown inside a playing round video. */
    public volatile @Nullable SttSubtitles subtitles;
    public volatile @Nullable String error;
    public boolean expanded;
    /** 0..1 while running; -1 while waiting in the queue behind another message (or for the file). */
    public volatile float progress;
    /**
     * Incremented by every start and every cancel. A run works for the generation it was started with:
     * once that changes, the run was cancelled and must not touch the visible state any more.
     * Native calls finish synchronously; late results are discarded.
     */
    volatile int generation;
    // Progress estimate between engine callbacks, from the speed of the audio processed so far.
    volatile long runStartTime;
    volatile float runStartProgress;
    /** File being downloaded for this run (UI thread), 0 when none. Cancelled together with the run. */
    int downloadingFileId;
    @Nullable Tdlib downloadingTdlib;
    boolean cancelDownloadWithRun;

    // Change notifications from the recognition thread are coalesced: at most one per NOTIFY_INTERVAL_MS.
    final AtomicBoolean notifyPending = new AtomicBoolean();
    final Runnable notifyRunnable;

    Transcription (String key, String cacheKey) {
      this.cacheKey = cacheKey;
      this.notifyRunnable = () -> {
        notifyPending.set(false);
        SttManager.instance().notifyTranscriptionNow(key);
      };
    }

    /**
     * Progress 0..1 shown to the user; -1 while queued.
     * TinyASR reports progress in steps;
     * between the steps it is estimated from time: by the speed measured in this run once there is some progress,
     * before that by the speed of previous messages on this device (or a default for the model).
     * Never goes back and stays below 99% until the engine is done.
     */
    public float getDisplayProgress () {
      float p = progress;
      if (p < 0 || runStartTime == 0) {
        return p;
      }
      long now = SystemClock.uptimeMillis();
      long elapsed = now - runStartTime;
      float expectedTotal = estimatedTotalMs;
      float done = p - runStartProgress;
      long reportedAt = lastProgressTime - runStartTime;
      if (done > 0.02f && reportedAt > 0) {
        // speed measured up to the moment of the last real progress report
        // (dividing the current time by the old progress would only repeat the old progress)
        expectedTotal = reportedAt / done;
      }
      float estimate = expectedTotal > 0 ? elapsed / expectedTotal : 0f;
      float result = Math.max(p, Math.min(estimate, .99f));
      if (result < shownProgress) {
        result = shownProgress;
      }
      shownProgress = result;
      return result;
    }

    private float shownProgress;
    /** Decoding the audio and loading the model, before the recognition itself. */
    public volatile boolean preparing;

    volatile long lastProgressTime;
    volatile long estimatedTotalMs;
  }

  private static volatile SttManager instance;

  public static SttManager instance () {
    if (instance == null) {
      synchronized (SttManager.class) {
        if (instance == null) {
          instance = new SttManager(AppContext.get());
        }
      }
    }
    return instance;
  }

  private static final long NOTIFY_INTERVAL_MS = 250;
  /** Finished results kept in memory; older ones are recognized again when opened. */
  private static final int MAX_TRANSCRIPTIONS = 200;

  private final Context context;
  // All models share one filesystem reserve. Check and write one model at a time.
  private final ExecutorService downloadExecutor = Executors.newSingleThreadExecutor();
  /**
   * One recognition thread. Tasks wait in {@link #recognitionQueue}: dictation goes to its head, so it never waits
   * behind queued messages (only behind the one already running). Files are downloaded before a task is queued.
   */
  private final ExecutorService recognitionExecutor = Executors.newSingleThreadExecutor();
  private final ArrayDeque<Runnable> recognitionQueue = new ArrayDeque<>();
  // Guarded by recognitionQueue. A trim request waits for all recognition work to finish.
  private boolean recognitionDraining;
  private @Nullable String pendingEngineTrim;

  // UI thread
  private final Map<String, Float> downloadProgress = new HashMap<>();
  private final Map<String, DownloadTask> downloads = new HashMap<>();
  /** Cancelled downloads whose thread has not finished yet: a new download of the model waits for them. */
  private final Map<String, DownloadTask> stoppingDownloads = new HashMap<>();
  private final Set<String> restartAfterStop = new HashSet<>();
  private final List<ModelListener> modelListeners = new ArrayList<>();
  private final List<TranscriptionListener> transcriptionListeners = new ArrayList<>();
  private final Map<String, Transcription> activeTranscriptions = new HashMap<>();
  private final LinkedHashMap<String, Transcription> transcriptionResults = new LinkedHashMap<String, Transcription>(64, .75f, true) {
    @Override
    protected boolean removeEldestEntry (Map.Entry<String, Transcription> eldest) {
      return size() > MAX_TRANSCRIPTIONS;
    }
  };

  /** Model files present on disk, by model id: computed once, updated by downloads and deletions. */
  private final Map<String, Boolean> downloadedCache = new ConcurrentHashMap<>();
  private final Map<String, Boolean> partialCache = new ConcurrentHashMap<>();

  private volatile @Nullable SttEngine engine;
  /** Bumped after every recognition run; an unload scheduled after an older run is skipped. Recognition thread only. */
  private long engineUseCount;
  /** The model is unloaded after this much idle time. */
  private static final long ENGINE_IDLE_UNLOAD_MS = 60_000;
  public static final String UPGRADE_SHOWN = "vg_stt_upgrade_shown";
  private static final String BUNDLE_PAUSED = "vg_stt_bundle_paused";
  private @Nullable String engineModelId;
  private final Object transcriptionLock = new Object();
  // Guarded by transcriptionLock. Includes the model identity via the Transcription object.
  private @Nullable Transcription runningTranscription;
  private final Object engineLock = new Object();

  private SttManager (Context context) {
    this.context = context;
    migrateSettings(context);
    String selectedId = Settings.instance().getSttModelId();
    selectedModel = SttModel.find(selectedId);
    // Keep an obsolete selection as a migration marker, not as a usable engine.
    downloadExecutor.submit(() -> deleteRemovedModels(selectedId));
    if (selectedModel != null) UI.post(this::ensureSelectedBundle);
    context.registerComponentCallbacks(new ComponentCallbacks2() {
      @Override
      public void onTrimMemory (int level) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
          unloadEngineIfIdle("trim memory " + level);
        }
      }

      @Override
      public void onConfigurationChanged (@NonNull Configuration newConfig) { }

      @Override
      public void onLowMemory () {
        unloadEngineIfIdle("low memory");
      }
    });
  }

  /** The selected model and the measured speeds used to live in their own SharedPreferences. */
  private static void migrateSettings (Context context) {
    Settings settings = Settings.instance();
    try {
      SharedPreferences old = context.getSharedPreferences("vg_stt", Context.MODE_PRIVATE);
      if (old.contains("bundle_paused")) {
        settings.putBoolean(BUNDLE_PAUSED, old.getBoolean("bundle_paused", false));
        old.edit().remove("bundle_paused").apply();
      }
      if (!settings.needSttMigration()) {
        return;
      }
      Map<String, ?> all = old.getAll();
      if (!all.isEmpty()) {
        for (Map.Entry<String, ?> entry : all.entrySet()) {
          String key = entry.getKey();
          Object value = entry.getValue();
          if ("model".equals(key) && value instanceof String) {
            settings.setSttModelId((String) value);
          } else if (key.startsWith("speed_") && value instanceof Float) {
            settings.setSttSpeed(key.substring("speed_".length()), (Float) value);
          }
        }
        old.edit().clear().apply();
      }
    } catch (Throwable t) {
      Log.w("STT: settings migration failed", t);
    }
    settings.markSttMigrated();
  }

  /** Frees the space taken by models that are no longer in the catalog. */
  private void deleteRemovedModels (@Nullable String preservedId) {
    File[] dirs = getModelsDir().listFiles();
    if (dirs == null) {
      return;
    }
    for (File dir : dirs) {
      if (dir.isDirectory() && !dir.getName().equals(preservedId) && !dir.getName().equals("transcripts") && SttModel.find(dir.getName()) == null) {
        Log.i("STT: deleting removed model %s", dir.getName());
        deleteRecursive(dir);
      }
    }
    File tiny = getModelDir(SttModel.ALL[0]);
    deleteRecursive(new File(tiny, "tinylid.bin.gz"));
    deleteRecursive(new File(tiny, "tinylid.bin.gz.part"));
    // Transcriptions are no longer saved: remove the files saved by older builds.
    deleteRecursive(new File(getModelsDir(), "transcripts"));
  }

  // Storage

  public File getModelsDir () {
    return new File(context.getFilesDir(), "stt");
  }

  public File getModelDir (SttModel model) {
    return new File(getModelsDir(), model.id);
  }

  // Only a previously selected installation is upgraded automatically. Do not start a new
  // install on app launch, or restart an update the user deliberately stopped.
  private void ensureSelectedBundle () {
    SttModel model = getSelectedModel();
    if (model != null && !isDownloaded(model) && canRecognize(model) && !isDownloading(model) &&
        !Settings.instance().getBoolean(BUNDLE_PAUSED, false)) {
      download(model);
    }
  }

  // An existing installation can still transcribe offline while its bundle is being updated.
  private volatile Boolean coreReady;

  private boolean canRecognize (SttModel model) {
    if (model != SttModel.TINY && !supportsSherpa()) return false;
    if (isDownloaded(model)) return true;
    if (model != SttModel.TINY || model != getSelectedModel()) return false;
    Boolean ready = coreReady;
    if (ready == null) coreReady = ready = checkDownloaded(model, false);
    return ready;
  }

  /** The complete selection is on disk. Cached: safe to call while drawing. */
  public boolean isDownloaded (SttModel model) {
    if (model == SttModel.HYBRID) return isDownloaded(SttModel.TINY) && isDownloaded(SttModel.GIGA);
    Boolean cached = downloadedCache.get(model.id);
    if (cached == null) {
      cached = checkDownloaded(model, true);
      downloadedCache.put(model.id, cached);
    }
    return cached;
  }

  private boolean checkDownloaded (SttModel model, boolean includeShort) {
    File dir = getModelDir(model);
    for (SttModel.FileSpec file : model.files) {
      if (!includeShort && file.name.startsWith("vosk-small-ru/")) continue;
      File f = new File(dir, file.name);
      if (!f.exists() || f.length() != file.size) {
        return false;
      }
    }
    return true;
  }

  /** A stopped download left files of the model (finished files or .part) that take space. Cached. */
  public boolean hasPartialDownload (SttModel model) {
    if (isDownloaded(model)) {
      return false;
    }
    if (model == SttModel.HYBRID) return false;
    Boolean cached = partialCache.get(model.id);
    if (cached == null) {
      String[] names = getModelDir(model).list();
      cached = names != null && names.length > 0;
      partialCache.put(model.id, cached);
    }
    return cached;
  }

  private void invalidateFileState (SttModel model) {
    coreReady = null;
    downloadedCache.remove(model.id);
    partialCache.remove(model.id);
  }

  void onBundleDamaged () {
    UI.post(() -> {
      SttModel model = SttModel.ALL[0];
      if (!pendingDeletes.contains(model.id) && !deletingModels.contains(model.id)) {
        invalidateFileState(model);
        notifyModel(model);
      }
    });
  }

  public boolean isDownloading (SttModel model) {
    if (model == SttModel.HYBRID) return installingHybrid;
    return downloads.containsKey(model.id) || restartAfterStop.contains(model.id);
  }

  public float getDownloadProgress (SttModel model) {
    if (model == SttModel.HYBRID) {
      float bytes = 0;
      for (SttModel pack : new SttModel[] {SttModel.TINY, SttModel.GIGA}) {
        bytes += (isDownloaded(pack) ? 1f : getDownloadProgress(pack)) * pack.totalSize();
      }
      return bytes / model.totalSize();
    }
    Float progress = downloadProgress.get(model.id);
    return progress != null ? progress : 0f;
  }

  // Selection

  /** Cached copy of the setting: read for every visible message. */
  private volatile @Nullable SttModel selectedModel;

  public @Nullable SttModel getSelectedModel () {
    return selectedModel;
  }

  public void setSelectedModel (@Nullable SttModel model) {
    setSelectedModel(model, false);
  }

  private void setSelectedModel (@Nullable SttModel model, boolean keepHybrid) {
    boolean wasInstallingHybrid = installingHybrid;
    if (!keepHybrid) installingHybrid = false;
    SttModel old = getSelectedModel();
    boolean replacingLegacy = old == null && model != null && Settings.instance().getSttModelId() != null;
    selectedModel = model;
    Settings.instance().setSttModelId(model != null ? model.id : null);
    if (replacingLegacy) downloadExecutor.submit(() -> deleteRemovedModels(null));
    if (old != null) {
      notifyModel(old);
    }
    if (model != null) {
      notifyModel(model);
    }
    if (wasInstallingHybrid && !keepHybrid && old != SttModel.HYBRID && model != SttModel.HYBRID) {
      notifyModel(SttModel.HYBRID);
    }
    // Finished results are discarded so switching back to a model runs it again.
    transcriptionResults.clear();
    // Transcriptions are kept per model: let visible messages switch to the new model's state.
    notifyTranscription(null);
  }

  /** UI thread: cancel old-language results before changing the setting; never release a running native handle. */
  public void setTinyAsrLanguage (int mode) {
    if (mode == Settings.instance().getSttTinyLanguage()) {
      return;
    }
    SttModel model = getSelectedModel();
    if (model != null) {
      String suffix = "@" + model.id;
      for (String cacheKey : new ArrayList<>(activeTranscriptions.keySet())) {
        if (cacheKey.endsWith(suffix)) {
          cancelTranscription(cacheKey.substring(0, cacheKey.length() - suffix.length()));
        }
      }
    }
    Settings.instance().setSttTinyLanguage(mode);
    transcriptionResults.clear();
    notifyTranscription(null);
    if (model != null) {
      notifyModel(model);
    }
  }

  // Listeners

  public void addModelListener (ModelListener listener) {
    modelListeners.add(listener);
  }

  public void removeModelListener (ModelListener listener) {
    modelListeners.remove(listener);
  }

  public void addTranscriptionListener (TranscriptionListener listener) {
    if (!transcriptionListeners.contains(listener)) {
      transcriptionListeners.add(listener);
    }
  }

  public void removeTranscriptionListener (TranscriptionListener listener) {
    transcriptionListeners.remove(listener);
  }

  private void notifyModel (SttModel model) {
    UI.post(() -> {
      for (int i = modelListeners.size() - 1; i >= 0; i--) {
        if (i < modelListeners.size()) {
          modelListeners.get(i).onModelStateChanged(model);
        }
      }
    });
    if (isHybridPack(model)) {
      notifyModel(SttModel.HYBRID);
    }
  }

  private void notifyTranscription (@Nullable String key) {
    UI.post(() -> notifyTranscriptionNow(key));
  }

  /** UI thread. */
  private void notifyTranscriptionNow (@Nullable String key) {
    for (int i = transcriptionListeners.size() - 1; i >= 0; i--) {
      if (i < transcriptionListeners.size()) {
        transcriptionListeners.get(i).onTranscriptionStateChanged(key);
      }
    }
  }

  /** Any thread: at most one change notification per {@link #NOTIFY_INTERVAL_MS} for the transcription. */
  private static void notifyThrottled (Transcription t) {
    if (t.notifyPending.compareAndSet(false, true)) {
      UI.post(t.notifyRunnable, NOTIFY_INTERVAL_MS);
    }
  }

  // Downloads

  private static final class DownloadTask {
    final SttModel model;
    volatile boolean cancelled;

    DownloadTask (SttModel model) {
      this.model = model;
    }
  }

  // UI thread. Reuse the two normal download jobs including their resume/delete guards.
  private boolean installingHybrid;
  /** Hybrid-only active downloads and queued restarts, retained until they finish or are cancelled. UI thread. */
  private final Set<String> hybridDownloads = new HashSet<>();

  private static boolean isHybridPack (SttModel model) {
    return model == SttModel.TINY || model == SttModel.GIGA;
  }

  public void download (SttModel model) {
    if (model == SttModel.HYBRID) {
      if (isDownloaded(model)) return;
      installingHybrid = true;
      downloadPack(SttModel.TINY, true);
      downloadPack(SttModel.GIGA, true);
      notifyModel(model);
      return;
    }
    downloadPack(model, false);
  }

  private void downloadPack (SttModel model, boolean hybridOnly) {
    if (isDownloading(model) || isDownloaded(model)) {
      return;
    }
    if (hybridOnly) {
      hybridDownloads.add(model.id);
    }
    if (stoppingDownloads.containsKey(model.id) || deletingModels.contains(model.id) || pendingDeletes.contains(model.id)) {
      // the cancelled download still writes its .part file, or the files are being deleted: start again after that
      restartAfterStop.add(model.id);
      downloadProgress.put(model.id, 0f);
      notifyModel(model);
      return;
    }
    downloadProgress.put(model.id, 0f);
    Settings.instance().putBoolean(BUNDLE_PAUSED, false);
    final DownloadTask task = new DownloadTask(model);
    downloadExecutor.execute(() -> {
      boolean ok = false;
      long missingSpace = 0;
      try {
        if (task.cancelled) {
          // cancelled while waiting for a thread: nothing was written
          throw new IOException("Cancelled");
        }
        downloadFiles(task);
        ok = true;
      } catch (NoSpaceException e) {
        missingSpace = e.missingBytes;
        Log.w("STT: no space for %s, %d bytes more needed", model.id, missingSpace);
      } catch (Throwable t) {
        Log.w("STT: download of %s failed", t, model.id);
      }
      final boolean success = ok;
      final long missing = missingSpace;
      UI.post(() -> onDownloadFinished(task, success, missing));
    });
    downloads.put(model.id, task);
    notifyModel(model);
  }

  private void onDownloadFinished (DownloadTask task, boolean success, long missingSpace) {
    final SttModel model = task.model;
    // Keep deleting models hidden until the file deletion itself finishes.
    if (!pendingDeletes.contains(model.id)) {
      invalidateFileState(model);
    }
    boolean wasActive = downloads.remove(model.id, task);
    stoppingDownloads.remove(model.id, task);
    boolean autoSelect = false;
    if (wasActive) {
      downloadProgress.remove(model.id);
      boolean hybridOnly = hybridDownloads.remove(model.id);
      boolean ready = success && !task.cancelled && isDownloaded(model);
      if (installingHybrid && isHybridPack(model) && !ready) {
        installingHybrid = false;
      }
      autoSelect = ready && !hybridOnly;
    }
    // Completing a bundle for the same selection must not discard open transcripts.
    if (!success && wasActive && !task.cancelled) {
      Settings settings = Settings.instance();
      if (getSelectedModel() == null && settings.getSttModelId() != null) {
        settings.putBoolean(UPGRADE_SHOWN, false);
      }
      if (missingSpace > 0) {
        UI.showToast(Lang.getString(R.string.vg_SttNoSpace, Strings.buildSize(missingSpace)), android.widget.Toast.LENGTH_LONG);
      } else {
        UI.showToast(R.string.vg_SttDownloadFailed, android.widget.Toast.LENGTH_SHORT);
      }
    }
    if (!stoppingDownloads.containsKey(model.id)) {
      if (pendingDeletes.contains(model.id)) {
        deleteFilesWhenStopped(model);
      } else {
        restartDownload(model);
      }
    }
    if (autoSelect && getSelectedModel() == null) {
      setSelectedModel(model, true);
    }
    notifyModel(model);
  }

  private void restartDownload (SttModel model) {
    if (restartAfterStop.remove(model.id)) {
      downloadProgress.remove(model.id);
      // The stopped task may have finished writing the pack, so only keep ownership if we restart.
      downloadPack(model, hybridDownloads.remove(model.id));
    }
    if (installingHybrid && isHybridPack(model) && !isDownloading(SttModel.TINY) && !isDownloading(SttModel.GIGA) &&
        isDownloaded(SttModel.HYBRID)) {
      setSelectedModel(SttModel.HYBRID);
    }
  }

  public void cancelDownload (SttModel model) {
    if (model == SttModel.HYBRID) {
      installingHybrid = false;
      if (hybridDownloads.contains(SttModel.TINY.id)) cancelDownload(SttModel.TINY);
      if (hybridDownloads.contains(SttModel.GIGA.id)) cancelDownload(SttModel.GIGA);
      notifyModel(model);
      return;
    }
    if (isHybridPack(model)) installingHybrid = false;
    hybridDownloads.remove(model.id);
    restartAfterStop.remove(model.id);
    DownloadTask task = downloads.remove(model.id);
    if (task != null) {
      // Not Future.cancel(): a task cancelled before it starts would never report back, and the model
      // would stay "stopping" forever. The task checks the flag between buffers and finishes on its own.
      if (model == getSelectedModel()) {
        Settings.instance().putBoolean(BUNDLE_PAUSED, true);
      }
      task.cancelled = true;
      stoppingDownloads.put(model.id, task);
      partialCache.remove(model.id);
    }
    downloadProgress.remove(model.id);
    notifyModel(model);
  }

  /** Deletes the model, or the files left by a stopped download. */
  public void delete (SttModel model) {
    if (model == SttModel.HYBRID) return; // Only the two physical packs can be removed.
    cancelDownload(model);
    if (model == SttModel.TINY) coreReady = false;
    downloadedCache.put(model.id, false);
    partialCache.put(model.id, false);
    if (getSelectedModel() == model || getSelectedModel() == SttModel.HYBRID) {
      setSelectedModel(null);
    }
    // a download requested before the files are gone waits for the deletion
    pendingDeletes.add(model.id);
    submitRecognitionTask(false, () -> {
      synchronized (engineLock) {
        if ((model.id.equals(engineModelId) || SttModel.HYBRID.id.equals(engineModelId)) && engine != null) {
          engine.release();
          engine = null;
          engineModelId = null;
        }
      }
      UI.post(() -> deleteFilesWhenStopped(model));
    });
  }

  /** Model ids whose files are deleted once their cancelled download has stopped writing. UI thread. */
  private final Set<String> pendingDeletes = new HashSet<>();

  /** UI thread. A cancelled download still writing its .part would leave it behind: wait for it to stop. */
  private void deleteFilesWhenStopped (SttModel model) {
    if (!pendingDeletes.contains(model.id) || stoppingDownloads.containsKey(model.id)) {
      // already deleted, or onDownloadFinished() calls this again once the download has stopped
      return;
    }
    pendingDeletes.remove(model.id);
    // a download requested meanwhile waits for the deletion (see download())
    deletingModels.add(model.id);
    downloadExecutor.submit(() -> {
      deleteRecursive(getModelDir(model));
      UI.post(() -> {
        deletingModels.remove(model.id);
        invalidateFileState(model);
        restartDownload(model);
        notifyModel(model);
      });
    });
  }

  /** Model ids whose directory is being deleted. UI thread. */
  private final Set<String> deletingModels = new HashSet<>();

  private static void deleteRecursive (File file) {
    File[] children = file.listFiles();
    if (children != null) {
      for (File child : children) {
        deleteRecursive(child);
      }
    }
    //noinspection ResultOfMethodCallIgnored
    file.delete();
  }

  /** Not enough free space for the files of a model. */
  private static class NoSpaceException extends IOException {
    final long missingBytes;

    NoSpaceException (long missingBytes) {
      super("No space left");
      this.missingBytes = missingBytes;
    }
  }

  /** Kept free on the device after a download, so the phone does not run out of space because of a model. */
  private static final long SPACE_RESERVE = 300L * 1024 * 1024;

  private void downloadFiles (DownloadTask task) throws IOException {
    final SttModel model = task.model;
    File dir = getModelDir(model);
    final long total = model.totalSize();
    long done = 0;
    // check the space before writing gigabytes: a full disk breaks the app and the whole phone, not only the download
    long needed = 0;
    for (SttModel.FileSpec spec : model.files) {
      File target = new File(dir, spec.name);
      if (target.exists() && target.length() == spec.size) {
        continue;
      }
      File part = new File(target.getPath() + ".part");
      needed += spec.size - (part.exists() && part.length() <= spec.size ? part.length() : 0);
    }
    File existing = dir.exists() ? dir : getModelsDir();
    if (!existing.exists()) {
      //noinspection ResultOfMethodCallIgnored
      existing.mkdirs();
    }
    long usable = existing.getUsableSpace();
    if (needed > 0 && usable < needed + SPACE_RESERVE) {
      throw new NoSpaceException(needed + SPACE_RESERVE - usable);
    }
    for (SttModel.FileSpec spec : model.files) {
      File target = new File(dir, spec.name);
      if (target.exists() && target.length() == spec.size) {
        done += spec.size;
        continue;
      }
      if (task.cancelled) {
        throw new IOException("Cancelled");
      }
      File parent = target.getParentFile();
      if (parent != null && !parent.exists() && !parent.mkdirs()) {
        throw new IOException("mkdirs");
      }
      File part = new File(target.getPath() + ".part");
      long have = part.exists() ? part.length() : 0;
      if (have > spec.size) {
        //noinspection ResultOfMethodCallIgnored
        part.delete();
        have = 0;
      }
      if (have < spec.size) {
        HttpURLConnection connection = (HttpURLConnection) new URL(spec.url).openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", "Vibegram-X");
        if (have > 0) {
          connection.setRequestProperty("Range", "bytes=" + have + "-");
        }
        try {
          int code = connection.getResponseCode();
          if (code == HttpURLConnection.HTTP_OK) {
            have = 0;
          } else if (code == HttpURLConnection.HTTP_PARTIAL) {
            String range = connection.getHeaderField("Content-Range");
            String prefix = "bytes " + have + "-";
            if (range == null || !range.regionMatches(true, 0, prefix, 0, prefix.length())) {
              throw new IOException("Unexpected range for " + spec.name);
            }
          } else {
            throw new IOException("HTTP " + code + " for " + spec.url);
          }
          try (InputStream in = connection.getInputStream(); OutputStream out = new FileOutputStream(part, have > 0)) {
            byte[] buffer = new byte[128 * 1024];
            int read;
            long lastNotify = 0;
            while ((read = in.read(buffer)) != -1) {
              if (task.cancelled) {
                throw new IOException("Cancelled");
              }
              if (read > spec.size - have) {
                throw new IOException("Size mismatch for " + spec.name);
              }
              out.write(buffer, 0, read);
              have += read;
              long now = SystemClock.uptimeMillis();
              if (now - lastNotify > 300) {
                lastNotify = now;
                final float progress = (float) ((done + have) / (double) total);
                UI.post(() -> {
                  if (downloads.get(model.id) == task) {
                    downloadProgress.put(model.id, progress);
                    for (int i = modelListeners.size() - 1; i >= 0; i--) {
                      if (i < modelListeners.size()) {
                        modelListeners.get(i).onModelDownloadProgress(model);
                      }
                    }
                  }
                });
              }
            }
          }
        } finally {
          connection.disconnect();
        }
      }
      if (part.length() != spec.size) {
        throw new IOException("Size mismatch for " + spec.name);
      }
      if (spec.sha256 != null && !spec.sha256.equalsIgnoreCase(sha256(part))) {
        //noinspection ResultOfMethodCallIgnored
        part.delete();
        throw new IOException("Checksum mismatch for " + spec.name);
      }
      if (task.cancelled) {
        throw new IOException("Cancelled");
      }
      if (!part.renameTo(target)) {
        throw new IOException("rename");
      }
      done += spec.size;
    }
  }

  static String sha256 (File file) throws IOException {
    try (InputStream in = new FileInputStream(file)) {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] buffer = new byte[256 * 1024];
      int read;
      while ((read = in.read(buffer)) != -1) {
        digest.update(buffer, 0, read);
      }
      StringBuilder b = new StringBuilder();
      for (byte x : digest.digest()) {
        b.append(String.format("%02x", x));
      }
      return b.toString();
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IOException(e);
    }
  }

  // Recognition queue

  private void submitRecognitionTask (boolean urgent, Runnable task) {
    synchronized (recognitionQueue) {
      if (urgent) {
        recognitionQueue.addFirst(task);
      } else {
        recognitionQueue.addLast(task);
      }
      scheduleRecognitionDrain();
    }
  }

  /** Called under the recognitionQueue lock. */
  private void scheduleRecognitionDrain () {
    if (!recognitionDraining) {
      recognitionDraining = true;
      recognitionExecutor.execute(this::drainRecognitionQueue);
    }
  }

  private void drainRecognitionQueue () {
    while (true) {
      final Runnable task;
      final String trimReason;
      synchronized (recognitionQueue) {
        task = recognitionQueue.pollFirst();
        trimReason = task == null ? pendingEngineTrim : null;
        if (task == null && trimReason == null) {
          recognitionDraining = false;
          return;
        }
        if (trimReason != null) {
          pendingEngineTrim = null;
        }
      }
      try {
        if (task != null) {
          task.run();
        } else {
          engineUseCount++;
          releaseEngine(trimReason);
        }
      } catch (Throwable t) {
        Log.e("STT: recognition task failed", t);
      }
    }
  }

  // Transcription

  /**
   * A transcription is found by the account and the file id: both stay the same while the app runs, and results live
   * only in memory. Not by remote.uniqueId: a just recorded round or voice gets it only when its upload ends, and the
   * message (keeping the old key) and the full screen player (taking the new one) did not find the same result.
   */
  public static String key (int accountId, int fileId) {
    return accountId + ":" + fileId;
  }

  private static String fullKey (String key, SttModel model) {
    return key + "@" + (model != null ? model.id : "none");
  }

  /** The active transcription or cached result for this message and the selected model. Does not create one. */
  public @Nullable Transcription peekTranscription (String key) {
    String cacheKey = fullKey(key, getSelectedModel());
    Transcription active = activeTranscriptions.get(cacheKey);
    return active != null ? active : transcriptionResults.get(cacheKey);
  }

  /** UI thread. Only completed tasks enter the bounded, access-ordered result cache. */
  private void cacheTranscription (Transcription t) {
    activeTranscriptions.remove(t.cacheKey);
    transcriptionResults.put(t.cacheKey, t);
  }

  /**
   * Recognizes the audio of a file. UI thread. The file is downloaded first (asynchronously, without holding
   * the recognition thread); the recognition is queued once its path is known.
   *
   * @param maxSeconds longer audio fails instead of taking all the memory
   * @param onDone called on the UI thread when this run produced text
   * @return false when no model is downloaded and selected
   */
  public boolean transcribe (Tdlib tdlib, TdApi.File file, String key, int maxSeconds, @Nullable Runnable onDone) {
    final SttModel model = getSelectedModel();
    if (model == null || !canRecognize(model)) {
      return false;
    }
    final String cacheKey = fullKey(key, model);
    if (activeTranscriptions.containsKey(cacheKey)) {
      return true;
    }
    transcriptionResults.remove(cacheKey);
    final Transcription t = new Transcription(key, cacheKey);
    t.state = STATE_RUNNING;
    t.expanded = true;
    t.progress = -1f;
    final int generation = ++t.generation;
    activeTranscriptions.put(cacheKey, t);
    notifyTranscription(key);
    if (file.local != null && file.local.isDownloadingCompleted) {
      // TDLib checks that the file is still there and answers right away
      t.cancelDownloadWithRun = false;
    } else {
      t.cancelDownloadWithRun = file.local == null || !file.local.isDownloadingActive;
    }
    t.downloadingFileId = file.id;
    t.downloadingTdlib = tdlib;
    tdlib.send(new TdApi.DownloadFile(file.id, 32, 0, 0, true), (result, error) -> UI.post(() -> {
      if (t.generation != generation) {
        return;
      }
      t.downloadingFileId = 0;
      t.downloadingTdlib = null;
      String path = result != null && result.local != null && result.local.isDownloadingCompleted ? result.local.path : null;
      if (path == null) {
        String message = error != null ? error.message : "File is not available";
        Log.w("STT: transcription failed: %s", message);
        fail(t, key, message);
        return;
      }
      submitRecognitionTask(false, () -> runTranscription(t, key, generation, model, path, maxSeconds, onDone));
    }));
    return true;
  }

  /** UI thread. */
  private void fail (Transcription t, String key, @Nullable String error) {
    t.text = null;
    t.subtitles = null;
    t.state = STATE_FAILED;
    t.error = error;
    t.preparing = false;
    cacheTranscription(t);
    notifyTranscriptionNow(key);
  }

  /** Recognition thread. */
  private void runTranscription (Transcription t, String key, int generation, SttModel model, String path, int maxSeconds, @Nullable Runnable onDone) {
    if (t.generation != generation) {
      return;
    }
    t.progress = 0f;
    t.shownProgress = 0f;
    t.preparing = true;
    t.lastProgressTime = t.runStartTime = SystemClock.uptimeMillis();
    t.runStartProgress = 0f;
    notifyTranscription(key);
    try {
      long startTime = SystemClock.uptimeMillis();
      AudioDecoder.FloatArray samples = AudioDecoder.decode(path, maxSeconds, () -> t.generation != generation);
      long decodeTime = SystemClock.uptimeMillis();
      if (t.generation != generation) {
        throw new IOException("Cancelled");
      }
      SttEngine engine = obtainEngine(model);
      synchronized (transcriptionLock) {
        if (t.generation != generation) {
          throw new IOException("Cancelled");
        }
        engine.resetCancel();
        runningTranscription = t;
      }
      // decoding and model loading are done: measure the speed of recognition only
      t.lastProgressTime = t.runStartTime = SystemClock.uptimeMillis();
      t.preparing = false;
      // until the first chunk is done, estimate the progress from the speed of previous messages
      float knownSpeed = Settings.instance().getSttSpeed(model.id);
      if (knownSpeed <= 0) {
        knownSpeed = 150f; // Initial ms per second of audio until the first measurement.
      }
      t.estimatedTotalMs = (long) (knownSpeed * samples.size() / (float) AudioDecoder.SAMPLE_RATE);
      String text = engine.transcribe(samples.data(), samples.size(), new SttEngine.Listener() {
        @Override
        public void onProgress (float progress) {
          if (t.generation != generation) {
            return;
          }
          if (progress > t.progress) {
            t.progress = progress;
            t.lastProgressTime = SystemClock.uptimeMillis();
          }
          notifyThrottled(t);
        }

        @Override
        public void onPartialText (String partial) {
          if (t.generation != generation || partial.equals(t.text)) {
            return;
          }
          t.text = partial;
          notifyThrottled(t);
        }
      }).replaceAll("\\s+", " ").trim();
      long end = SystemClock.uptimeMillis();
      float audioSeconds = samples.size() / (float) AudioDecoder.SAMPLE_RATE;
      long recognitionMs = end - t.runStartTime;
      Log.i(Log.TAG_VOICE, "STT: %s: %.1fs audio, decode %dms, load %dms, recognition %dms", model.id, audioSeconds, decodeTime - startTime, t.runStartTime - decodeTime, recognitionMs);
      if (audioSeconds >= 3f) {
        rememberSpeed(model.id, recognitionMs / audioSeconds);
      }
      if (t.generation != generation) {
        // cancelled while the engine was finishing its last chunk
        throw new IOException("Cancelled");
      }
      SttSubtitles subtitles = engine.takeSubtitles();
      // Commit the result on the same thread as Cancel, including the message-read callback.
      UI.post(() -> {
        if (t.generation != generation) {
          return;
        }
        t.subtitles = subtitles;
        t.text = text;
        t.preparing = false;
        t.state = STATE_DONE;
        cacheTranscription(t);
        if (onDone != null && !text.isEmpty()) {
          onDone.run();
        }
        notifyTranscriptionNow(key);
      });
    } catch (Throwable e) {
      if (t.generation != generation) {
        // the UI was already reset by cancelTranscription()
        Log.i("STT: transcription cancelled");
      } else {
        Log.w("STT: transcription failed", e);
        UI.post(() -> {
          if (t.generation == generation) {
            fail(t, key, e.getMessage());
          }
        });
      }
    } finally {
      synchronized (transcriptionLock) {
        runningTranscription = null;
      }
      scheduleEngineUnload();
    }
  }

  // Dictation

  public interface DictationCallback {
    /** UI thread. @param text recognized text, empty when no speech was found, null on failure */
    void onDictationResult (@Nullable String text);
  }

  /** True when dictation can run: a model is selected and downloaded. */
  public boolean canDictate () {
    if (!isSupported()) {
      return false;
    }
    SttModel model = getSelectedModel();
    return model != null && canRecognize(model);
  }

  /** Loads the model while the user is still speaking, so recognition starts right after the recording. */
  public void prepareDictation () {
    final SttModel model = getSelectedModel();
    if (model == null || !canRecognize(model)) {
      return;
    }
    submitRecognitionTask(true, () -> {
      try {
        obtainEngine(model);
      } catch (Throwable t) {
        Log.w("STT: dictation model load failed", t);
      }
      scheduleEngineUnload();
    });
  }

  /**
   * Recognizes dictated speech (16 kHz mono samples) with the selected model. Goes ahead of the queued
   * voice message transcriptions: the user is waiting for it in the composer.
   *
   * @return false when no model is downloaded and selected
   */
  public boolean transcribeSamples (final float[] samples, final DictationCallback callback) {
    final SttModel model = getSelectedModel();
    if (model == null || !canRecognize(model)) {
      return false;
    }
    submitRecognitionTask(true, () -> {
      String result;
      try {
        long start = SystemClock.uptimeMillis();
        SttEngine engine = obtainEngine(model);
        engine.resetCancel();
        long loaded = SystemClock.uptimeMillis();
        result = engine.transcribe(samples, null).replaceAll("\\s+", " ").trim();
        Log.i(Log.TAG_VOICE, "STT: %s: dictation %.1fs audio, load %dms, recognition %dms", model.id, samples.length / (float) AudioDecoder.SAMPLE_RATE, loaded - start, SystemClock.uptimeMillis() - loaded);
      } catch (Throwable t) {
        Log.w("STT: dictation failed", t);
        result = null;
      }
      final String text = result;
      UI.post(() -> callback.onDictationResult(text));
      scheduleEngineUnload();
    });
    return true;
  }

  private static void rememberSpeed (String modelId, float speed) {
    float old = Settings.instance().getSttSpeed(modelId);
    Settings.instance().setSttSpeed(modelId, old > 0 ? old * .5f + speed * .5f : speed);
  }

  /**
   * Unloads the model after a minute without recognition. Runs queue up on the single recognition thread,
   * so a run queued before the unload task finishes first and makes it obsolete.
   */
  private void scheduleEngineUnload () {
    final long useCount = ++engineUseCount;
    UI.post(() -> submitRecognitionTask(false, () -> {
      if (engineUseCount == useCount) {
        releaseEngine("idle " + ENGINE_IDLE_UNLOAD_MS / 1000 + "s");
      }
    }), ENGINE_IDLE_UNLOAD_MS);
  }

  /** The app went to the background or the system is low on memory: free the model when the queue is idle. */
  private void unloadEngineIfIdle (String reason) {
    synchronized (recognitionQueue) {
      if (engine != null || recognitionDraining) {
        pendingEngineTrim = reason;
        scheduleRecognitionDrain();
      }
    }
  }

  /** Recognition thread. */
  private void releaseEngine (String reason) {
    synchronized (engineLock) {
      if (engine != null) {
        Log.i(Log.TAG_VOICE, "STT: unloading %s: %s", engineModelId, reason);
        engine.release();
        engine = null;
        engineModelId = null;
      }
    }
  }

  /** Stops a running or queued transcription. UI thread. */
  public void cancelTranscription (String key) {
    Transcription t = peekTranscription(key);
    if (t == null || t.state != STATE_RUNNING) {
      return;
    }
    t.generation++;
    if (t.downloadingFileId != 0 && t.downloadingTdlib != null) {
      if (t.cancelDownloadWithRun) {
        // the download was started for the transcription only
        t.downloadingTdlib.send(new TdApi.CancelDownloadFile(t.downloadingFileId, false), t.downloadingTdlib.typedOkHandler());
      }
      t.downloadingFileId = 0;
      t.downloadingTdlib = null;
    }
    synchronized (transcriptionLock) {
      if (runningTranscription == t) {
        // The recognition thread cannot move on to another use of the engine until it clears the owner.
        SttEngine engine = this.engine;
        if (engine != null) {
          engine.cancel();
        }
      }
    }
    // Reset right away, whether the run is queued, preparing or recognizing: the engine stops on its own time.
    t.state = STATE_NONE;
    t.expanded = false;
    t.text = null;
    t.subtitles = null;
    t.preparing = false;
    t.progress = -1f;
    activeTranscriptions.remove(t.cacheKey);
    notifyTranscription(key);
  }

  /** UI thread. */
  public void setExpanded (String key, boolean expanded) {
    Transcription t = peekTranscription(key);
    if (t != null && t.expanded != expanded) {
      t.expanded = expanded;
      notifyTranscription(key);
    }
  }

  /** Recognition thread. */
  private SttEngine obtainEngine (SttModel model) throws IOException {
    synchronized (engineLock) {
      if (engine != null && model.id.equals(engineModelId)) {
        return engine;
      }
      if (engine != null) {
        engine.release();
        engine = null;
        engineModelId = null;
      }
    }
    long start = SystemClock.uptimeMillis();
    SttEngine created = SttEngine.create(model, getModelDir(model));
    synchronized (engineLock) {
      engine = created;
      engineModelId = model.id;
    }
    Log.i("STT: loaded %s in %dms", model.id, SystemClock.uptimeMillis() - start);
    return created;
  }
}
