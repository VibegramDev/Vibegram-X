#!/usr/bin/env python3
"""Exercise the shared TGX audio-output picker without opening a camera or using an account."""
from pathlib import Path
import re
import subprocess
import tempfile

ui = Path(__file__).resolve().parents[1] / 'app/src/main/java/org/thunderdog/challegram/ui'
theme = (ui / 'SettingsThemeController.java').read_text()
round_video = (ui / 'SettingsRoundVideoController.java').read_text()
assert not re.search(r'\bvoid showEarpieceOptions\s*\(', round_video), 'Round Video duplicates the upstream audio-output picker'
assert 'SettingsThemeController.showEarpieceOptions(this, adapter, id, true);' in round_video
assert 'showEarpieceOptions(this, adapter, viewId, viewId == R.id.btn_earpieceModeVideo);' in theme

start = theme.index('  static void showEarpieceOptions (')
end = theme.index('\n  private void showInstantViewOptions (', start)
java = r'''
import java.util.Arrays;

class EarpiecePickerProbe {
  @interface IdRes {}
  static class R {
    static class id {
      static final int btn_earpieceMode_never = 2, btn_earpieceMode_proximity = 3, btn_earpieceMode_always = 4;
    }
    static class string {
      static final int EarpieceModeNever = 12, EarpieceModeProximity = 13, EarpieceModeAlways = 14;
    }
  }
  static class Settings {
    static final int EARPIECE_MODE_NEVER = 1, EARPIECE_MODE_PROXIMITY = 2, EARPIECE_MODE_ALWAYS = 3;
    static final Settings SETTINGS = new Settings();
    static Settings instance() { return SETTINGS; }
    int voice = EARPIECE_MODE_ALWAYS, video = EARPIECE_MODE_PROXIMITY;
    int getEarpieceMode(boolean isVideo) { return isVideo ? video : voice; }
    void setEarpieceMode(boolean isVideo, int value) { if (isVideo) video = value; else voice = value; }
  }
  record ListItem(int type, int id, int icon, int label, int group, boolean selected) {
    static final int TYPE_RADIO_OPTION = 1;
  }
  record Choice(int settingId, int selected) {
    int get(int id) { check(id == settingId, "wrong result group"); return selected; }
  }
  interface IntDelegate { void accept(int settingId, Choice choice); }
  static class SettingsWrapBuilder {
    final int settingId;
    ListItem[] items;
    boolean allowResize = true;
    IntDelegate delegate;
    SettingsWrapBuilder(int settingId) { this.settingId = settingId; }
    SettingsWrapBuilder setRawItems(ListItem[] items) { this.items = items; return this; }
    SettingsWrapBuilder setAllowResize(boolean value) { allowResize = value; return this; }
    SettingsWrapBuilder setIntDelegate(IntDelegate callback) { delegate = callback; return this; }
    void save(int selection) { delegate.accept(settingId, new Choice(settingId, selection)); }
  }
  static class ViewController<T> {
    SettingsWrapBuilder picker;
    void showSettings(SettingsWrapBuilder builder) { picker = builder; }
  }
  static class SettingsAdapter {
    int updated;
    void updateValuedSettingById(int id) { updated = id; }
  }
''' + theme[start:end] + r'''
  static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
  static void verify(boolean video, int id, int... ids) {
    var settings = Settings.instance();
    var view = new ViewController<>();
    var adapter = new SettingsAdapter();
    int previous = settings.getEarpieceMode(video);
    int other = settings.getEarpieceMode(!video);
    showEarpieceOptions(view, adapter, id, video);
    SettingsWrapBuilder picker = view.picker;
    check(picker.settingId == id && !picker.allowResize, "wrong picker id or sizing");
    check(Arrays.equals(Arrays.stream(picker.items).mapToInt(ListItem::id).toArray(), ids), "unexpected choices");
    check(Arrays.stream(picker.items).allMatch(row -> row.type == ListItem.TYPE_RADIO_OPTION && row.group == id && row.label == row.id + 10), "wrong option group or label");
    check(Arrays.stream(picker.items).filter(ListItem::selected).mapToInt(ListItem::id).sum() == previous + 1 &&
          Arrays.stream(picker.items).filter(ListItem::selected).count() == 1, "wrong initial selection");
    check(settings.getEarpieceMode(video) == previous && adapter.updated == 0, "opening changed settings");
    picker.save(0);
    check(settings.getEarpieceMode(video) == previous && adapter.updated == id, "missing selection changed value or refreshed wrong row");
    for (int option : ids) {
      picker.save(option);
      check(settings.getEarpieceMode(video) == option - 1 && settings.getEarpieceMode(!video) == other, "save crossed output channels or used wrong value");
    }
  }
  public static void main(String[] args) {
    verify(true, 31, 2, 3);
    verify(false, 30, 2, 3, 4);
    System.out.println("PASS shared audio-output picker: video, voice, selected value, missing selection and per-setting updates");
  }
}
'''
with tempfile.TemporaryDirectory(prefix='earpiece-picker-') as tmp:
    src = Path(tmp) / 'EarpiecePickerProbe.java'
    src.write_text(java)
    subprocess.run(['javac', str(src)], check=True)
    subprocess.run(['java', '-cp', tmp, 'EarpiecePickerProbe'], check=True)
