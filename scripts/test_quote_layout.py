#!/usr/bin/env python3
import subprocess
import tempfile
import unittest
from pathlib import Path

TEXT = Path(__file__).resolve().parents[1] / 'app/src/main/java/org/thunderdog/challegram/util/text'


def method(source, name):
    lines = source.read_text().splitlines()
    start = next(i for i, line in enumerate(lines) if name in line)
    end = next(i for i in range(start + 1, len(lines)) if lines[i] == '  }')
    return '\n'.join(lines[start:end + 1]).replace('@Nullable ', '')


class QuoteLayoutTest(unittest.TestCase):
    def test_quote_boundary_does_not_add_an_empty_line_after_a_break(self):
        self.java_probe('''import java.util.ArrayList;
public class Probe {
  static class TextEntity {
    final int start, end, id;
    TextEntity(int start,int end,int id){this.start=start;this.end=end;this.id=id;}
    int getQuoteId(){return id;}
  }
  static class TextPart {
    final String line; final TextEntity entity;
    TextPart(String line, TextEntity entity){this.line=line;this.entity=entity;}
    String getLine(){return line;}
    TextEntity getEntity(){return entity;}
    int getQuoteEntityId(){return entity!=null?entity.id:-1;}
  }
  static final int QUOTE_ADD_PADDING_HORIZONTAL=1, QUOTE_ADD_PADDING_VERTICAL=2, QUOTE_ADD_MARGIN_TOP=4, QUOTE_ADD_MARGIN_BOTTOM=8;
  int currentX, breaks; boolean isCodeLineWrapped;
  boolean allowQuotes(){return true;}
  void newLineOrEllipsis(ArrayList<TextPart> p,String in,int start,int end,TextEntity e){breaks++;currentX=0;}
''' + method(TEXT / 'Text.java', 'private int quoteCheckAndMakeNewLines') + '''
  public static void main(String[] args) {
    Probe p=new Probe();
    ArrayList<TextPart> out=new ArrayList<>();
    String line="quoted\\nnext";
    out.add(new TextPart(line,new TextEntity(0,7,0)));
    p.quoteCheckAndMakeNewLines(line,7,11,out,null);
    if (p.breaks!=0) throw new AssertionError("blank line inserted after a quote that already ended the line");
    p.currentX=300;
    p.quoteCheckAndMakeNewLines(line,7,11,out,null);
    if (p.breaks!=1) throw new AssertionError("inline text must still start below the quote");
    p.currentX=300;
    out.set(0,new TextPart("helloquote",null));
    p.quoteCheckAndMakeNewLines("helloquote",5,10,out,new TextEntity(5,10,5));
    if (p.breaks!=2) throw new AssertionError("quote must still begin on a fresh line");
  }
}''')

    def test_quote_with_one_extra_line_can_collapse(self):
        self.java_probe('''public class Probe {
  final Probe parent=this;
  int partEnd=25, lineCount;
  int getCollapsedQuoteLineCount(){return 4;}
  int getLineCount(){return lineCount;}
  int findLinePart(int line){return line*5;}
''' + method(TEXT / 'quotes/QuoteBackground.java', 'public int findCollapsedEnd') + '''
  public static void main(String[] args) {
    Probe p=new Probe();
    p.lineCount=5;
    if (p.findCollapsedEnd()!=20) throw new AssertionError("five-line quote never collapses to four");
    p.lineCount=4; p.partEnd=20;
    if (p.findCollapsedEnd()!=20) throw new AssertionError("four-line quote has nothing to hide");
  }
}''')

    def java_probe(self, source):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / 'Probe.java'
            path.write_text(source)
            result = subprocess.run(['java', str(path)], text=True, capture_output=True)
            self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == '__main__':
    unittest.main()
