#!/usr/bin/env python3
"""Compile and execute the real downloadable STT catalog on a desktop JDK."""
from pathlib import Path
import re, subprocess, tempfile
root = Path(__file__).resolve().parents[1]
src = root / 'app/src/main/java/org/thunderdog/challegram/stt/SttModel.java'
with tempfile.TemporaryDirectory() as d:
    w = Path(d)
    files = {
      'androidx/annotation/Nullable.java': 'package androidx.annotation; public @interface Nullable {}',
      'androidx/annotation/StringRes.java': 'package androidx.annotation; public @interface StringRes {}',
      'org/thunderdog/challegram/core/Lang.java': 'package org.thunderdog.challegram.core; public class Lang { public static String getString(int n, String x){return x;} public static String formatNumber(double x){return ""+x;} }',
      'org/thunderdog/challegram/R.java': 'package org.thunderdog.challegram; public class R { public static class string {' + ''.join('public static final int '+s+'='+str(i)+';' for i,s in enumerate(sorted(set(re.findall(r'R.string.(\w+)', src.read_text()))))) + '} }',
      'CatalogTest.java': '''import org.thunderdog.challegram.stt.SttModel;
public class CatalogTest {
 public static void main(String[] args) {
  SttModel tiny = SttModel.find("telegram_tinyasr_en_ru_uk");
  if (tiny == null) throw new AssertionError("Telegram TinyASR is missing");
  if (SttModel.ALL.length != 3 || SttModel.ALL[0]!=tiny) throw new AssertionError("Expected three modes");
  if (tiny.files.length!=7 || tiny.totalSize()!=63152841L) throw new AssertionError("TinyASR + Vosk pack");
  for (SttModel.FileSpec f : tiny.files) {
   if (!f.url.contains(f.name.startsWith("vosk-small-ru/") ? "/e18123ee13f694036a1eea82eb43f9895387cb59/" : "/5144cc9dc6251fc6f451d59f3431e1664ab07fc3/models/") || f.sha256 == null || !f.sha256.matches("[a-f0-9]{64}")) throw new AssertionError("unpinned file");
  }
  for (String id : new String[]{"futo_74", "futo_244", "parakeet_ultra"}) if (SttModel.find(id)!=null) throw new AssertionError(id);
  SttModel giga=SttModel.find("gigaam_v3_e2e"), hybrid=SttModel.find("gigaam_tinyasr");
  if(giga==null || giga.files.length!=4 || hybrid==null || hybrid.totalSize()!=tiny.totalSize()+giga.totalSize()) throw new AssertionError("shared packs");
  for(SttModel.FileSpec f:giga.files) if(!f.url.contains("/c0acd38c8aeb2bdc04da221bd661ffcdb9645f7d/") || !f.sha256.matches("[a-f0-9]{64}")) throw new AssertionError(f.name);
  System.out.println("PASS three modes, two pinned packs");
 }
}'''
    }
    for p,s in files.items():
        f=w/p;f.parent.mkdir(parents=True,exist_ok=True);f.write_text(s)
    subprocess.run(['javac','-d',d,str(src),*[str(w/p) for p in files]],check=True)
    subprocess.run(['java','-cp',d,'CatalogTest'],check=True)

# One install action for all seven files; old selected installations upgrade automatically.
ui = (src.parent.parent / 'ui/SettingsVoiceTranscriptionController.java').read_text()
manager = (src.parent / 'SttManager.java').read_text()
assert 'vg_SttShortDownload' not in ui, 'separate short-answer download'
assert 'ensureSelectedBundle' in manager, 'old installations left without Vosk'
assert 'if (wasActive)' in manager and 'success && !task.cancelled && isDownloaded(model)' in manager, 'partial download selected'
assert 'ready && !hybridOnly' in manager, 'hybrid-only pack selected on its own'
