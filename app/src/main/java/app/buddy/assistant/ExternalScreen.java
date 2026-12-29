package app.buddy.assistant;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.view.Display;

import java.util.concurrent.ConcurrentHashMap;

/** Keep a chat on the screen the user sent from. Never move an active chat to another screen. */
final class ExternalScreen {
    private static final ConcurrentHashMap<String, Integer> TARGETS = new ConcurrentHashMap<>();

    private ExternalScreen() {}

    static boolean bind(String chat, int id) {
        if (id != Display.DEFAULT_DISPLAY) {
            ScreenLayer layer = BuddyCore.get().screen();
            if (layer == null || !layer.externalDisplayAllowed(id)) return false;
        }
        Integer previous = TARGETS.putIfAbsent(chat, id);
        return previous == null || previous == id;
    }

    // Do not remove the binding on detach: a call must never fall back to the phone.
    static void detached(int id) {
        TARGETS.replaceAll((chat, target) -> target == id ? -1 : target);
    }

    static int id(String chat) {
        Integer id = chat == null ? null : TARGETS.get(chat);
        return id == null ? Display.DEFAULT_DISPLAY : id;
    }

    /** A dark handset is fine; a locked Android user or a dark/disconnected target never is. */
    static String blocked(Context context, int id) {
        if (id < 0) return "The external display disconnected. Open a new chat for the new display.";
        android.app.KeyguardManager keyguard = context.getSystemService(android.app.KeyguardManager.class);
        if (keyguard == null || keyguard.isDeviceLocked() || keyguard.isKeyguardLocked())
            return "Android reports that the device is locked. Unlock Android to continue.";
        Display display = get(context, id);
        if (display == null)
            return "The external display disconnected. Nothing was sent to the phone screen.";
        if (display.getState() != Display.STATE_ON)
            return "The external display is not active. Wake it to continue.";
        return null;
    }

    static Display get(Context context, int id) {
        DisplayManager manager = context.getSystemService(DisplayManager.class);
        Display display = manager == null ? null : manager.getDisplay(id);
        return display != null && display.isValid() ? display : null;
    }
}
