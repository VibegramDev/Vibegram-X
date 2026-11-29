#!/usr/bin/env python3
"""Exercise folder editor state without a Telegram connection or Android UI."""
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / 'app/src/main/java/org/thunderdog/challegram'
source = (APP / 'ui/EditChatFolderController.java').read_text() if len(sys.argv) == 1 else Path(sys.argv[1]).read_text()
td = (APP / 'data/TD.java').read_text()


def member(text, signature):
    match = re.search(r'^  ' + re.escape(signature) + r' \{.*?^  \}', text, re.M | re.S)
    assert match, signature
    return match.group(0)


code = f'''
import java.util.*;
import me.vkryl.core.ArrayUtils;
import me.vkryl.core.ObjectUtils;
import org.drinkless.tdlib.TdApi;
import tgx.td.Td;

class BaseController<T> {{ public void setArguments(T args) {{}} }}
class FolderEditor extends BaseController<FolderEditor.Arguments> {{
  @interface Nullable {{}}
  static final int NO_CHAT_FOLDER_ID = 0;
  static final int MAX_CHAT_FOLDER_TITLE_LENGTH = 12;
  static final TdApi.ChatFolder EMPTY_CHAT_FOLDER = TD.newChatFolder();
  int chatFolderId;
  boolean isArchive;
  TdApi.ChatFolder editedChatFolder, originChatFolder;
{member(source, 'public static class Arguments')}
{member(source, 'public void setArguments (Arguments args)')}
{member(source, 'private boolean hasUnsavedChanges ()')}
{member(source, 'private boolean canSaveChanges ()')}
  static class TD {{
{member(td, 'public static TdApi.ChatFolder newChatFolder ()')}
{member(td, 'public static TdApi.ChatFolder newChatFolder (TdApi.ChatFolderName name)')}
{member(td, 'public static boolean contentEquals (TdApi.ChatFolder lhs, TdApi.ChatFolder rhs)')}
  }}
  static class U {{
{member((APP / 'U.java').read_text(), 'public static Set<Long> unmodifiableTreeSetOf (long[] array)')}
  }}

  static void check(boolean condition, String message) {{
    if (!condition) throw new AssertionError(message);
  }}
  static TdApi.ChatFolderName title(String text, boolean animate) {{
    return new TdApi.ChatFolderName(new TdApi.FormattedText(text, new TdApi.TextEntity[0]), animate);
  }}
  public static void main(String[] args) {{
    FolderEditor editor = new FolderEditor();
    editor.setArguments(Arguments.newFolder());
    check(!editor.hasUnsavedChanges(), "untouched new folder is dirty");
    check(!editor.canSaveChanges(), "empty new folder can be saved");
    editor.editedChatFolder.name = title("Work", true);
    check(editor.hasUnsavedChanges() && !editor.canSaveChanges(), "title without chats must be dirty but unsavable");
    editor.editedChatFolder.includeGroups = true;
    check(editor.hasUnsavedChanges() && editor.canSaveChanges(), "new folder edits were lost");
    editor.editedChatFolder.name = title("", true);
    editor.editedChatFolder.includeGroups = false;
    check(!editor.hasUnsavedChanges(), "reverted new folder is dirty");

    editor.setArguments(Arguments.archive(title("Old archive", true)));
    check(!editor.hasUnsavedChanges() && !editor.canSaveChanges(), "untouched named archive is dirty");
    editor.editedChatFolder.name = title("Old archive", false);
    check(editor.hasUnsavedChanges() && editor.canSaveChanges(), "archive animation edit was lost");
    editor.editedChatFolder.name = title("", true);
    check(editor.hasUnsavedChanges() && editor.canSaveChanges(), "clearing the archive name must save the reset");
    editor.setArguments(Arguments.archive(title("", true)));
    check(!editor.hasUnsavedChanges() && !editor.canSaveChanges(), "untouched default archive is dirty");

    TdApi.ChatFolder preset = TD.newChatFolder(title("Preset", true));
    preset.includeGroups = true;
    editor.setArguments(Arguments.newFolder(preset));
    check(!editor.hasUnsavedChanges() && editor.canSaveChanges(), "preset creation must remain available");
    editor.setArguments(new Arguments(42, preset));
    check(editor.originChatFolder == preset && editor.editedChatFolder != preset && !editor.canSaveChanges(), "loaded folder baseline changed");
    editor.editedChatFolder.includedChatIds = new long[] {{100L}};
    check(editor.hasUnsavedChanges() && editor.canSaveChanges(), "existing folder chat edit was lost");
    editor.setArguments(new Arguments(42, preset.name));
    check(editor.originChatFolder == null, "existing id without data must still trigger TDLib loading");
    System.out.println("PASS untouched, changed and reverted new/archive folders; preset and existing folder behavior preserved");
  }}
}}
'''

kotlin, = re.findall(r'^kotlin = "([^"]+)"$', (ROOT / 'gradle/libs.versions.toml').read_text(), re.M)
gradle_home = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle'))
stdlib, = (gradle_home / f'caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/{kotlin}').glob(f'*/kotlin-stdlib-{kotlin}.jar')
class_jars = [ROOT / module / 'build/intermediates/compile_library_classes_jar/latestRelease/bundleLibCompileToJarLatestRelease/classes.jar'
              for module in ('tdlib', 'vkryl/core', 'vkryl/td')]
assert all(path.is_file() for path in class_jars), 'Build the latestRelease dependency class jars first'
java_home = os.environ.get('JAVA_HOME')


def jdk(tool):
    return str(Path(java_home) / 'bin' / tool) if java_home else tool


with tempfile.TemporaryDirectory(prefix='chat-folder-dirty-') as directory:
    path = Path(directory) / 'FolderEditor.java'
    path.write_text(code)
    cp = os.pathsep.join(map(str, [directory, stdlib, *class_jars]))
    subprocess.run([jdk('javac'), '-proc:none', '-cp', cp, '-d', directory, path], check=True)
    subprocess.run([jdk('java'), '-cp', cp, 'FolderEditor'], check=True)
