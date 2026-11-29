#!/usr/bin/env python3
"""Source contract: opening a login link must not dismiss another request."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
source = (ROOT / 'app/src/main/java/org/thunderdog/challegram/ui/OAuthSheet.java').read_text()


def section(name, next_section):
    return source.split(name, 1)[1].split(next_section, 1)[0]


notification = section('public static void showNotification (', '// Request')
entry = section('public static void openOauthLink (', '/** Login button')
assert '.setContentIntent(contentIntent)' in notification
assert '.setAutoCancel(true)' in notification, 'the notification tap must still dismiss its own notification'
assert not re.search(r'\b(cancelNotification|\.cancel)\s*\(', entry), (
    'opening an OAuth link dismisses an account-wide notification before confirming the request')
print('PASS: OAuth link open does not cancel the account notification; notification tap auto-cancels')

java = ROOT / 'app/src/main/java/org/thunderdog/challegram'
activity = (java / 'MainActivity.java').read_text()
intents = (java / 'tool/Intents.java').read_text()
notification_route = activity.split('if (action.startsWith(Intents.ACTION_OPEN_OAUTH)) {', 1)[1].split(
    'if (action.startsWith(Intents.ACTION_OPEN_CHAT))', 1)[0]
assert 'if (!Intents.isNotificationIntentTrusted(intent)) {\n        return false;\n      }' in notification_route, (
    'the internal OAuth notification route must validate its app-owned token')
assert notification_route.index('isNotificationIntentTrusted') < notification_route.index('intent.getIntExtra')
assert notification_route.index('removeNotificationIntentToken') < notification_route.index('awaitInitialization')
assert 'Intents.valueOfOAuthNotification(tdlib.id(), update.url)' in notification
assert 'PendingIntent.FLAG_ONE_SHOT | Intents.mutabilityFlags(false)' in notification
factory = intents.split('public static Intent valueOfOAuthNotification (', 1)[1].split(
    'private static long callBackToken (', 1)[0]
assert 'new Intent(UI.getContext(), MainActivity.class)' in factory
assert 'secureIntent(intent, true);' in factory
assert 'intent.putExtra(KEY_CALL_BACK_TOKEN, callBackToken());' in factory
assert 'Intents.removeNotificationIntentToken(intent);' in activity.split('Crash crash =', 1)[0]
assert '!Intents.isNotificationIntentTrusted(intent)' in activity.split('if (action.startsWith(Intents.ACTION_CALL_BACK)) {', 1)[1]
print('PASS: OAuth notification validates and consumes the app token; callback and restore retain the token guard')
