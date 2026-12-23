package app.buddy.assistant;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Cases for SpeechText and SpeechRequest. Run by tools/speech-text-test.sh; exits 1 when one fails. */
public final class SpeechTextTest {
    private static int failed, n;

    private static void check(String name, boolean ok, Object got) {
        n++;
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + name + (ok ? "" : ": " + got));
    }

    private static String times(String s, int times) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < times; i++) b.append(s);
        return b.toString();
    }

    /** Cut, with what holds for every text: nothing lost, no piece over the limit, no sign cut in half. */
    private static List<String> cut(String name, String text) {
        List<String> p = SpeechText.cut(text);
        check(name + ": nothing lost", String.join("", p).equals(text), p);
        boolean fits = true, whole = true;
        for (String s : p) {
            fits &= s.length() <= SpeechText.MOST;
            whole &= !Character.isLowSurrogate(s.charAt(0)) && !Character.isHighSurrogate(s.charAt(s.length() - 1));
        }
        check(name + ": no piece too long", fits && SpeechText.MOST <= 4096, p);
        check(name + ": no sign cut in half", whole, p);
        return p;
    }

    /** Every piece but the last ends with one of these (spaces aside). */
    private static boolean endWith(List<String> p, String marks) {
        for (String s : p.subList(0, p.size() - 1)) {
            String t = s.trim();
            if (marks.indexOf(t.charAt(t.length() - 1)) < 0) return false;
        }
        return p.size() > 1;
    }

    private static void pieces() {
        check("a short reply stays whole", cut("short", "Hello. How are you?").size() == 1, "");
        List<String> p = cut("sentences", times("This is a sentence of the reply. ", 100).trim());
        check("sentences: cut at their ends", endWith(p, "."), p);
        check("sentences: pieces of about 600", p.size() == 6, p.size());
        p = cut("quotes", times("He said: \"Stop it now!\" ", 60));
        check("quotes: the closing quote stays with its sentence", endWith(p, "\""), p);
        p = cut("numbers", times("Pi is 3.14159 and the site is buddy.app here, ", 40));
        boolean number = false;
        for (String s : p) number |= s.trim().endsWith("3.") || s.trim().endsWith("buddy.");
        check("numbers: a dot inside a word is no end", !number, p);
        p = cut("no full stops", times("word another ", 300));
        check("no full stops: cut between words", endWith(p, "dr"), p);
        cut("one endless word", times("a", 5000));
        String sentence = times("long ", 180) + "end. ";
        p = cut("a long sentence", sentence + "Short one. " + sentence);
        check("a long sentence: kept whole", p.get(0).equals(sentence), p.get(0).length());
        p = cut("a short sentence before an endless one", "Hi there. " + times("word ", 600));
        check("a short sentence first: on its own", p.get(0).equals("Hi there. "), p.get(0));
        p = cut("lines", times("- a point without a full stop\n", 60));
        check("lines: cut at their ends", endWith(p, "p"), p);
        p = cut("Arabic", times("هل هذا هو السؤال الصحيح؟ نعم، هذا هو الجواب. ", 40));
        check("Arabic: cut at sentence ends", endWith(p, "؟."), p);
        p = cut("Urdu", times("یہ ایک جملہ ہے۔ ", 90));
        check("Urdu: cut at sentence ends", endWith(p, "۔"), p);
        p = cut("Japanese", times("これは返信の文です。本当ですか？はい、そうです！", 60));
        check("Japanese: cut at sentence ends", endWith(p, "。？！"), p);
        p = cut("Japanese without full stops", times("これは、とても長い文で、", 120));
        check("Japanese without full stops: cut at a comma", endWith(p, "、"), p);
        p = cut("Hindi", times("यह जवाब का एक वाक्य है। ", 60));
        check("Hindi: cut at sentence ends", endWith(p, "।"), p);
        for (int shift = 0; shift < 12; shift++) { // (every place the cut can fall in a sign)
            String before = times("a", shift);
            cut("emoji " + shift, before + times("😀", 1000));
            boolean ok = true;
            p = SpeechText.cut(before + times("👨‍👩‍👧", 300));
            for (int i = 0; i < p.size(); i++) ok &= !p.get(i).startsWith("‍") && !p.get(i).endsWith("‍");
            for (int i = 1; i < p.size(); i++) ok &= p.get(i).startsWith("👨");
            check("a family stays together " + shift, ok, p);
            ok = true;
            p = SpeechText.cut(before + times("🇹🇳", 400));
            for (int i = 1; i < p.size(); i++) ok &= p.get(i).startsWith("🇹");
            check("a flag stays whole " + shift, ok, p);
            ok = true;
            p = SpeechText.cut(before + times("👍🏽", 400));
            for (int i = 1; i < p.size(); i++) ok &= p.get(i).startsWith("👍");
            check("an emoji keeps its colour " + shift, ok, p);
            ok = true;
            p = SpeechText.cut(before + times("e\u0301", 800));
            for (int i = 1; i < p.size(); i++) ok &= p.get(i).startsWith("e");
            check("a letter keeps its accent " + shift, ok, p);
        }
        p = SpeechText.cut("One." + times(" ", 3000) + "Two.");
        boolean blank = false;
        for (String s : p) blank |= s.trim().isEmpty();
        check("a stretch of spaces is no piece", !blank && String.join("", p).replace(" ", "").equals("One.Two."), p);
        check("nothing to read", SpeechText.cut("").isEmpty() && SpeechText.cut(" \n ").isEmpty(), "");
    }

    // ------------------------------------------------------------------ the request

    private static String path, body, auth;
    private static int status;
    private static String type, location;
    private static byte[] answer;

    private static void answers(int code, String contentType, String text) {
        status = code;
        type = contentType;
        location = null;
        answer = text.getBytes(StandardCharsets.ISO_8859_1);
    }

    /** The error of a request, or "none". */
    private static String error(String address, String key) {
        try {
            SpeechRequest.audio(address, key, "", "", "Hi");
            return "none";
        } catch (Exception e) {
            return e.getMessage();
        }
    }

    private static void request() throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        s.createContext("/", x -> {
            path = x.getRequestMethod() + " " + x.getRequestURI();
            auth = x.getRequestHeaders().getFirst("Authorization");
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            InputStream in = x.getRequestBody();
            for (int c; (c = in.read()) >= 0; ) b.write(c);
            body = new String(b.toByteArray(), StandardCharsets.UTF_8);
            if (type != null) x.getResponseHeaders().set("Content-Type", type);
            if (location != null) x.getResponseHeaders().set("Location", location);
            x.sendResponseHeaders(status, answer.length == 0 ? -1 : answer.length);
            if (answer.length > 0) x.getResponseBody().write(answer);
            x.close();
        });
        s.start();
        try {
            String at = "http://127.0.0.1:" + s.getAddress().getPort() + "/v1";
            answers(200, "audio/mpeg", "ID3\u00ff\u0000sound");
            byte[] got = SpeechRequest.audio(at, null, "", "", "Say \"hi\"\\\n\u0001 é 😀");
            check("the sound comes back as sent", java.util.Arrays.equals(got, answer), got.length);
            check("the right path", "POST /v1/audio/speech".equals(path), path);
            check("no key header without a key", auth == null, auth);
            check("the request, with the usual model and voice", ("{\"model\":\"tts-1\",\"voice\":\"alloy\",\"input\":"
                    + "\"Say \\\"hi\\\"\\\\\\u000a\\u0001 é 😀\",\"response_format\":\"mp3\"}").equals(body), body);
            SpeechRequest.audio(at + "//", "", "kokoro", "af_bella", "Hi");
            check("the right path with slashes at the end", "POST /v1/audio/speech".equals(path), path);
            check("no key header for an empty key", auth == null, auth);
            check("the model and voice given", body.startsWith("{\"model\":\"kokoro\",\"voice\":\"af_bella\","), body);
            SpeechRequest.audio(at, "sk-test-12345", "", "", "Hi");
            check("the key when there is one", "Bearer sk-test-12345".equals(auth), auth);
            answers(200, null, "\u00ff\u00fbsound");
            check("sound without a type is sound", "none".equals(error(at, null)), error(at, null));

            answers(400, "application/json", "{\"error\": {\"message\": \"No voice \\\"x\\\"\\nhere\", \"code\": null}}");
            check("an error in OpenAI's form", "400: No voice \"x\" here".equals(error(at, null)), error(at, null));
            answers(400, "application/json", "{\"detail\":{\"error\":\"validation_error\",\"message\":\"Voice x not found\"}}");
            check("an error with its message in detail", "400: Voice x not found".equals(error(at, null)), error(at, null));
            answers(404, "application/json", "{\"detail\":\"Not Found\"}");
            check("an error that is a detail", "404: Not Found".equals(error(at, null)), error(at, null));
            answers(422, "application/json", "{\"detail\":[{\"loc\":[\"body\"],\"msg\":\"Field required\"}]}");
            check("an error in a list", "422: Field required".equals(error(at, null)), error(at, null));
            answers(500, "application/json", "{\"error\":\"out of memory\"}");
            check("an error that is one text", "500: out of memory".equals(error(at, null)), error(at, null));
            answers(500, "text/plain", "it broke");
            check("an error in plain words", "500: it broke".equals(error(at, null)), error(at, null));
            answers(503, null, "");
            check("an error without words", error(at, null).startsWith("503: "), error(at, null));
            answers(500, "text/plain", times("x", 9000));
            check("a long error is cut", error(at, null).length() == 401, error(at, null).length());
            answers(401, "application/json", "{\"error\":{\"message\":\"Incorrect API key provided: sk-test-12345.\"}}");
            check("a key the server repeats isn't shown", "401: Incorrect API key provided: ….".equals(error(at, "sk-test-12345")),
                    error(at, "sk-test-12345"));
            String bad = "geheim\nX-Other: 1";
            check("nor one that can't be sent", !error(at, bad).contains("geheim"), error(at, bad));

            answers(200, "application/json", "{\"error\":{\"message\":\"model is loading\"}}");
            check("a 200 with JSON is an error", "model is loading".equals(error(at, null)), error(at, null));
            answers(200, null, "{\"error\":\"busy\"}");
            check("also when it doesn't say it is JSON", "busy".equals(error(at, null)), error(at, null));
            answers(200, "text/html", "<html>sign in</html>");
            check("a 200 with a page is an error", "<html>sign in</html>".equals(error(at, null)), error(at, null));
            answers(200, "audio/mpeg", "");
            check("a 200 with nothing is an error", "it sent no sound".equals(error(at, null)), error(at, null));
            answers(302, null, "");
            location = at + "/elsewhere";
            String moved = error(at, "sk-test-12345");
            check("a redirect isn't followed", "POST /v1/audio/speech".equals(path) && moved.endsWith("/v1/elsewhere"), path + " " + moved);
        } finally {
            s.stop(0);
        }
    }

    private static void addresses() {
        for (String a : new String[]{"http://my-server:8880/v1", "http://pc", "http://NAS_2:80/v1",
                "http://my-pc.tail1234.ts.net:8880/v1"})
            check("a name of the user's network: " + a, SpeechRequest.whole(a) && SpeechRequest.homeName(a), "no");
        for (String a : new String[]{"http://example.com/v1", "http://2130706433/v1", "http://0x7f000001/v1", "http://0xcafe",
                "http://8.8.8.8/v1", "http://ts.net.example.com", "http://evilts.net", "http://[fd00::1]:80/v1"})
            check("not one: " + a, !SpeechRequest.homeName(a), "yes");
        for (String a : new String[]{"", "my-server:8880", "ftp://pc", "http://", "http:///v1", "http://pc@example.com/v1",
                "http://pc\\@example.com", "http://p c", "https://example.com/v1?x=1", "https://example.com/v1#x", "http://pc:port"})
            check("not an address: \"" + a + "\"", !SpeechRequest.whole(a), "yes");
        check("a service's address", SpeechRequest.whole("https://api.example.com/v1"), "no");
        check("a key stays with its server", SpeechRequest.server("https://NAS.example/v1").equals(SpeechRequest.server("https://nas.example:443/x")),
                SpeechRequest.server("https://NAS.example/v1"));
        check("another port or http is another server", !SpeechRequest.server("https://nas:8443").equals(SpeechRequest.server("http://nas:8880"))
                && !SpeechRequest.server("https://nas").equals(SpeechRequest.server("http://nas")), SpeechRequest.server("http://nas"));
        check("the host", "api.example.com".equals(SpeechRequest.host("https://API.example.com:8443/v1")),
                SpeechRequest.host("https://API.example.com:8443/v1"));
    }

    public static void main(String[] args) throws Exception {
        pieces();
        request();
        addresses();
        System.out.println(n - failed + " ok, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
