/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.thunderdog.challegram.util;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

@SuppressWarnings("deprecation")
public final class GitHubUpdateInstaller {
  private static final String RELEASE_CERT = "e160fe58b1b4a4455e22d0460fb00423b972b33ad7a72521d42b94d2c2ba8715";
  private static final String APK_MIME_TYPE = "application/vnd.android.package-archive";
  private static final String CACHE_DIR = "vibegram-updates";
  private static final String AUTHORITY_SUFFIX = ".updates.provider";

  private GitHubUpdateInstaller () { }

  public static final class Provider extends FileProvider { }

  public static final class Verified {
    private final File file;

    private Verified (File file) { this.file = file; }

    public boolean exists () { return file.isFile(); }

    public void delete () { file.delete(); }
  }

  public static boolean isReleaseChannel (Context context) {
    if (!GitHubRelease.PACKAGE_NAME.equals(context.getPackageName())) return false;
    try {
      PackageInfo info = installed(context);
      return GitHubRelease.abi(version(info)) != null && hasReleaseSigner(info);
    } catch (PackageManager.NameNotFoundException | RuntimeException e) {
      return false;
    }
  }

  public static long installedVersion (Context context) throws IOException {
    try {
      PackageInfo info = installed(context);
      if (!hasReleaseSigner(info)) throw new IOException("Not the Vibegram release channel");
      return version(info);
    } catch (PackageManager.NameNotFoundException e) {
      throw new IOException("Cannot read the installed app", e);
    }
  }

  private static PackageInfo installed (Context context) throws PackageManager.NameNotFoundException {
    return context.getPackageManager().getPackageInfo(GitHubRelease.PACKAGE_NAME, signingFlags());
  }

  private static int signingFlags () {
    return Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
  }

  private static long version (PackageInfo info) {
    return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
  }

  private static boolean hasReleaseSigner (PackageInfo info) {
    Signature[] signers;
    if (Build.VERSION.SDK_INT >= 28) {
      if (info.signingInfo == null) return false;
      signers = info.signingInfo.getApkContentsSigners();
    } else {
      signers = info.signatures;
    }
    if (signers == null || signers.length != 1) return false;
    byte[] sha = GitHubRelease.newSha256().digest(signers[0].toByteArray());
    byte[] expected = new byte[32];
    for (int i = 0; i < expected.length; i++) {
      expected[i] = (byte) Integer.parseInt(RELEASE_CERT.substring(2 * i, 2 * i + 2), 16);
    }
    return MessageDigest.isEqual(expected, sha);
  }

  public static Verified download (Context context, GitHubRelease release, GitHubRelease.Cancellation cancellation,
                               GitHubRelease.Progress progress) throws IOException {
    if (release.versionCode <= installedVersion(context)) throw new IOException("Update is no longer newer");
    File cache = Build.VERSION.SDK_INT >= 24 ? new File(context.getCacheDir(), CACHE_DIR) :
      context.getDir(CACHE_DIR, Context.MODE_PRIVATE);
    if (!cache.isDirectory() && !cache.mkdir()) throw new IOException("Cannot create a private update directory");
    File[] files = cache.listFiles();
    if (files != null) {
      long oldest = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1);
      for (File file : files) {
        if (file.lastModified() < oldest) file.delete();
      }
    }
    File file = File.createTempFile("update-", ".apk", cache);
    boolean verified = false;
    try {
      try (FileOutputStream output = new FileOutputStream(file)) {
        release.download(output, cancellation, progress);
      }
      // No other process can write to this cache; the installer only gets a read grant.
      if (!file.setReadOnly() || cancellation.cancelled()) throw new IOException("Update download stopped");
      verify(context, file, release.versionCode);
      verified = true;
      return new Verified(file);
    } finally {
      if (!verified) file.delete();
    }
  }

  @SuppressWarnings("deprecation") // Android 13 only collects/verifies archive certificates with GET_SIGNATURES.
  static void verify (Context context, File file, int expectedVersion) throws IOException {
    long current = installedVersion(context);
    PackageInfo archive = context.getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(),
      signingFlags() | PackageManager.GET_SIGNATURES);
    if (archive == null || expectedVersion % 1000 != current % 1000 ||
      !GitHubRelease.acceptsApk(archive.packageName, version(archive), current,
      expectedVersion, hasReleaseSigner(archive), archive.applicationInfo != null &&
        (Build.VERSION.SDK_INT < 24 || archive.applicationInfo.minSdkVersion <= Build.VERSION.SDK_INT)) ||
      !matchesAbi(file, GitHubRelease.abi(current))) {
      throw new IOException("APK is not a compatible, newer Vibegram release");
    }
  }

  private static boolean matchesAbi (File file, String abi) throws IOException {
    if (abi == null) return false;
    String prefix = "lib/" + abi + "/";
    try (ZipFile apk = new ZipFile(file)) {
      if (apk.getEntry(prefix + "libtgxjni.so") == null) return false;
      Enumeration<? extends ZipEntry> entries = apk.entries();
      while (entries.hasMoreElements()) {
        String name = entries.nextElement().getName();
        if (name.startsWith("lib/") && name.endsWith(".so") && !name.startsWith(prefix)) return false;
      }
      return true;
    }
  }

  public static Intent unknownSourcesSettings (Context context) throws IOException {
    return restrictToSystem(context, new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
      Uri.fromParts("package", context.getPackageName(), null)), false);
  }

  @SuppressWarnings("deprecation") // The system confirmation activity consumes a private, read-only URI.
  public static Intent installIntent (Context context, Verified verifiedApk) throws IOException {
    if (!verifiedApk.exists()) throw new IOException("Update file is no longer available");
    Uri uri;
    if (Build.VERSION.SDK_INT >= 24) {
      uri = FileProvider.getUriForFile(context, context.getPackageName() + AUTHORITY_SUFFIX, verifiedApk.file);
    } else {
      // Pre-N installers require a file URI. Only the verified public APK is readable;
      // the dedicated directory is traversable, never listable or writable by other apps.
      File dir = verifiedApk.file.getParentFile();
      if (dir == null || !dir.setExecutable(true, false) || !verifiedApk.file.setReadable(true, false)) {
        throw new IOException("Cannot expose verified APK to legacy installer");
      }
      uri = Uri.fromFile(verifiedApk.file);
    }
    Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri, APK_MIME_TYPE)
      .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT, true);
    return restrictToSystem(context, intent, true);
  }

  private static Intent restrictToSystem (Context context, Intent intent, boolean installer) throws IOException {
    PackageManager pm = context.getPackageManager();
    for (ResolveInfo match : pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)) {
      if (match.activityInfo != null && match.activityInfo.exported &&
        (match.activityInfo.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 && (!installer ||
        pm.checkPermission(Manifest.permission.INSTALL_PACKAGES, match.activityInfo.packageName) == PackageManager.PERMISSION_GRANTED)) {
        return intent.setComponent(new ComponentName(match.activityInfo.packageName, match.activityInfo.name));
      }
    }
    throw new IOException("No trusted system activity for update");
  }
}
