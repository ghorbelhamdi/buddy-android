package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * What each chat or session last read of its screen: the elements by their ids, and the display they were on. One for
 * each, as several work at the same time on hidden screens of their own: with one for all, a chat's read made the ids of
 * every other chat worthless, or let them mean something else.
 *
 * Plain Java, so tools/reads-test.sh runs it on a computer. Its caller holds a lock.
 */
final class Reads<T> {
    /** So many are kept; the one not used for longest goes (its agent reads its screen again). */
    static final int MOST = 8;

    static final class Read<T> {
        final List<T> nodes = new ArrayList<>();
        int display;
    }

    private final Map<String, Read<T>> kept = new LinkedHashMap<>(16, 0.75f, true);
    private final Consumer<T> drop;

    /** drop: what becomes of an element nobody can name any more. */
    Reads(Consumer<T> drop) {
        this.drop = drop;
    }

    /** The last read of this chat or session, with no elements when it has none. */
    Read<T> of(String key) {
        return kept.computeIfAbsent(key == null ? "" : key, k -> new Read<>());
    }

    /** It reads its screen anew, this display's. */
    Read<T> anew(String key, int display) {
        Read<T> r = of(key);
        for (T n : r.nodes) drop.accept(n);
        r.nodes.clear();
        r.display = display;
        for (Iterator<Read<T>> it = kept.values().iterator(); kept.size() > MOST && it.hasNext(); ) {
            for (T n : it.next().nodes) drop.accept(n);
            it.remove();
        }
        return r;
    }
}
