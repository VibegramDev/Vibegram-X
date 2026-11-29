#!/usr/bin/env python3
"""Table cells spanning several rows: Instant View and rich chat messages share one grid placement."""
from pathlib import Path
import re
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
data = root / 'app/src/main/java/org/thunderdog/challegram/data'
table = (data / 'PageBlockTable.java').read_text()
rich = (data / 'TGMessageRich.java').read_text()

method = re.search(r'  public static int\[\]\[\] cellColumns \(.*?\n  }\n', table, re.S)
assert method, 'PageBlockTable.cellColumns is missing'
assert 'PageBlockTable.cellColumns(table.cells)' in rich, 'rich tables must reuse the Instant View placement'
assert 'cell.rowEnd(rowCount)' in rich and 'cell.row % 2' in rich, 'rich table layout ignores rowspan'

test = '''
import me.vkryl.core.collection.LongSparseIntArray;
import org.drinkless.tdlib.TdApi;
class Grid {
%s
  static TdApi.PageBlockTableCell c (int colspan, int rowspan) {
    TdApi.PageBlockTableCell cell = new TdApi.PageBlockTableCell();
    cell.colspan = colspan; cell.rowspan = rowspan; return cell;
  }
  static void check (boolean ok, String label) { if (!ok) throw new AssertionError(label); }
  public static void main (String[] args) {
    // | A (rowspan 2) | B |      B and C are in the same column, D starts after the 2-column cell E
    // |               | C |
    // | E (colspan 2)     | D
    int[][] x = cellColumns(new TdApi.PageBlockTableCell[][] {
      {c(1, 2), c(1, 1)},
      {c(1, 1)},
      {c(2, 1), c(1, 1)},
    });
    check(x[0][0] == 0 && x[0][1] == 1, "first row");
    check(x[1][0] == 1, "cell under a rowspan moves right");
    check(x[2][0] == 0 && x[2][1] == 2, "rowspan ends, colspan shifts");
    // rowspan 3 covering a column in the middle
    int[][] y = cellColumns(new TdApi.PageBlockTableCell[][] {
      {c(1, 1), c(1, 3), c(1, 1)}, {c(1, 1), c(1, 1)}, {c(1, 1), c(1, 1)}, {c(1, 1), c(1, 1), c(1, 1)},
    });
    for (int r = 1; r <= 2; r++) check(y[r][0] == 0 && y[r][1] == 2, "middle column covered in row " + r);
    check(y[3][1] == 1, "covered column is free again");
    System.out.println("PASS rich table rowspan grid");
  }
}
''' % method.group(0)

with tempfile.TemporaryDirectory() as tmp:
    src = Path(tmp) / 'Grid.java'
    src.write_text(test)
    td = root / 'tdlib/build/intermediates/javac/latestRelease/compileLatestReleaseJavaWithJavac/classes'
    assert (td / 'org/drinkless/tdlib/TdApi.class').is_file(), 'Build latestRelease TDLib first; use the same JDK as Gradle.'
    core = next((root / 'vkryl/core/build/intermediates/javac').glob('*/*/classes/me/vkryl/core/collection/LongSparseIntArray.class'), None)
    assert core, 'Build vkryl core first'
    cp = f'{td}:{core.parents[4]}:{tmp}'
    subprocess.run(['javac', '-proc:none', '-nowarn', '-d', tmp, '-cp', cp, str(src)], check=True)
    subprocess.run(['java', '-cp', cp, 'Grid'], check=True)
