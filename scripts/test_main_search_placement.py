#!/usr/bin/env python3
"""Guard the main search entry points and the app-bar menu cache across form factors."""
import re
import unittest
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1] / 'app/src/main'
JAVA = ROOT / 'java/org/thunderdog/challegram'
MAIN = (JAVA / 'ui/MainController.java').read_text()
DOCK = (JAVA / 'widget/MainNavigationBar.java').read_text()


def method(name):
    match = re.search(r'^  (?:private|protected|public) [^\n]+\b' + name +
                      r' \([^\n]*\) \{\n(.*?)^  \}', MAIN, re.M | re.S)
    assert match is not None, name
    return match[1]


class MainSearchPlacementTest(unittest.TestCase):
    def test_search_precedes_new_chat_in_phone_menu_and_uses_main_search(self):
        fill = method('fillMenuItems')
        search = 'header.addSearchButton(menu, this)'
        compose = 'header.addButton(menu, R.id.menu_btn_compose,'
        self.assertRegex(fill, r'if \(id == R\.id\.menu_main_phone\) \{\s*View searchButton = header\.addSearchButton\(menu, this\)')
        self.assertLess(fill.index(search), fill.index(compose), 'Search must be added before New Chat')
        self.assertRegex(method('onMenuItemPressed'), r'id == R\.id\.menu_btn_search\) \{\s*openMainSearch\(\);')

    def test_tablet_retains_search_pill_and_separate_cached_menu(self):
        self.assertIn('isTabletNavigationBar() ? getSearchBarView() : getTitleView()', method('getCustomHeaderCell'))
        self.assertIn('searchBarView.setOnBarClickListener(v -> openMainSearch())', method('getSearchBarView'))
        self.assertIn('isTabletNavigationBar() ? R.id.menu_main : R.id.menu_main_phone', method('getMenuId'))
        self.assertIn('R.id.menu_main_phone', method('getTitleView'))
        self.assertRegex(method('getSearchBarView'), r'R\.id\.menu_main\)')
        ids = {node.attrib['name'] for node in ElementTree.parse(ROOT / 'res/values/ids.xml').findall('item')}
        self.assertTrue({'menu_main', 'menu_main_phone'} <= ids)
        self.assertIn('headerView.setTitle(this)', method('checkNavigationBarLayout'))

    def test_dock_has_only_navigation_destinations(self):
        self.assertFalse('ITEM_SEARCH' in DOCK, 'search still exists in the dock')
        self.assertFalse('ITEM_SEARCH' in MAIN or 'openSearchOnFocus' in MAIN, 'obsolete dock search route')
        self.assertEqual(re.findall(r'new ItemView\(context, (ITEM_\w+),', DOCK),
                         ['ITEM_CHATS', 'ITEM_CALLS', 'ITEM_CONTACTS', 'ITEM_SETTINGS'])


if __name__ == '__main__':
    unittest.main()
