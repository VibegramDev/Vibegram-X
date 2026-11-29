/*
 * This file is a part of Vibegram-X
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.thunderdog.challegram.telegram;

import java.util.IdentityHashMap;
import java.util.Map;

/** Foreground forum dialogs per screen, shared with the notification queue of the same account. */
final class VisibleForumChats {
  private final Map<Object, Long> chats = new IdentityHashMap<>();

  synchronized void set (Object owner, long chatId) {
    if (chatId == 0) {
      chats.remove(owner);
    } else {
      Long current = chats.get(owner);
      if (current == null || current != chatId) {
        chats.put(owner, chatId);
      }
    }
  }

  synchronized boolean contains (long chatId) {
    for (long visibleChatId : chats.values()) {
      if (visibleChatId == chatId) {
        return true;
      }
    }
    return false;
  }
}
