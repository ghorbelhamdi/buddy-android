package app.buddy.assistant;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;

/** What the watch says by vibrating, when the user hasn't switched that off. */
final class WearBuzz {
    private WearBuzz() {
    }

    /** A short one: it listens now, or it's done. */
    static void tick(Context c) {
        buzz(c, 0, 40);
    }

    /** A question waits. */
    static void asks(Context c) {
        buzz(c, 0, 120, 100, 180);
    }

    /** Pauses and vibrations in turn, in milliseconds. */
    private static void buzz(Context c, long... pattern) {
        if (!WearSecrets.on(c, WearSecrets.BUZZ)) return;
        Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
        if (v == null || !v.hasVibrator()) return;
        if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(pattern, -1));
        else v.vibrate(pattern, -1);
    }
}
