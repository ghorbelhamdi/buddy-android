package app.buddy.assistant;

import android.graphics.Bitmap;
import android.os.SystemClock;
import android.util.Base64;
import android.view.Display;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * The small picture of the screen that goes back with a step's result: Buddy Code shows it under the step in the chat, as
 * the full Buddy does with its own (StepLog), and can't take one itself. Nothing of it is kept here.
 */
final class StepPicture {
    private static final int SHORT_SIDE = 480;
    /** A screen that just changed needs a moment to stand still. */
    private static final long SETTLE_MS = 300;
    /** After a step that only looked, one of the same chat that is this new still shows the screen (as in StepLog). */
    private static final long SAME_MS = 1500;
    /** The steps that only look and get one all the same; a screenshot's own picture is in its result. */
    private static final Set<String> LOOKS = new HashSet<>(Arrays.asList("read_screen", "wait_for"));

    /** The chat the last one was for, and when. */
    private static String lastChat;
    private static long lastAt;

    private StepPicture() {
    }

    /** A JPEG in base64, or null: this step has none, or Android gave none (too soon after another one). */
    static String of(ScreenService s, String tool, String chat, boolean changed) {
        synchronized (StepPicture.class) {
            if (!changed && (!LOOKS.contains(tool) || chat.equals(lastChat) && SystemClock.elapsedRealtime() - lastAt < SAME_MS)) return null;
        }
        if (changed) SystemClock.sleep(SETTLE_MS);
        Bitmap full = s.frame(Display.DEFAULT_DISPLAY);
        if (full == null) return null;
        float scale = Math.min(1f, (float) SHORT_SIDE / Math.min(full.getWidth(), full.getHeight()));
        Bitmap small = Bitmap.createScaledBitmap(full, Math.round(full.getWidth() * scale), Math.round(full.getHeight() * scale), true);
        String out = null;
        for (int quality = 60; quality > 0 && out == null; quality -= 20) {
            ByteArrayOutputStream jpg = new ByteArrayOutputStream();
            small.compress(Bitmap.CompressFormat.JPEG, quality, jpg);
            if (jpg.size() <= McpProtocol.MAX_PICTURE) out = Base64.encodeToString(jpg.toByteArray(), Base64.NO_WRAP);
        }
        if (small != full) small.recycle(); // (at once: a picture each step adds up)
        full.recycle();
        synchronized (StepPicture.class) {
            lastChat = chat;
            lastAt = SystemClock.elapsedRealtime();
        }
        return out;
    }
}
