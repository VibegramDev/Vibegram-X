/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.thunderdog.challegram.util;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

/** The public release feed is metadata, not a signing authority. */
public final class GitHubRelease {
  public static final String PACKAGE_NAME = "dev.vibegram.x";
  private static final String REPOSITORY = "VibegramDev/Vibegram-X";
  private static final String API = "https://api.github.com/repos/" + REPOSITORY + "/releases";
  private static final String DOWNLOAD = "https://github.com/" + REPOSITORY + "/releases/download/";
  private static final Pattern ASSET = Pattern.compile("Vibegram-X-([1-9][0-9]{0,9})-([a-z0-9_-]+)-release\\.apk");
  private static final Pattern TAG = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
  private static final Pattern SHA256 = Pattern.compile("sha256:[0-9a-f]{64}");
  private static final long MAX_APK_BYTES = 100L * 1024 * 1024;
  private static final int MAX_METADATA_BYTES = 1024 * 1024;

  public interface Cancellation { boolean cancelled (); }
  public interface Progress { void update (long bytes); }

  public final int versionCode;
  public final long size;
  private final byte[] digest;
  public final String tag;
  final URI url;

  private GitHubRelease (int versionCode, long size, byte[] digest, String tag, URI url) {
    this.versionCode = versionCode;
    this.size = size;
    this.digest = digest;
    this.tag = tag;
    this.url = url;
  }

  // The installed manifest, not BuildConfig, identifies which split was installed.
  static String abi (long version) {
    return switch ((int) (version % 100)) {
      case 1 -> "armeabi-v7a";
      case 2 -> "arm64-v8a";
      case 3 -> "x86";
      case 4 -> "x86_64";
      default -> null;
    };
  }

  private static String assetVariant (long version) {
    String abi = abi(version);
    if (abi == null) return null;
    return switch ((int) (version % 1000 / 100)) {
      case 0 -> abi.equals("armeabi-v7a") || abi.equals("x86") ? "legacy-" + abi : null;
      case 1 -> "lollipop-" + abi;
      case 2 -> "marshmallow-" + abi;
      case 3 -> "nop-" + abi;
      case 4 -> "qrs-" + abi;
      case 5 -> abi; // Keep the original ARM64 asset name for existing clients.
      default -> null;
    };
  }

  static GitHubRelease parse (String json, long installed) throws IOException {
    try {
      JSONObject release = new JSONObject(json);
      if (release.getBoolean("draft") || release.getBoolean("prerelease")) return null;
      String tag = release.getString("tag_name");
      if (!TAG.matcher(tag).matches()) throw new IOException("Unsupported release tag");
      JSONArray assets = release.getJSONArray("assets");
      GitHubRelease result = null;
      for (int i = 0; i < assets.length(); i++) {
        JSONObject asset = assets.getJSONObject(i);
        String name = asset.getString("name");
        Matcher match = ASSET.matcher(name);
        if (!match.matches()) continue;
        long version = Long.parseLong(match.group(1));
        if (version > Integer.MAX_VALUE) throw new IOException("Invalid release version");
        if (version <= installed || version % 1000 != installed % 1000 || !match.group(2).equals(assetVariant(version))) continue;
        if (result != null) throw new IOException("Ambiguous release APK");
        Object rawSize = asset.get("size");
        if (!(rawSize instanceof Integer || rawSize instanceof Long)) throw new IOException("Invalid APK size");
        long size = ((Number) rawSize).longValue();
        String sha = asset.getString("digest");
        String expectedUrl = DOWNLOAD + tag + "/" + name;
        if (size <= 0 || size > MAX_APK_BYTES || !SHA256.matcher(sha).matches() ||
          !"uploaded".equals(asset.getString("state")) || !expectedUrl.equals(asset.getString("browser_download_url"))) {
          throw new IOException("Invalid release asset");
        }
        byte[] digest = new byte[32];
        for (int j = 0; j < digest.length; j++) {
          int start = 7 + j * 2;
          digest[j] = (byte) Integer.parseInt(sha.substring(start, start + 2), 16);
        }
        result = new GitHubRelease((int) version, size, digest, tag, URI.create(expectedUrl));
      }
      return result;
    } catch (JSONException | IllegalArgumentException e) {
      throw new IOException("Invalid release metadata", e);
    }
  }

  public static GitHubRelease check (long installed, Cancellation cancellation) throws IOException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(35);
    String metadata = getMetadata(API + "/latest", deadline, cancellation, true);
    if (metadata == null) {
      // GitHub also returns 404 for a missing/private repository. Require a readable releases list.
      try {
        new JSONArray(getMetadata(API + "?per_page=1", deadline, cancellation, false));
      } catch (JSONException e) {
        throw new IOException("Invalid releases list", e);
      }
      return null;
    }
    return parse(metadata, installed);
  }

  private static String getMetadata (String url, long deadline, Cancellation cancellation, boolean allowNotFound) throws IOException {
    guard(cancellation, deadline);
    HttpsURLConnection connection = open(URI.create(url));
    try {
      connection.setRequestProperty("Accept", "application/vnd.github+json");
      int status = connection.getResponseCode();
      if (allowNotFound && status == 404) return null;
      if (status != 200) throw new IOException("GitHub API HTTP " + status);
      try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
        copy(input, output, MAX_METADATA_BYTES, null, cancellation, ignored -> {}, deadline);
        return new String(output.toByteArray(), "UTF-8");
      }
    } finally {
      connection.disconnect();
    }
  }

  static boolean allowsRedirect (URI target) {
    String host = target.getHost();
    return "https".equalsIgnoreCase(target.getScheme()) && target.getPort() == -1 &&
      target.getRawUserInfo() == null && target.getRawFragment() == null &&
      ("release-assets.githubusercontent.com".equalsIgnoreCase(host) || "objects.githubusercontent.com".equalsIgnoreCase(host));
  }

  private static HttpsURLConnection open (URI url) throws IOException {
    HttpsURLConnection connection = (HttpsURLConnection) url.toURL().openConnection();
    tgx.flavor.Flavor.prepareWebProxyDocument(connection); // Enable TLS 1.2 on Android 4.x.
    connection.setInstanceFollowRedirects(false);
    connection.setConnectTimeout(12000);
    connection.setReadTimeout(15000);
    connection.setUseCaches(false);
    connection.setRequestProperty("User-Agent", "Vibegram-X-Updater");
    return connection;
  }

  public void download (OutputStream output, Cancellation cancellation, Progress progress) throws IOException {
    URI target = url;
    long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(10);
    for (int i = 0; i <= 3; i++) {
      guard(cancellation, deadline);
      HttpsURLConnection connection = open(target);
      try {
        int status = connection.getResponseCode();
        if (status == 200) {
          try (InputStream input = connection.getInputStream()) {
            copyVerified(input, output, cancellation, progress, deadline);
          }
          return;
        }
        if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) {
          throw new IOException("GitHub asset HTTP " + status);
        }
        String location = connection.getHeaderField("Location");
        if (location == null) throw new IOException("Missing release redirect");
        try {
          target = target.resolve(location);
        } catch (IllegalArgumentException e) {
          throw new IOException("Malformed release redirect", e);
        }
        if (!allowsRedirect(target)) throw new IOException("Untrusted release redirect");
      } finally {
        connection.disconnect();
      }
    }
    throw new IOException("Too many release redirects");
  }

  public void copyVerified (InputStream input, OutputStream output, Cancellation cancellation, Progress progress) throws IOException {
    copyVerified(input, output, cancellation, progress, System.nanoTime() + TimeUnit.MINUTES.toNanos(10));
  }

  private void copyVerified (InputStream input, OutputStream output, Cancellation cancellation, Progress progress, long deadline) throws IOException {
    MessageDigest sha = newSha256();
    long count = copy(input, output, size, sha, cancellation, progress, deadline);
    if (count != size || !MessageDigest.isEqual(digest, sha.digest())) throw new IOException("APK integrity check failed");
  }

  static MessageDigest newSha256 () {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new AssertionError(e);
    }
  }

  private static long copy (InputStream input, OutputStream output, long limit, MessageDigest sha,
                            Cancellation cancellation, Progress progress, long deadline) throws IOException {
    byte[] buffer = new byte[64 * 1024];
    long count = 0;
    for (;;) {
      guard(cancellation, deadline);
      int read = input.read(buffer);
      if (read < 0) break;
      if (read > limit - count) throw new IOException("Release response exceeds size limit");
      output.write(buffer, 0, read);
      if (sha != null) sha.update(buffer, 0, read);
      count += read;
      progress.update(count);
    }
    guard(cancellation, deadline);
    return count;
  }

  private static void guard (Cancellation cancellation, long deadline) throws IOException {
    if (cancellation.cancelled() || System.nanoTime() - deadline >= 0) throw new IOException("Release request stopped");
  }

  static boolean acceptsApk (String packageName, long candidateVersion, long installedVersion,
                             long expectedVersion, boolean releaseSigner, boolean compatible) {
    return PACKAGE_NAME.equals(packageName) && candidateVersion > installedVersion &&
      candidateVersion == expectedVersion && releaseSigner && compatible;
  }
}
