#!/usr/bin/env python3
"""Exercise the settings rule policy without changing an account or calling TDLib."""
from pathlib import Path
import re
import subprocess
import sys
import tempfile


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'app/src/main/java/org/thunderdog/challegram/ui/SettingsPrivacyKeyController.java'
TDLIB = ROOT / 'tdlib/build/intermediates/javac/latestRelease/compileLatestReleaseJavaWithJavac/classes'


def block(source, declaration):
    match = re.search(r'^  ' + declaration + r' \{\n.*?^  \}', source, re.M | re.S)
    assert match, f'Declaration not found: {declaration}'
    return match[0]


source = (Path(sys.argv[1]) if len(sys.argv) == 2 else SOURCE).read_text()
mode = block(source, 'public @interface Mode')
args = block(source, 'public static class Args')
# Accept the pre-refactor controller as a behavioral control.
policies = ('supportsFullPrivacyRules',) if 'private boolean supportsFullPrivacyRules' in source else ('needNobodyOption', 'needExceptions')
policy = '\n'.join(block(source, rf'private boolean {name} \(\)') for name in policies)
checks = ', '.join(f'test::{name}' for name in policies)
assert (TDLIB / 'org/drinkless/tdlib/TdApi.class').is_file(), 'Compile tdlib latestRelease first'
with tempfile.TemporaryDirectory(prefix='privacy-policy-') as tmp:
    java = Path(tmp) / 'PrivacyRulePolicy.java'
    java.write_text('''import org.drinkless.tdlib.TdApi;
public class PrivacyRulePolicy {
''' + mode + '\n' + args.replace('@Mode ', '') + '\n' + policy + '''
  private Args arguments;
  private Args getArgumentsStrict() { return arguments; }

  private void verify(java.util.function.BooleanSupplier policy) throws Exception {
    int settings = 0;
    for (var type : TdApi.class.getDeclaredClasses()) {
      if (type.getSuperclass() != TdApi.UserPrivacySetting.class || type == TdApi.UserPrivacySettingAllowUnpaidMessages.class) continue;
      var setting = (TdApi.UserPrivacySetting) type.getConstructor().newInstance();
      arguments = new Args(setting);
      boolean expected = !(setting instanceof TdApi.UserPrivacySettingAllowFindingByPhoneNumber);
      if (policy.getAsBoolean() != expected) throw new AssertionError(type.getSimpleName());
      settings++;
    }
    if (settings < 2) throw new AssertionError("ordinary privacy cases not exercised");
    arguments = Args.newChatsPrivacy();
    if (policy.getAsBoolean()) throw new AssertionError("incoming fees must use their own exception section");
    arguments = new Args(-1, null);
    try {
      policy.getAsBoolean();
      throw new AssertionError("invalid screen mode accepted");
    } catch (UnsupportedOperationException expected) { }
    System.out.printf("PASS %d TDLib privacy keys, incoming messages and invalid mode%n", settings);
  }
  public static void main(String[] unused) throws Exception {
    var test = new PrivacyRulePolicy();
    var policies = new java.util.function.BooleanSupplier[] { ''' + checks + ''' };
    for (var policy : policies) test.verify(policy);
  }
}
''')
    subprocess.run(['java', '-cp', str(TDLIB), str(java)], check=True)
