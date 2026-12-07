package cn.omix.ui.script;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Lightweight line-aware Java syntax highlighter for {@link ScriptManagerScreen}.
 */
public final class ScriptCodeHighlighter {
    public enum Kind {
        KEYWORD,
        TYPE,
        ANNOTATION,
        STRING,
        NUMBER,
        COMMENT,
        CALL,
        PUNCT,
        PLAIN
    }

    public record Token(String text, Kind kind) {
    }

    private static final Set<String> KEYWORDS = Set.of(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char",
            "class", "const", "continue", "default", "do", "double", "else", "enum",
            "extends", "false", "final", "finally", "float", "for", "if", "implements",
            "import", "instanceof", "int", "interface", "long", "native", "new", "null",
            "package", "private", "protected", "public", "record", "return", "sealed",
            "short", "static", "super", "switch", "synchronized", "this", "throw", "throws",
            "transient", "true", "try", "var", "void", "volatile", "while", "yield", "permits"
    );

    private ScriptCodeHighlighter() {
    }

    /**
     * Tokenizes every line of Java source while preserving multi-line block comments.
     */
    public static List<List<Token>> tokenizeLines(List<String> lines) {
        List<List<Token>> result = new ArrayList<>(lines.size());
        boolean inBlockComment = false;
        for (String line : lines) {
            List<Token> tokens = new ArrayList<>();
            int i = 0;
            int n = line.length();
            while (i < n) {
                if (inBlockComment) {
                    int end = line.indexOf("*/", i);
                    if (end < 0) {
                        tokens.add(new Token(line.substring(i), Kind.COMMENT));
                        i = n;
                    } else {
                        tokens.add(new Token(line.substring(i, end + 2), Kind.COMMENT));
                        i = end + 2;
                        inBlockComment = false;
                    }
                    continue;
                }

                char c = line.charAt(i);
                if (c == '/' && i + 1 < n && line.charAt(i + 1) == '/') {
                    tokens.add(new Token(line.substring(i), Kind.COMMENT));
                    break;
                }
                if (c == '/' && i + 1 < n && line.charAt(i + 1) == '*') {
                    int end = line.indexOf("*/", i + 2);
                    if (end < 0) {
                        tokens.add(new Token(line.substring(i), Kind.COMMENT));
                        inBlockComment = true;
                        break;
                    } else {
                        tokens.add(new Token(line.substring(i, end + 2), Kind.COMMENT));
                        i = end + 2;
                        continue;
                    }
                }
                if (c == '"' || c == '\'') {
                    int start = i;
                    char quote = c;
                    i++;
                    while (i < n) {
                        char ch = line.charAt(i);
                        if (ch == '\\' && i + 1 < n) {
                            i += 2;
                            continue;
                        }
                        i++;
                        if (ch == quote) break;
                    }
                    tokens.add(new Token(line.substring(start, i), Kind.STRING));
                    continue;
                }
                if (c == '@' && i + 1 < n && Character.isJavaIdentifierStart(line.charAt(i + 1))) {
                    int start = i;
                    i += 2;
                    while (i < n && Character.isJavaIdentifierPart(line.charAt(i))) i++;
                    tokens.add(new Token(line.substring(start, i), Kind.ANNOTATION));
                    continue;
                }
                if (Character.isDigit(c)) {
                    int start = i;
                    i++;
                    while (i < n && (Character.isLetterOrDigit(line.charAt(i)) || line.charAt(i) == '.' || line.charAt(i) == '_')) {
                        i++;
                    }
                    tokens.add(new Token(line.substring(start, i), Kind.NUMBER));
                    continue;
                }
                if (Character.isJavaIdentifierStart(c)) {
                    int start = i;
                    i++;
                    while (i < n && Character.isJavaIdentifierPart(line.charAt(i))) i++;
                    String word = line.substring(start, i);
                    Kind kind;
                    if (KEYWORDS.contains(word)) {
                        kind = Kind.KEYWORD;
                    } else if (Character.isUpperCase(word.charAt(0)) && word.length() > 1) {
                        kind = Kind.TYPE;
                    } else if (nextNonSpaceChar(line, i) == '(') {
                        kind = Kind.CALL;
                    } else {
                        kind = Kind.PLAIN;
                    }
                    tokens.add(new Token(word, kind));
                    continue;
                }
                if (Character.isWhitespace(c)) {
                    int start = i;
                    while (i < n && Character.isWhitespace(line.charAt(i))) i++;
                    tokens.add(new Token(line.substring(start, i), Kind.PLAIN));
                    continue;
                }
                int start = i;
                i++;
                while (i < n && isPunct(line.charAt(i))) i++;
                tokens.add(new Token(line.substring(start, i), Kind.PUNCT));
            }
            result.add(tokens);
        }
        return result;
    }

    private static char nextNonSpaceChar(String s, int from) {
        int i = from;
        while (i < s.length() && s.charAt(i) == ' ') i++;
        return i < s.length() ? s.charAt(i) : '\0';
    }

    private static boolean isPunct(char c) {
        return !Character.isWhitespace(c)
                && !Character.isJavaIdentifierPart(c)
                && c != '"' && c != '\'' && c != '/' && c != '@';
    }

    public static int colorFor(Kind kind, ScriptStudioTheme t) {
        return switch (kind) {
            case KEYWORD -> t.synKeyword;
            case TYPE -> t.synType;
            case ANNOTATION -> t.synAnnotation;
            case STRING -> t.synString;
            case NUMBER -> t.synNumber;
            case COMMENT -> t.synComment;
            case CALL -> t.synCall;
            case PUNCT -> t.synPunct;
            case PLAIN -> t.synPlain;
        };
    }
}
