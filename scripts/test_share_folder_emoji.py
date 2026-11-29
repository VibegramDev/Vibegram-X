#!/usr/bin/env python3
import unittest
from pathlib import Path

SRC = Path(__file__).resolve().parents[1] / 'app/src/main/java/org/thunderdog/challegram'


class ShareFolderEmojiTest(unittest.TestCase):
    def test_popup_folder_titles_have_an_account_aware_renderer(self):
        share = (SRC / 'ui/ShareController.java').read_text().split('private void showFolderSelector ()')[1].split('private void hideFolderSelector')[0]
        self.assertIn('menu.addItem(tdlib, View.NO_ID, TD.toCharSequence(chatFolderInfo.name)', share)
        self.assertNotIn('itemView.setTag', share)
        menu = (SRC / 'navigation/MenuMoreWrap.java').read_text()
        self.assertIn('new CustomEmojiTextView(getContext(), tdlib)', menu)
        self.assertIn('destroyables.add(emojiItem)', menu)

    def test_current_folder_title_has_an_account_aware_renderer(self):
        share = (SRC / 'ui/ShareController.java').read_text()
        self.assertIn('new DoubleHeaderView(context, tdlib)', share)
        header = (SRC / 'navigation/DoubleHeaderView.java').read_text()
        self.assertIn('new CustomEmojiTextView(context, tdlib)', header)


if __name__ == '__main__':
    unittest.main()
