package app.buddy.assistant;

import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.speech.tts.TextToSpeech;
import java.util.Locale;

/** Reads answers aloud with the watch's own voice, where it has a speaker or earphones and a voice for the language. */
final class WearSpeak {
    private static final int LONGEST = 3000; // characters; engines refuse more than about 4000 at once
    private static TextToSpeech voice;
    /** Null until the voice has said whether it works. */
    private static Boolean works;
    private static Runnable then;

    private WearSpeak() {
    }

    /** Whether there is anything to hear it with. */
    static boolean output(Context c) {
        if (!c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_AUDIO_OUTPUT)) return false;
        AudioManager a = c.getSystemService(AudioManager.class);
        for (AudioDeviceInfo d : a.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == AudioDeviceInfo.TYPE_BLE_HEADSET
                    || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || t == AudioDeviceInfo.TYPE_WIRED_HEADSET) return true;
        }
        return false;
    }

    /** Starts the voice and runs this once it is known to work, now or a moment later; never when it doesn't. */
    static void ready(Context c, Runnable r) {
        if (works != null && works) {
            r.run();
            return;
        }
        if (works != null) { // (it didn't: a voice may have been installed since)
            voice.shutdown();
            voice = null;
            works = null;
        }
        then = r;
        if (voice != null) return;
        voice = new TextToSpeech(c.getApplicationContext(), status -> {
            boolean ok = status == TextToSpeech.SUCCESS && voice != null && voice.setLanguage(Locale.getDefault()) >= TextToSpeech.LANG_AVAILABLE;
            works = ok;
            Runnable now = then;
            then = null;
            if (ok && now != null) now.run();
        });
    }

    static void say(Context c, String text) {
        if (text.isEmpty() || !WearSecrets.on(c, WearSecrets.ALOUD) || !output(c)) return;
        String s = text.length() > LONGEST ? text.substring(0, LONGEST) : text;
        ready(c, () -> voice.speak(s, TextToSpeech.QUEUE_FLUSH, null, "answer"));
    }

    static boolean speaks() {
        return voice != null && works != null && works && voice.isSpeaking();
    }

    static void stop() {
        then = null;
        if (voice != null && works != null && works) voice.stop();
    }
}
