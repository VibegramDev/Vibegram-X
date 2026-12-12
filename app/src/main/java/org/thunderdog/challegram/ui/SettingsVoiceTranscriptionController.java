/*
 * Vibegram X: local speech recognition settings.
 */
package org.thunderdog.challegram.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;

import org.thunderdog.challegram.R;
import org.thunderdog.challegram.component.base.SettingView;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.stt.SttManager;
import org.thunderdog.challegram.stt.SttModel;
import org.thunderdog.challegram.navigation.SettingsWrapBuilder;
import org.thunderdog.challegram.unsorted.Settings;
import org.thunderdog.challegram.support.RippleSupport;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.Drawables;
import org.thunderdog.challegram.tool.Paints;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.util.DrawModifier;
import org.thunderdog.challegram.v.CustomRecyclerView;

import java.util.ArrayList;

import me.vkryl.android.widget.FrameLayoutFix;

public class SettingsVoiceTranscriptionController extends RecyclerViewController<Void> implements View.OnClickListener, SttManager.ModelListener {
  public SettingsVoiceTranscriptionController (Context context, Tdlib tdlib) {
    super(context, tdlib);
  }

  @Override
  public int getId () {
    return R.id.controller_vgStt;
  }

  @Override
  public CharSequence getName () {
    return Lang.getString(R.string.vg_SttTitle);
  }

  private SettingsAdapter adapter;
  private boolean tinyLanguagesShown;

  @Override
  protected void onCreateView (Context context, CustomRecyclerView recyclerView) {
    adapter = new SettingsAdapter(this) {
      @Override
      protected void setValuedSetting (ListItem item, SettingView view, boolean isUpdate) {
        if (item.getId() == R.id.btn_vgSttTinyLanguages) {
          view.setData(Lang.getString(tinyLanguageNames()[Settings.instance().getSttTinyLanguage()-1]));
        } else if (item.getId() == R.id.btn_vgSttModel) {
          SttModel model = (SttModel) item.getData();
          view.setData(buildSubtitle(model));
          SttManager manager = SttManager.instance();
          boolean selected = manager.getSelectedModel() == model && manager.isDownloaded(model);
          view.findRadioView().setChecked(selected, isUpdate);
          bindModelRow(view, model);
        }
      }
    };

    tinyLanguagesShown = isTinySelected();
    adapter.setItems(buildItems(), false);
    recyclerView.setAdapter(adapter);
    SttManager.instance().addModelListener(this);
  }

  private ArrayList<ListItem> buildItems () {
    ArrayList<ListItem> items = new ArrayList<>();
    items.add(new ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, R.string.vg_SttDescription));

    items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    for (SttModel model : SttModel.ALL) {
      if (model != SttModel.TINY && !SttManager.instance().supportsSherpa()) continue;
      if (model != SttModel.TINY) items.add(new ListItem(ListItem.TYPE_SEPARATOR));
      items.add(new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_RADIO, R.id.btn_vgSttModel, 0, model.title, false).setData(model));
    }
    if (isTinySelected()) {
      items.add(new ListItem(ListItem.TYPE_SEPARATOR));
      items.add(new ListItem(ListItem.TYPE_VALUED_SETTING, R.id.btn_vgSttTinyLanguages, 0, R.string.vg_SttTinyLanguages));
    }
    items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));

    // Credits: each list on its own page.
    items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_vgSttModelCredits, R.drawable.baseline_group_24, R.string.vg_SttCreditsModels));
    items.add(new ListItem(ListItem.TYPE_SEPARATOR));
    items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_vgSttEngineCredits, R.drawable.baseline_build_24, R.string.vg_SttCreditsEngines));
    items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));

    return items;
  }

  private static boolean isTinySelected () {
    SttModel model = SttManager.instance().getSelectedModel();
    return model == SttModel.TINY;
  }

  private static int[] tinyLanguageNames () {
    return new int[] {R.string.vg_SttTinyLangRu, R.string.vg_SttTinyLangEn, R.string.vg_SttTinyLangUk};
  }

  @Override
  public void destroy () {
    super.destroy();
    SttManager.instance().removeModelListener(this);
  }

  private static String buildSubtitle (SttModel model) {
    SttManager manager = SttManager.instance();
    String size = model.sizeText();
    if (manager.isDownloading(model)) {
      // Download / delete state is shown by the action button; only the progress needs words.
      return size + " · " + Lang.getString(R.string.vg_SttDownloadingProgress, Math.round(manager.getDownloadProgress(model) * 100f) + "%");
    }
    if (!manager.isDownloaded(model) && manager.hasPartialDownload(model)) {
      return Lang.getString(R.string.vg_SttResume);
    }
    return size + " · " + Lang.getString(model.languagesRes);
  }

  // Trailing download / cancel / delete button.
  private static final float ACTION_SIZE = 48f, ACTION_MARGIN = 4f;
  /** SettingView already keeps this much free space at the end of the text. */
  private static final float SETTING_PADDING_END = 17f;

  private void bindModelRow (SettingView view, SttModel model) {
    ModelAction action = view.findViewById(R.id.btn_vgSttAction);
    if (action == null) {
      action = new ModelAction(view.getContext(), this);
      int margin = Screen.dp(ACTION_MARGIN);
      boolean rtl = Lang.rtl();
      view.addView(action, FrameLayoutFix.newParams(Screen.dp(ACTION_SIZE), Screen.dp(ACTION_SIZE), Gravity.CENTER_VERTICAL | (rtl ? Gravity.LEFT : Gravity.RIGHT), rtl ? margin : 0, 0, rtl ? 0 : margin, 0));
      // The icon is drawn by the row itself, so a theme change that redraws the row repaints them.
      view.addDrawModifier(action.decoration, false);
    }
    boolean shared = model == SttModel.HYBRID && SttManager.instance().isDownloaded(model);
    action.setVisibility(shared ? View.GONE : View.VISIBLE);
    action.setModel(model);
    view.invalidate();
  }

  /** Downloaded, or a stopped download left files behind: the action deletes them. */
  private static boolean canDelete (SttManager manager, SttModel model) {
    return manager.isDownloaded(model) || manager.hasPartialDownload(model);
  }

  private static @DrawableRes int actionIcon (SttModel model) {
    SttManager manager = SttManager.instance();
    if (manager.isDownloading(model)) {
      return R.drawable.baseline_close_24;
    }
    if (canDelete(manager, model)) {
      return R.drawable.baseline_delete_24;
    }
    return R.drawable.baseline_file_download_24;
  }

  /** Touch target with its own ripple; what it shows is drawn by {@link RowDecoration}. */
  private static final class ModelAction extends View {
    private final RowDecoration decoration = new RowDecoration();
    private SttModel model;

    ModelAction (Context context, SettingsVoiceTranscriptionController controller) {
      super(context);
      setId(R.id.btn_vgSttAction);
      RippleSupport.setTransparentSelector(this, Screen.dp(ACTION_SIZE / 2f), controller);
      setOnClickListener(v -> {
        if (model != null) {
          controller.onActionClick(model);
        }
      });
    }

    void setModel (SttModel model) {
      this.model = model;
      decoration.setModel(model);
      SttManager manager = SttManager.instance();
      int description;
      if (manager.isDownloading(model)) {
        description = R.string.vg_SttCancelDownload;
      } else if (canDelete(manager, model)) {
        description = R.string.vg_SttDeleteAction;
      } else {
        description = R.string.vg_SttDownloadAction;
      }
      setContentDescription(Lang.getString(description));
    }
  }

  /** Draws the action icon. The state and the icons are resolved on bind, not while drawing. */
  private static final class RowDecoration implements DrawModifier {
    private SttModel model;
    private @DrawableRes int iconRes;
    private Drawable icon;

    void setModel (SttModel model) {
      this.model = model;
      int res = actionIcon(model);
      if (icon == null || res != iconRes) {
        iconRes = res;
        icon = Drawables.get(res);
      }
    }

    @Override
    public int getWidth () {
      return Screen.dp(ACTION_MARGIN + ACTION_SIZE + 12f - SETTING_PADDING_END);
    }

    @Override
    public void afterDraw (View view, Canvas c) {
      if (model == null || icon == null || (model == SttModel.HYBRID && SttManager.instance().isDownloaded(model))) {
        return;
      }
      boolean rtl = Lang.rtl();
      int width = view.getWidth();
      float centerY = view.getHeight() / 2f;

      float iconCenterX = Screen.dp(ACTION_MARGIN + ACTION_SIZE / 2f);
      if (!rtl) {
        iconCenterX = width - iconCenterX;
      }
      Drawables.draw(c, icon, iconCenterX - icon.getMinimumWidth() / 2f, centerY - icon.getMinimumHeight() / 2f, Paints.getPorterDuffPaint(Theme.getColor(ColorId.icon)));

    }
  }

  private void onActionClick (@NonNull SttModel model) {
    SttManager manager = SttManager.instance();
    if (manager.isDownloading(model)) {
      manager.cancelDownload(model);
    } else if (canDelete(manager, model)) {
      // a partial download is deleted the same way: its .part files take space too
      String title = manager.isDownloaded(model) ? Lang.getString(R.string.vg_SttDelete, model.sizeText()) : Lang.getString(R.string.vg_SttDeleteAction);
      showOptions(model.title, new int[] {R.id.btn_vgSttDelete}, new String[] {title}, new int[] {OptionColor.RED}, new int[] {R.drawable.baseline_delete_24}, (itemView, id) -> {
        if (id == R.id.btn_vgSttDelete) {
          manager.delete(model);
        }
        return true;
      });
    } else {
      manager.download(model);
    }
  }

  @Override
  public void onModelStateChanged (SttModel changed) {
    if (adapter == null || isDestroyed()) {
      return;
    }
    boolean tinySelected = isTinySelected();
    if (tinyLanguagesShown != tinySelected) {
      tinyLanguagesShown = tinySelected;
      adapter.setItems(buildItems(), false);
      return;
    }
    adapter.updateValuedSettingById(R.id.btn_vgSttTinyLanguages);
    // The selection may move between models, so refresh every row.
    adapter.updateAllValuedSettingsById(R.id.btn_vgSttModel);
  }

  @Override
  public void onModelDownloadProgress (SttModel model) {
    if (adapter == null || isDestroyed()) {
      return;
    }
    // only the percentage in this model's subtitle changed
    adapter.updateValuedSettingByData(model);
    if (SttManager.instance().isDownloading(SttModel.HYBRID)) adapter.updateValuedSettingByData(SttModel.HYBRID);
  }

  @Override
  public void onClick (View v) {
    if (v.getId() == R.id.btn_vgSttTinyLanguages) {
      int[] ids = {R.id.btn_vgSttTinyRu, R.id.btn_vgSttTinyEn, R.id.btn_vgSttTinyUk};
      int[] names = tinyLanguageNames();
      ListItem[] options = new ListItem[ids.length];
      int selected = Settings.instance().getSttTinyLanguage();
      for (int i = 0; i < ids.length; i++) {
        options[i] = new ListItem(ListItem.TYPE_RADIO_OPTION, ids[i], 0, names[i], R.id.btn_vgSttTinyLanguages, i + 1 == selected);
      }
      showSettings(new SettingsWrapBuilder(R.id.btn_vgSttTinyLanguages).setRawItems(options).setIntDelegate((id, result) -> {
        int choice = result.get(R.id.btn_vgSttTinyLanguages);
        for (int i = 0; i < ids.length; i++) {
          if (choice == ids[i]) {
            SttManager.instance().setTinyAsrLanguage(i + 1);
            break;
          }
        }
      }));
      return;
    }
    if (v.getId() == R.id.btn_vgSttModelCredits || v.getId() == R.id.btn_vgSttEngineCredits) {
      SettingsVoiceTranscriptionCreditsController c = new SettingsVoiceTranscriptionCreditsController(context, tdlib);
      c.setArguments(v.getId() == R.id.btn_vgSttModelCredits);
      navigateTo(c);
      return;
    }
    if (v.getId() != R.id.btn_vgSttModel) {
      return;
    }
    ListItem item = (ListItem) v.getTag();
    SttModel model = (SttModel) item.getData();
    SttManager manager = SttManager.instance();
    if (manager.isDownloading(model)) {
      showOptions(model.title, new int[] {R.id.btn_vgSttCancel}, new String[] {Lang.getString(R.string.vg_SttCancelDownload)}, new int[] {OptionColor.RED}, new int[] {R.drawable.baseline_cancel_24}, (itemView, id) -> {
        if (id == R.id.btn_vgSttCancel) {
          manager.cancelDownload(model);
        }
        return true;
      });
    } else if (manager.isDownloaded(model)) {
      if (manager.getSelectedModel() != model) {
        manager.setSelectedModel(model);
      }
    } else {
      manager.download(model);
    }
  }
}
