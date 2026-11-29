#!/usr/bin/env python3
"""Verify the production transfer policy with a temporary owned file and fake accounts."""
from pathlib import Path
import re
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1] / 'app/src/main/java/org/thunderdog/challegram'
manager = (root / 'telegram/TdlibManager.java').read_text()
storage = (root / 'webapp/WebAppStorage.java').read_text()
policy = re.search(r'(?ms)^  public boolean moveMiniAppStorage \([^\n]+\).*?^  }', manager)
assert policy, 'secure restore must commit through the account manager'
assert 'accountManager.moveMiniAppStorage(' in storage and 'source.renameTo(target)' not in storage
for update in ('account.setUnauthorized(', 'account.setKnownUserId(', 'account.setLoggingOut('):
    occurrence = re.search(r'synchronized \(accounts\) \{[^{}]*' + re.escape(update), manager)
    assert occurrence, f'account identity update does not share the commit lock: {update}'

fixture = '''
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;

public final class TransferTest {
  static class TdlibAccount {
    final long userId;
    final boolean unauthorized;
    boolean loggingOut;
    TdlibAccount(long userId, boolean unauthorized) {
      this.userId = userId;
      this.unauthorized = unauthorized;
    }
    long getKnownUserId() { return userId; }
    boolean isUnauthorized() { return unauthorized; }
    boolean isLoggingOut() { return loggingOut; }
  }
  final ArrayList<TdlibAccount> accounts = new ArrayList<>();
  // PRODUCTION
  static void check(boolean ok, String message) {
    if (!ok) throw new AssertionError(message);
  }
  void run(File source, File target) throws Exception {
    Files.writeString(source.toPath(), "fixture");
    accounts.add(new TdlibAccount(2, false));
    accounts.add(new TdlibAccount(0, true));
    check(!moveMiniAppStorage(1, 2, 1, source, target), "invalid receiving slot accepted");
    check(!moveMiniAppStorage(0, 3, 1, source, target), "wrong receiver accepted");
    check(!moveMiniAppStorage(0, 2, 0, source, target), "unknown owner accepted");
    check(!moveMiniAppStorage(0, 2, 2, source, target), "transfer to same owner accepted");
    accounts.get(0).loggingOut = true;
    check(!moveMiniAppStorage(0, 2, 1, source, target), "receiver logging out accepted");
    accounts.get(0).loggingOut = false;
    accounts.add(new TdlibAccount(0, false));
    check(!moveMiniAppStorage(0, 2, 1, source, target), "unresolved active identity accepted");
    accounts.remove(2);
    accounts.add(new TdlibAccount(1, false));
    check(!moveMiniAppStorage(0, 2, 1, source, target), "active source account accepted");
    check(source.isFile() && !target.exists(), "denied operations changed files");
    accounts.remove(2);
    check(moveMiniAppStorage(0, 2, 1, source, target), "eligible transfer rejected");
    check(!source.exists() && "fixture".equals(Files.readString(target.toPath())), "eligible transfer did not move the file");
    try {
      moveMiniAppStorage(0, 2, 1, source, target);
      throw new AssertionError("file system failure reported success");
    } catch (IOException expected) { }
    System.out.println("PASS: eligible file transfer and fail-closed account checks");
  }
  public static void main(String[] args) throws Exception {
    new TransferTest().run(new File(args[0]), new File(args[1]));
  }
}
'''.replace('// PRODUCTION', policy.group(0))
with tempfile.TemporaryDirectory(prefix='secure-transfer-') as directory:
    temp = Path(directory)
    java = temp / 'TransferTest.java'
    java.write_text(fixture)
    subprocess.run(['javac', '-d', directory, str(java)], check=True)
    subprocess.run(['java', '-cp', directory, 'TransferTest', str(temp / 'source'), str(temp / 'target')], check=True)
