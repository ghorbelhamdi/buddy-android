package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A link to a model on Hugging Face, and the GGUF files that are there (see OwnModels). Of what the user typed only the
 * model's name, the version and the path are taken, and each address is put together here, so none leads anywhere but to
 * huggingface.co. What the site answers is anyone's: a name, a size or a checksum that isn't one is left out, and a path
 * goes into an address only, encoded. (What the model is called on the phone is Gguf's to make: id and title.) No account
 * and no token. No Android here: tools/hflink-test.sh tries it.
 */
final class HfLink {
    /** Why there is nothing to pick from: no such model for everyone, terms to accept first, no file, not a whole model. */
    enum No {NONE, GATED, NO_FILES, EXTRA}

    static final class Refused extends IOException {
        final No why;

        Refused(No why) {
            super(why.name());
            this.why = why;
        }
    }

    /** A model there: one GGUF file, or all those it is split into. */
    static final class Entry {
        /** What it is called there, as a file name; and the folder it is in ("": none). */
        final String file, folder;
        /** All its files together. */
        final long size;
        /** Each file's {SHA-256, address}, in order. */
        final List<String[]> parts;

        private Entry(String file, String folder, long size, List<String[]> parts) {
            this.file = file;
            this.folder = folder;
            this.size = size;
            this.parts = parts;
        }
    }

    /** What the site has. */
    static final class Found {
        /** Its owner and name there, and its licence in the site's words ("": it names none). */
        final String repo, license;
        final List<Entry> files;

        private Found(String repo, String license, List<Entry> files) {
            this.repo = repo;
            this.license = license;
            this.files = files;
        }
    }

    private static final String SITE = "https://huggingface.co/";
    private static final Pattern LINK = Pattern.compile("(?i)(?:https?://)?(?:www\\.)?(?:huggingface\\.co|hf\\.co)/(.*)");
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9._-]{0,95}/[A-Za-z0-9_][A-Za-z0-9._-]{0,95}");
    private static final Pattern REV = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9._/-]{0,199}");
    /** One of the files of a split model, as llama.cpp names them (and finds the others). */
    private static final Pattern PART = Pattern.compile("(?i)(.*)-(\\d{5})-of-(\\d{5})\\.gguf");
    /** What goes with a model and isn't one: it lets the model see, or write faster, or was used to make it. */
    private static final Pattern EXTRA = Pattern.compile("(?i)(mtp|dflash|draft|lora)[-_.].*|.*(mmproj|imatrix|adapter).*");
    private static final int MAX_LIST = 8 << 20, MAX_PARTS = 200, MAX_PATH = 500;
    /** No file is as big as the one, and no model to chat with as small as the other (a word list, a test). */
    private static final long MAX_SIZE = 1L << 50, MIN_SIZE = 50L << 20;

    /** Owner and name; the version ("": the one the site shows); a file or folder in it ("": all of it). */
    final String repo, rev, path;

    private HfLink(String repo, String rev, String path) {
        this.repo = repo;
        this.rev = rev;
        this.path = path;
    }

    /** What was typed: a link to a model, one of its folders or files, or "owner/name". Null when it is none of these. */
    static HfLink of(String typed) {
        String t = typed.trim();
        Matcher m = LINK.matcher(t);
        boolean link = m.matches();
        String[] p = (link ? m.group(1) : t).replaceFirst("[?#].*", "").split("/");
        if (p.length > 1) p[1] = p[1].replaceFirst(":[A-Za-z0-9._-]+$", ""); // (name:Q4_K_M, as the site gives it for other apps)
        if (p.length < 2 || !REPO.matcher(p[0] + "/" + p[1]).matches()) return null;
        if (!link && (p.length > 2 || p[0].contains("."))) return null; // (another site's address)
        String rev = "", path = "";
        if (p.length > 3 && p[2].matches("tree|blob|resolve")) {
            try {
                rev = decoded(p[3]);
                path = decoded(String.join("/", java.util.Arrays.asList(p).subList(4, p.length)));
            } catch (IllegalArgumentException e) { // (a % with no number after it)
                return null;
            }
            if (!REV.matcher(rev).matches()) return null;
        }
        return new HfLink(p[0] + "/" + p[1], rev, path);
    }

    private static String decoded(String s) {
        try {
            return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** For an address: all but plain letters, digits and - . _ ~ in numbers (curl reads [ ] and { } as patterns of its own). */
    private static String encoded(String s, boolean path) {
        StringBuilder b = new StringBuilder();
        for (byte x : s.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (x & 255);
            boolean plain = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || "-._~".indexOf(c) >= 0;
            if (plain || path && c == '/') b.append(c);
            else b.append(String.format("%%%02X", (int) c));
        }
        return b.toString();
    }

    /** Where the site says what it has. */
    String list() {
        return SITE + "api/models/" + repo + (rev.isEmpty() ? "" : "/revision/" + encoded(rev, false)) + "?blobs=true";
    }

    /** The owner and name in an Entry's address. */
    static String repo(String address) {
        String[] p = address.split("/");
        return p.length < 5 ? "" : p[3] + "/" + p[4];
    }

    /** Asks the site. An exception's text is the site's or the network's own. Not on the main thread. */
    Found find() throws IOException {
        String at = list();
        for (int i = 0; ; i++) {
            HttpURLConnection h = (HttpURLConnection) URI.create(at).toURL().openConnection();
            h.setInstanceFollowRedirects(false);
            h.setConnectTimeout(15_000);
            h.setReadTimeout(15_000);
            h.setRequestProperty("Accept", "application/json");
            h.setRequestProperty("User-Agent", "Buddy"); // (Android's own names the phone)
            try {
                int code = h.getResponseCode();
                if (code == 401 || code == 403 || code == 404) throw new Refused(No.NONE); // (it says the same for a private one)
                String to = code < 300 || code > 399 || i == 3 ? null : onward(at, h.getHeaderField("Location"));
                if (to == null && code != 200) throw new IOException("huggingface.co: HTTP " + code);
                if (to == null) return read(text(h.getInputStream()), path);
                at = to;
            } finally {
                h.disconnect();
            }
        }
    }

    /** Where a list that moved is now, as a model's does that got another name; null when that isn't a list of the site's. */
    static String onward(String at, String to) {
        if (to == null) return null;
        try {
            URI u = URI.create(at).resolve(to);
            if (!"https".equalsIgnoreCase(u.getScheme()) || !"huggingface.co".equalsIgnoreCase(u.getRawAuthority())
                    || !u.normalize().getRawPath().startsWith("/api/models/")) return null;
            return SITE + u.normalize().getRawPath().substring(1) + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static String text(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) {
            if (out.size() + n > MAX_LIST) throw new IOException("huggingface.co sent a list of more than " + (MAX_LIST >> 20) + " MB");
            out.write(b, 0, n);
        }
        return out.toString("UTF-8");
    }

    /** The models in the site's answer; only those at that path, when the link had one. */
    static Found read(String json, String path) throws IOException {
        JSONObject o;
        try {
            o = new JSONObject(json);
        } catch (JSONException | StackOverflowError e) { // (or lists in lists without end)
            throw new IOException("huggingface.co sent no list of files");
        }
        String repo = o.optString("id"), rev = o.optString("sha");
        if (!REPO.matcher(repo).matches() || !rev.matches("[0-9a-f]{40,64}")) throw new IOException("huggingface.co sent no model");
        Object gated = o.opt("gated"); // (false, or how one gets in)
        if (gated != null && gated != JSONObject.NULL && !gated.equals(false)) throw new Refused(No.GATED);
        if (gguf(path) && EXTRA.matcher(name(path)).matches()) throw new Refused(No.EXTRA);

        Map<String, Parts> models = new LinkedHashMap<>();
        JSONArray all = o.optJSONArray("siblings");
        for (int i = 0; all != null && i < all.length(); i++) {
            JSONObject f = all.optJSONObject(i), lfs = f == null ? null : f.optJSONObject("lfs");
            if (lfs == null) continue; // (a small file: it has no checksum of this kind)
            String at = f.optString("rfilename"), sha = lfs.optString("sha256").toLowerCase(Locale.ROOT);
            long size = f.optLong("size");
            if (!gguf(at) || at.length() > MAX_PATH || !sha.matches("[0-9a-f]{64}") || size <= 0 || size > MAX_SIZE
                    || EXTRA.matcher(name(at)).matches() || ("/" + at + "/").matches("(?s).*/\\.{0,2}/.*")) continue;
            Matcher m = PART.matcher(at);
            boolean part = m.matches();
            int no = part ? Integer.parseInt(m.group(2)) : 1, of = part ? Integer.parseInt(m.group(3)) : 1;
            if (no < 1 || no > of || of > MAX_PARTS) continue;
            Parts p = models.computeIfAbsent(part ? of + " " + m.group(1) : at, k -> new Parts(part ? m.group(1) + ".gguf" : at, of));
            if (p.sha.containsKey(no)) continue; // (listed twice)
            p.sha.put(no, new String[]{sha, SITE + repo + "/resolve/" + rev + "/" + encoded(at, true)});
            p.size += size;
            p.wanted |= path.isEmpty() || at.equals(path) || at.startsWith(path + "/");
        }
        List<Entry> files = new ArrayList<>();
        for (Parts p : models.values()) {
            if (!p.wanted || p.sha.size() != p.of || p.size < MIN_SIZE || p.size > MAX_SIZE) continue; // (or a part is missing)
            files.add(new Entry(name(p.at), Gguf.plain(p.at.substring(0, Math.max(0, p.at.lastIndexOf('/')))), p.size,
                    new ArrayList<>(p.sha.values())));
        }
        if (files.isEmpty()) throw new Refused(No.NO_FILES);
        return new Found(repo, license(o.optJSONObject("cardData")), files);
    }

    /** A model's files while they are gathered: they are listed one by one. */
    private static final class Parts {
        final String at;
        final int of;
        final TreeMap<Integer, String[]> sha = new TreeMap<>();
        long size;
        boolean wanted;

        Parts(String at, int of) {
            this.at = at;
            this.of = of;
        }
    }

    private static boolean gguf(String path) {
        return path.toLowerCase(Locale.ROOT).endsWith(".gguf");
    }

    private static String name(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** As the model's page names it; one of its own has its name in another field. */
    private static String license(JSONObject card) {
        if (card == null || card.isNull("license")) return "";
        JSONArray several = card.optJSONArray("license");
        String l = several != null ? several.optString(0) : card.optString("license");
        return Gguf.plain(l.equals("other") && !card.isNull("license_name") ? card.optString("license_name") : l);
    }
}
