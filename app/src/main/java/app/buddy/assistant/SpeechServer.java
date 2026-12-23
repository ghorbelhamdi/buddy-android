package app.buddy.assistant;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

/**
 * Replies read aloud by a speech server of the user's own, or by any service with OpenAI's speech format. Its address,
 * model and voice are a setting; its key is in Buddy's encrypted store only.
 */
final class SpeechServer implements CloudSpeech.Source {
    static final SpeechServer VOICE = new SpeechServer();
    private static final String KEY = "speech_server_key";

    private SpeechServer() {
    }

    /** {address, model, voice}, each "" when there is none. */
    static synchronized String[] saved(Context c) {
        try {
            JSONObject o = new JSONObject(Prefs.speechServer(c));
            return new String[]{o.optString("url"), o.optString("model"), o.optString("voice")};
        } catch (JSONException e) {
            return new String[]{"", "", ""};
        }
    }

    /** An address is saved: it can be picked as the voice. */
    static boolean ready(Context c) {
        return !saved(c)[0].isEmpty();
    }

    static boolean hasKey(Context c) {
        return Secrets.has(c, KEY);
    }

    /** Whether an address is the saved one's server, whose key the saved key is: scheme and port count too. */
    static boolean sameServer(Context c, String url) {
        return SpeechRequest.server(url).equals(SpeechRequest.server(saved(c)[0]));
    }

    /** What the choice is called where it matters which server it is: "Your server · my-server:8880". */
    static String label(Context c) {
        String url = saved(c)[0], name = c.getString(R.string.setup_voice_server);
        return url.isEmpty() ? name : name + " · " + url.replaceFirst("^https?://", "").replaceFirst("/.*$", "");
    }

    /**
     * https anywhere; plain http only on this phone and the user's own network. That is what services accept
     * (Providers.isLocal) and here also a computer's plain name: a speech server is often reached by it.
     */
    static boolean addressOk(String url) {
        return SpeechRequest.whole(url)
                && (url.startsWith("https://") || Providers.isLocal(url) || SpeechRequest.homeName(url));
    }

    /** key "": the saved one stays, unless the address is another server now: a key never goes to one it isn't for. */
    static synchronized void save(Context c, String url, String model, String voice, String key) throws Exception {
        if (!key.isEmpty()) Secrets.put(c, KEY, key);
        else if (!sameServer(c, url)) Secrets.remove(c, KEY);
        Prefs.setSpeechServer(c, new JSONObject().put("url", url).put("model", model).put("voice", voice).toString());
    }

    static synchronized void remove(Context c) {
        Prefs.setSpeechServer(c, "");
        Secrets.remove(c, KEY);
    }

    @Override
    public List<String> pieces(String text) {
        return SpeechText.cut(text);
    }

    @Override
    public byte[] audio(Context c, String text) throws Exception {
        String[] s;
        String key;
        synchronized (SpeechServer.class) { // (the address and the key that belongs to it, not one of each while they change)
            s = saved(c);
            key = Secrets.get(c, KEY);
        }
        if (s[0].isEmpty()) throw new Exception("no address is saved");
        return SpeechRequest.audio(s[0], key, s[1], s[2], text);
    }

    @Override
    public int failed() {
        return R.string.voice_server_failed;
    }
}
