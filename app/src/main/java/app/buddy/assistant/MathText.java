package app.buddy.assistant;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where a reply has maths written in LaTeX (issue #110), and the formula as the engine (MathRender) gets it. Plain
 * Java, no Android: tools/math-test.sh runs it on a computer.
 *
 * In a line: $…$, \(…\) and $$…$$. On lines of their own: $$ … $$, \[ … \] and \begin{equation|align|gather|multline}.
 * Never a formula: text in `code` or a ``` block (Ui tries those first), prices ($5 and $10, $5-$10, US$5), shell
 * variables ($HOME/$USER, $(pwd), ${HOME}) and "the $n$th". \$ stays as written.
 */
final class MathText {
    private MathText() {
    }

    /**
     * The in-line forms, as alternatives to add to a larger pattern; three groups: 1 \(…\), 2 $$…$$ and 3 $…$. A $…$
     * (Pandoc's rule, and two more): the opening $ not right after \, $, a letter or a digit, nor followed by a space
     * or $; the closing one not right after a space or \, nor followed by a letter, a digit, $, ( or {; one line, no
     * backtick.
     */
    static final String INLINE =
            "(?<!\\\\)\\\\\\((.+?)(?<!\\\\)\\\\\\)"
                    + "|(?<![\\\\$])\\$\\$(?!\\s)([^$`\\n]+?)(?<![\\s\\\\])\\$\\$(?!\\$)"
                    + "|(?<![\\\\$\\p{L}\\p{N}])\\$(?![\\s$])((?:\\\\.|[^$`\\n\\\\])+?)(?<![\\s\\\\])\\$(?![\\p{L}\\p{N}$({])";

    /** The in-line groups in INLINE (see there) are display maths for the second one, $$…$$. */
    static final int GROUPS = 3;

    private static final Pattern BEGIN = Pattern.compile("\\\\begin\\{(equation|align|gather|multline)(\\*?)\\}");

    /**
     * A formula on lines of its own starting at lines[i]: {its last line (as a number), the tex inside its delimiters
     * (for \begin…\end, all of it), the lines as written} or null. The closing $$, \] or \end{…} ends a line within
     * 60 lines and never past a ``` line; when it is on another line, the opening one has nothing after the opener
     * or the closing one nothing before the closer. A line that has its closer anywhere but at its end ("\[1\] Smith")
     * starts none.
     */
    static String[] block(String[] lines, int i) {
        String t = lines[i].trim(), open, close;
        if (t.startsWith("$$")) {
            open = "$$";
            close = "$$";
        } else if (t.startsWith("\\[")) {
            open = "\\[";
            close = "\\]";
        } else {
            Matcher m = BEGIN.matcher(t);
            if (!m.lookingAt()) return null;
            open = "";
            close = "\\end{" + m.group(1) + m.group(2) + "}";
        }
        String rest = t.substring(open.length());
        int c = rest.indexOf(close, open.isEmpty() ? 7 : 0);
        if (c >= 0) { // closed on the same line: a formula only when that line is all of it
            if (c != rest.length() - close.length()) return null;
            String tex = open.isEmpty() ? t : rest.substring(0, c);
            return tex.trim().isEmpty() ? null : new String[]{String.valueOf(i), tex, lines[i]};
        }
        for (int j = i + 1; j < lines.length && j <= i + 60; j++) {
            String u = lines[j].trim();
            if (u.startsWith("```")) return null;
            int k = u.indexOf(close);
            if (k < 0) continue;
            if (k != u.length() - close.length()) return null;
            if (!open.isEmpty() && !rest.trim().isEmpty() && !u.equals(close)) return null; // "$$ is the PID" … "echo $$"
            StringBuilder tex = new StringBuilder(open.isEmpty() ? t : rest), src = new StringBuilder(lines[i]);
            for (int n = i + 1; n <= j; n++) {
                src.append('\n').append(lines[n]);
                tex.append('\n').append(n < j || open.isEmpty() ? lines[n] : u.substring(0, k));
            }
            String x = tex.toString().trim();
            return x.isEmpty() ? null : new String[]{String.valueOf(j), x, src.toString()};
        }
        return null;
    }

    /** Could s have maths in it at all? A quick look, before anything else. */
    static boolean mayContain(String s) {
        return s != null && (s.indexOf('$') >= 0 || s.contains("\\(") || s.contains("\\[") || s.contains("\\begin{"));
    }

    /**
     * Commands Buddy never gives the engine: definitions and other commands that change shared state (they would
     * change how every later formula draws, and a recursive one never ends), and ones that repeat something a given
     * number of times. (A table's *{n}{c} repeats, which multiply when nested, are also capped in the engine itself:
     * MatrixAtom.)
     */
    private static final Pattern REFUSE = Pattern.compile("\\\\(?:(?:re)?new(?:command|environment)|providecommand"
            + "|Declare[A-Za-z]*|define[A-Za-z]*|[gex]?def(?![A-Za-z])|let(?![A-Za-z])|catcode|hdotsfor|fcscore"
            + "|magnification|jlmExternalFont)"
            // a count that big as an argument ({99999}, [99999], *{99999}): \multicolumn, \Roman, a table's *{n}{c}…
            + "|[{\\[]\\s*[+-]?\\d{5,}");

    private static final int MAX_LENGTH = 4000, MAX_DEPTH = 40;

    /** {pattern, replacement}: forms the engine lacks, written in ones it has. */
    private static final String[][] ALIASES = {
            {"\\\\[lr]vert(?![A-Za-z])", "\\\\vert"},
            {"\\\\[lr]Vert(?![A-Za-z])", "\\\\Vert"},
            {"\\\\(begin|end)\\{(align|gather|multline|pmatrix|bmatrix)\\*\\}", "\\\\$1{$2}"},
            {"\\\\(?:begin|end)\\{equation\\*?\\}", ""},
            {"\\\\tag\\*?\\{([^{}]*)\\}", "\\\\qquad($1)"},
            {"\\\\emph(?![A-Za-z])", "\\\\textit"},
            {"\\\\color\\{([^{}]*)\\}\\s*\\{", "\\\\textcolor{$1}{"},
            {"\\\\coloneqq(?![A-Za-z])", "\\\\mathrel{:=}"},
            {"\\\\([NZQRC])(?![A-Za-z])", "\\\\mathbb{$1}"},
            {"\\\\operatorname\\*", "\\\\operatorname"},
    };
    private static final Pattern[] ALIAS_PATTERNS = new Pattern[ALIASES.length];

    static {
        for (int i = 0; i < ALIASES.length; i++) ALIAS_PATTERNS[i] = Pattern.compile(ALIASES[i][0]);
    }

    /**
     * The tex as the engine gets it (ALIASES applied), or null when Buddy doesn't give it to the engine at all: empty,
     * longer than 4,000 characters, braces nested deeper than 40, or a command in REFUSE. Formulas come from agents
     * and, through them, from web pages, so this is checked before the engine ever sees one.
     */
    static String forEngine(String tex) {
        if (tex == null || tex.trim().isEmpty() || tex.length() > MAX_LENGTH) return null;
        if (REFUSE.matcher(tex).find()) return null;
        int depth = 0;
        for (int i = 0; i < tex.length(); i++) {
            char ch = tex.charAt(i);
            if (ch == '\\') i++; // \{ and \} are characters, not groups
            else if (ch == '{' && ++depth > MAX_DEPTH) return null;
            else if (ch == '}') depth--;
        }
        String s = tex;
        for (int i = 0; i < ALIASES.length; i++) s = ALIAS_PATTERNS[i].matcher(s).replaceAll(ALIASES[i][1]);
        return s.trim().isEmpty() ? null : s;
    }
}
