package org.thunderdog.challegram.navigation;

/** Window-size policy shared by the navigation layout and its JVM tests. */
public final class TabletLayoutPolicy {
  private TabletLayoutPolicy () { }

  public static int chatListWidth (int width, float density, int smallestScreenWidthDp) {
    if (width <= 0 || density <= 0f || smallestScreenWidthDp < 600 || width / density < 700f) {
      return 0;
    }
    int preferredWidth = Math.max(Math.round(300f * density), Math.round(width * .35f));
    return Math.min(preferredWidth, Math.min(Math.round(420f * density), width - Math.round(400f * density)));
  }

  /**
   * Width of the whole left pane when a side rail (chat folders) is shown next to the chat list:
   * the chat list keeps its width, the rail is taken from the detail pane (down to 360dp left for it).
   */
  public static int masterWidth (int width, float density, int chatListWidth, int railWidth) {
    if (chatListWidth <= 0 || railWidth <= 0) {
      return chatListWidth;
    }
    return Math.max(chatListWidth, Math.min(chatListWidth + railWidth, width - Math.round(360f * density)));
  }

  /** Keep a fixed-size navigation group visible without taking the detail pane below 360dp. */
  public static int masterWidth (int width, float density, int chatListWidth, int railWidth, int minimumWidth) {
    int preferredWidth = masterWidth(width, density, chatListWidth, railWidth);
    if (preferredWidth <= 0 || minimumWidth > width - Math.round(360f * density)) {
      // A single pane is preferable to a split with clipped navigation.
      return 0;
    }
    return Math.max(preferredWidth, minimumWidth);
  }
}
