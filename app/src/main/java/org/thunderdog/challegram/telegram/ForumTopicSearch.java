package org.thunderdog.challegram.telegram;

import org.drinkless.tdlib.TdApi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Combines the live list with server title matches for one query. */
public final class ForumTopicSearch {
  private ForumTopicSearch () { }

  public interface IsRemoved {
    boolean check (int topicId);
  }

  public static List<TdApi.ForumTopic> matches (List<TdApi.ForumTopic> local, List<TdApi.ForumTopic> remote,
                                              String query, boolean bot, IsRemoved removed) {
    if (query == null || query.isEmpty()) return Collections.emptyList();
    String needle = query.toLowerCase(Locale.ROOT);
    List<TdApi.ForumTopic> matches = new ArrayList<>();
    Set<Integer> seen = new HashSet<>();
    for (TdApi.ForumTopic topic : local) {
      TdApi.ForumTopicInfo info = topic.info;
      if (seen.add(info.forumTopicId) && (!bot || !info.isGeneral) && !removed.check(info.forumTopicId) &&
          info.name.toLowerCase(Locale.ROOT).contains(needle)) {
        matches.add(topic);
      }
    }
    for (TdApi.ForumTopic topic : remote) {
      TdApi.ForumTopicInfo info = topic.info;
      if (seen.add(info.forumTopicId) && (!bot || !info.isGeneral) && !removed.check(info.forumTopicId)) {
        matches.add(topic);
      }
    }
    return matches;
  }
}
