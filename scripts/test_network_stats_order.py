#!/usr/bin/env python3
"""Exercise production network statistics with synthetic TDLib counters; no native client."""
import os
from pathlib import Path
import re
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
source = root / 'app/src/main/java/org/thunderdog/challegram/data/TGNetworkStats.java'
tdlib = root / ('tdlib/build/intermediates/compile_library_classes_jar/'
                'latestRelease/bundleLibCompileToJarLatestRelease/classes.jar')
assert tdlib.is_file(), 'Run :tdlib:bundleLibCompileToJarLatestRelease before this fixture'
java_home = os.environ.get('JAVA_HOME')

def jdk(tool):
    return str(Path(java_home) / 'bin' / tool) if java_home else tool

strings = sorted(set(re.findall(r'R\.string\.(\w+)', source.read_text())))
ids = '\n'.join(f'public static final int {key} = {i};' for i, key in enumerate(strings, 1))
package = 'org/thunderdog/challegram/'
files = {
    package + 'R.java': 'package org.thunderdog.challegram; public class R { public static class string {\n' + ids + '\n}}',
    package + 'core/Lang.java': '''package org.thunderdog.challegram.core;
        public class Lang {
          public static String getString(int id, Object... args) { return ""; }
          public static String dateYearShortTime(int time, java.util.concurrent.TimeUnit unit) { return ""; }
        }''',
    package + 'tool/Strings.java': '''package org.thunderdog.challegram.tool;
        public class Strings {
          public static String buildSize(long bytes) { return Long.toString(bytes); }
          public static String buildDuration(long duration) { return Long.toString(duration); }
        }''',
    package + 'ui/ListItem.java': '''package org.thunderdog.challegram.ui;
        public class ListItem {
          public static final int TYPE_EMPTY_OFFSET_SMALL=1, TYPE_HEADER=2, TYPE_SHADOW_TOP=3,
            TYPE_SHADOW_BOTTOM=4, TYPE_VALUED_SETTING=5, TYPE_SEPARATOR_FULL=6;
          public final int type, label;
          public String value;
          public ListItem(int type) { this(type, 0, 0, 0); }
          public ListItem(int type, int id, int icon, int label) { this.type=type; this.label=label; }
          public ListItem setStringValue(String value) { this.value=value; return this; }
        }''',
    'Probe.java': '''import java.util.*;
        import org.drinkless.tdlib.TdApi;
        import org.thunderdog.challegram.R;
        import org.thunderdog.challegram.data.TGNetworkStats;
        import org.thunderdog.challegram.ui.ListItem;
        public class Probe {
          static TdApi.NetworkStatisticsEntry file(TdApi.FileType type, long sent, long received) {
            return new TdApi.NetworkStatisticsEntryFile(type, new TdApi.NetworkTypeWiFi(), sent, received);
          }
          public static void main(String[] args) {
            TGNetworkStats stats = new TGNetworkStats(new TdApi.NetworkStatistics(0, new TdApi.NetworkStatisticsEntry[]{
              file(new TdApi.FileTypePhoto(), 900, 0),
              file(new TdApi.FileTypeVideo(), 0, 600),
              file(new TdApi.FileTypeDocument(), 500, 100),
              file(new TdApi.FileTypeAudio(), 0, 0)
            }));
            ArrayList<ListItem> rows = new ArrayList<>();
            stats.buildEntries(rows, TGNetworkStats.TYPE_WIFI);
            List<Integer> headers = rows.stream().filter(item -> item.type == ListItem.TYPE_HEADER).map(item -> item.label).toList();
            List<Integer> expected = List.of(R.string.Photos, R.string.Videos, R.string.Files, R.string.TotalDataUsage);
            if (!headers.equals(expected)) {
              throw new AssertionError("sent-only photos must precede mostly received categories; labels=" + headers + ", expected=" + expected);
            }
            int end = rows.size();
            ListItem sent = rows.get(end - 4), received = rows.get(end - 2);
            if (sent.label != R.string.Sent || !"1400".equals(sent.value) ||
                received.label != R.string.CountReceived || !"700".equals(received.value)) {
              throw new AssertionError("sent/received totals did not survive the category sort");
            }
            System.out.println("PASS network categories ordered by sent + received; ties and totals preserved");
          }
        }''',
}

with tempfile.TemporaryDirectory(prefix='network-stats-') as temp:
    out = Path(temp)
    for name, text in files.items():
        path = out / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)
    subprocess.run([jdk('javac'), '-proc:none', '-cp', tdlib, '-d', out, source,
                    *(out / name for name in files)], check=True)
    subprocess.run([jdk('java'), '-cp', os.pathsep.join(map(str, (out, tdlib))), 'Probe'], check=True)
