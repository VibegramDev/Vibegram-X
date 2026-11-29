#!/usr/bin/env python3
import unittest
from pathlib import Path

SRC = Path(__file__).resolve().parents[1] / 'app/src/main/java/org/thunderdog/challegram'
MEDIA = (SRC / 'component/attach/MediaLayout.java').read_text()
CHAT = (SRC / 'ui/MessagesController.java').read_text()


class GalleryCaptionEditorTest(unittest.TestCase):
    def test_caption_uses_the_rich_editor_with_emoji_filters(self):
        setup = MEDIA.split('private void prepareCaptionField ()')[1].split('private void placeSelectionViews')[0]
        self.assertIn('captionView = new InputView(', setup)
        self.assertIn('captionView.setMaxCodePointCount(tdlib().maxCaptionLength())', setup)
        self.assertNotIn('captionView.setFilters(', setup)
        self.assertIn('captionView.getOutputText(false)', MEDIA)

    def test_emoji_picker_inserts_at_selection_without_sending_stickers(self):
        panel = MEDIA.split('private void openCaptionEmojiPanel ()')[-1].split('private void closeCaptionEmojiPanel')[0]
        self.assertIn('initWithMediasEnabled(parent, false, this, parent, false)', panel)
        self.assertIn('captionView.onEmojiSelected(emoji)', MEDIA)
        self.assertIn('captionView.onCustomEmojiSelected(sticker)', MEDIA)
        self.assertIn('closeCaptionEmojiPanel(false)', MEDIA.split('public boolean onBackPressed')[1].split('public long getTargetChatId')[0])

    def test_caption_receives_rich_draft_and_detects_edits_to_original_entities(self):
        self.assertIn('captionView.setInput(TD.toCharSequence(captionComposerText), false, false)', MEDIA)
        self.assertIn('return getComposerCaption(false);', CHAT.split('getComposerTextForCaption ()')[1].split('private TdApi.FormattedText getComposerCaption')[0])
        self.assertIn('Td.equalsTo(pickerComposerText, getComposerTextForCaption())', CHAT)


if __name__ == '__main__':
    unittest.main()
