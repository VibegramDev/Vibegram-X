#!/usr/bin/env python3
"""Verify operation identity and the real TDLib request mapping without sending requests."""
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/org/thunderdog/challegram'
PHONE = SRC / 'ui/PhoneController.java'


def body_at(source, name):
    start = re.search(r'\b' + name + r'\s*\([^;{}]*\)\s*\{', source).end()
    depth = 1
    for pos in range(start, len(source)):
        depth += (source[pos] == '{') - (source[pos] == '}')
        if not depth:
            return source[start:pos]
    raise AssertionError(f'unclosed method: {name}')


source = PHONE.read_text()
assert re.search(r'private\s+final\s+Mode\s+mode;', source), 'Phone form must not default to login or change operation after creation'
assert not re.search(r'\b(setMode|setIsAccountAdd|setInitialData)\s*\(', source), 'Mutable phone form operation or contact seed'
constructors = {
    'forLogin': 'LOGIN', 'forAddingAccount': 'ADD_ACCOUNT',
    'forChangingNumber': 'CHANGE_NUMBER', 'forNewContact': 'ADD_CONTACT',
}
for factory, mode in constructors.items():
    assert re.search(r'new PhoneController\([^;]+\bMode\.' + mode + r'\b', body_at(source, factory)), factory
for path in SRC.rglob('*.java'):
    if path == PHONE:
        continue
    code = re.sub(r'/\*[\s\S]*?\*/|//[^\n]*', '', path.read_text())
    assert not re.search(r'new\s+PhoneController\s*\(', code), path
routes = {
    'ui/ContactsController.java': 'forNewContact', 'ui/ContactsCallsController.java': 'forNewContact',
    'ui/PeopleController.java': 'forNewContact', 'ui/MainController.java': 'forNewContact',
    'ui/SettingsPhoneController.java': 'forChangingNumber', 'ui/IntroController.java': 'forLogin',
    'MainActivity.java': 'forLogin',
}
for name, factory in routes.items():
    calls = re.findall(r'\bPhoneController\.(for\w+)\(', (SRC / name).read_text())
    assert calls and set(calls) == {factory}, (name, calls)
tdlib_ui = (SRC / 'telegram/TdlibUi.java').read_text()
assert 'PhoneController.forNewContact(context.context(), context.tdlib(), contact)' in tdlib_ui
assert 'PhoneController.forAddingAccount(context, TdlibManager.getTdlib(accountId))' in tdlib_ui
submit = body_at(source, 'makeRequest')
assert 'openAlert(R.string.AddAccount' in submit and 'R.string.vg_RequestLoginCode' in submit
assert re.search(r'isFocused\(\).*?getPhoneNumber\(\).*?submitPhoneNumber\(', submit, re.S), 'Confirm only the displayed number on the active form'
assert 'mode != Mode.CHANGE_NUMBER' in body_at(source, 'submitPhoneNumber'), 'Only number change may open number-change code screen'

request = body_at(source, 'createPhoneRequest')
classes = ROOT / 'tdlib/build/intermediates/javac/latestRelease/compileLatestReleaseJavaWithJavac/classes'
classes = Path(os.environ.get('TDLIB_CLASSES', classes))
assert (classes / 'org/drinkless/tdlib/TdApi.class').is_file(), 'Compile the TDLib Java bindings first or set TDLIB_CLASSES'
probe = '''
import org.drinkless.tdlib.TdApi;
class PhoneProbe {
  enum Mode { LOGIN, ADD_ACCOUNT, CHANGE_NUMBER, ADD_CONTACT }
  final Mode mode;
  PhoneProbe(Mode mode) { this.mode = mode; }
  static class FakeContext { boolean locked; boolean isPasscodeShowing() { return locked; } }
  final FakeContext context = new FakeContext();
  final FakeTdlib tdlib = new FakeTdlib();
  static class R { static class string { static final int login_InvalidPhone=1, AddAccount=2, vg_RequestLoginCode=3; } }
  static class Lang { static String getString(int id) { return "Request login code"; } }
  static class Strings {
    static String getNumber(String number) { return number; }
    static String formatPhone(String number) { return number; }
  }
  static class TdlibAccount {
    static final int NO_ID = -1;
    boolean isDebug() { return false; }
  }
  static class TdlibManager { static final int SWITCH_REASON_EXISTING_NUMBER=1; }
  static class FakeManager {
    int opened = TdlibAccount.NO_ID, changed = TdlibAccount.NO_ID;
    int hasAccountWithPhoneNumber(String number, boolean debug) { return opened; }
    void changePreferredAccountId(int id, int reason, java.util.function.Consumer<Boolean> callback) {
      changed = id;
      callback.accept(true);
    }
  }
  static class FakeTdlib {
    int authSettingReads;
    final FakeManager manager = new FakeManager();
    FakeManager context() { return manager; }
    TdlibAccount account() { return new TdlibAccount(); }
    TdApi.PhoneNumberAuthenticationSettings phoneNumberAuthenticationSettings(Object context) {
      authSettingReads++;
      return new TdApi.PhoneNumberAuthenticationSettings();
    }
  }
  String getFirstName() { return "Test"; }
  String getLastName() { return "Person"; }
  record Field(String getText) { }
  Field codeView = new Field("1"), numberView = new Field("2025550123");
  String getPhoneNumber() { return "+" + codeView.getText() + numberView.getText(); }
  boolean inCountryMode, inProgress, destroyed, focused=true;
  boolean isInProgress() { return inProgress; }
  boolean hasValidNumber() { return !numberView.getText().isEmpty(); }
  boolean isDestroyed() { return destroyed; }
  boolean isFocused() { return focused; }
  boolean isAccountAdd() { return mode == Mode.ADD_ACCOUNT; }
  void showError(int id) { throw new AssertionError("unexpected error " + id); }
  void onSaveCompleted() { throw new AssertionError("unexpected save callback"); }
  interface Positive { void click(AlertPopup popup, int which); }
  static class AlertPopup {
    boolean showing = true;
    final Positive listener;
    AlertPopup(Positive listener) { this.listener = listener; }
    boolean isShowing() { return showing; }
    void cancel() { showing = false; }
    void approve() { listener.click(this, 0); showing = false; }
  }
  AlertPopup loginConfirmation;
  String presentedNumber, submittedNumber;
  AlertPopup openAlert(int title, String text, String action, Positive listener, int flags) {
    presentedNumber = text;
    return new AlertPopup(listener);
  }
  void submitPhoneNumber(String code, String number) { submittedNumber = "+"+code+number; inProgress = true; }
  boolean makeRequest() { SUBMIT_BODY }
  TdApi.Function<?> createPhoneRequest(String phone) { REQUEST_BODY }
  static void yes(boolean value) { if (!value) throw new AssertionError(); }
  public static void main(String[] args) {
    String phone = "+12025550123";
    PhoneProbe contact = new PhoneProbe(Mode.ADD_CONTACT);
    TdApi.ImportContacts request = (TdApi.ImportContacts) contact.createPhoneRequest(phone);
    yes(request.contacts.length == 1 && phone.equals(request.contacts[0].phoneNumber));
    yes("Test".equals(request.contacts[0].firstName) && "Person".equals(request.contacts[0].lastName));
    yes(contact.tdlib.authSettingReads == 0);
    for (Mode mode : new Mode[]{Mode.LOGIN, Mode.ADD_ACCOUNT}) {
      PhoneProbe login = new PhoneProbe(mode);
      yes(phone.equals(((TdApi.SetAuthenticationPhoneNumber) login.createPhoneRequest(phone)).phoneNumber));
      yes(login.tdlib.authSettingReads == 1);
    }
    TdApi.SendPhoneNumberCode change = (TdApi.SendPhoneNumberCode) new PhoneProbe(Mode.CHANGE_NUMBER).createPhoneRequest(phone);
    yes(change.type instanceof TdApi.PhoneNumberCodeTypeChange && phone.equals(change.phoneNumber));
    for (Mode mode : new Mode[]{Mode.LOGIN, Mode.ADD_CONTACT, Mode.CHANGE_NUMBER}) {
      PhoneProbe direct = new PhoneProbe(mode);
      yes(direct.makeRequest() && direct.loginConfirmation == null && phone.equals(direct.submittedNumber));
    }
    PhoneProbe account = new PhoneProbe(Mode.ADD_ACCOUNT);
    yes(account.makeRequest() && phone.equals(account.presentedNumber) && account.submittedNumber == null);
    AlertPopup first = account.loginConfirmation;
    yes(account.makeRequest() && first == account.loginConfirmation);
    first.cancel();
    yes(account.submittedNumber == null);
    yes(account.makeRequest());
    account.numberView = new Field("2025550124");
    account.loginConfirmation.approve();
    yes(account.submittedNumber == null);
    account.numberView = new Field("2025550123");
    yes(account.makeRequest());
    account.context.locked = true;
    account.loginConfirmation.approve();
    yes(account.submittedNumber == null);
    account.context.locked = false;
    yes(account.makeRequest());
    account.focused = false;
    account.loginConfirmation.approve();
    yes(account.submittedNumber == null);
    account.focused = true;
    yes(account.makeRequest());
    account.loginConfirmation.approve();
    yes(phone.equals(account.submittedNumber));
    PhoneProbe existing = new PhoneProbe(Mode.ADD_ACCOUNT);
    existing.tdlib.manager.opened = 7;
    yes(existing.makeRequest() && existing.tdlib.manager.changed == 7 && existing.loginConfirmation == null && existing.submittedNumber == null);
    System.out.println("PASS: separate operations, explicit opt-in, cancel/stale/locked rejection, existing account switches without a code");
  }
}
'''
with tempfile.TemporaryDirectory() as temp:
    src = Path(temp) / 'PhoneProbe.java'
    src.write_text(probe.replace('REQUEST_BODY', request).replace('SUBMIT_BODY', submit))
    subprocess.run(['javac', '-cp', str(classes), '-d', temp, str(src)], check=True)
    subprocess.run(['java', '-cp', f'{temp}{os.pathsep}{classes}', 'PhoneProbe'], check=True)
