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
    // ------------------------------------------------------------------ as text, for previews

    /** Commands shown as a character, between other words (relations, operators, arrows): spaces around them stay. */
    private static final String[] BETWEEN = {
            "cdot", "·", "times", "×", "div", "÷", "pm", "±", "mp", "∓", "le", "≤", "leq", "≤", "leqslant", "≤", "ge", "≥",
            "geq", "≥", "geqslant", "≥", "ne", "≠", "neq", "≠", "approx", "≈", "equiv", "≡", "sim", "∼", "simeq", "≃",
            "cong", "≅", "propto", "∝", "ll", "≪", "gg", "≫", "prec", "≺", "succ", "≻", "to", "→", "rightarrow", "→",
            "longrightarrow", "⟶", "leftarrow", "←", "gets", "←", "Rightarrow", "⇒", "implies", "⇒", "Longrightarrow", "⟹",
            "Leftarrow", "⇐", "iff", "⇔", "Leftrightarrow", "⇔", "leftrightarrow", "↔", "mapsto", "↦", "uparrow", "↑",
            "downarrow", "↓", "in", "∈", "notin", "∉", "ni", "∋", "subset", "⊂", "subseteq", "⊆", "supset", "⊃",
            "supseteq", "⊇", "cup", "∪", "cap", "∩", "setminus", "∖", "land", "∧", "wedge", "∧", "lor", "∨", "vee", "∨",
            "oplus", "⊕", "otimes", "⊗", "circ", "∘", "bullet", "•", "ast", "∗", "star", "⋆", "mid", "|", "perp", "⊥",
            "parallel", "∥", "coloneqq", "≔", "colon", ":", "vert", "|", "lvert", "|", "rvert", "|", "Vert", "‖",
            "lVert", "‖", "rVert", "‖", "langle", "⟨", "rangle", "⟩", "lfloor", "⌊", "rfloor", "⌋", "lceil", "⌈",
            "rceil", "⌉", "backslash", "\\", "quad", " ", "qquad", " ", "\\", "; ", "newline", "; ",
            ",", " ", ";", " ", ":", " ", ">", " ", " ", " ", "!", "",
            "{", "{", "}", "}", "$", "$", "%", "%", "&", "&", "#", "#", "_", "_", "|", "‖"};
    /** Commands shown as a character that is part of a word (letters, symbols): a space before a letter goes. */
    private static final String[] WORD = {
            "alpha", "α", "beta", "β", "gamma", "γ", "delta", "δ", "epsilon", "ε", "varepsilon", "ε", "zeta", "ζ",
            "eta", "η", "theta", "θ", "vartheta", "ϑ", "iota", "ι", "kappa", "κ", "lambda", "λ", "mu", "μ", "nu", "ν",
            "xi", "ξ", "omicron", "ο", "pi", "π", "varpi", "ϖ", "rho", "ρ", "varrho", "ϱ", "sigma", "σ", "varsigma", "ς",
            "tau", "τ", "upsilon", "υ", "phi", "φ", "varphi", "φ", "chi", "χ", "psi", "ψ", "omega", "ω",
            "Gamma", "Γ", "Delta", "Δ", "Theta", "Θ", "Lambda", "Λ", "Xi", "Ξ", "Pi", "Π", "Sigma", "Σ", "Upsilon", "Υ",
            "Phi", "Φ", "Psi", "Ψ", "Omega", "Ω",
            "infty", "∞", "partial", "∂", "nabla", "∇", "hbar", "ℏ", "ell", "ℓ", "emptyset", "∅", "varnothing", "∅",
            "forall", "∀", "exists", "∃", "nexists", "∄", "neg", "¬", "lnot", "¬", "angle", "∠", "degree", "°",
            "prime", "′", "aleph", "ℵ", "Re", "ℜ", "Im", "ℑ", "wp", "℘", "sum", "∑", "prod", "∏", "coprod", "∐",
            "int", "∫", "iint", "∬", "iiint", "∭", "oint", "∮", "bigcup", "⋃", "bigcap", "⋂", "ldots", "…", "dots", "…",
            "cdots", "⋯", "vdots", "⋮", "ddots", "⋱", "therefore", "∴", "because", "∵", "top", "⊤", "bot", "⊥",
            "triangle", "△", "square", "□", "checkmark", "✓", "dagger", "†",
            "N", "ℕ", "Z", "ℤ", "Q", "ℚ", "R", "ℝ", "C", "ℂ"};
    /** Named functions, shown as their names, with a space before what follows. */
    private static final java.util.Set<String> FUNCTIONS = new java.util.HashSet<>(java.util.Arrays.asList(
            "sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh", "coth", "log",
            "ln", "lg", "exp", "lim", "limsup", "liminf", "max", "min", "sup", "inf", "det", "gcd", "lcm", "deg", "dim",
            "ker", "arg", "Pr", "hom", "mod", "bmod"));
    /** Commands that are only looks (sizes, styles, fonts): dropped, what they apply to stays. */
    private static final java.util.Set<String> LOOKS = new java.util.HashSet<>(java.util.Arrays.asList(
            "left", "right", "middle", "big", "Big", "bigg", "Bigg", "bigl", "bigr", "Bigl", "Bigr", "biggl", "biggr",
            "Biggl", "Biggr", "displaystyle", "textstyle", "scriptstyle", "scriptscriptstyle", "limits", "nolimits",
            "nonumber", "notag", "allowbreak", "mathstrut", "strut", "text", "textrm", "textbf", "textit", "textsf",
            "texttt", "textnormal", "mathrm", "mathbf", "mathit", "mathsf", "mathtt", "mathcal", "mathscr", "mathfrak",
            "boldsymbol", "bm", "operatorname", "mbox", "hbox", "emph", "underline", "overline", "overbrace",
            "underbrace", "cancel"));
    /** Commands whose first argument isn't shown ({red} in \color{red} and \textcolor{red}{x}, an environment's name). */
    private static final java.util.Set<String> HIDE_ARG = new java.util.HashSet<>(java.util.Arrays.asList(
            "label", "color", "textcolor", "hspace", "vspace", "phantom", "hphantom", "vphantom", "begin", "end"));
    /** Accents, as the combining character they put on one letter (on more, the letters alone). */
    private static final String[] ACCENTS = {
            "hat", "̂", "widehat", "̂", "bar", "̄", "vec", "⃗", "dot", "̇", "ddot", "̈",
            "tilde", "̃", "widetilde", "̃", "overrightarrow", "⃗"};
    private static final java.util.Map<String, String> CHARS = new java.util.HashMap<>(), ACCENT = new java.util.HashMap<>();
    private static final java.util.Set<String> WORDS = new java.util.HashSet<>();
    private static final String SUP_FROM = "0123456789+-−=()ni", SUP_TO = "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁻⁼⁽⁾ⁿⁱ",
            SUB_FROM = "0123456789+-−=()", SUB_TO = "₀₁₂₃₄₅₆₇₈₉₊₋₋₌₍₎";

    static {
        for (int i = 0; i < BETWEEN.length; i += 2) CHARS.put(BETWEEN[i], BETWEEN[i + 1]);
        for (int i = 0; i < WORD.length; i += 2) {
            CHARS.put(WORD[i], WORD[i + 1]);
            WORDS.add(WORD[i]);
        }
        for (int i = 0; i < ACCENTS.length; i += 2) ACCENT.put(ACCENTS[i], ACCENTS[i + 1]);
    }

    /**
     * A formula as text that reads well where it can't be drawn (the bubble's pill, chat lists, notifications,
     * search): tex is what is inside the $ $, \( \) or the like. Greek letters and common symbols become their
     * characters (\pi π, \le ≤, \cdot ·, \infty ∞), \frac{a}{b} a/b, \sqrt{x} √x, x^{2} x², e^{i\pi} e^(iπ) where
     * Unicode has no small letter for it, \text{…}, \mathbf{…} and the like their text; braces, sizes and alignment
     * marks go, and other commands show as their names (\sin sin). One pass over tex, and one more over a group or a
     * [n] for each level it is nested in (up to MAX_DEPTH); groups nested deeper show without their braces and
     * backslashes.
     */
    static String readable(String tex) {
        if (tex == null) return "";
        return new Reader(tex).run(0).replaceAll("\\s+", " ").replace(" ;", ";").trim();
    }

    private static final class Reader {
        private final String s;
        private int i;
        /** No ']' at or after this index (s.length() until looked for): each [ doesn't look to the end again. */
        private int noClose;

        Reader(String s) {
            this.s = s;
            noClose = s.length();
        }

        /** The text from i to the end (of s, which is one group's inside). */
        String run(int depth) {
            StringBuilder out = new StringBuilder();
            while (i < s.length()) {
                char ch = s.charAt(i);
                if (ch == '\\') {
                    command(out, depth);
                } else if (ch == '{') {
                    out.append(group(depth));
                } else if (ch == '^' || ch == '_') {
                    i++;
                    script(out, arg(depth), ch == '^');
                } else {
                    i++;
                    if (ch == '}') continue; // (one too many)
                    out.append(ch == '&' || ch == '~' ? ' ' : ch);
                }
            }
            return out.toString();
        }

        /** {…} at i, as text; i after its closing brace (the end, when it has none). */
        private String group(int depth) {
            int a = ++i, d = 1, z = s.length();
            for (int k = a; k < s.length(); k++) {
                char ch = s.charAt(k);
                if (ch == '\\') k++;
                else if (ch == '{') d++;
                else if (ch == '}' && --d == 0) {
                    z = k;
                    break;
                }
            }
            i = Math.min(z + 1, s.length());
            String inside = s.substring(a, z);
            if (depth >= MAX_DEPTH) return inside.replaceAll("[{}\\\\]", "");
            return new Reader(inside).run(depth + 1);
        }

        /** A command's argument at i, as text: a group, a command or one character ("" at the end). */
        private String arg(int depth) {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
            if (i >= s.length()) return "";
            char ch = s.charAt(i);
            if (ch == '{') return group(depth);
            if (ch == '\\') {
                StringBuilder b = new StringBuilder();
                command(b, depth + 1);
                return b.toString();
            }
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            return new String(Character.toChars(cp));
        }

        /** [n] at i (a root's degree), as text, or null. */
        private String option(int depth) {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
            if (i >= s.length() || s.charAt(i) != '[') return null;
            int z = i < noClose ? s.indexOf(']', i) : -1;
            if (z < 0) {
                noClose = Math.min(noClose, i);
                return null;
            }
            String inside = s.substring(i + 1, z);
            i = z + 1;
            return depth >= MAX_DEPTH ? inside : new Reader(inside).run(depth + 1);
        }

        private void command(StringBuilder out, int depth) {
            int a = ++i;
            while (i < s.length() && Character.isLetter(s.charAt(i)) && s.charAt(i) < 128) i++;
            if (i == a && i < s.length()) i++; // \, \{ \\ and the like: one character
            String name = s.substring(a, i);
            if (name.isEmpty()) return; // (a \ at the very end)
            if ((name.equals("left") || name.equals("right")) && i < s.length() && s.charAt(i) == '.') i++; // no delimiter
            if (depth >= MAX_DEPTH) { // (too deep to read its arguments: its name)
                out.append(name);
                return;
            }
            if (HIDE_ARG.contains(name)) {
                String env = arg(depth);
                if (name.equals("begin") && env.trim().equals("array")) arg(depth); // (its columns: {cc})
                return;
            }
            if (LOOKS.contains(name)) return;
            String ch = CHARS.get(name);
            if (ch != null) {
                out.append(ch);
                // a letter's space before another letter goes, as in the formula (\pi r: πr); not before a sign
                if (WORDS.contains(name)) {
                    int k = skipSpaces();
                    if (k > i && k < s.length() && Character.isLetterOrDigit(s.charAt(k))) i = k;
                }
                return;
            }
            if (FUNCTIONS.contains(name)) {
                out.append(name);
                if (i < s.length() && (s.charAt(i) == '\\' || Character.isLetterOrDigit(s.charAt(i)))) out.append(' ');
                return;
            }
            String accent = ACCENT.get(name);
            if (accent != null) {
                String x = arg(depth);
                out.append(x);
                if (x.codePointCount(0, x.length()) == 1) out.append(accent);
                return;
            }
            switch (name) {
                case "frac": case "dfrac": case "tfrac": case "cfrac": {
                    String top = arg(depth), bottom = arg(depth);
                    out.append(atom(top)).append('/').append(whole(bottom));
                    if (i < s.length() && Character.isLetterOrDigit(s.charAt(i))) out.append(' '); // (1/2 x, not 1/2x)
                    return;
                }
                case "binom": case "dbinom": case "tbinom": {
                    String n = arg(depth), k = arg(depth);
                    out.append("C(").append(n.trim()).append(", ").append(k.trim()).append(')');
                    return;
                }
                case "sqrt": {
                    String degree = option(depth), x = arg(depth);
                    if (degree != null && !degree.trim().isEmpty()) {
                        // (2\sqrt[3]{8}: the degree is the root's, not a power of the 2)
                        if (out.length() > 0 && Character.isLetterOrDigit(out.charAt(out.length() - 1))) out.append(' ');
                        String small = small(degree, true);
                        out.append(small != null ? small : "(" + degree.trim() + ")");
                    }
                    out.append('√').append(whole(x));
                    if (i < s.length() && Character.isLetterOrDigit(s.charAt(i))) out.append(' '); // (1/2 x, not 1/2x)
                    return;
                }
                case "mathbb": {
                    String x = arg(depth), c = x.length() == 1 && WORDS.contains(x) ? CHARS.get(x) : null;
                    out.append(c != null ? c : x);
                    return;
                }
                case "tag": {
                    out.append(" (").append(arg(depth).trim()).append(')');
                    return;
                }
                default:
                    out.append(name); // (\Roman, \operatorname*…: its name, its arguments follow as text)
            }
        }

        private int skipSpaces() {
            int k = i;
            while (k < s.length() && Character.isWhitespace(s.charAt(k))) k++;
            return k;
        }
    }

    /** x^… or x_…: small characters where Unicode has them all (x², a₁), else ^y or ^(…) for more than one. */
    private static void script(StringBuilder out, String x, boolean up) {
        String t = x.trim();
        if (t.isEmpty()) return;
        if (up && (t.equals("∘") || t.equals("°"))) {
            out.append('°');
            return;
        }
        if (up && t.replace("′", "").isEmpty()) { // f^\prime: f′
            out.append(t);
            return;
        }
        String small = small(t, up);
        if (small != null) out.append(small);
        else out.append(up ? '^' : '_').append(t.codePointCount(0, t.length()) == 1 ? t : "(" + t + ")");
    }

    /** t in superscript (up) or subscript characters, or null when Unicode lacks one of them. */
    private static String small(String t, boolean up) {
        String from = up ? SUP_FROM : SUB_FROM, to = up ? SUP_TO : SUB_TO;
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < t.length(); k++) {
            char ch = t.charAt(k);
            if (Character.isWhitespace(ch)) continue;
            int at = from.indexOf(ch);
            if (at < 0) return null;
            b.append(to.charAt(at));
        }
        return b.length() == 0 ? null : b.toString();
    }

    private static final java.util.regex.Pattern ONE = java.util.regex.Pattern.compile(
            "√?(\\d+([.,]\\d+)?|\\p{L}+)[⁰¹²³⁴⁵⁶⁷⁸⁹ⁿ₀₁₂₃₄₅₆₇₈₉]*");

    /**
     * t under a / or a √, where what follows would read as part of it: in brackets unless it is one number or one
     * word (1/2x is not \frac{1}{2x}, and √2x is not \sqrt{2x}).
     */
    private static String whole(String t) {
        t = t.trim();
        if (t.isEmpty() || t.codePointCount(0, t.length()) == 1 || ONE.matcher(t).matches()) return t;
        if (t.startsWith("(") && t.endsWith(")") && atom(t).equals(t) && closesAtEnd(t)) return t;
        return "(" + t + ")";
    }

    /** t starts with a bracket that closes only at its end. */
    private static boolean closesAtEnd(String t) {
        int d = 0;
        for (int k = 0; k < t.length(); k++) {
            char ch = t.charAt(k);
            if (ch == '(') d++;
            else if (ch == ')' && --d == 0) return k == t.length() - 1;
        }
        return false;
    }

    /** t as one piece next to a / or after √: in brackets when it has a sign or a space outside brackets. */
    private static String atom(String t) {
        t = t.trim();
        int d = 0;
        for (int k = 0; k < t.length(); k++) {
            char ch = t.charAt(k);
            if (ch == '(' || ch == '[') d++;
            else if (ch == ')' || ch == ']') d--;
            else if (d == 0 && (Character.isWhitespace(ch) || "+-−=<>≤≥≠≈±∓·×÷/,;:|".indexOf(ch) >= 0)) return "(" + t + ")";
        }
        return t;
    }
}
