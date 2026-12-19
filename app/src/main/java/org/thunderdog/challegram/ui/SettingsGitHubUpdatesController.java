/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.thunderdog.challegram.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.view.View;

import org.thunderdog.challegram.BuildConfig;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.navigation.AlertPopup;
import org.thunderdog.challegram.tool.Strings;
import org.thunderdog.challegram.unsorted.Settings;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.tool.Intents;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.util.GitHubRelease;
import org.thunderdog.challegram.util.GitHubUpdateInstaller;
import org.thunderdog.challegram.v.CustomRecyclerView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class SettingsGitHubUpdatesController extends RecyclerViewController<Void> implements View.OnClickListener {
  private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

  private static final String LAST_CHECK = "vg_github_checked";
  private static final String LAST_PROMPT = "vg_github_prompt";
  private static final String PROMPT_VERSION = "vg_github_prompt_version";
  private static boolean checking;
  private static long retryAfter;

  private static boolean canPrompt (MainController home) {
    return !home.isDestroyed() && home.isFocused() && !home.inTransformMode() &&
      home.context().getActivityState() == UI.State.RESUMED && home.context().hasWindowFocus() &&
      !home.context().isPasscodeShowing() && !home.context().isWindowPopupShowing() &&
      !home.context().navigation().isAnimating() && home.context().navigation().getCurrentStackItem() == home;
  }

  static void checkOnHome (MainController home) {
    if (checking || android.os.SystemClock.elapsedRealtime() < retryAfter ||
        !UpdateReminder.due(System.currentTimeMillis(), Settings.instance().getLong(LAST_CHECK, 0))) return;
    // Let navigation, unlock and startup permission requests finish first.
    home.runOnUiThreadOptional(() -> {
      if (checking || !canPrompt(home) || android.os.SystemClock.elapsedRealtime() < retryAfter ||
          !UpdateReminder.due(System.currentTimeMillis(), Settings.instance().getLong(LAST_CHECK, 0))) return;
      checking = true;
      Context app = home.context().getApplicationContext();
      WORKER.execute(() -> {
        try {
          GitHubRelease result = isAvailable(app) ?
            GitHubRelease.check(GitHubUpdateInstaller.installedVersion(app), () -> false) : null;
          UI.post(() -> {
            checking = false;
            Settings settings = Settings.instance();
            long now = System.currentTimeMillis();
            if (result != null && UpdateReminder.show(result.versionCode, settings.getInt(PROMPT_VERSION, 0),
                now, settings.getLong(LAST_PROMPT, 0))) {
              if (!canPrompt(home) || !prompt(home, result)) {
                retryAfter = android.os.SystemClock.elapsedRealtime() + 60000L;
                return;
              }
              settings.putInt(PROMPT_VERSION, result.versionCode);
              settings.putLong(LAST_PROMPT, now);
            }
            settings.putLong(LAST_CHECK, now);
          });
        } catch (IOException | RuntimeException ignored) {
          UI.post(() -> {
            checking = false;
            retryAfter = android.os.SystemClock.elapsedRealtime() + 15 * 60000L;
          });
        }
      });
    }, null, 1500L);
  }

  private static boolean prompt (MainController home, GitHubRelease release) {
    String version = release.tag.replaceFirst("^v(?=[0-9])", "");
    return home.showAlert(new AlertPopup.Builder(home.context())
      .setTitle(Lang.getString(R.string.vg_UpdatePrompt))
      .setMessage("Vibegram X " + version + "  ·  " + Strings.buildSize(release.size))
      .setNegativeButton(Lang.getString(R.string.vg_UpdateLater), null)
      .setPositiveButton(Lang.getString(R.string.vg_UpdateDownload), (dialog, which) -> {
        SettingsGitHubUpdatesController screen = new SettingsGitHubUpdatesController(home.context(), home.tdlib());
        screen.candidate = release;
        home.navigateTo(screen);
      })) != null;
  }

  private enum State { IDLE, CHECKING, CURRENT, AVAILABLE, DOWNLOADING, READY, INSTALLING, CHECK_ERROR, DOWNLOAD_ERROR, INSTALL_ERROR }

  private SettingsAdapter adapter;
  private State state = State.IDLE;
  private GitHubRelease candidate;
  private GitHubUpdateInstaller.Verified apk;
  private int progress;
  private boolean openingPermission;
  private volatile boolean closed;

  static boolean isAvailable (Context context) {
    return GitHubUpdateInstaller.isReleaseChannel(context);
  }

  SettingsGitHubUpdatesController (Context context, Tdlib tdlib) {
    super(context, tdlib);
  }

  @Override
  public int getId () {
    return R.id.controller_vgGitHubUpdates;
  }

  @Override
  public CharSequence getName () {
    return Lang.getString(R.string.vg_GitHubUpdates);
  }

  @Override
  protected void onCreateView (Context context, CustomRecyclerView recyclerView) {
    adapter = new SettingsAdapter(this);
    adapter.setSegmented();
    recyclerView.setAdapter(adapter);
    render();
  }

  @Override
  public void onFocus () {
    super.onFocus();
    if (state == State.IDLE) {
      if (candidate == null) check();
      else download();
    }
  }

  private void render () {
    ArrayList<ListItem> items = new ArrayList<>();
    items.add(new ListItem(ListItem.TYPE_DESCRIPTION, R.id.vg_update_status, 0, describe(), false));
    int action = switch (state) {
      case IDLE, CURRENT, CHECK_ERROR -> R.string.vg_CheckGitHubUpdates;
      case AVAILABLE, DOWNLOAD_ERROR -> R.string.DownloadUpdate;
      case READY, INSTALL_ERROR -> R.string.vg_InstallGitHubUpdate;
      default -> 0;
    };
    if (action != 0) {
      items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
      items.add(new ListItem(ListItem.TYPE_SETTING, R.id.vg_update_action, R.drawable.baseline_update_24, action));
      items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));
    }
    adapter.setItems(items.toArray(new ListItem[0]), false);
  }

  private CharSequence describe () {
    return switch (state) {
      case CHECKING -> Lang.getString(R.string.vg_UpdateChecking);
      case CURRENT -> Lang.getString(R.string.vg_UpdateCurrent);
      case AVAILABLE -> Lang.getString(R.string.vg_UpdateAvailable, candidate.tag);
      case DOWNLOADING -> progress < 100 ? Lang.getString(R.string.vg_UpdateDownloading, progress) : Lang.getString(R.string.vg_UpdateVerifying);
      case READY -> Lang.getString(R.string.vg_UpdateReady);
      case INSTALLING -> Lang.getString(R.string.vg_UpdateInstalling);
      case CHECK_ERROR -> Lang.getString(R.string.vg_UpdateCheckError);
      case DOWNLOAD_ERROR -> Lang.getString(R.string.vg_UpdateDownloadError);
      case INSTALL_ERROR -> Lang.getString(R.string.vg_UpdateInstallError);
      default -> BuildConfig.VERSION_NAME;
    };
  }

  private void setState (State state) {
    this.state = state;
    render();
  }

  @Override
  public void onClick (View view) {
    if (view.getId() != R.id.vg_update_action || !isForeground()) return;
    switch (state) {
      case IDLE, CURRENT, CHECK_ERROR -> check();
      case AVAILABLE, DOWNLOAD_ERROR -> download();
      case READY, INSTALL_ERROR -> install();
    }
  }

  private boolean isForeground () {
    return !closed && isFocused() && context().getActivityState() == UI.State.RESUMED && !context().isPasscodeShowing();
  }

  private void check () {
    setState(State.CHECKING);
    Context app = context().getApplicationContext();
    WORKER.execute(() -> {
      GitHubRelease result;
      try {
        if (closed) return;
        result = GitHubRelease.check(GitHubUpdateInstaller.installedVersion(app), () -> closed);
      } catch (IOException | RuntimeException e) {
        runOnUiThreadOptional(() -> setState(State.CHECK_ERROR));
        return;
      }
      runOnUiThreadOptional(() -> {
        candidate = result;
        setState(result != null ? State.AVAILABLE : State.CURRENT);
      });
    });
  }

  private void download () {
    GitHubRelease release = candidate;
    Context app = context().getApplicationContext();
    progress = 0;
    setState(State.DOWNLOADING);
    WORKER.execute(() -> {
      if (closed) return;
      GitHubUpdateInstaller.Verified downloaded;
      try {
        int[] last = {0};
        downloaded = GitHubUpdateInstaller.download(app, release, () -> closed, bytes -> {
          int percent = (int) (bytes * 100L / release.size);
          if (percent == 100 || percent >= last[0] + 5) {
            last[0] = percent;
            runOnUiThreadOptional(() -> {
              if (state == State.DOWNLOADING) {
                progress = percent;
                render();
              }
            });
          }
        });
      } catch (IOException | RuntimeException e) {
        runOnUiThreadOptional(() -> setState(State.DOWNLOAD_ERROR));
        return;
      }
      UI.post(() -> {
        if (closed) {
          downloaded.delete();
        } else {
          apk = downloaded;
          setState(State.READY);
        }
      });
    });
  }

  private void install () {
    if (!isForeground() || openingPermission) return;
    if (apk == null || !apk.exists()) {
      apk = null;
      setState(State.DOWNLOAD_ERROR);
      return;
    }
    try {
      if (Build.VERSION.SDK_INT >= 26 && !context().getPackageManager().canRequestPackageInstalls()) {
        openAlert(R.string.vg_InstallGitHubUpdate, R.string.vg_UpdatePermission, Lang.getString(R.string.Settings), (dialog, which) -> openPermissionSettings());
        return;
      }
      Intent intent = GitHubUpdateInstaller.installIntent(context(), apk);
      setState(State.INSTALLING);
      context().putActivityResultHandler(Intents.ACTIVITY_RESULT_VIBEGRAM_UPDATE, (requestCode, resultCode, data) -> {
        if (closed || resultCode == Activity.RESULT_OK) {
          apk.delete();
          apk = null;
          if (!closed) check();
        } else {
          setState(resultCode == Activity.RESULT_CANCELED ? State.READY : State.INSTALL_ERROR);
        }
      });
      context().startActivityForResult(intent, Intents.ACTIVITY_RESULT_VIBEGRAM_UPDATE);
    } catch (IOException | RuntimeException e) {
      context().putActivityResultHandler(Intents.ACTIVITY_RESULT_VIBEGRAM_UPDATE, null);
      setState(State.INSTALL_ERROR);
    }
  }

  private void openPermissionSettings () {
    if (!isForeground() || openingPermission) return;
    try {
      Intent intent = GitHubUpdateInstaller.unknownSourcesSettings(context());
      openingPermission = true;
      context().putActivityResultHandler(Intents.ACTIVITY_RESULT_VIBEGRAM_UPDATE_PERMISSION, (requestCode, resultCode, data) -> {
        openingPermission = false;
      });
      context().startActivityForResult(intent, Intents.ACTIVITY_RESULT_VIBEGRAM_UPDATE_PERMISSION);
    } catch (IOException | RuntimeException e) {
      context().putActivityResultHandler(Intents.ACTIVITY_RESULT_VIBEGRAM_UPDATE_PERMISSION, null);
      openingPermission = false;
      setState(State.INSTALL_ERROR);
    }
  }

  @Override
  public void destroy () {
    closed = true;
    if (apk != null && state != State.INSTALLING) {
      apk.delete();
      apk = null;
    }
    super.destroy();
  }
}
