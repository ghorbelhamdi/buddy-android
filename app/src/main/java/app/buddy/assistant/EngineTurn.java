package app.buddy.assistant;

import java.util.Collection;

/**
 * Whether a preload of the model on this phone (WarmUp) makes room for another model: the phone runs one at a time, and
 * a message on another model waited until the preload's had loaded, only to see it stopped. Plain rules, without
 * Android: tools/engineturn-test.sh runs them. OnPhone asks with its lock held where a model is stopped.
 *
 * waiting: the models that chats' runs are about to use, or whose requests wait for the engine now.
 */
final class EngineTurn {
    private EngineTurn() {
    }

    /**
     * A model being loaded is given up: only one loaded for a preload, once a chat waits for another model (or was put
     * on another: dropped), and never while a chat waits for this very model.
     */
    static boolean givesUpLoading(String model, boolean forPreload, boolean dropped, Collection<String> waiting) {
        return forPreload && !waiting.contains(model) && (dropped || !waiting.isEmpty());
    }

    /**
     * The loaded model is stopped at once for another: only while a preload's request is all it works on. answers: the
     * chats' requests with it now; requests: all of them, a preload's too.
     */
    static boolean stopsPreload(String loaded, String wanted, int answers, int requests, Collection<String> waiting) {
        return !loaded.isEmpty() && !loaded.equals(wanted) && answers == 0 && requests > 0 && !waiting.contains(loaded);
    }
}
