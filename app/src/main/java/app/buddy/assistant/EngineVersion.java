package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which llama.cpp runs the models on this phone (OnPhone): the one this Buddy was tested with, or another the user picked,
 * as a new model may need a newer one. All come from llama.cpp's own releases on GitHub, which also says what each file's
 * SHA-256 is. Of what the user typed only the version's name is taken, and each address is put together here, so none leads
 * anywhere else. No Android here: tools/engineversion-test.sh tries it.
 */
final class EngineVersion {
    private static final String REPO = "ggml-org/llama.cpp", END = "-bin-android-arm64";
    /** Its page and GitHub's API for it. Buddy Code fetches no program, and has neither address in it. */
    static final String PAGE = Edition.DOWNLOADED_NATIVE ? "https://github.com/" + REPO + "/releases" : "";
    private static final String API = Edition.DOWNLOADED_NATIVE ? "https://api.github.com/repos/" + REPO + "/releases" : "";
    private static final Pattern NAME = Pattern.compile("b\\d{4,7}|v\\d{1,3}\\.\\d{1,4}(\\.\\d{1,4})?"), SHA = Pattern.compile("sha256:([0-9a-f]{64})");
    /** Its archives are 70 to 90 MB: one that says it has more isn't one. */
    private static final long MOST = 1L << 30;

    /** Its release's name, as b12800; and the day it came out ("2026-12-30", or "" for the tested one). */
    final String tag, day;
    /** The Snapdragon build (CPU, Adreno GPU, Hexagon NPU), and the plain one for other phones. */
    private final String snapdragonSha, plainSha;
    private final long snapdragonSize, plainSize;

    EngineVersion(String tag, String day, String snapdragonSha, long snapdragonSize, String plainSha, long plainSize) {
        this.tag = tag;
        this.day = day;
        this.snapdragonSha = snapdragonSha;
        this.snapdragonSize = snapdragonSize;
        this.plainSha = plainSha;
        this.plainSize = plainSize;
    }

    String url(boolean snapdragon) {
        return PAGE + "/download/" + tag + "/" + file(tag, snapdragon);
    }

    String sha(boolean snapdragon) {
        return snapdragon ? snapdragonSha : plainSha;
    }

    long size(boolean snapdragon) {
        return snapdragon ? snapdragonSize : plainSize;
    }

    private static String file(String tag, boolean snapdragon) {
        return "llama-" + tag + END + (snapdragon ? "-snapdragon" : "") + ".tar.gz";
    }

    /** Of the same kind, and with a higher number. */
    boolean newer(EngineVersion than) {
        return tag.startsWith("b") && than.tag.startsWith("b") && Integer.parseInt(tag.substring(1)) > Integer.parseInt(than.tag.substring(1));
    }

    /** The version's name in what was typed: "b12847", "12847", or its page's address; null when there is none. */
    static String name(String typed) {
        String s = typed.trim();
        Matcher m = Pattern.compile("(?:https?://)?(?:www\\.)?github\\.com/" + Pattern.quote(REPO) + "/releases/(?:tag|download)/([^/?#]+).*").matcher(s);
        if (m.matches()) s = m.group(1);
        s = s.toLowerCase(java.util.Locale.ROOT);
        if (s.matches("\\d{4,7}")) s = "b" + s;
        return NAME.matcher(s).matches() ? s : null;
    }

    /** One release, as GitHub tells of it; null without both files for Android, each with its size and SHA-256. */
    static EngineVersion of(JSONObject release) {
        String tag = release.optString("tag_name");
        if (!NAME.matcher(tag).matches() || release.optBoolean("draft")) return null;
        String[] sha = new String[2];
        long[] size = new long[2];
        JSONArray files = release.optJSONArray("assets");
        for (int i = 0; files != null && i < files.length(); i++) {
            JSONObject f = files.optJSONObject(i);
            if (f == null) continue;
            for (int k = 0; k < 2; k++) {
                if (!file(tag, k == 0).equals(f.optString("name"))) continue;
                Matcher m = SHA.matcher(f.optString("digest"));
                long n = f.optLong("size");
                if (!m.matches() || n <= 0 || n > MOST) continue;
                sha[k] = m.group(1);
                size[k] = n;
            }
        }
        if (sha[0] == null || sha[1] == null) return null;
        String day = release.optString("published_at");
        return new EngineVersion(tag, day.matches("\\d{4}-\\d\\d-\\d\\dT.*") ? day.substring(0, 10) : "", sha[0], size[0], sha[1], size[1]);
    }

    /** The first one that runs on Android (some of its releases are only a text), newest first as GitHub lists them. */
    static EngineVersion newest(JSONArray releases) {
        for (int i = 0; i < releases.length(); i++) {
            JSONObject r = releases.optJSONObject(i);
            EngineVersion v = r == null ? null : of(r);
            if (v != null) return v;
        }
        return null;
    }

    /** Asks GitHub: for the newest (name null), or the one of that name. Null when it has none for Android. */
    static EngineVersion find(String name) throws IOException {
        if (!Edition.DOWNLOADED_NATIVE || name != null && !NAME.matcher(name).matches()) return null;
        String at = API + (name == null ? "?per_page=15" : "/tags/" + name);
        HttpURLConnection h = (HttpURLConnection) URI.create(at).toURL().openConnection();
        try {
            h.setInstanceFollowRedirects(false);
            h.setConnectTimeout(15_000);
            h.setReadTimeout(20_000);
            h.setRequestProperty("Accept", "application/vnd.github+json");
            h.setRequestProperty("User-Agent", "Buddy");
            int code = h.getResponseCode();
            if (code == 404) return null;
            if (code != 200) throw new IOException("GitHub: " + code + said(h)); // (its limit of requests, say)
            Object said = new JSONTokener(read(h.getInputStream())).nextValue();
            return name == null ? newest((JSONArray) said) : of((JSONObject) said);
        } catch (JSONException | ClassCastException e) {
            throw new IOException("GitHub: " + e.getMessage());
        } catch (FileNotFoundException e) {
            return null;
        } finally {
            h.disconnect();
        }
    }

    /** What GitHub says to an error, or "". */
    private static String said(HttpURLConnection h) {
        try (InputStream in = h.getErrorStream()) {
            String s = in == null ? "" : new JSONObject(read(in)).optString("message");
            return s.isEmpty() ? "" : ", " + (s.length() > 300 ? s.substring(0, 300) + "…" : s);
        } catch (IOException | JSONException e) {
            return "";
        }
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        try (InputStream i = in) {
            for (int n; (n = i.read(b)) > 0; ) {
                out.write(b, 0, n);
                if (out.size() > 8 << 20) throw new IOException("GitHub: too long an answer");
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** As Buddy keeps the picked one. */
    String keep() {
        try {
            return new JSONObject().put("tag", tag).put("day", day).put("sd", snapdragonSha).put("sdSize", snapdragonSize)
                    .put("plain", plainSha).put("plainSize", plainSize).toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static EngineVersion kept(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(s);
            String tag = o.getString("tag"), sd = o.getString("sd"), plain = o.getString("plain");
            if (!NAME.matcher(tag).matches() || !(sd + plain).matches("[0-9a-f]{128}")) return null;
            return new EngineVersion(tag, o.optString("day"), sd, o.getLong("sdSize"), plain, o.getLong("plainSize"));
        } catch (JSONException e) {
            return null;
        }
    }

    // ---- what a start that failed says about the version

    /** Said by Buddy when a server answers on its port whose log never said that it's its own. */
    static final String UNKNOWN_LOG = "The engine started, but its log isn't one Buddy knows.";

    /** This version doesn't run here with Buddy at all, whatever the model: it can't be loaded, or doesn't take Buddy's options. */
    static boolean unusable(String err) {
        return err.contains("CANNOT LINK EXECUTABLE") || err.contains("error: invalid argument") || err.contains(UNKNOWN_LOG)
                || err.contains("error while handling argument") && !err.contains("invalid device"); // (a phone without that chip)
    }

    /** The model is newer than this version: its kind, its tokenizer or its numbers are unknown to it. */
    static boolean tooOld(String err) {
        return err.contains("unknown model architecture") || err.contains("unknown pre-tokenizer type") || err.contains("has invalid ggml type");
    }
}
