/* This file is part of Vibegram X and is licensed under GPL-3.0-or-later. */
package org.thunderdog.challegram.component.chat;

import android.graphics.Rect;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.customview.widget.ExploreByTouchHelper;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Publishes logical controls of the existing Canvas view, never real child views. */
public final class MessageContentAccessibility extends ExploreByTouchHelper {
  public static final int NO_CHECK_STATE = -1;

  private static final class Target {
    final int id, checkState, action, secondaryAction;
    final CharSequence label;
    final Rect bounds;
    final @Nullable Runnable run, runSecondary;

    Target (int id, CharSequence label, Rect bounds, int checkState, int action, @Nullable Runnable run,
            int secondaryAction, @Nullable Runnable runSecondary) {
      this.id = id;
      this.label = label;
      this.bounds = bounds;
      this.checkState = checkState;
      this.action = action;
      this.run = run;
      this.secondaryAction = secondaryAction;
      this.runSecondary = runSecondary;
    }

    boolean sameGeometryAndState (Target other) {
      return id == other.id && checkState == other.checkState && action == other.action &&
        secondaryAction == other.secondaryAction && bounds.equals(other.bounds) && TextUtils.equals(label, other.label);
    }
  }

  private final MessageView host;
  private final Rect visible = new Rect();
  private Map<Object, Target> current = new LinkedHashMap<>(), next = new LinkedHashMap<>();
  private int nextId, suppressed;
  private boolean collecting, changed;

  MessageContentAccessibility (MessageView host) {
    super(host);
    this.host = host;
  }

  void begin () {
    next.clear();
    changed = false;
    collecting = true;
  }

  public boolean isCollecting () {
    return collecting && suppressed == 0;
  }

  public void withoutChildren (Runnable draw) {
    suppressed++;
    try {
      draw.run();
    } finally {
      suppressed--;
    }
  }

  public void add (Object key, CharSequence label, Rect bounds, int checkState, @Nullable Runnable click, @Nullable Runnable longClick) {
    add(key, label, bounds, checkState,
      click != null ? AccessibilityNodeInfoCompat.ACTION_CLICK : 0, click,
      longClick != null ? AccessibilityNodeInfoCompat.ACTION_LONG_CLICK : 0, longClick);
  }

  public void add (Object key, CharSequence label, Rect bounds, int checkState, int action, @Nullable Runnable run,
                   int secondaryAction, @Nullable Runnable runSecondary) {
    if (!isCollecting() || bounds.isEmpty() || TextUtils.isEmpty(label)) {
      return;
    }
    Target old = current.get(key);
    Target target = new Target(old != null ? old.id : ++nextId, label, bounds, checkState, action, run, secondaryAction, runSecondary);
    next.put(key, target);
    changed |= old == null || !old.sameGeometryAndState(target);
  }

  void end () {
    collecting = false;
    int focused = getAccessibilityFocusedVirtualViewId();
    int keyboard = getKeyboardFocusedVirtualViewId();
    if (focused != INVALID_ID && find(next, focused) == null) {
      getAccessibilityNodeProvider(host).performAction(focused, AccessibilityNodeInfoCompat.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null);
    }
    if (keyboard != INVALID_ID && find(next, keyboard) == null) {
      clearKeyboardFocusForVirtualView(keyboard);
    }
    changed |= current.size() != next.size();
    Map<Object, Target> tmp = current;
    current = next;
    next = tmp;
    next.clear();
    if (changed) {
      invalidateRoot();
    }
  }

  void clear () {
    if (!current.isEmpty()) {
      begin();
      end();
    }
  }

  private static @Nullable Target find (Map<Object, Target> source, int id) {
    for (Target target : source.values()) {
      if (target.id == id) {
        return target;
      }
    }
    return null;
  }

  @Override
  protected int getVirtualViewAt (float x, float y) {
    // A table's links are added after its scroll target and take priority in overlapping bounds.
    int result = INVALID_ID;
    for (Target target : current.values()) {
      if (target.bounds.contains((int) x, (int) y)) {
        result = target.id;
      }
    }
    return result;
  }

  @Override
  protected void getVisibleVirtualViews (@NonNull List<Integer> ids) {
    if (host.getLocalVisibleRect(visible)) {
      for (Target target : current.values()) {
        if (Rect.intersects(visible, target.bounds)) {
          ids.add(target.id);
        }
      }
    }
  }

  @Override
  protected void onPopulateNodeForVirtualView (int id, @NonNull AccessibilityNodeInfoCompat node) {
    Target target = find(current, id);
    if (target == null) {
      // A service may retain an ID after a RecyclerView bind or a rich block collapse.
      node.setContentDescription("");
      node.setBoundsInParent(new Rect());
      node.setEnabled(false);
      node.setFocusable(false);
      return;
    }
    node.setText(target.label);
    node.setBoundsInParent(target.bounds);
    if (target.checkState != NO_CHECK_STATE) {
      node.setClassName("android.widget.CheckBox");
      node.setCheckable(true);
      node.setChecked(target.checkState != 0);
    } else if (target.action == AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD ||
               target.secondaryAction == AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD) {
      node.setClassName("android.widget.HorizontalScrollView");
      node.setScrollable(true);
    } else if (target.action != 0) {
      node.setClassName("android.widget.Button");
    } else {
      node.setClassName("android.widget.TextView");
    }
    boolean allowed = host.canPerformContentAccessibilityAction();
    if (!allowed && (target.action != 0 || target.secondaryAction != 0)) {
      node.setEnabled(false);
    }
    if (allowed) {
      if (target.action != 0) {
        node.addAction(target.action);
        node.setClickable(target.action == AccessibilityNodeInfoCompat.ACTION_CLICK);
      }
      if (target.secondaryAction != 0) {
        node.addAction(target.secondaryAction);
        node.setLongClickable(target.secondaryAction == AccessibilityNodeInfoCompat.ACTION_LONG_CLICK);
      }
    }
  }

  @Override
  protected boolean onPerformActionForVirtualView (int id, int action, @Nullable Bundle arguments) {
    Target target = find(current, id);
    if (target == null || !host.canPerformContentAccessibilityAction() ||
        !host.getLocalVisibleRect(visible) || !Rect.intersects(visible, target.bounds)) {
      return false;
    }
    Runnable run = action == target.action ? target.run : action == target.secondaryAction ? target.runSecondary : null;
    if (run == null) {
      return false;
    }
    run.run();
    if (action == AccessibilityNodeInfoCompat.ACTION_CLICK || action == AccessibilityNodeInfoCompat.ACTION_LONG_CLICK) {
      sendEventForVirtualView(id, action == AccessibilityNodeInfoCompat.ACTION_CLICK ?
        AccessibilityEvent.TYPE_VIEW_CLICKED : AccessibilityEvent.TYPE_VIEW_LONG_CLICKED);
    }
    return true;
  }
}
