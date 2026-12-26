package app.buddy.assistant;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds an element again that the app only drew anew since read_screen: some apps make their views again whenever
 * anything on the screen changes, and the element behind an id is gone although the user sees no difference. Any doubt
 * means it is not found, as the tap would land on something the agent didn't choose. Plain Java, no Android: checked on
 * a computer by tools/redrawn-test.sh.
 */
final class Redrawn {
    private Redrawn() {
    }

    /** What is known of an element, as it was read or as it is now. */
    static final class Item {
        final int window;
        final String app, type, text, desc;
        /** Its edges on the screen (empty: nowhere), and what can be done with it and how it stands (clickable, checked...). */
        final String place, state;
        /** A text field: what is typed in it is no part of the page (samePage). */
        final boolean field;

        Item(int window, String app, String type, CharSequence text, CharSequence desc, String place, String state, boolean field) {
            this.window = window;
            this.app = app;
            this.type = type;
            this.text = text == null ? "" : text.toString().trim();
            this.desc = desc == null ? "" : desc.toString().trim();
            this.place = place;
            this.state = state;
            this.field = field;
        }

        boolean labelled() {
            return !text.isEmpty() || !desc.isEmpty();
        }

        /** Does o read the same, in its text or its description? Then a label doesn't tell the two apart. */
        private boolean soundsLike(Item o) {
            return !text.isEmpty() && (text.equals(o.text) || text.equals(o.desc))
                    || !desc.isEmpty() && (desc.equals(o.text) || desc.equals(o.desc));
        }

        private boolean same(Item o) {
            return window == o.window && app.equals(o.app) && type.equals(o.type) && text.equals(o.text) && desc.equals(o.desc)
                    && place.equals(o.place) && state.equals(o.state);
        }
    }

    /**
     * Which of now is the element was, or -1. then: all that was read, was among it. Its label must be the only such one
     * in its window then and now: of a list's Delete buttons, another row's may have moved up to where this one was.
     */
    static int find(Item was, List<Item> then, List<Item> now) {
        if (!was.labelled() || was.place.isEmpty() || count(was, then) != 1 || count(was, now) != 1) return -1;
        for (int i = 0; i < now.size(); i++) if (was.same(now.get(i))) return i;
        return -1;
    }

    private static int count(Item like, List<Item> in) {
        int n = 0;
        for (Item i : in) if (i.window == like.window && like.soundsLike(i)) n++;
        return n;
    }

    /** Does the window say the same as then, all of it? A "Delete" alone doesn't tell what it deletes. */
    static boolean samePage(int window, List<Item> then, List<Item> now) {
        return says(window, then).equals(says(window, now));
    }

    private static List<String> says(int window, List<Item> in) {
        List<String> out = new ArrayList<>();
        for (Item i : in) if (i.window == window && !i.field && i.labelled()) out.add(i.text + '\0' + i.desc);
        return out;
    }
}
