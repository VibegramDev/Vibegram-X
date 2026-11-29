#!/usr/bin/env python3
"""Topic-title matches and message hits share a query without stale result leakage."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
base = root / 'app/src/main/java/org/thunderdog/challegram'
cp = root / 'tdlib/build/intermediates/javac/latestRelease/compileLatestReleaseJavaWithJavac/classes'
assert (cp / 'org/drinkless/tdlib/TdApi.class').is_file()
java = '''
package org.thunderdog.challegram.telegram;
import org.drinkless.tdlib.TdApi.*;
import java.util.*;
public class ForumSearchResultTest {
  static ForumTopic topic(int id, String title, boolean general) {
    var t = new ForumTopic(); t.info = new ForumTopicInfo();
    t.info.forumTopicId = id; t.info.name = title; t.info.isGeneral = general;
    return t;
  }
  static void check(boolean ok, String name) {
    if (!ok) throw new AssertionError(name);
  }
  public static void main(String[] args) {
    var matching = topic(2, "A Topic", false);
    var fresher = topic(2, "A Topic updated", false);
    var renamed = topic(2, "Renamed", false);
    var cached = topic(3, "Not a local match", false);
    var remote = topic(4, "Remote transliteration", false);
    var remoteOld = topic(2, "A Topic", false);
    var removed = topic(5, "A Topic", false);
    var general = topic(1, "A Topic", true);
    check(ForumTopicSearch.matches(List.of(fresher,cached,general), List.of(remoteOld,remote,remote,removed), "A TOPIC", true, n -> n == 5)
      .equals(List.of(fresher,remote)), "keep fresh local row, omit hidden bot General, deduplicate and respect deletion");
    check(ForumTopicSearch.matches(List.of(renamed), List.of(remoteOld), "A TOPIC", false, n -> false).isEmpty(),
      "a stale server match may not resurrect the old title of a loaded topic");
    check(ForumTopicSearch.matches(List.of(matching,general), List.of(), "a topic", false, n -> false).equals(List.of(matching,general)),
      "regular General can match by title");
    check(ForumTopicSearch.matches(List.of(matching), List.of(remote), "", false, n -> false).isEmpty(),
      "clearing a search discards title results");
  }
}
'''
with tempfile.TemporaryDirectory() as temp:
    p = Path(temp) / 'ForumSearchResultTest.java'
    p.write_text(java)
    source = base / 'telegram/ForumTopicSearch.java'
    assert source.exists(), 'The combined search needs a common, scoped reducer for local and server title matches'
    subprocess.run(['javac', '-cp', str(cp), '-d', temp, str(source), str(p)], check=True)
    subprocess.run(['java', '-cp', f'{temp}:{cp}', 'org.thunderdog.challegram.telegram.ForumSearchResultTest'], check=True)

controller = (base / 'ui/ForumTopicsController.java').read_text()
assert 'ForumTopicSearch.matches(' in controller
assert 'position < titleMatches.size()' in controller
assert 'requestId != topicSearchRequestId' in controller
assert 'cancelTopicSearch();' in controller
print('PASS: fresh topic-title matches, bot General, no duplicates, query and row isolation')
