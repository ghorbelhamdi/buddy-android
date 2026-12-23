package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Routines as buttons on the home screen (pinned shortcuts; Talk, New chat and Bubble on Buddy's icon are in
 * res/xml/shortcuts.xml). A button carries the time its routine was saved: when the routine was saved again since, a
 * tap shows the new steps first and runs nothing until the user says so (see FullUi.routine). A deleted routine's
 * button is greyed out by Android with a short line; it works again if a routine of that name is saved.
 *
 * Every call to the system is off the main thread (it can be slow) and may fail (while the phone is locked after a
 * restart, or for a launcher without pinning): then nothing changes.
 */
final class HomeShortcuts {
    private static final String ROUTINE = "routine:";
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    private HomeShortcuts() {
    }

    /** The routine's button id: its name as Routines.find matches it. */
    static String routineId(String name) {
        return ROUTINE + (name == null ? "" : name.trim().toLowerCase(Locale.ROOT));
    }

    private static ShortcutManager sm(Context c) {
        return c.getSystemService(ShortcutManager.class);
    }

    /** The launcher can put buttons on the home screen (asked each time: the user may switch launchers). */
    static boolean canPin(Context c) {
        try {
            ShortcutManager sm = sm(c);
            return sm != null && sm.isRequestPinShortcutSupported();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static ShortcutInfo info(Context c, JSONObject r) {
        String name = r.optString("name");
        // (Buddy MCP's opens the Routines page, which shows the steps and waits for the user's tap)
        Intent i = (Edition.MCP ? new Intent(Intent.ACTION_VIEW).setClass(c, RoutinesActivity.class).putExtra("run", name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                : new Intent(ShortcutActivity.ROUTINE).setClass(c, ShortcutActivity.class)
                .putExtra("name", name)).putExtra("saved", r.optLong("saved"));
        return new ShortcutInfo.Builder(c, routineId(name)).setShortLabel(name).setLongLabel(name)
                .setIcon(Icon.createWithResource(c, R.drawable.sc_routine)).setIntent(i).build();
    }

    /** The launcher's own "Add to home screen" for this routine (the user tapped it on the Routines page). */
    static void pinRoutine(Context c, JSONObject r) {
        Context app = c.getApplicationContext();
        WORK.execute(() -> {
            try {
                ShortcutManager sm = sm(app);
                if (sm == null) return;
                ShortcutInfo s = info(app, r);
                List<String> id = Collections.singletonList(s.getId());
                sm.enableShortcuts(id); // a greyed-out one can't be pinned again
                // Not updated first: one there already keeps its stamp (Android pins that one again), so when the
                // routine was saved again since, its buttons still show the new steps before they run them.
                sm.requestPinShortcut(s, null);
            } catch (RuntimeException ignored) {
            }
        });
    }

    /** The user said Run to the routine's steps as they are now: its buttons stop asking about them. */
    static void restamp(Context c, JSONObject r) {
        Context app = c.getApplicationContext();
        WORK.execute(() -> {
            try {
                ShortcutManager sm = sm(app);
                if (sm != null) sm.updateShortcuts(Collections.singletonList(info(app, r)));
            } catch (RuntimeException ignored) {
            }
        });
    }

    /**
     * Routines were saved or deleted, or Buddy started anew (after an update, or a backup restored with other
     * routines): the buttons of deleted ones are greyed out, those saved again work again. Only
     * that: a button's steps (its stamp) change only when the user said Run to the new ones, see restamp.
     */
    static void routinesChanged(Context c) {
        Context app = c.getApplicationContext();
        WORK.execute(() -> {
            try {
                ShortcutManager sm = sm(app);
                if (sm == null) return;
                Set<String> saved = new HashSet<>();
                for (JSONObject r : Routines.all(app)) saved.add(routineId(r.optString("name")));
                List<String> on = new ArrayList<>(), off = new ArrayList<>();
                for (ShortcutInfo s : sm.getPinnedShortcuts()) {
                    if (!s.getId().startsWith(ROUTINE)) continue;
                    if (saved.contains(s.getId())) {
                        if (!s.isEnabled()) on.add(s.getId());
                    } else if (s.isEnabled()) off.add(s.getId());
                }
                if (!on.isEmpty()) sm.enableShortcuts(on);
                if (!off.isEmpty()) sm.disableShortcuts(off, app.getString(R.string.shortcut_routine_gone));
            } catch (RuntimeException ignored) {
            }
        });
    }

    /** The launcher learns which shortcuts the user picks (it may offer them first). */
    static void used(Context c, String id) {
        Context app = c.getApplicationContext();
        WORK.execute(() -> {
            try {
                ShortcutManager sm = sm(app);
                if (sm != null) sm.reportShortcutUsed(id);
            } catch (RuntimeException ignored) {
            }
        });
    }
}
