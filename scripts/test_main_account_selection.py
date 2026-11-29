#!/usr/bin/env python3
"""Exercise MainActivity's account selection with an in-memory account registry.

Only the selection branch is compiled. No Android Intent, running app, network,
or real account is used. --source accepts a pinned baseline MainActivity.java.
"""
import argparse
from pathlib import Path
import re
import subprocess
import tempfile


def main():
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, default=root / 'app/src/main/java/org/thunderdog/challegram/MainActivity.java')
    source = parser.parse_args().source.read_text()
    selection, = re.findall(r'(?ms)^    if \(action\.startsWith\(Intents\.ACTION_OPEN_MAIN\)\) \{\n(.*?)^      Tdlib tdlib = .*?\.account\(accountId\)\.tdlib\(\);', source)

    harness = """
import java.util.List;

public class MainAccountSelection {
  static class Intents {
    static final String ACTION_OPEN_MAIN = "test.main";
    static final String KEY_ACCOUNT_ID = "account_id";
  }
  record Extras(int id) {
    int getIntExtra(String key, int fallback) {
      return key.equals(Intents.KEY_ACCOUNT_ID) ? id : fallback;
    }
  }
  record TdlibAccount(int id) { static final int NO_ID = -1; }
  static class TdlibManager {
    static final TdlibManager MANAGER = new TdlibManager();
    final List<TdlibAccount> accounts = List.of(new TdlibAccount(0), new TdlibAccount(1));
    static TdlibManager instance() { return MANAGER; }
    boolean hasAccount(int id) { return id >= 0 && id < accounts.size(); }
    TdlibAccount currentAccount() { return accounts.get(1); }
    TdlibAccount account(int id) { return accounts.get(id); }
  }
  static class StringUtils {
    static int parseInt(String value) { return parseInt(value, 0); }
    static int parseInt(String value, int fallback) {
      try { return Integer.parseInt(value); }
      catch (NumberFormatException ignored) { return fallback; }
    }
  }
  static class Log { static void w(String message, Object... args) {} }
  static int select(int id, String suffix) {
    Extras intent = new Extras(id);
    String action = Intents.ACTION_OPEN_MAIN + suffix;
SELECTION
    return TdlibManager.instance().account(accountId).id;
  }
  static boolean check(String label, int hint, String suffix, int expected) {
    try {
      if (select(hint, suffix) != expected) throw new AssertionError("wrong local account");
      System.out.println("PASS " + label);
      return true;
    } catch (IndexOutOfBoundsException | AssertionError e) {
      System.err.println("FAIL " + label + ": " + e.getClass().getSimpleName());
      return false;
    }
  }
  public static void main(String[] args) {
    boolean ok = check("valid explicit", 1, ".0", 1);
    ok &= check("legacy fallback", -1, ".0", 0);
    ok &= check("absent fallback", -1, "", 1);
    ok &= check("stale registry index", 2, "", 1);
    ok &= check("stale registry index and valid legacy fallback", 2, ".0", 0);
    ok &= check("unknown negative registry index", -2, "", 1);
    if (!ok) System.exit(1);
  }
}
"""
    with tempfile.TemporaryDirectory(prefix='vg-main-account-') as tmp:
        f = Path(tmp) / 'MainAccountSelection.java'
        f.write_text(harness.replace('SELECTION', selection))
        subprocess.run(['javac', '-d', tmp, f], check=True)
        return subprocess.run(['java', '-cp', tmp, 'MainAccountSelection']).returncode


if __name__ == '__main__':
    raise SystemExit(main())
