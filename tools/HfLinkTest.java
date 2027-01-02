package app.buddy.assistant;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Random;

/** Run by tools/hflink-test.sh: links as people paste them, and answers as the site gives them; or what the links named lead to. */
public final class HfLinkTest {
    private static int checks, failed;
    private static final String REV = "f6d5376be1edb4d416d56da11e5397a961aca8ae", TO = "https://huggingface.co/unsloth/X-GGUF/resolve/" + REV + "/";
    private static final long GB = 1L << 30;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (want.equals(got)) return;
        failed++;
        System.out.println("FAIL " + what + "\n  want: " + want + "\n  got:  " + got);
    }

    /** What a link is taken as: "model version path", or "no". */
    private static String link(String s) {
        HfLink l = HfLink.of(s);
        return l == null ? "no" : l.repo + (l.rev.isEmpty() ? "" : " " + l.rev) + (l.path.isEmpty() ? "" : " " + l.path);
    }

    /** One file of an answer: as the site lists a big one. */
    private static String file(String path, long size, String sha) {
        return "{\"rfilename\":" + org.json.JSONObject.quote(path) + ",\"blobId\":\"a9052ff3\",\"size\":" + size + ",\"lfs\":{\"sha256\":\"" + sha
                + "\",\"size\":" + size + ",\"pointerSize\":135}}";
    }

    private static String sha(int n) {
        return String.format("%064x", n);
    }

    private static String repo(String... files) {
        return repo("\"gated\":false,\"cardData\":{\"license\":\"apache-2.0\"},", files);
    }

    private static String repo(String more, String[] files) {
        return "{\"_id\":\"69a2f5f8ef408247323ee8f4\",\"id\":\"unsloth/X-GGUF\",\"private\":false,\"sha\":\"" + REV + "\"," + more
                + "\"siblings\":[{\"rfilename\":\"README.md\",\"blobId\":\"b1\",\"size\":3060}" + (files.length == 0 ? "" : "," + String.join(",", files)) + "]}";
    }

    /** What a list gives: each model with its size and number of files, or why there is none. */
    private static String read(String json, String path) {
        try {
            StringBuilder b = new StringBuilder();
            for (HfLink.Entry e : HfLink.read(json, path).files) {
                b.append(b.length() == 0 ? "" : ", ").append(e.folder.isEmpty() ? "" : e.folder + "|").append(e.file).append(' ').append(e.size / GB);
                if (e.parts.size() > 1) b.append(" in ").append(e.parts.size());
            }
            return b.toString();
        } catch (HfLink.Refused e) {
            return e.why.toString();
        } catch (IOException e) {
            return e.getMessage();
        }
    }

    public static void main(String[] a) throws Exception {
        if (a.length > 0) {
            for (String l : a) ask(l);
            return;
        }
        links();
        redirects();
        lists();
        hostile();
        System.out.println("hflink: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void ask(String s) {
        HfLink l = HfLink.of(s);
        System.out.println(s + "\n  " + (l == null ? "not taken" : l.list()));
        if (l == null) return;
        try {
            HfLink.Found f = l.find();
            System.out.println("  " + f.repo + ", licence " + (f.license.isEmpty() ? "none" : f.license));
            for (HfLink.Entry e : f.files) {
                System.out.println("  " + Gguf.title(e.file) + " · " + e.size + (e.folder.isEmpty() ? "" : " · " + e.folder) + "\n    " + Gguf.id(e.file, x -> false));
                for (String[] p : e.parts) System.out.println("    " + p[0] + " " + p[1]);
            }
        } catch (IOException e) {
            System.out.println("  " + e);
        }
    }

    private static void links() {
        String all = "unsloth/Qwen3.5-2B-GGUF";
        for (String s : new String[]{all, " " + all + " ", all + "/", "huggingface.co/" + all, "https://huggingface.co/" + all, "http://huggingface.co/" + all,
                "https://www.huggingface.co/" + all, "HTTPS://HuggingFace.co/" + all, "https://hf.co/" + all, "hf.co/" + all + "/", "https://huggingface.co/" + all + "?library=llama.cpp",
                "https://huggingface.co/" + all + "#files", "https://huggingface.co/" + all + "/discussions/3", "https://huggingface.co/" + all + "/tree"}) check(s, link(s), all);
        for (String s : new String[]{"hf.co/" + all + ":Q4_K_M", "https://huggingface.co/" + all + ":UD-Q4_K_XL", all + ":latest"}) check(s, link(s), all);
        check("a version", link("https://huggingface.co/" + all + "/tree/main"), all + " main");
        check("a folder", link("https://huggingface.co/" + all + "/tree/main/UD-Q4_K_M/"), all + " main UD-Q4_K_M");
        check("a file", link("https://huggingface.co/" + all + "/blob/main/Qwen3.5-2B-Q4_0.gguf"), all + " main Qwen3.5-2B-Q4_0.gguf");
        check("its download", link("https://huggingface.co/" + all + "/resolve/" + REV + "/a/b.gguf?download=true"), all + " " + REV + " a/b.gguf");
        check("signs in a name", link("https://huggingface.co/" + all + "/blob/refs%2Fpr%2F1/a%20b+c%5B1%5D.gguf"), all + " refs/pr/1 a b+c[1].gguf");
        check("the list's address", HfLink.of("hf.co/" + all).list(), "https://huggingface.co/api/models/" + all + "?blobs=true");
        check("that of a version", HfLink.of("https://huggingface.co/" + all + "/tree/refs%2Fpr%2F1").list(), "https://huggingface.co/api/models/" + all + "/revision/refs%2Fpr%2F1?blobs=true");
        // other sites, those that look like this one too, and what is no address at all
        for (String s : new String[]{"", " ", "/", "hello", "https://huggingface.co", "https://huggingface.co/", "https://huggingface.co/unsloth", "https://github.com/ggml-org/llama.cpp",
                "github.com/ggml-org/llama.cpp", "github.com/ggml-org", "https://evil.com/huggingface.co/a/b", "https://huggingface.co.evil.com/a/b", "https://huggingface.co@evil.com/a/b",
                "https://huggingface.co:444/a/b", "https://evil.com/a/b#huggingface.co/a/b", "https://evil.com?x=https://huggingface.co/a/b", "https://user:pw@huggingface.co/a/b",
                "ftp://huggingface.co/a/b", "file:///huggingface.co/a/b", "javascript:huggingface.co/a/b", "//huggingface.co/a/b", "https://hugging\u0430face.co/a/b", "https:\\\\huggingface.co\\a\\b",
                "https://huggingface.co//a/b", "https://huggingface.co/../../a/b", "https://huggingface.co/a/..", "https://huggingface.co/./b", "a/b/c", "a/b c", "a/b\nc", "a/$(id)", "a/b;id", "-a/b",
                "hf.co/a/b:", "hf.co/a/b:x:y z", "hf.co/a:x/b", "hf.co/a/:x", "hf.co/a/b:$(id)", "github.com/a:x", "a/b:x/c",
                "https://huggingface.co/a/b\n/tree/main", "https://huggingface.co/a/b%2Fc", "https://huggingface.co/a/b/tree/%zz", "https://huggingface.co/a/b/blob/../x.gguf",
                "https://huggingface.co/a/b/tree/ma%0Ain", "https://huggingface.co/a/b/tree/x%3Fy"}) check(s, link(s), "no");
        // whatever is typed, an address is the site's own
        Random r = new Random(190);
        String signs = "huggingface.co/hf.co/https://@:?#%[]{}\\ ..//--\n\t\0'\"$`;|&<>ab12_\u0430\u202e";
        for (int i = 0; i < 200000; i++) {
            StringBuilder b = new StringBuilder(r.nextBoolean() ? "https://huggingface.co/a/b/" : r.nextBoolean() ? "hf.co/" : "");
            if (r.nextInt(3) == 0) b.append(r.nextBoolean() ? "tree/" : "resolve/");
            for (int j = r.nextInt(20); j > 0; j--) b.append(signs.charAt(r.nextInt(signs.length())));
            HfLink l = HfLink.of(b.toString());
            if (l != null && !l.list().matches("https://huggingface\\.co/api/models/\\w[\\w.-]*/\\w[\\w.-]*(/revision/\\w[\\w.%-]*)?\\?blobs=true")) {
                check(b.toString(), l.list(), "an address of the site");
                break;
            }
        }
    }

    private static void redirects() {
        String at = "https://huggingface.co/api/models/old/name?blobs=true";
        check("another name", HfLink.onward(at, "/api/models/new/name?blobs=true"), "https://huggingface.co/api/models/new/name?blobs=true");
        check("in full", HfLink.onward(at, "https://huggingface.co/api/models/new/name?blobs=true"), "https://huggingface.co/api/models/new/name?blobs=true");
        for (String to : new String[]{"https://evil.com/api/models/a/b", "//evil.com/api/models/a/b", "http://huggingface.co/api/models/a/b", "https://huggingface.co@evil.com/api/models/a/b",
                "https://huggingface.co:444/api/models/a/b", "https://x@huggingface.co/api/models/a/b", "/login", "/api/models/../../login", "file:///api/models/a", "https:api", "", "http://127.0.0.1/api/models/a/b",
                "a b", "https://hf.co/api/models/a/b", null}) check("to " + to, String.valueOf(HfLink.onward(at, to)), "".equals(to) ? "https://huggingface.co/api/models/old/" : "null");
    }

    private static void lists() throws Exception {
        String[] usual = {file("X-Q4_0.gguf", GB, sha(1)), file("X-Q8_0.gguf", 2 * GB, sha(2)), file("mmproj-F16.gguf", GB, sha(3)), file("imatrix_unsloth.gguf", GB, sha(4)),
                file("MTP/mtp-X-Q8_0.gguf", GB, sha(5)), file("ggml-vocab.gguf", 4 << 20, sha(6)), file("model.safetensors", 9 * GB, sha(7)), file("imatrix.gguf_file", GB, sha(8)),
                file("BF16/X-BF16-00002-of-00002.gguf", 3 * GB, sha(10)), file("BF16/X-BF16-00001-of-00002.gguf", 2 * GB, sha(9)),
                file("Q6/X-Q6-00001-of-00003.gguf", GB, sha(11)), file("Q6/X-Q6-00003-of-00003.gguf", GB, sha(12)), file("X-one-00001-of-00001.gguf", GB, sha(13))};
        check("the models of a list", read(repo(usual), ""), "X-Q4_0.gguf 1, X-Q8_0.gguf 2, BF16|X-BF16.gguf 5 in 2, X-one.gguf 1");
        check("a link to one", read(repo(usual), "X-Q8_0.gguf"), "X-Q8_0.gguf 2");
        check("to a folder", read(repo(usual), "BF16"), "BF16|X-BF16.gguf 5 in 2");
        check("to a part", read(repo(usual), "BF16/X-BF16-00002-of-00002.gguf"), "BF16|X-BF16.gguf 5 in 2");
        check("to a part of one that isn't complete", read(repo(usual), "Q6/X-Q6-00001-of-00003.gguf"), "NO_FILES");
        check("to a projector", read(repo(usual), "mmproj-F16.gguf"), "EXTRA");
        check("to a file that isn't there", read(repo(usual), "X-Q5.gguf"), "NO_FILES");
        check("to another kind of file", read(repo(usual), "README.md"), "NO_FILES");
        check("no GGUF file", read(repo(file("model.safetensors", GB, sha(1))), ""), "NO_FILES");
        check("nothing", read(repo(), ""), "NO_FILES");
        HfLink.Found f = HfLink.read(repo(usual), "BF16");
        check("its first file", String.join(" ", f.files.get(0).parts.get(0)), sha(9) + " " + TO + "BF16/X-BF16-00001-of-00002.gguf");
        check("its second", String.join(" ", f.files.get(0).parts.get(1)), sha(10) + " " + TO + "BF16/X-BF16-00002-of-00002.gguf");
        check("where they are from", HfLink.repo(f.files.get(0).parts.get(0)[1]), "unsloth/X-GGUF");
        check("the licence", f.license, "apache-2.0");
        String[] one = {file("X-Q4_0.gguf", GB, sha(1))};
        check("one of its own", HfLink.read(repo("\"cardData\":{\"license\":\"other\",\"license_name\":\"lfm1.0\"},", one), "").license, "lfm1.0");
        check("several", HfLink.read(repo("\"cardData\":{\"license\":[\"mit\",\"x\"]},", one), "").license, "mit");
        check("none", HfLink.read(repo("\"cardData\":{\"license\":null},", one), "").license, "");
        check("nor a card", HfLink.read(repo("", one), "").license, "");
        check("terms to accept", read(repo("\"gated\":\"manual\",", one), ""), "GATED");
        check("at once", read(repo("\"gated\":\"auto\",", one), ""), "GATED");
        check("not said", read(repo("\"gated\":null,", one), ""), "X-Q4_0.gguf 1");
        String[] many = new String[3000];
        for (int i = 0; i < many.length; i++) many[i] = file("d" + i % 57 + "/m" + i + ".gguf", GB, sha(i));
        check("a long list", HfLink.read(repo(many), "").files.size(), 3000);
    }

    private static void hostile() throws Exception {
        for (String s : new String[]{"", "[]", "null", "<html>", "{", "{\"id\":1", new String(new char[2000000]).replace('\0', '['), "{\"a\":" + new String(new char[2000000]).replace('\0', '[')})
            check("no list: " + s.substring(0, Math.min(9, s.length())), read(s, ""), "huggingface.co sent no list of files");
        for (String s : new String[]{"{}", repo().replace("unsloth/X-GGUF", "a/../../b"), repo().replace("unsloth/X-GGUF", "a b/c"), repo().replace("unsloth/X-GGUF", "../b"),
                repo().replace("unsloth/X-GGUF", "evil.com"), repo().replace(REV, "main"), repo().replace(REV, REV + "/../x"), repo().replace(REV, REV.substring(1) + "\\n")})
            check("no model: " + s.substring(0, Math.min(99, s.length())), read(s, ""), "huggingface.co sent no model");
        check("files that aren't a list", read("{\"id\":\"a/b\",\"sha\":\"" + REV + "\",\"siblings\":{\"a\":1}}", ""), "NO_FILES");
        check("files that aren't files", read("{\"id\":\"a/b\",\"sha\":\"" + REV + "\",\"siblings\":[1,null,\"x\",[],{},{\"lfs\":1},{\"rfilename\":\"a.gguf\",\"lfs\":{}}]}", ""), "NO_FILES");
        for (String p : new String[]{"../a.gguf", "a/../b.gguf", "/a.gguf", "a//b.gguf", "./a.gguf", "a/./b.gguf", "a/..gguf/..", new String(new char[600]).replace('\0', 'a') + ".gguf"})
            check("a path like " + p, read(repo(file(p, GB, sha(1))), ""), "NO_FILES");
        for (String x : new String[]{"", "x", sha(1).substring(1), sha(1) + "0", "$(id)" + sha(1).substring(5), sha(1).substring(1) + "\\n"})
            check("a checksum like " + x, read(repo(file("a.gguf", GB, x)), ""), "NO_FILES");
        for (long n : new long[]{-1, 0, 1, Long.MAX_VALUE, Long.MIN_VALUE, (1L << 50) + 1}) check("a size of " + n, read(repo(file("a.gguf", n, sha(1))), ""), "NO_FILES");
        String[] parts = new String[200];
        for (int i = 0; i < parts.length; i++) parts[i] = file(String.format("a-%05d-of-00200.gguf", i + 1), 1L << 50, sha(i));
        check("parts bigger together than any model", read(repo(parts), ""), "NO_FILES");
        check("a part that isn't one", read(repo(file("a-00003-of-00002.gguf", GB, sha(1)), file("a-00000-of-00001.gguf", GB, sha(1)), file("a-00001-of-99999.gguf", GB, sha(1))), ""), "NO_FILES");
        check("the same file twice", read(repo(file("a.gguf", GB, sha(1)), file("a.gguf", 5 * GB, sha(2))), ""), "a.gguf 1");
        check("a part twice isn't both", read(repo(file("a-00001-of-00002.gguf", GB, sha(1)), file("a-00001-of-00002.gguf", GB, sha(2))), ""), "NO_FILES");

        // names with signs that mean something to a shell, to curl or to OpenCode: encoded in the address, cleaned for the phone
        String bad = "d {env:X}/$(id)`id`;'\"|&<>*?#%2e%2e[1-9]{a,b}\\\n\t\u202egpj \u00e9.gguf";
        HfLink.Found f = HfLink.read(repo("\"cardData\":{\"license\":\"{file:/x}\\u202e a\\nb\"},", new String[]{file(bad, GB, sha(1))}), "");
        HfLink.Entry e = f.files.get(0);
        check("its address", e.parts.get(0)[1].matches("https://huggingface\\.co/unsloth/X-GGUF/resolve/" + REV + "/[A-Za-z0-9._~/%-]+"), true);
        check("in full", e.parts.get(0)[1], TO + "d%20%7Benv%3AX%7D/%24%28id%29%60id%60%3B%27%22%7C%26%3C%3E%2A%3F%23%252e%252e%5B1-9%5D%7Ba%2Cb%7D%5C%0A%09%E2%80%AEgpj%20%C3%A9.gguf");
        check("its id", Gguf.id(e.file, x -> false), "own-id-id-2e-2e-1-9-a-b-gpj");
        check("its name", Gguf.title(e.file), "$(id)`id`;'\"|&<>*?#%2e%2e[1-9] a,b \\ gpj \u00e9");
        check("its folder", e.folder, "d env:X");
        check("the licence", f.license, "file:/x a b");
        check("only so long", Gguf.plain(new String(new char[100000]).replace('\0', 'x')).length(), 80);

        check("a long answer", HfLink.text(new ByteArrayInputStream(new byte[8 << 20])).length(), 8 << 20);
        try {
            HfLink.text(new ByteArrayInputStream(new byte[(8 << 20) + 1]));
            check("too long an answer is read", true, false);
        } catch (IOException x) {
            check("too long an answer", x.getMessage(), "huggingface.co sent a list of more than 8 MB");
        }
        // as many files as fit in an answer, each of a model in 200 parts of its own
        StringBuilder b = new StringBuilder();
        while (b.length() < 7 << 20) b.append(',').append(file("m" + b.length() + "-00001-of-00200.gguf", GB, sha(1)));
        check("the most models there can be", read(repo(b.substring(1)), ""), "NO_FILES");
        // any sign changed: a list or not, and never anything else
        String good = repo(file("X-Q4_0.gguf", GB, sha(1)), file("X-00001-of-00002.gguf", GB, sha(2)), file("X-00002-of-00002.gguf", GB, sha(3)));
        Random r = new Random(190);
        for (int i = 0; i < 50000; i++) {
            StringBuilder x = new StringBuilder(good);
            for (int j = r.nextInt(3); j >= 0; j--) x.setCharAt(r.nextInt(x.length()), (char) (32 + r.nextInt(95)));
            try {
                for (HfLink.Entry y : HfLink.read(x.toString(), "").files) for (String[] p : y.parts)
                    if (!p[0].matches("[0-9a-f]{64}") || !p[1].matches("https://huggingface\\.co/\\w[\\w.-]*/\\w[\\w.-]*/resolve/[0-9a-f]{40}/[\\w.~/%-]+")) throw new IllegalStateException(p[1]);
            } catch (IOException ignored) {
            } catch (RuntimeException y) {
                check("changed to " + x, y.toString(), "a list or not");
                break;
            }
        }
    }
}
