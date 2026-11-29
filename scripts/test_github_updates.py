#!/usr/bin/env python3
"""Exercise the release selection, URL policy and authenticated copy on the JVM."""
from pathlib import Path
import os
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/org/thunderdog/challegram/util/GitHubRelease.java'
JSON = os.environ.get('ORG_JSON_JAR') or next(Path.home().glob('.gradle/caches/modules-2/files-2.1/org.json/json/20231013/*/*.jar'))

PROBE = '''
package org.thunderdog.challegram.util;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

public class ReleaseProbe {
  static final String HASH = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
  static final String NAME = "Vibegram-X-1835502-arm64-v8a-release.apk";
  static final String URL = "https://github.com/VibegramDev/Vibegram-X/releases/download/v1.0/" + NAME;
  static JSONObject asset () throws Exception {
    return new JSONObject().put("name", NAME).put("size", 3).put("state", "uploaded")
      .put("digest", "sha256:" + HASH).put("browser_download_url", URL);
  }
  static String release (JSONObject... assets) throws Exception {
    JSONArray items = new JSONArray();
    for (JSONObject item : assets) items.put(item);
    return new JSONObject().put("draft", false).put("prerelease", false)
      .put("tag_name", "v1.0").put("assets", items).toString();
  }
  interface Check { void run () throws Exception; }
  static void yes (boolean b) { if (!b) throw new AssertionError(); }
  static void rejects (Check c) throws Exception {
    try { c.run(); } catch (IOException expected) { return; }
    throw new AssertionError("accepted unsafe input");
  }
  public static void main (String[] args) throws Exception {
    GitHubRelease apk = GitHubRelease.parse(release(asset()), 1834502);
    yes(apk != null && apk.versionCode == 1835502 && apk.url.toString().equals(URL));
    yes(GitHubRelease.parse(release(asset()), 1835502) == null);
    yes(GitHubRelease.parse(release(asset()), 1836502) == null);
    yes(GitHubRelease.parse(release(asset().put("name", NAME.replace("release", "test"))), 1834502) == null);
    yes(GitHubRelease.parse(release(asset().put("name", NAME.replace("arm64-v8a", "x86_64"))), 1834502) == null);
    for (String flag : new String[]{"draft", "prerelease"}) {
      yes(GitHubRelease.parse(new JSONObject(release(asset())).put(flag,true).toString(), 1834502) == null);
    }
    rejects(() -> GitHubRelease.parse(release(asset(), asset()), 1834502));
    rejects(() -> GitHubRelease.parse(release(asset().put("size", 200000000)), 1834502));
    rejects(() -> GitHubRelease.parse(release(asset().put("size", 3.1)), 1834502));
    rejects(() -> GitHubRelease.parse(release(asset().put("size", "3")), 1834502));
    rejects(() -> GitHubRelease.parse(release(asset().put("state", "new")), 1834502));
    rejects(() -> GitHubRelease.parse(release(asset().remove("digest") == null ? asset() : asset().put("digest", JSONObject.NULL)), 1834502));
    rejects(() -> GitHubRelease.parse(release(asset().put("digest", "md5:" + HASH)), 1834502));
    rejects(() -> GitHubRelease.parse(release(asset().put("browser_download_url", URL + "?x=1")), 1834502));
    rejects(() -> GitHubRelease.parse(release(asset().put("browser_download_url", URL.replace("github.com", "other.invalid"))), 1834502));
    rejects(() -> GitHubRelease.parse(new JSONObject(release(asset())).put("tag_name", "../v1.0").toString(), 1834502));
    rejects(() -> GitHubRelease.parse(release(asset().put("name", NAME.replace("1835502", "9999999999"))), 1834502));
    for (String url : new String[]{"https://release-assets.githubusercontent.com/github-production-release-asset/123?a=b",
      "https://objects.githubusercontent.com/github-production-release-asset/123"}) {
      yes(GitHubRelease.allowsRedirect(new URI(url)));
    }
    for (String url : new String[]{"http://release-assets.githubusercontent.com/a", "https://release-assets.githubusercontent.com.evil.invalid/a",
      "https://evil.invalid@release-assets.githubusercontent.com/a", "https://release-assets.githubusercontent.com:8443/a",
      "https://release-assets.githubusercontent.com/a#b", "https://github.com/other/repo", "https://api.github.com/a", "file:///tmp/a", "//objects.githubusercontent.com/a"}) {
      yes(!GitHubRelease.allowsRedirect(new URI(url)));
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    apk.copyVerified(new ByteArrayInputStream("abc".getBytes(StandardCharsets.UTF_8)), out, () -> false, n -> {});
    yes(out.toString("UTF-8").equals("abc"));
    for (String data : new String[]{"ab", "abcd", "abd"}) {
      rejects(() -> apk.copyVerified(new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)), new ByteArrayOutputStream(), () -> false, n -> {}));
    }
    rejects(() -> apk.copyVerified(new ByteArrayInputStream(new byte[3]), new ByteArrayOutputStream(), () -> true, n -> {}));
    yes(GitHubRelease.acceptsApk("dev.vibegram.x", 1835502, 1834502, 1835502, true, true));
    yes(!GitHubRelease.acceptsApk("different.package", 1835502, 1834502, 1835502, true, true));
    yes(!GitHubRelease.acceptsApk("dev.vibegram.x", 1834502, 1834502, 1834502, true, true));
    yes(!GitHubRelease.acceptsApk("dev.vibegram.x", 1836502, 1834502, 1835502, true, true));
    yes(!GitHubRelease.acceptsApk("dev.vibegram.x", 1835502, 1834502, 1835502, false, true));
    yes(!GitHubRelease.acceptsApk("dev.vibegram.x", 1835502, 1834502, 1835502, true, false));
    System.out.println("PASS: release metadata, redirect policy, size/digest/cancel, package/version/signer/ABI policy");
  }
}
'''

if not SRC.is_file():
    raise AssertionError('GitHub release trust policy is missing')
with tempfile.TemporaryDirectory() as tmp:
    probe = Path(tmp) / 'ReleaseProbe.java'
    probe.write_text(PROBE)
    subprocess.run(['javac', '-cp', str(JSON), '-d', tmp, str(SRC), str(probe)], check=True)
    subprocess.run(['java', '-cp', f'{tmp}:{JSON}', 'org.thunderdog.challegram.util.ReleaseProbe'], check=True)
