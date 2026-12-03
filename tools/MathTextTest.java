package app.buddy.assistant;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Cases for MathText (formulas in the chat, issue #110). Run by tools/math-test.sh; exits 1 when one fails. */
public final class MathTextTest {
    private static int failed, n;

    /** Like Ui's inline Markdown: `code` first, then the formulas; a refused one moves on by one character. */
    private static final Pattern LINE = Pattern.compile("`([^`\\n]+)`|" + MathText.INLINE);

    private static String found(String s) {
        StringBuilder got = new StringBuilder();
        Matcher m = LINE.matcher(s);
        int at = 0;
        while (at <= s.length() && m.find(at)) {
            at = m.end();
            if (m.group(1) != null) continue;
            for (int g = 2; g <= 1 + MathText.GROUPS; g++) {
                if (m.group(g) == null) continue;
                if (MathText.forEngine(m.group(g)) == null) {
                    at = m.start() + 1;
                    break;
                }
                got.append(got.length() > 0 ? "|" : "").append(g == 3 ? "D:" : "").append(m.group(g));
                break;
            }
        }
        return got.toString();
    }

    private static void check(String what, String got, String want) {
        n++;
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + "  ->  [" + got + "]" + (ok ? "" : "  want [" + want + "]"));
    }

    private static void line(String s, String want) {
        check(s, found(s), want);
    }

    private static void block(String text, String want) {
        String[] lines = text.split("\n", -1);
        String[] b = MathText.block(lines, 0);
        check(text.replace("\n", "⏎"), b == null ? "" : b[0] + ":" + b[1].replace("\n", "⏎"), want);
    }

    private static void engine(String what, String tex, String want) {
        String got = MathText.forEngine(tex);
        check(what, got == null ? "refused" : got, want);
    }

    public static void main(String[] a) {
        // not formulas
        line("It costs $5 and $10.", "");
        line("$5-$10 per month", "");
        line("from $1,000 to $2,000", "");
        line("$5,000-$6,000", "");
        line("echo $HOME/$USER", "");
        line("set $PATH:$HOME/bin", "");
        line("cd $(pwd)/$(whoami)", "");
        line("cp ${HOME}/a ${USER}/b", "");
        line("US$5 or 5$ fine", "");
        line("price \\$5 and \\$6", "");
        line("the $n$th term", "");
        line("`$x$` in code", "");
        line("$ x $ spaced", "");
        line("$a$$b$", "");
        line("PID is $$ in bash", "");
        line("see \\[1\\] and \\[2\\]", "");
        line("display \\[x = 1\\] inline", "");
        line("between $5 (or $6)", "");
        // formulas
        line("Energy $E = mc^2$ holds", "E = mc^2");
        line("the $n$-th term and $x_i$", "n|x_i");
        line("use \\(a^2+b^2=c^2\\) here", "a^2+b^2=c^2");
        line("so $$\\int_0^1 x\\,dx$$ is", "D:\\int_0^1 x\\,dx");
        line("a $\\$5$ escaped inside", "\\$5");
        line("$f(x)=\\frac{1}{x}$, and $g$.", "f(x)=\\frac{1}{x}|g");
        line("$(a+b)^2$ is", "(a+b)^2");
        line("**$x$** in bold", "x");
        line("$\\pi \\approx 3.14159$ and $10^{100000}$", "\\pi \\approx 3.14159");
        // refused, then the rest of the line still looked at
        line("$\\def\\a{1}$ then $y$", "y");

        // on lines of their own
        block("$$\nx^2\n$$\nafter", "2:x^2");
        block("$$x^2$$", "0:x^2");
        block("\\[\n\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix}\n\\]", "2:\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix}");
        block("\\[ x = 1 \\]", "0: x = 1 ");
        block("\\begin{align}\na &= b \\\\\nc &= d\n\\end{align}", "3:\\begin{align}⏎a &= b \\\\⏎c &= d⏎\\end{align}");
        block("\\begin{equation*} E = mc^2 \\end{equation*}", "0:\\begin{equation*} E = mc^2 \\end{equation*}");
        block("$$\nnever closed", "");
        block("$$\n```\n$$", "");
        block("\\[1\\] Smith, 2020\nsome text\nsee \\[2\\]", "");
        block("$$a$$ and $$b$$", "");
        block("$$ is the PID\nand also\necho $$", "");
        block("$$\n$$", "");

        // what the engine gets
        engine("plain", "E = mc^2", "E = mc^2");
        engine("aliases", "\\lvert x \\rvert + \\lVert y \\rVert", "\\vert x \\vert + \\Vert y \\Vert");
        engine("starred env", "\\begin{align*} a \\end{align*}", "\\begin{align} a \\end{align}");
        engine("equation dropped", "\\begin{equation} a \\tag{1} \\end{equation}", " a \\qquad(1) ");
        engine("sets", "x \\in \\R, n \\in \\N, \\Re", "x \\in \\mathbb{R}, n \\in \\mathbb{N}, \\Re");
        engine("color", "\\color{red}{x}", "\\textcolor{red}{x}");
        engine("newline kept", "a \\newline b", "a \\newline b");
        engine("recursive newcommand", "\\newcommand{\\a}{\\a}\\a", "refused");
        engine("renewcommand", "\\renewcommand{\\sin}{x}", "refused");
        engine("DeclareMathOperator", "\\DeclareMathOperator{\\a}{\\a}\\a", "refused");
        engine("definecolor", "\\definecolor{red}{rgb}{0,1,0}", "refused");
        engine("def", "\\def\\a{1}", "refused");
        engine("let", "\\let\\a\\b", "refused");
        engine("hdotsfor", "\\begin{matrix}a&\\hdotsfor{9}\\end{matrix}", "refused");
        engine("fcscore", "\\fcscore{9}", "refused");
        engine("magnification", "\\magnification{9}", "refused");
        engine("jlmExternalFont", "\\jlmExternalFont{monospace}x", "refused");
        engine("jlmText kept", "\\jlmText{x}", "\\jlmText{x}");
        engine("big count", "\\begin{array}{*{999999999}{c}} a \\end{array}", "refused");
        engine("big Roman", "\\Roman{999999999}", "refused");
        engine("small count", "\\Roman{2026}", "\\Roman{2026}");
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 41; i++) deep.append('{');
        engine("41 braces deep", deep + "x", "refused");
        StringBuilder longer = new StringBuilder();
        for (int i = 0; i < 1001; i++) longer.append("x+1 ");
        engine("over 4,000 characters", longer.toString(), "refused");
        engine("escaped braces", "\\{\\{\\{ x \\}", "\\{\\{\\{ x \\}");
        engine("empty", "  ", "refused");

        check("mayContain", MathText.mayContain("a $x$") + "," + MathText.mayContain("plain words") + ","
                + MathText.mayContain("\\begin{align}"), "true,false,true");
        System.out.println(n + " cases, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
