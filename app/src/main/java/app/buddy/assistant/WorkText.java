package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What an agent's step says, taken apart for the chat's live window (see Work): a command in a few words, a change
 * line by line, a search's hits, the line of an output that tells how it went. Plain Java, no Android: checked on a
 * computer by tools/work-test.sh.
 */
final class WorkText {
    private WorkText() {
    }

    /** A line of a change or a file: its number (0: not known), ' ' '+' '-' or '@' (a gap), and its text. */
    static final class Line {
        final int n;
        final char sign;
        final String text;

        Line(int n, char sign, String text) {
            this.n = n;
            this.sign = sign;
            this.text = text;
        }
    }

    // ------------------------------------------------------------------ changes

    private static final Pattern HUNK = Pattern.compile("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@.*"),
            NUMBERED = Pattern.compile("^([ +-])\\s*(\\d+) ?(.*)$");

    /** A diff, as agents write it: unified (with @@ lines), with a number on each line (Pi), or only + and - lines. */
    static List<Line> diff(String d) {
        List<Line> out = new ArrayList<>();
        if (d == null || d.trim().isEmpty()) return out;
        String[] lines = d.replace("\r", "").split("\n", -1);
        int end = lines.length;
        while (end > 0 && lines[end - 1].isEmpty()) end--;
        boolean hunks = false, numbered = true;
        int signed = 0;
        for (int i = 0; i < end; i++) {
            hunks |= HUNK.matcher(lines[i]).matches();
            if (lines[i].startsWith("+") || lines[i].startsWith("-")) {
                signed++;
                numbered &= NUMBERED.matcher(lines[i]).matches();
            }
        }
        // (a change told as plain + and - lines begins with a gap, "@@": "-123" is then the text 123, not line 123)
        numbered &= !hunks && signed > 0 && !lines[0].equals("@@");
        int was = 0, now = 0;
        boolean in = !hunks;
        for (int i = 0; i < end; i++) {
            String l = lines[i];
            Matcher h = HUNK.matcher(l);
            if (h.matches()) {
                if (!out.isEmpty()) out.add(new Line(0, '@', ""));
                was = number(h.group(1));
                now = number(h.group(2));
                in = true;
                continue;
            }
            if (l.startsWith("diff --git ") || l.startsWith("Index: ") || l.startsWith("*** ")) {
                in = !hunks; // (the next file's header)
                continue;
            }
            if (!in || l.startsWith("\\ No newline")) continue;
            if (!hunks && (l.startsWith("+++ ") || l.startsWith("--- ") || l.startsWith("===="))) continue;
            if (l.startsWith("@@")) {
                if (!out.isEmpty()) out.add(new Line(0, '@', ""));
                continue;
            }
            if (numbered) {
                Matcher m = NUMBERED.matcher(l);
                if (m.matches()) out.add(new Line(number(m.group(2)), m.group(1).charAt(0), m.group(3)));
                else out.add(new Line(0, '@', ""));
                continue;
            }
            char s = l.isEmpty() ? ' ' : l.charAt(0);
            if (s != '+' && s != '-' && s != ' ') { // (a line cut in the middle of a long diff: the mark of the cut)
                out.add(new Line(0, '@', ""));
                was = now = 0;
                continue;
            }
            String t = l.isEmpty() ? "" : l.substring(1);
            out.add(new Line(s == '-' ? was : now, s, t));
            if (s != '+' && was > 0) was++;
            if (s != '-' && now > 0) now++;
        }
        return out;
    }

    private static int number(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** What a replacement changes: the lines both have at their start and end are around it, up to 3 of each. */
    static List<Line> change(String old, String now) {
        List<Line> out = new ArrayList<>();
        String[] a = lines(old), b = lines(now);
        int from = 0;
        while (from < a.length && from < b.length && a[from].equals(b[from])) from++;
        int endA = a.length, endB = b.length;
        while (endA > from && endB > from && a[endA - 1].equals(b[endB - 1])) {
            endA--;
            endB--;
        }
        for (int i = Math.max(0, from - 3); i < from; i++) out.add(new Line(0, ' ', a[i]));
        for (int i = from; i < endA; i++) out.add(new Line(0, '-', a[i]));
        for (int i = from; i < endB; i++) out.add(new Line(0, '+', b[i]));
        for (int i = endA; i < Math.min(a.length, endA + 3); i++) out.add(new Line(0, ' ', a[i]));
        return out;
    }

    /** A new file: every line of it added. */
    static List<Line> written(String text) {
        return written(text, 0);
    }

    /** The same of one that was cut in its middle ("…" on a line of its own) and has all lines: the end counts from there. */
    static List<Line> written(String text, int all) {
        List<Line> out = new ArrayList<>();
        String[] l = lines(text);
        int n = 1;
        for (int i = 0; i < l.length; i++) {
            if (all > l.length && l[i].equals("…")) {
                out.add(new Line(0, '@', ""));
                n = all - (l.length - 1 - i) + 1;
            } else out.add(new Line(n++, '+', l[i]));
        }
        return out;
    }

    /** How many lines a file has. */
    static int count(String text) {
        return lines(text).length;
    }

    /** The file a command writes from its own text (cat > a.txt <<'END'), the last one: {its name, the text so far}; or null. */
    static String[] heredoc(String cmd) {
        String c = bare(cmd);
        String[] found = null;
        Matcher m = HEREDOC.matcher(c);
        for (int at = 0; at < c.length() && m.find(at); ) {
            int from = m.end(), end = c.startsWith(m.group(2) + "\n", from) ? from - 1 : c.indexOf("\n" + m.group(2), from);
            while (end >= from && end + 1 + m.group(2).length() < c.length() && c.charAt(end + 1 + m.group(2).length()) != '\n')
                end = c.indexOf("\n" + m.group(2), end + 1);
            Matcher to = INTO.matcher(m.group(1) + " " + m.group(3));
            if (to.find()) found = new String[]{base(to.group(1) != null ? to.group(1) : to.group(2)), end < 0 ? c.substring(from) : c.substring(from, Math.max(from, end))};
            if (end < 0) break;
            at = Math.max(end, from);
        }
        return found;
    }

    private static final Pattern HEREDOC = Pattern.compile("(?m)^([^\\n]*?)<<-?[ \\t]*[\"'\\\\]?(\\w+)[\"']?([^\\n]*)\\n"),
            INTO = Pattern.compile("(?:^|[\\s;&|(])(?:cat\\b[^;&|]*?>>?\\s*[\"']?([^\\s\"';&|<]+)|tee\\s+(?:-a\\s+)?[\"']?([^\\s\"';&|<>]+))");

    /**
     * The texts of a JSON object that is still being written, by their names, at any depth (the last of a name): the one
     * at the end as far as it has come.
     */
    static java.util.Map<String, String> partial(String json) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        String key = null;
        for (int i = 0; i < json.length(); i++) {
            char x = json.charAt(i);
            if (x == ',' || x == '{' || x == '[') key = null;
            if (x != '"') continue;
            StringBuilder b = new StringBuilder();
            boolean closed = false;
            for (i++; i < json.length(); i++) {
                char y = json.charAt(i);
                if (y == '"') {
                    closed = true;
                    break;
                }
                if (y != '\\') {
                    b.append(y);
                    continue;
                }
                if (++i >= json.length()) break;
                y = json.charAt(i);
                if (y == 'u') {
                    if (i + 4 >= json.length()) {
                        i = json.length();
                        break;
                    }
                    try {
                        b.append((char) Integer.parseInt(json.substring(i + 1, i + 5), 16));
                    } catch (NumberFormatException e) { // (not JSON)
                        return out;
                    }
                    i += 4;
                } else b.append(y == 'n' ? '\n' : y == 't' ? '\t' : y == 'r' ? '\r' : y == 'b' || y == 'f' ? ' ' : y);
            }
            int k = i + 1;
            while (k < json.length() && Character.isWhitespace(json.charAt(k))) k++;
            if (key != null) {
                out.put(key, b.toString());
                key = null;
            } else if (closed && k < json.length() && json.charAt(k) == ':') {
                key = b.toString();
                i = k;
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ code

    /** A piece of a line of code: from, to, and what it is: 1 a comment, 2 a text, 3 a number, 4 a word of the language, 5 a tag or a key. */
    static List<int[]> colors(String line) {
        List<int[]> out = new ArrayList<>();
        if (line.length() > 400) return out;
        Matcher m = TOKEN.matcher(line);
        while (m.find()) {
            int what = m.group(1) != null ? 1 : m.group(2) != null ? 2 : m.group(3) != null ? 3 : m.group(4) != null ? 5 : 4;
            if (what == 4 && !WORDS.contains(m.group())) continue;
            if (what == 2 && line.substring(m.end()).matches("\\s*:.*")) what = 5;
            out.add(new int[]{m.start(), m.end(), what});
        }
        return out;
    }

    private static final Pattern TOKEN = Pattern.compile("((?<!:)//.*$|^\\s*\\*.*$|/\\*.*?(?:\\*/|$)|<!--.*?(?:-->|$)|(?:^|(?<=\\s))#(?![0-9a-fA-F]{3,8}\\b).*$)"
            + "|(\"(?:[^\"\\\\]|\\\\.)*\"|'(?:[^'\\\\]|\\\\.)*'|`(?:[^`\\\\]|\\\\.)*`)"
            + "|((?<![\\w.])(?:0x[0-9a-fA-F]+|\\d[\\d_]*(?:\\.\\d+)?)[a-zA-Z]{0,2}\\b)|(</?[A-Za-z][\\w.:-]*|/?>(?=\\s*(?:<|$)))|([A-Za-z_]\\w*)");
    private static final Set<String> WORDS = set("abstract", "as", "async", "await", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
            "continue", "def", "default", "del", "do", "double", "elif", "else", "enum", "export", "extends", "extern", "false", "final", "finally", "float",
            "fn", "for", "from", "fun", "func", "function", "if", "impl", "implements", "import", "in", "instanceof", "int", "interface", "is", "lambda",
            "let", "long", "match", "mut", "namespace", "new", "nil", "None", "not", "null", "or", "and", "override", "package", "pass", "private", "protected",
            "pub", "public", "raise", "return", "self", "short", "static", "struct", "super", "switch", "synchronized", "this", "throw", "throws", "trait",
            "True", "False", "true", "try", "type", "typeof", "undefined", "use", "using", "val", "var", "void", "volatile", "when", "while", "with", "yield",
            "echo", "then", "fi", "done", "local");

    private static String[] lines(String s) {
        if (s == null || s.isEmpty()) return new String[0];
        String t = s.replace("\r", "");
        return (t.endsWith("\n") ? t.substring(0, t.length() - 1) : t).split("\n", -1);
    }

    /** {lines added, lines removed}. */
    static int[] count(List<Line> l) {
        int[] n = new int[2];
        for (Line x : l) if (x.sign == '+') n[0]++;
        else if (x.sign == '-') n[1]++;
        return n;
    }

    // ------------------------------------------------------------------ searches

    private static final Pattern HIT = Pattern.compile("^([^:\\s][^:]*?):(\\d+)[:-](.*)$");

    /** A search's hits: {file, line number or "", the line}; a line that isn't one ("Found 3 files") comes as {"", "", line}. */
    static List<String[]> hits(String out, int most) {
        List<String[]> l = new ArrayList<>();
        for (String s : lines(plain(out))) {
            if (s.trim().isEmpty() || s.equals("--")) continue;
            if (l.size() >= most) break;
            Matcher m = HIT.matcher(s);
            if (m.matches()) l.add(new String[]{m.group(1), m.group(2), m.group(3).trim()});
            else l.add(new String[]{"", "", s.trim()});
        }
        return l;
    }

    /**
     * The words a search looked for, to mark in its hits: the plain ones of its pattern ("foo|bar(" gives both). Never the
     * pattern itself: one that an agent wrote can take minutes on a single line. Null when it has none.
     */
    static Pattern words(String pattern) {
        StringBuilder b = new StringBuilder();
        for (String w : pattern.substring(0, Math.min(pattern.length(), 400)).replaceAll("\\\\[a-zA-Z]", "\n").replaceAll("\\[[^\\]]{0,80}\\]", "\n")
                .replaceAll("\\\\(.)", "$1").split("[\\n|*+?^$(){}\\[\\]]+")) {
            String t = w.replaceAll("^\\.+|\\.+$", "").trim();
            if (t.length() >= 2) b.append(b.length() > 0 ? "|" : "").append(Pattern.quote(t));
        }
        return b.length() == 0 ? null : Pattern.compile(b.toString(), Pattern.CASE_INSENSITIVE);
    }

    /** How many lines of an output say something. */
    static int size(String out) {
        int n = 0;
        for (String s : lines(out)) if (!s.trim().isEmpty() && !s.equals("--")) n++;
        return n;
    }

    // ------------------------------------------------------------------ output

    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;?]*[A-Za-z]|\u001B\\][^\u0007]{0,2000}\u0007"),
            SUMMARY = Pattern.compile("(?i)\\b\\d+\\s+(tests?|runs?|passed|failed|failures?|errors?|warnings?|passing|failing|fixtures)\\b|\\bBUILD (SUCCESSFUL|FAILED)\\b"),
            NONE_BAD = Pattern.compile("(?i)\\b(0|no) (failed|failures?|errors?|failing|problems)\\b"),
            BAD = Pattern.compile("(?i)\\b(fail(ed|ure|ures|ing)?|errors?|exception|traceback|fatal|panic|denied)\\b|\\bnot found\\b|No such file|✗|✘"),
            GOOD = Pattern.compile("(?i)\\b(passed|passing|successful(ly)?|success)\\b|✓|✔");

    /** An output without colour codes; a progress line written over itself comes as it was last. */
    static String plain(String s) {
        if (s == null) return "";
        String t = ANSI.matcher(s).replaceAll("").replace("\r\n", "\n");
        if (t.indexOf('\r') < 0) return t;
        StringBuilder b = new StringBuilder();
        for (String l : t.split("\n", -1)) {
            int end = l.length();
            while (end > 0 && l.charAt(end - 1) == '\r') end--;
            b.append(b.length() > 0 ? "\n" : "").append(l, end == 0 ? 0 : l.lastIndexOf('\r', end - 1) + 1, end);
        }
        return b.toString();
    }

    /** The line that tells how it went: a summary ("83 runs, 0 failed") near the end, or else the last one with words. */
    static String telling(String out) {
        String[] l = lines(plain(out));
        String last = "";
        for (int i = l.length - 1, seen = 0; i >= 0 && seen < 15; i--) {
            String t = l[i].trim();
            if (t.isEmpty()) continue;
            seen++;
            if (SUMMARY.matcher(t).find()) return t;
            // (a closing tag or brace of a file it printed says nothing)
            if (last.isEmpty() && t.matches(".*[\\p{L}\\p{N}].*") && !t.matches("^[<{}()\\[\\]].*")) last = t;
        }
        return names(last);
    }

    /**
     * What a command's output says in a line, or "" when it only printed something: how it went (a summary, "Built
     * app.apk"), or a short answer. A folder's or a file's last line says nothing about the step.
     */
    static String outcome(String out) {
        String t = telling(out);
        return size(out) <= 2 || tone(t) != 0 || SUMMARY.matcher(t).find() || SAYS.matcher(t).find() ? t : "";
    }

    private static final Pattern SAYS = Pattern.compile("(?i)^\\W*(built|created|installed|updated|wrote|written|saved|done|finished|complete[d]?|compiled|generated|downloaded|cloned|added|removed|up to date|already)\\b"),
            CODE = Pattern.compile("(?i)^(<tool_use_error>|exit code:? -?\\d+|error: exit status \\d+)\\s*$");

    /** Why a step failed, in a line: the first that says so, not the number it ended with. */
    static String why(String out) {
        String first = "";
        for (String l : lines(plain(out))) {
            String t = l.trim().replaceFirst("^<tool_use_error>", "").replaceFirst("</tool_use_error>$", "").trim();
            if (t.isEmpty() || CODE.matcher(t).matches() || !t.matches(".*[\\p{L}\\p{N}].*")) continue;
            if (tone(t) < 0) return names(t);
            if (first.isEmpty()) first = t;
        }
        return names(first);
    }

    /** A phone refusal, without the agent's wrapper, instructions for its next call or a screen listing. */
    static String phoneWhy(String answer) {
        if (answer == null) return "";
        String first = plain(answer).trim().split("\n", 2)[0].trim();
        if (first.startsWith("Screen ") || first.startsWith("## ")) return "";
        return first.replaceFirst("^(?:Error: |BLOCKED: |<tool_use_error>)+", "")
                .replaceFirst("</tool_use_error>$", "").replaceFirst("\\. (?:Call read_screen|Stop tapping|Use list_apps|Nothing opened\\.).*$", ".").trim();
    }

    /** Long paths by their last name. */
    static String names(String s) {
        return s.replaceAll("(?<![^\\s=(\"'])(?:~|\\.{1,2})?/?(?:[\\w.@+-]+/){2,}([\\w.@+-]+)", "$1");
    }

    /** A line's colour: 1 it went well, -1 it didn't, 0 neither. */
    static int tone(String line) {
        boolean none = NONE_BAD.matcher(line).find();
        if (!none && BAD.matcher(line).find()) return -1;
        return none || GOOD.matcher(line).find() ? 1 : 0;
    }

    // ------------------------------------------------------------------ commands

    /** What a command does: "run", "read" (a file), "search" (words) or "list" (a folder), and its name in a few words. */
    static final class Command {
        final String kind, name;
        /** The files a command that runs something wrote before, or "". */
        String wrote = "";

        Command(String kind, String name) {
            this.kind = kind;
            this.name = name;
        }
    }

    private static final Pattern SHELL = Pattern.compile("^(?:\\S*/)?(?:ba|z|da|a)?sh\\s+-[a-z]*c\\s+(['\"])(.*)\\1\\s*$", Pattern.DOTALL),
            SETS = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*=.*", Pattern.DOTALL);
    private static final Set<String> BEFORE = set("sudo", "time", "nohup", "env", "command", "exec", "nice", "stdbuf", "then", "do", "!"),
            QUIET = set("cd", "export", "set", "echo", "true", "sleep", "source", ".", "unset", "printf", "mkdir", "pushd", "popd", "trap", "umask", "wait", "test", "[", "pwd", "date", "which", "exit", "fi", "done", "for", "while", "if", "else", "read"),
            TELLS = set("echo", "printf"), GONE = set("rm", "rmdir", "mv"), MINOR = set("cp", "mv", "rm", "chmod", "touch", "ln", "rmdir", "install", "chown"),
            SCRIPTS = set("bash", "sh", "zsh", "dash", "python", "python3", "node", "ruby", "perl", "php", "deno", "bun", "npx", "java"),
            TWO = set("git", "npm", "pnpm", "yarn", "gh", "cargo", "go", "docker", "pip", "pip3", "apk", "apt", "apt-get", "pkg", "brew", "uv", "poetry",
                    "kubectl", "terraform", "systemctl", "adb", "make", "gradle", "gradlew", "mvn", "dotnet", "flutter", "dart", "bundle", "composer", "conda"),
            READS = set("cat", "head", "tail", "nl", "less", "more", "bat"), SEARCHES = set("grep", "rg", "egrep", "fgrep", "ag", "ack"),
            AFTER = set("head", "tail", "wc", "sort", "uniq", "cat", "nl", "grep", "sed", "cut", "tr", "awk", "rg", "column");

    private static Set<String> set(String... s) {
        return new HashSet<>(Arrays.asList(s));
    }

    /** A command in a few words: "run.sh", "git status"; a plain cat, grep or ls as what it is, a look at something. */
    static Command command(String cmd) {
        String c = bare(cmd);
        List<String> names = new ArrayList<>(), written = new ArrayList<>();
        String minor = "";
        Command look = null;
        boolean looks = true;
        for (List<List<String>> pipe : parts(c)) {
            List<String> w = words(pipe.get(0));
            if (w.isEmpty()) continue;
            Command one = TELLS.contains(base(w.get(0))) ? said(pipe) : QUIET.contains(base(w.get(0))) ? null : one(w);
            if (one == null) continue;
            boolean ahead = true;
            for (int i = 1; i < pipe.size(); i++) {
                List<String> p = words(pipe.get(i));
                if (!p.isEmpty() && !AFTER.contains(base(p.get(0)))) ahead = false;
            }
            if (one.kind.equals("write") || one.kind.equals("minor")) {
                looks = false;
                if (one.kind.equals("minor")) minor = minor.isEmpty() || GONE.contains(one.name) && !GONE.contains(minor) ? one.name : minor;
                else if (!written.contains(one.name)) written.add(one.name);
                continue;
            }
            if ("run".equals(one.kind) || !ahead) looks = false;
            else if (look == null) look = one;
            // (one that only looks, beside one that runs, says nothing more)
            if (("run".equals(one.kind) || !ahead) && !names.contains(one.name)) names.add(one.name);
        }
        if (looks && look != null) return look;
        if (names.isEmpty() && written.isEmpty() && GONE.contains(minor)) return new Command("run", minor); // (rm a; ls: not only a look)
        if (!names.isEmpty()) {
            Command r = new Command("run", join(names));
            if (!written.isEmpty()) r.wrote = join(written);
            return r;
        }
        if (!written.isEmpty()) return new Command("write", join(written));
        return look != null ? look : new Command("run", minor);
    }

    /** An echo or printf that writes a file, itself or through tee; null for one that only says something. */
    private static Command said(List<List<String>> pipe) {
        for (List<String> p : pipe) {
            List<String> w = words(p);
            if (w.isEmpty()) continue;
            Command c = one(w);
            if (c.kind.equals("write") && !c.name.contains("$")) return c; // (a variable's name says nothing to the user)
        }
        return null;
    }

    private static String join(List<String> l) {
        return l.size() == 1 ? l.get(0) : l.get(0) + ", " + l.get(1) + (l.size() > 2 ? "…" : "");
    }

    /** A command without the shell an agent wraps it in (bash -lc '…', as Codex does). */
    static String bare(String cmd) {
        String c = cmd == null ? "" : cmd.trim();
        Matcher m = SHELL.matcher(c);
        if (!m.matches()) return c;
        c = m.group(2);
        return ("'".equals(m.group(1)) ? c.replace("'\"'\"'", "'").replace("'\\''", "'")
                : c.replace("\\\"", "\"").replace("\\$", "$").replace("\\`", "`").replace("\\\\", "\\")).trim();
    }

    private static Command one(List<String> w) {
        String p = base(w.get(0));
        List<String> args = new ArrayList<>();
        for (int i = 1; i < w.size(); i++) {
            if (w.get(i).matches("(\\d*|&)>>?")) i++; // (and the file after it)
            else if (!w.get(i).startsWith("-") && !w.get(i).matches("\\d*[<>].*|&>.*")) args.add(w.get(i));
        }
        boolean writes = false;
        String into = null;
        for (int i = 1; i < w.size(); i++) {
            String x = w.get(i);
            if (!x.matches("1?>>?.*") || x.contains("/dev/null")) continue;
            String f = x.replaceFirst("^1?>>?", "");
            if (f.isEmpty() && i + 1 < w.size()) f = w.get(i + 1);
            if (f.startsWith("/dev/") || f.startsWith("&")) continue; // (>&2 is no file, nor is the terminal)
            writes = true;
            into = f;
        }
        if (writes && (p.equals("cat") || p.equals("tee") || TELLS.contains(p)) && into != null && !into.isEmpty()) return new Command("write", clip(base(into)));
        if (p.equals("tee") && !args.isEmpty() && !args.get(0).startsWith("/dev/")) return new Command("write", clip(base(args.get(0))));
        if (p.equals("sed") && !args.isEmpty()) for (String x : w) if (x.startsWith("-i")) return new Command("write", clip(base(args.get(args.size() - 1))));
        if (MINOR.contains(p)) return new Command("minor", clip(p));
        if (!writes) {
            if (READS.contains(p) && !args.isEmpty()) {
                String f = args.get(args.size() - 1);
                if (!f.matches("[+]?\\d+")) return new Command("read", base(f));
            }
            if (p.equals("sed") && w.contains("-n") && args.size() >= 2) return new Command("read", base(args.get(args.size() - 1)));
            if (SEARCHES.contains(p)) {
                int e = w.indexOf("-e");
                if (e > 0 && e + 1 < w.size()) return new Command("search", clip(w.get(e + 1)));
                if (!args.isEmpty()) return new Command("search", clip(args.get(0)));
            }
            if (p.equals("find")) for (int i = 1; i < w.size(); i++) {
                if (w.get(i).equals("-delete")) return new Command("run", "find -delete");
                if (!w.get(i).matches("-(exec|ok)(dir)?") || i + 1 >= w.size()) continue;
                String does = base(w.get(i + 1));
                if (!READS.contains(does) && !SEARCHES.contains(does) && !AFTER.contains(does) && !does.equals("ls")) return new Command("run", clip("find -exec " + does));
            }
            if (p.equals("find") || p.equals("fd")) {
                for (int i = 1; i + 1 < w.size(); i++) if (w.get(i).matches("-i?(name|path|regex)")) return new Command("search", clip(w.get(i + 1)));
                if (p.equals("fd") && !args.isEmpty()) return new Command("search", clip(args.get(0)));
                return new Command("list", args.isEmpty() ? "." : base(args.get(0)));
            }
            if (p.equals("ls") || p.equals("tree")) return new Command("list", args.isEmpty() ? "." : base(args.get(0)));
        }
        if (SCRIPTS.contains(p)) {
            boolean inline = false;
            for (String x : w) inline |= x.equals("-c") || x.equals("-e") || x.equals("-") || x.startsWith("<<");
            if (!inline && !args.isEmpty()) return new Command("run", clip(base(args.get(0))));
            int mod = w.indexOf("-m");
            if (mod > 0 && mod + 1 < w.size()) return new Command("run", clip(w.get(mod + 1)));
            return new Command("run", p);
        }
        if (TWO.contains(p) && !args.isEmpty()) {
            String a = args.get(0);
            if ((a.equals("run") || a.equals("compose") || a.equals("pr") || a.equals("issue")) && args.size() > 1) a += " " + args.get(1);
            return new Command("run", clip(p + " " + a));
        }
        return new Command("run", clip(p));
    }

    /** A path's last name. */
    static String base(String p) {
        String s = p;
        while (s.length() > 1 && s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s.substring(s.lastIndexOf('/') + 1);
    }

    private static String clip(String s) {
        String t = s.replace('\n', ' ').trim();
        return t.length() > 48 ? t.substring(0, 47) + "…" : t;
    }

    /** Without what comes before the program: NAME=value, sudo, timeout 60. */
    private static List<String> words(List<String> w) {
        int i = 0;
        while (i < w.size()) {
            String x = w.get(i);
            if (SETS.matcher(x).matches() || BEFORE.contains(x) || x.equals("(") || x.equals("{")) i++;
            else if (x.equals("timeout")) {
                i++;
                while (i < w.size() && (w.get(i).startsWith("-") || w.get(i).matches("[\\d.]+[smh]?"))) i++;
            } else break;
        }
        return w.subList(i, w.size());
    }

    /** The commands of a line (split at ; && || and new lines), each as its pipe's programs, each as its words. */
    private static List<List<List<String>>> parts(String c) {
        List<List<List<String>>> out = new ArrayList<>();
        List<List<String>> pipe = new ArrayList<>();
        List<String> cmd = new ArrayList<>();
        StringBuilder w = new StringBuilder();
        boolean in = false;
        char q = 0;
        String here = null; // a here-document's end word: its text isn't commands
        for (int i = 0; i <= c.length(); i++) {
            char x = i < c.length() ? c.charAt(i) : '\n';
            if (q != 0) {
                if (i == c.length()) q = 0;
                else if (x == q) {
                    q = 0;
                    continue;
                } else {
                    if (x == '\\' && q == '"' && i + 1 < c.length()) x = c.charAt(++i);
                    w.append(x);
                    continue;
                }
            }
            if (x == '\'' || x == '"') {
                // (a quoted ">>> Building" is a text, not a file to write to: set off from the signs of the shell)
                if (!in && w.length() == 0 && (c.startsWith(">", i + 1) || c.startsWith("<", i + 1) || c.startsWith("1>", i + 1))) w.append(' ');
                q = x;
                in = true;
                continue;
            }
            if (x == '\\' && i + 1 < c.length()) {
                char y = c.charAt(++i);
                if (y != '\n') {
                    if (!in && w.length() == 0 && (y == '>' || y == '<')) w.append(' ');
                    w.append(y);
                    in = true;
                }
                continue;
            }
            boolean amp = x == '&' && (i + 1 < c.length() && c.charAt(i + 1) == '>' || i > 0 && c.charAt(i - 1) == '>');
            if (x == ' ' || x == '\t' || x == '\n' || x == ';' || x == '|' || (x == '&' && !amp)) {
                if (in || w.length() > 0) {
                    String s = w.toString();
                    boolean marks = !cmd.isEmpty() && cmd.get(cmd.size() - 1).matches("\\d?<<-?"); // (cat > a << 'END')
                    if (marks) here = s;
                    else if (s.startsWith("<<") && !s.startsWith("<<<") && s.length() > 2 && !s.equals("<<-")) here = s.substring(s.startsWith("<<-") ? 3 : 2);
                    cmd.add(s);
                }
                w.setLength(0);
                in = false;
                if (x == ' ' || x == '\t') continue;
                boolean piped = x == '|' && !(i + 1 < c.length() && c.charAt(i + 1) == '|');
                if (!cmd.isEmpty()) pipe.add(cmd);
                cmd = new ArrayList<>();
                if (piped) continue;
                if (!pipe.isEmpty()) out.add(pipe);
                pipe = new ArrayList<>();
                if (x == '|' || (x == '&' && i + 1 < c.length() && c.charAt(i + 1) == '&')) i++;
                if (x == '\n' && here != null) {
                    int end = c.indexOf("\n" + here, i);
                    here = null;
                    if (end < 0) break;
                    i = c.indexOf('\n', end + 1);
                    if (i < 0) break;
                }
                continue;
            }
            if (x == '#' && w.length() == 0 && !in) { // a comment
                while (i + 1 < c.length() && c.charAt(i + 1) != '\n') i++;
                continue;
            }
            w.append(x);
        }
        return out;
    }
}
