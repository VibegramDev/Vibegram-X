#!/usr/bin/env python3
"""Account settings own the editable username row; root Settings only displays the current user's handle."""
from pathlib import Path
p=Path(__file__).resolve().parents[1]/'app/src/main/java/org/thunderdog/challegram/ui'
main=(p/'SettingsController.java').read_text();account=(p/'SettingsAccountController.java').read_text()
assert 'R.id.btn_username' not in main and 'setUsername (' not in main, 'root screen duplicates the account editor it no longer creates'
assert 'R.id.btn_username' in account and 'R.id.btn_vgAccount' in main and 'new SettingsAccountController(' in main
assert 'public void onMyUserUpdated (' in main and 'tdlib.cache().addMyUserListener(this)' in main
assert 'TdlibCache.UserDataChangeListener' not in main and 'setMyUserId (' not in main, 'root settings register a second, unused cache listener'
assert 'public void onUserFullUpdated (' in account and 'tdlib.cache().addUserDataListener(' in account
print('PASS: account settings own user editing and detailed updates; root receives only its current user')
