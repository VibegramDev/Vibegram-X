#!/usr/bin/env python3
"""Exercise the Mini App result policy with synthetic selections and no files or WebView."""
from pathlib import Path
import re
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
source = (root / 'app/src/main/java/org/thunderdog/challegram/webapp/WebAppController.java').read_text()

def method(name):
    match = re.search(r'^  private [^\n]*\b' + name + r' \(', source, re.M)
    if not match:
        return ''
    start = source.index('{', match.end())
    depth = 1
    for end in range(start + 1, len(source)):
        depth += (source[end] == '{') - (source[end] == '}')
        if depth == 0:
            return source[match.start():end + 1].replace('android.app.Activity.RESULT_OK', 'RESULT_OK')
    raise AssertionError(name)

probe = r'''
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

class Probe {
  @interface Nullable {}
  static final int RESULT_OK = -1;
  interface ValueCallback<T> { void onReceiveValue(T result); }
  static class Intents { static final int ACTIVITY_RESULT_WEB_APP_FILE_CHOOSER = 111; }
  static class ContentResolver { static final String SCHEME_CONTENT = "content"; }
  static class Process { static int myUid() { return 20; } static int myPid() { return 21; } }
  static class ApplicationInfo { int uid; ApplicationInfo(int uid) { this.uid = uid; } }
  static class ProviderInfo { ApplicationInfo applicationInfo; ProviderInfo(int uid) { applicationInfo = new ApplicationInfo(uid); } }
  static class PackageManager {
    static final int PERMISSION_GRANTED = 0;
    ProviderInfo resolveContentProvider(String authority, int flags) {
      return "picker.fixture".equals(authority) ? new ProviderInfo(25) :
             "self.fixture".equals(authority) ? new ProviderInfo(20) : null;
    }
  }
  static class Context {
    final Set<Uri> grants = new HashSet<>();
    PackageManager getPackageManager() { return new PackageManager(); }
    int checkUriPermission(Uri uri, int pid, int uid, int mode) {
      return pid == Process.myPid() && uid == Process.myUid() && mode == Intent.FLAG_GRANT_READ_URI_PERMISSION && grants.contains(uri) ? 0 : -1;
    }
  }
  record Uri(String scheme, String authority) {
    String getScheme() { return scheme; }
    String getAuthority() { return authority; }
  }
  record ClipData(Uri[] uris) {
    int getItemCount() { return uris.length; }
    Item getItemAt(int i) { return new Item(uris[i]); }
  }
  record Item(Uri uri) { Uri getUri() { return uri; } }
  record Intent(int flags, Uri data, ClipData clip) {
    static final int FLAG_GRANT_READ_URI_PERMISSION = 1;
    int getFlags() { return flags; }
    Uri getData() { return data; }
    ClipData getClipData() { return clip; }
  }

  ValueCallback<Uri[]> fileChooserCallback;
  final Context ctx = new Context();
  Context context() { return ctx; }
  %s
  %s

  void expect(String label, int code, Intent intent, Uri... expected) {
    Uri[][] received = new Uri[1][];
    int[] replies = new int[1];
    fileChooserCallback = result -> { replies[0]++; received[0] = result; };
    onFileChooserResult(Intents.ACTIVITY_RESULT_WEB_APP_FILE_CHOOSER, code, intent);
    onFileChooserResult(Intents.ACTIVITY_RESULT_WEB_APP_FILE_CHOOSER, code, intent);
    if (replies[0] != 1 || !Arrays.equals(received[0], expected.length == 0 ? null : expected)) {
      throw new AssertionError(label);
    }
  }

  public static void main(String[] args) {
    var p = new Probe();
    var document = new Uri("content", "picker.fixture");
    var ungranted = new Uri("content", "unknown.fixture");
    var ownProvider = new Uri("content", "self.fixture");
    var local = new Uri("file", null);
    var grant = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    p.ctx.grants.add(document);
    p.expect("granted document", RESULT_OK, new Intent(grant, document, null), document);
    p.expect("granted multi-selection", RESULT_OK, new Intent(grant, null, new ClipData(new Uri[]{document, document})), document, document);
    p.expect("cancelled", 0, new Intent(grant, document, null));
    p.expect("selection flag is not optional", RESULT_OK, new Intent(0, document, null));
    p.ctx.grants.remove(document);
    p.expect("grant flag alone does not authorize a document", RESULT_OK, new Intent(grant, document, null));
    p.ctx.grants.addAll(Arrays.asList(document, ownProvider, ungranted, local));
    p.expect("only resolvable providers", RESULT_OK, new Intent(grant, ungranted, null));
    p.expect("self-owned providers are rejected", RESULT_OK, new Intent(grant, ownProvider, null));
    p.expect("only content URIs", RESULT_OK, new Intent(grant, local, null));
    p.expect("mixed selection fails closed", RESULT_OK, new Intent(grant, null, new ClipData(new Uri[]{document, null})));
    System.out.println("PASS: authorized single/multi selection; denied invalid, ungranted and self-owned selections; cancellation at most once");
  }
}
''' % (method('onFileChooserResult'), method('readablePickerUri'))
assert method('onFileChooserResult')
with tempfile.TemporaryDirectory() as temp:
    file = Path(temp) / 'Probe.java'
    file.write_text(probe)
    subprocess.run(['javac', str(file)], check=True)
    subprocess.run(['java', '-cp', temp, 'Probe'], check=True)
