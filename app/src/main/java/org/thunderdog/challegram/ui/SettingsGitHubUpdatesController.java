/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.thunderdog.challegram.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.view.View;

import androidx.annotation.RequiresApi;

import org.thunderdog.challegram.BuildConfig;
import org.thunderdog.challegram.R;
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

@RequiresApi(33)
final class SettingsGitHubUpdatesController extends RecyclerViewController<Void> implements View.OnClickListener {
  private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

  private enum State { IDLE, CHECKING, CURRENT, AVAILABLE, DOWNLOADING, READY, INSTALLING, CHECK_ERROR, DOWNLOAD_ERROR, INSTALL_ERROR }

  private SettingsAdapter adapter;
  private State state = State.IDLE;
  private GitHubRelease candidate;
  private GitHubUpdateInstaller.Verified apk;
  private int progress;
  private boolean openingPermission;
  private volatile boolean closed;

  static boolean isAvailable (Context context) {
    return Build.VERSION.SDK_INT >= 33 && GitHubUpdateInstaller.isReleaseChannel(context);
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
    if (state == State.IDLE) check();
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
      if (!context().getPackageManager().canRequestPackageInstalls()) {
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
