package app.buddy.assistant;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One request to a speech server in OpenAI's format (POST …/audio/speech), and which addresses it may go to. Plain Java,
 * without Android's JSON (tools/speech-text-test.sh runs it against a stub server).
 */
final class SpeechRequest {
    /** More than any piece's sound (SpeechText): a server that never stops sending doesn't fill the memory. */
    private static final int MOST_BYTES = 40_000_000;

    private SpeechRequest() {
    }

    /** The text as sound, as the server sent it; else an error with the server's own words, never the key. */
    static byte[] audio(String address, String key, String model, String voice, String text) throws Exception {
        try {
            return send(address, key, model, voice, text);
        } catch (Exception e) {
            String said = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            // (some servers repeat the key they refuse, and Java the header it can't send)
            if (key != null && !key.isEmpty()) {
                said = said.replace("Bearer " + key, "Bearer …");
                if (key.length() >= 8) said = said.replace(key, "…");
            }
            throw new Exception(said.length() > 400 ? said.substring(0, 400) + "…" : said);
        }
    }

    private static byte[] send(String address, String key, String model, String voice, String text) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(address.replaceAll("/+$", "") + "/audio/speech").openConnection();
        try {
            h.setRequestMethod("POST");
            h.setInstanceFollowRedirects(false); // (the text and the key go to the address the user gave, nowhere else)
            h.setConnectTimeout(15_000);
            h.setReadTimeout(120_000); // (a home server without a graphics card needs a while for a piece)
            h.setRequestProperty("Content-Type", "application/json");
            if (key != null && !key.isEmpty()) h.setRequestProperty("Authorization", "Bearer " + key);
            h.setDoOutput(true);
            byte[] body = ("{\"model\":" + quoted(model.isEmpty() ? "tts-1" : model) + ",\"voice\":"
                    + quoted(voice.isEmpty() ? "alloy" : voice) + ",\"input\":" + quoted(text)
                    + ",\"response_format\":\"mp3\"}").getBytes(StandardCharsets.UTF_8);
            try (OutputStream o = h.getOutputStream()) {
                o.write(body);
            }
            int code = h.getResponseCode();
            byte[] data;
            try (InputStream in = code >= 400 ? h.getErrorStream() : h.getInputStream()) {
                data = in == null ? new byte[0] : readAll(in);
            }
            if (code >= 300) {
                String said = words(data), to = h.getHeaderField("Location");
                if (code < 400 && to != null) said = "it points to another address, " + to;
                if (said.isEmpty()) said = String.valueOf(h.getResponseMessage());
                throw new Exception(code + ": " + said);
            }
            if (data.length == 0) throw new Exception("it sent no sound");
            String type = String.valueOf(h.getContentType()).toLowerCase(Locale.ROOT);
            if (type.startsWith("text/") || type.contains("json") || data[0] == '{' || data[0] == '<') {
                String said = words(data); // (an error some servers send as if all went well)
                throw new Exception(said.isEmpty() ? "it sent no sound" : said);
            }
            return data;
        } finally {
            h.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        for (int n; (n = in.read(buf)) > 0; ) {
            b.write(buf, 0, n);
            if (b.size() > MOST_BYTES) throw new IOException("it sent more than a piece of speech");
        }
        return b.toByteArray();
    }

    /** The error's own words, wherever this server puts them in its JSON; else all it sent. */
    private static String words(byte[] data) {
        String said = new String(data, 0, Math.min(data.length, 20_000), StandardCharsets.UTF_8).trim();
        if (!said.startsWith("{") && !said.startsWith("[")) return said;
        for (String name : new String[]{"message", "detail", "msg", "error"}) {
            Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*\"([^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+)\"").matcher(said);
            if (m.find() && !m.group(1).trim().isEmpty()) return plain(m.group(1)).trim();
        }
        return said;
    }

    /** A text as JSON writes it, in quotes. */
    static String quoted(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20 || c == 0x2028 || c == 0x2029) b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    /** What stands between the quotes of a JSON text, as it reads. */
    private static String plain(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 == s.length()) {
                b.append(c);
                continue;
            }
            char e = s.charAt(++i);
            if (e == 'n' || e == 'r' || e == 't') b.append(' ');
            else if (e == 'u' && i + 4 < s.length() && s.substring(i + 1, i + 5).matches("[0-9a-fA-F]{4}")) {
                b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                i += 4;
            } else b.append(e);
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ the address

    /**
     * An address requests can be made from: http or https and a host. Nothing in it may read one way here and another way
     * where it is used (a name before an @, a backslash), and nothing may stand behind the path.
     */
    static boolean whole(String address) {
        return address.matches("https?://[^\\s\\\\@?#]+") && !host(address).isEmpty();
    }

    /** Scheme, host and port of an address ("https://nas:443"), or "": where a key may go. */
    static String server(String url) {
        try {
            java.net.URL u = new java.net.URL(url.trim());
            return u.getHost().isEmpty() ? "" : (u.getProtocol() + "://" + u.getHost() + ":"
                    + (u.getPort() < 0 ? u.getDefaultPort() : u.getPort())).toLowerCase(java.util.Locale.ROOT);
        } catch (java.net.MalformedURLException e) {
            return "";
        }
    }

    /** The address's host in small letters, "" when it has none. */
    static String host(String address) {
        try {
            return new URL(address).getHost().toLowerCase(Locale.ROOT);
        } catch (MalformedURLException e) {
            return "";
        }
    }

    /**
     * A name only the user's own network knows: one without a dot (http://my-server:8880), or a computer's name in
     * their tailnet. A number without dots is an address anywhere (2130706433, 0x7f000001), not a name.
     */
    static boolean homeName(String address) {
        String h = host(address);
        return h.endsWith(".ts.net") || h.matches("[a-z0-9_-]*[a-z][a-z0-9_-]*") && !h.matches("0x[0-9a-f]*");
    }
}
