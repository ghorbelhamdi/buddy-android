package app.buddy.assistant;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Which of a provider's tools (ToolProvider) an agent gets beside the core's own. The core wins: call0 runs the core's
 * tool of a name both have, and an agent can't tell two of one name apart. What an app lends to this one's chats isn't
 * for the sessions outside Buddy that use its tools too, unless the user switched that on.
 *
 * Plain Java with nothing of Android in it, so tools/mcp-wire-test.sh runs it on a computer.
 */
final class ToolMerge {
    private ToolMerge() {
    }

    /**
     * May this caller use the tools that another app lends? outside: the caller is a session outside Buddy
     * (OutsideSessions); allowed: the user lets those use the phone's screen too.
     */
    static boolean open(boolean outside, boolean allowed) {
        return !outside || allowed;
    }

    /** Of the provider's names, those that stay beside the ones that are there already. dropped gets the others. */
    static Set<String> beside(Collection<String> there, List<String> theirs, Collection<String> dropped) {
        Set<String> taken = new HashSet<>(there), stay = new LinkedHashSet<>();
        for (String name : theirs) {
            if (taken.add(name)) stay.add(name);
            else dropped.add(name);
        }
        return stay;
    }
}
