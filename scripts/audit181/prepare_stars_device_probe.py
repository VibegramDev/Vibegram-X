#!/usr/bin/env python3
"""Generate an opt-in Stars test source and a Gradle overlay, never a release artifact.

Usage: python3 scripts/audit181/prepare_stars_device_probe.py /absolute/scratch/dir
Then run :app:assembleLatestRelease with -I <dir>/stars-probe.init.gradle,
--no-configuration-cache, --no-build-cache and -Dorg.gradle.unsafe.isolated-projects=false.
Keep the generated APK out of handoff; rebuild normally to restore local outputs.
Only the first page per Stars screen is short-circuited. Retry uses the usual TDLib.
"""
import json
from pathlib import Path
import sys

root = Path(__file__).resolve().parents[2]
source_path = root / 'app/src/main/java/org/thunderdog/challegram/stars/StarsTransactions.java'
out = Path(sys.argv[1]).resolve()
out.mkdir(parents=True, exist_ok=True)
source = source_path.read_text()
needle = '''    private void loadMore () {'''
assert source.count(needle) == 1
first = '''      tdlib.send(new TdApi.GetStarTransactions(ownerId, "", directionObject(), nextOffset, PAGE_SIZE), (result, error) -> UI.post(() -> {'''
assert source.count(first) == 1
source = source.replace(first, first.replace('tdlib.send', 'sendAudit181Page'))
source = source.replace(needle, '''    // Test APK only: inject at the TDLib result boundary, not in the UI renderer.
    private boolean audit181InjectedFirstError;

    private void sendAudit181Page (TdApi.GetStarTransactions query, Tdlib.ResultHandler<TdApi.StarTransactions> callback) {
      if (!audit181InjectedFirstError && query.offset.isEmpty()) {
        audit181InjectedFirstError = true;
        android.util.Log.i("VG181StarsProbe", "injected-first-page-error");
        UI.post(() -> callback.onResult(null, new TdApi.Error(503, "Isolated Stars test")), 450L);
        return;
      }
      android.util.Log.i("VG181StarsProbe", query.offset.isEmpty() ? "retry-request-first-page" : "request-next-page");
      tdlib.send(query, (result, error) -> {
        android.util.Log.i("VG181StarsProbe", error != null ? "actual-tdlib-error" : "actual-tdlib-success");
        UI.post(() -> callback.onResult(result, error), 650L);
      });
    }

''' + needle)
replacement = out / 'StarsTransactions.java'
replacement.write_text(source)
script = out / 'stars-probe.init.gradle'
script.write_text('''
import org.gradle.api.tasks.compile.JavaCompile

gradle.beforeProject { project ->
  if (project.path != ':app') return
  def overlay = new File(%s).canonicalFile
  def original = new File(%s).canonicalFile
  assert original.isFile() && overlay.isFile() && original != overlay
  project.pluginManager.withPlugin('com.android.application') {
    def variants = project.extensions.getByName('androidComponents')
    variants.onVariants(variants.selector().all(), { variant ->
      if (variant.name == 'latestRelease') variant.sources.java.addStaticSourceDirectory(overlay.parent)
    } as org.gradle.api.Action)
  }
  project.tasks.withType(JavaCompile).configureEach { t ->
    if (t.name != 'compileLatestReleaseJavaWithJavac') return
    t.exclude { entry -> entry.file.canonicalFile == original }
    t.doFirst {
      def candidates = t.source.files.findAll { it.name == 'StarsTransactions.java' }
      if (candidates != ([overlay] as Set)) throw new GradleException('Unexpected Stars source entries: ' + candidates)
      println('VG181StarsProbe: isolated overlay for ' + original.name)
    }
  }
}
''' % (json.dumps(str(replacement)), json.dumps(str(source_path))))
print(script)
