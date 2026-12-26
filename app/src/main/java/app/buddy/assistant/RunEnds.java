package app.buddy.assistant;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * A chat's runs that are over, by their tags (McpServer.runTag). What the helper says of a run's end can come late: the
 * stop's own word after the run's, or all of it after the chat had given the run up. The chat's next run may be at work
 * by then (Send now starts one at once), and would be taken for the one that ended. Main thread. Plain Java, so
 * tools/runends-test.sh runs it on a computer.
 */
final class RunEnds {
    /** So many are remembered: what is late comes within seconds. */
    static final int KEPT = 16;

    private final Set<String> over = new LinkedHashSet<>();
    private String lateDone = "";

    /** The run with this tag has ended for the chat ("": not known which). */
    void over(String tag) {
        if (tag == null || tag.isEmpty()) return;
        over.remove(tag);
        over.add(tag);
        if (over.size() > KEPT) over.remove(over.iterator().next());
    }

    /**
     * Is this the end of an earlier run, which the chat has had already? run: whose it is, "" when not said (an older
     * helper); latest: the chat's latest run. One that isn't known to be over counts: a run can outlive Buddy.
     */
    boolean late(String type, String run, String latest) {
        if (!"buddy_done".equals(type) && !"buddy_stopped".equals(type) && !"buddy_error".equals(type)) return false;
        if (run == null || run.isEmpty() || run.equals(latest) || !over.contains(run)) return false;
        if ("buddy_done".equals(type)) lateDone = run;
        return true;
    }

    /** Did this run's last word come late? (Then none comes any more, should it be the chat's latest again: Helper.BUSY.) */
    boolean saidDone(String run) {
        return run != null && !run.isEmpty() && run.equals(lateDone);
    }
}
