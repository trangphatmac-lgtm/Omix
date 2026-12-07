package cn.omix.ui.script;

import cn.omix.ui.script.ScriptCodeHighlighter.Kind;
import cn.omix.ui.script.ScriptCodeHighlighter.Token;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScriptStudioTest {
    @Test
    void highlightsJavaKeywordsTypesStringsCommentsAndCalls() {
        List<String> lines = List.of(
                "/* multi-line",
                "   comment */",
                "@Override",
                "public void onLoad() {",
                "    String msg = \"hello\"; // inline",
                "    int n = 42;",
                "}"
        );
        List<List<Token>> tokenized = ScriptCodeHighlighter.tokenizeLines(lines);
        assertEquals(lines.size(), tokenized.size());
        assertEquals(Kind.COMMENT, tokenized.get(0).getFirst().kind());
        assertEquals(Kind.COMMENT, tokenized.get(1).getFirst().kind());
        assertEquals(Kind.ANNOTATION, tokenized.get(2).getFirst().kind());

        List<Token> line3 = tokenized.get(3);
        assertTrue(line3.stream().anyMatch(t -> t.text().equals("public") && t.kind() == Kind.KEYWORD));
        assertTrue(line3.stream().anyMatch(t -> t.text().equals("onLoad") && t.kind() == Kind.CALL));

        List<Token> line4 = tokenized.get(4);
        assertTrue(line4.stream().anyMatch(t -> t.text().equals("String") && t.kind() == Kind.TYPE));
        assertTrue(line4.stream().anyMatch(t -> t.text().equals("\"hello\"") && t.kind() == Kind.STRING));
        assertTrue(line4.stream().anyMatch(t -> t.text().equals("// inline") && t.kind() == Kind.COMMENT));

        List<Token> line5 = tokenized.get(5);
        assertTrue(line5.stream().anyMatch(t -> t.text().equals("42") && t.kind() == Kind.NUMBER));
    }

    @Test
    void mapsJobStatesToReadableLabels() {
        assertEquals("编译中", ScriptManagerScreen.jobStateLabel("compiling"));
        assertEquals("已加载", ScriptManagerScreen.jobStateLabel("loaded"));
        assertEquals("检查通过", ScriptManagerScreen.jobStateLabel("checked"));
        assertEquals("失败", ScriptManagerScreen.jobStateLabel("failed"));
    }
}
