package org.thunderdog.challegram.component.chat;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;

import androidx.core.view.ViewCompat;

import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Isolated Android probe: real provider and production helper, no TDLib or account access. */
public class MessageAccessibilityProbe extends Instrumentation {
  public static class FixtureActivity extends Activity {
    MessageView view;
    @Override protected void onCreate(Bundle state) {
      super.onCreate(state);
      view = new MessageView(this);
      setContentView(view);
    }
  }

  @Override public void onCreate(Bundle arguments) {
    super.onCreate(arguments);
    start();
  }

  @Override public void onStart() {
    Bundle out = new Bundle();
    try {
      Intent intent = new Intent(getTargetContext(), FixtureActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      FixtureActivity activity = (FixtureActivity) startActivitySync(intent);
      waitForIdleSync();
      try {
        AtomicReference<Throwable> error = new AtomicReference<>();
        runOnMainSync(() -> {
          try { test(activity.view); }
          catch (Throwable failure) { error.set(failure); }
        });
        if (error.get() != null) throw error.get();
        testWindowTree(activity);
      } finally {
        runOnMainSync(activity::finish);
      }
      out.putString("stream", "\nPASS Android provider: node semantics, click/long click, stable focus, collapse, scroll, visibility, blocked actions and recycled IDs\n"
        + "PASS Android accessibility window: virtual checkbox, click dispatch and checked state read by service\n");
      finish(Activity.RESULT_OK, out);
    } catch (Throwable error) {
      out.putString("stream", "\n" + android.util.Log.getStackTraceString(error));
      finish(Activity.RESULT_CANCELED, out);
    }
  }

  private static void check(boolean value, String message) {
    if (!value) throw new AssertionError(message);
  }

  private void testWindowTree(FixtureActivity activity) {
    AtomicInteger clicks = new AtomicInteger();
    UiAutomation client = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
    runOnMainSync(() -> {
      MessageView view = new MessageView(activity);
      MessageContentAccessibility helper = new MessageContentAccessibility(view);
      ViewCompat.setAccessibilityDelegate(view, helper);
      Runnable render = new Runnable() {
        @Override public void run() {
          helper.begin();
          helper.add("bridge", "Accessibility bridge task", new Rect(20, 20, 250, 140), clicks.get() != 0 ? 1 : 0, () -> {
            clicks.incrementAndGet();
            view.post(this);
          }, null);
          helper.end();
        }
      };
      activity.setContentView(view);
      view.post(render);
    });
    AccessibilityNodeInfo checkbox = awaitNode(client, activity.getPackageName(), false);
    check(checkbox.isCheckable() && checkbox.isClickable() && checkbox.isVisibleToUser(), "service sees unchecked task");
    check(checkbox.performAction(AccessibilityNodeInfo.ACTION_CLICK), "service can toggle virtual task");
    check(awaitNode(client, activity.getPackageName(), true).isCheckable() && clicks.get() == 1, "service sees result of one click");
  }

  private static AccessibilityNodeInfo awaitNode(UiAutomation client, String packageName, boolean checked) {
    for (int retry = 0; retry < 20; retry++) {
      AccessibilityNodeInfo root = client.getRootInActiveWindow();
      if (root != null && packageName.equals(String.valueOf(root.getPackageName()))) {
        ArrayDeque<AccessibilityNodeInfo> pending = new ArrayDeque<>();
        pending.add(root);
        while (!pending.isEmpty()) {
          AccessibilityNodeInfo node = pending.removeFirst();
          if ("Accessibility bridge task".equals(String.valueOf(node.getText())) && node.isChecked() == checked) return node;
          for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) pending.add(child);
          }
        }
      }
      SystemClock.sleep(180);
    }
    throw new AssertionError("virtual task state not found in fixture accessibility window: checked=" + checked);
  }

  private static void test(MessageView view) {
    MessageContentAccessibility helper = new MessageContentAccessibility(view);
    ViewCompat.setAccessibilityDelegate(view, helper);
    // The headless device may still be in touch mode after the UI smoke test.
    view.setFocusableInTouchMode(true);
    check(view.requestFocus(), "focusable fixture host");
    AccessibilityNodeProvider provider = view.getAccessibilityNodeProvider();
    check(provider != null && view.getLocalVisibleRect(new Rect()), "visible platform provider");
    int[] actions = {0};
    Rect task = new Rect(10, 10, 110, 60), detail = new Rect(10, 70, 110, 110), table = new Rect(10, 120, 110, 160);
    helper.begin();
    helper.add(7, "Fixture task", task, 0, () -> actions[0]++, () -> actions[0] += 10);
    helper.add("details", "Collapse details", detail, -1, () -> actions[0] += 100, null);
    helper.add("child", "Nested control", new Rect(20, 170, 120, 210), -1, () -> actions[0] += 1000, null);
    helper.add("table", "Table", table, -1, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, () -> actions[0] += 10000, 0, null);
    helper.add("clipped", "Off screen", new Rect(0, view.getHeight() + 10, 100, view.getHeight() + 60), -1, () -> actions[0] += 100000, null);
    helper.end();
    check(provider.createAccessibilityNodeInfo(View.NO_ID).getChildCount() == 4, "only visible targets are published");
    int taskId = helper.getVirtualViewAt(20, 20), detailId = helper.getVirtualViewAt(30, 90);
    int childId = helper.getVirtualViewAt(30, 190), tableId = helper.getVirtualViewAt(30, 130);
    int clippedId = helper.getVirtualViewAt(30, view.getHeight() + 20);
    AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(taskId);
    check(node.isCheckable() && !node.isChecked() && node.isClickable() && node.isLongClickable(), "unchecked task with actions");
    check(provider.performAction(taskId, AccessibilityNodeInfo.ACTION_CLICK, null), "task toggle");
    check(provider.performAction(taskId, AccessibilityNodeInfo.ACTION_LONG_CLICK, null), "task menu");
    check(provider.performAction(childId, AccessibilityNodeInfo.ACTION_FOCUS, null), "focus nested control");
    check(provider.performAction(detailId, AccessibilityNodeInfo.ACTION_CLICK, null), "collapse action");
    check(provider.createAccessibilityNodeInfo(tableId).isScrollable() && provider.performAction(tableId, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null), "scroll action");
    check(!provider.performAction(clippedId, AccessibilityNodeInfo.ACTION_CLICK, null), "no action off screen");
    helper.begin();
    helper.add("details", "Expand details", detail, -1, () -> actions[0] += 100, null);
    helper.withoutChildren(() -> helper.add("child", "Nested control", new Rect(20, 170, 120, 210), -1, () -> actions[0] += 1000, null));
    helper.add(7, "Fixture task", task, 1, () -> actions[0]++, null);
    helper.end();
    check(provider.createAccessibilityNodeInfo(View.NO_ID).getChildCount() == 2, "collapse removes nested controls");
    check(helper.getKeyboardFocusedVirtualViewId() == MessageContentAccessibility.INVALID_ID, "collapse clears stale focus");
    check(helper.getVirtualViewAt(20, 20) == taskId && provider.createAccessibilityNodeInfo(taskId).isChecked(), "stable task ID and updated check state");
    check(helper.getVirtualViewAt(30, 90) == detailId && !provider.performAction(childId, AccessibilityNodeInfo.ACTION_CLICK, null), "stable parent ID and stale child action blocked");
    view.actionAllowed = false;
    check(!provider.createAccessibilityNodeInfo(taskId).isEnabled() && !provider.performAction(taskId, AccessibilityNodeInfo.ACTION_CLICK, null), "selection/preview gate");
    view.actionAllowed = true;
    helper.clear();
    helper.begin();
    helper.add(7, "Task from other message", task, 0, () -> actions[0]++, null);
    helper.end();
    check(helper.getVirtualViewAt(20, 20) != taskId && !provider.performAction(taskId, AccessibilityNodeInfo.ACTION_CLICK, null), "recycled row cannot route old node to new task");
    check(actions[0] == 10111, "only explicit visible actions executed");
  }
}

// Intentional stand-in: the isolated APK exercises the provider, not the full chat renderer.
class MessageView extends View {
  boolean actionAllowed = true;
  MessageView(Context context) { super(context); }
  boolean canPerformContentAccessibilityAction() { return actionAllowed; }
}
