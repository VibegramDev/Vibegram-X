#!/usr/bin/env python3
"""Verify the forum editor's exact TDLib create/edit payloads."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
ui = root / 'app/src/main/java/org/thunderdog/challegram/ui'
cp = root / 'tdlib/build/intermediates/javac/latestRelease/compileLatestReleaseJavaWithJavac/classes'
source = ui / 'ForumTopicEditorState.java'
assert source.is_file(), 'creating and editing topics need a shared title/color/custom-emoji state'
harness = '''
package org.thunderdog.challegram.ui;
import org.drinkless.tdlib.TdApi.*;
class TestEditor {
  public static void main(String[] args) {
    var state = new ForumTopicEditorState(-42, null);
    state.name = "  Topic 🐈  ";
    state.cycleColor();
    var sticker = new Sticker();
    sticker.id = 712; sticker.fullType = new StickerFullTypeCustomEmoji(4321000001L, false);
    check(ForumTopicEditorState.emojiId(sticker) == 4321000001L, "custom emoji document ID");
    check(!state.selectEmoji(4321000001L, false), "non-premium cannot select an arbitrary emoji");
    state.setDefaultIcons(new Sticker[]{ sticker, sticker, new Sticker() });
    check(state.defaultIcons.size() == 1, "duplicate and non-emoji stickers excluded");
    check(state.selectEmoji(4321000001L, false), "default icon is available to every account");
    var created = state.createRequest();
    check(created.chatId == -42 && created.name.equals("Topic 🐈") && !created.isNameImplicit &&
      created.icon.color == state.color && created.icon.customEmojiId == 4321000001L, "creation keeps chosen color and icon");
    check(state.selectEmoji(744, true), "a Premium account may pick another catalog emoji");
    state.name = "🐈".repeat(128); check(state.validName(), "length is measured in code points");
    state.name += "🐈"; check(!state.validName(), "reject overlong title");
    state.name = " \n "; check(!state.validName(), "reject blank title");
    var info = new ForumTopicInfo(); info.chatId = -42; info.forumTopicId = 17; info.name = "Original";
    info.icon = new ForumTopicIcon(0xCB86DB, 123);
    state = new ForumTopicEditorState(-42, info);
    check(state.editRequest() == null, "do not submit unchanged fields");
    check(state.selectEmoji(0, false), "reset uses no emoji");
    var edited = state.editRequest();
    check(edited.chatId == -42 && edited.forumTopicId == 17 && edited.name.isEmpty() && edited.editIconCustomEmoji && edited.iconCustomEmojiId == 0,
      "reset icon without overwriting the server name");
    state.selectEmoji(123, true); state.name = "Renamed";
    edited = state.editRequest(); check(edited.name.equals("Renamed") && !edited.editIconCustomEmoji, "rename without resetting icon");
    info.isGeneral = true; state = new ForumTopicEditorState(-42, info);
    check(!state.selectEmoji(345, true) && !state.selectEmoji(0, false), "General never edits the icon");
    state.name = "General renamed"; check(!state.editRequest().editIconCustomEmoji, "General may only rename");
  }
  static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
'''.replace('" \n "', '" \\n "')
with tempfile.TemporaryDirectory() as temp:
    java = Path(temp) / 'TestEditor.java'
    java.write_text(harness)
    subprocess.run(['javac', '-cp', str(cp), '-d', temp, str(source), str(java)], check=True)
    subprocess.run(['java', '-cp', f'{temp}:{cp}', 'org.thunderdog.challegram.ui.TestEditor'], check=True)
assert 'ForumTopicEditorController.open' in (ui / 'ForumTopicActions.java').read_text(), 'list and tabs must use the new editor'
print('PASS: common topic editor, Unicode names, palette, access, General and exact requests')
