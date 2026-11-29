#!/usr/bin/env python3
"""Exercise Data Saver's connection transitions without network or account access."""
import re
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / 'app/src/main/java/org/thunderdog/challegram'
SOURCE = (ROOT / 'telegram/TdlibFilesManager.java').read_text()
WATCHDOG = (ROOT / 'core/WatchDog.java').read_text()


def extract(pattern, source, flags=re.M):
    match = re.search(pattern, source, flags)
    assert match is not None, f'Production source no longer matches {pattern}'
    return match.group()


def member(signature):
    return extract(r'^  ' + re.escape(signature) + r' \{.*?^  }$', SOURCE, re.M | re.S)


def int_constants(source, prefix, names):
    return '\n'.join(extract(r'\bstatic final int ' + prefix + name + r' = [^;]+;', source) for name in names)


constants = int_constants(SOURCE, 'DATASAVER_FLAG_', ('ENABLED', 'WHEN_MOBILE', 'WHEN_ROAMING'))
connection_types = int_constants(WATCHDOG, 'CONNECTION_TYPE_', ('MOBILE', 'ROAMING', 'WIFI'))
suppressed = extract(r'^  private int autoDataSaverSuppressedFor = [^;]+;', SOURCE)
production = '\n'.join(member(signature) for signature in (
    'private boolean isDataSaverEventuallyEnabled (int connectionState)',
    'public boolean isDataSaverActive ()',
    'public boolean isDataSaverAlwaysEnabled ()',
    'public boolean isDataSaverEventuallyEnabled ()',
    'public boolean setDataSaverEnabled (boolean isEnabled)',
    'public void onConnectionTypeChanged (int oldConnectionType, int connectionType)',
))
program = '''
public class DataSaverTransition {
  static final class WatchDog {
    %s
    int connectionType;
    int getConnectionType() { return connectionType; }
  }
  static final class Context {
    final WatchDog watchDog = new WatchDog();
    WatchDog watchDog() { return watchDog; }
  }
  static final class Tdlib {
    final Context context = new Context();
    Context context() { return context; }
  }
  %s
  %s
  final Tdlib tdlib = new Tdlib();
  int datasaverFlags, cancellations, saves;
  void cancelAllPendingDownloads() { cancellations++; }
  void saveDataSaverSettings() { saves++; }
  %s

  DataSaverTransition(int type, int flags) {
    tdlib.context.watchDog.connectionType = type;
    datasaverFlags = flags;
  }
  void transition(int type) {
    var network = tdlib.context.watchDog;
    int old = network.connectionType;
    network.connectionType = type;
    onConnectionTypeChanged(old, type);
  }
  static void check(boolean ok, String message) {
    if (!ok) throw new AssertionError(message);
  }
  public static void main(String[] args) {
    int mobile = WatchDog.CONNECTION_TYPE_MOBILE;
    int roaming = WatchDog.CONNECTION_TYPE_ROAMING;
    int wifi = WatchDog.CONNECTION_TYPE_WIFI;
    int auto = DATASAVER_FLAG_WHEN_MOBILE | DATASAVER_FLAG_WHEN_ROAMING;
    for (int from : new int[]{mobile, roaming}) {
      int to = from == mobile ? roaming : mobile;
      var manualOff = new DataSaverTransition(from, auto);
      check(manualOff.isDataSaverActive(), "automatic setting starts on");
      manualOff.setDataSaverEnabled(false);
      check(!manualOff.isDataSaverActive() && manualOff.saves == 0, "manual off does not clear auto rules");
      manualOff.transition(from);
      check(!manualOff.isDataSaverActive() && manualOff.cancellations == 0, "same type preserves override");
      manualOff.transition(to);
      check(manualOff.isDataSaverActive() && manualOff.cancellations == 1,
        "auto re-enabled on connection change but pending downloads were not cancelled: " + from + " -> " + to);
      manualOff.transition(from);
      check(manualOff.isDataSaverActive() && manualOff.cancellations == 1, "auto-to-auto without override must not cancel again");
    }
    var reset = new DataSaverTransition(mobile, auto);
    reset.setDataSaverEnabled(false);
    reset.transition(wifi);
    check(!reset.isDataSaverActive() && reset.cancellations == 0, "Wi-Fi leaves saver inactive");
    reset.transition(mobile);
    check(reset.isDataSaverActive() && reset.cancellations == 1, "return to mobile resets manual override");
    var toggle = new DataSaverTransition(mobile, auto);
    toggle.setDataSaverEnabled(false);
    toggle.setDataSaverEnabled(true);
    check(toggle.isDataSaverAlwaysEnabled() && toggle.cancellations == 1 && toggle.saves == 1,
      "explicit on cancels pending downloads and persists manual flag");
    System.out.println("PASS manual-off mobile/roaming, same-type, Wi-Fi reset, normal auto-to-auto and explicit on");
  }
}
''' % (connection_types, constants, suppressed, production)

with tempfile.TemporaryDirectory(prefix='vg-datasaver-') as directory:
    java = Path(directory) / 'DataSaverTransition.java'
    java.write_text(program)
    subprocess.run(['javac', str(java)], check=True)
    subprocess.run(['java', '-cp', directory, 'DataSaverTransition'], check=True)
