#!/usr/bin/env python3
"""Guard accessibility wiring for Canvas-drawn checklist and rich-message controls."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1] / 'app/src/main/java/org/thunderdog/challegram'


class MessageContentAccessibilityTest(unittest.TestCase):
    def source(self, path):
        return (ROOT / (path + '.java')).read_text()

    def test_checklist_uses_task_id_real_state_and_existing_action(self):
        src = self.source('data/TGMessageChecklist')
        self.assertIn('accessibility.add(entry.taskId,', src)
        self.assertIn('entry.isDone ? 1 : 0', src)
        self.assertIn('indexOfTask(taskId)', src)
        self.assertIn('toggleTask(view, entries[index])', src)
        self.assertIn('showTaskOptions(entries[index])', src)

    def test_collapsed_body_does_not_publish_controls(self):
        src = self.source('data/TGMessageRich')
        quote = src[src.index('private final class ExpandableQuoteBlock'):src.index('private final class DetailsBlock')]
        self.assertIn('withoutChildren', quote)
        self.assertIn('addToggle', quote)
        details = src[src.index('private final class DetailsBlock'):src.index('private void drawChevron')]
        self.assertIn('if (expanded)', details)
        self.assertIn('addToggle', details)

    def test_virtual_provider_and_touch_exploration_are_bound_to_message_view(self):
        src = self.source('component/chat/MessageView')
        self.assertIn('contentAccessibility.clear()', src)
        self.assertIn('contentAccessibility.dispatchHoverEvent(event)', src)
        helper = self.source('component/chat/MessageContentAccessibility')
        self.assertIn('extends ExploreByTouchHelper', helper)
        self.assertIn('node.setChecked', helper)
        self.assertIn('getLocalVisibleRect', helper)
        self.assertIn('canPerformContentAccessibilityAction()', helper)

    def test_inline_buttons_links_media_files_and_table_use_live_existing_actions(self):
        rich = self.source('data/TGMessageRich')
        for method in ('collectAccessibility', 'addTextActions', 'getFileProgress()', 'performAccessibilityClick(view)', 'setScrollX('):
            self.assertIn(method, rich)
        text = self.source('util/text/Text')
        self.assertIn('needRevealSpoiler(part)', text)
        self.assertIn('entity.performClick', text)


if __name__ == '__main__':
    unittest.main()
