package app.buddy.assistant;

/** Run by tools/noteend-test.sh. */
public final class NoteEndTest {
    private static int checks, failed;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (!got.equals(want)) {
            failed++;
            System.out.println("FAIL " + what + ": got " + got + ", expected " + want);
        }
    }

    public static void main(String[] args) {
        NoteEnd.To box = NoteEnd.To.BOX, now = NoteEnd.To.SEND_NOW, message = NoteEnd.To.MESSAGE, next = NoteEnd.To.NEXT_AGENT;

        // the run's end
        check("Stop", NoteEnd.of(false, "stopped", 7, 0), box);
        check("Send now", NoteEnd.of(false, "stopped", 7, 7), now);
        check("Stop after Send now (it makes the number 0 again)", NoteEnd.of(false, "stopped", 7, 0), box);
        check("Send now was for an earlier run", NoteEnd.of(false, "stopped", 8, 7), box);
        check("over by itself", NoteEnd.of(false, null, 7, 0), message);
        check("over by itself, whatever was asked for", NoteEnd.of(false, null, 7, 7), message);
        check("failed", NoteEnd.of(false, "failed", 7, 0), message);
        check("Auto hands the task on", NoteEnd.of(true, "failed", 7, 0), next);
        check("Skip in a chat on Auto", NoteEnd.of(true, "stopped", 7, 0), next);
        check("Skip after Send now", NoteEnd.of(true, "stopped", 7, 7), next);
        check("a chat that never ran", NoteEnd.of(false, "stopped", 0, 0), box);

        // where it is offered
        check("a chat", NoteEnd.offered(false, false, false, false), true);
        check("a member or helper", NoteEnd.offered(true, false, false, false), false);
        check("a team's leader", NoteEnd.offered(false, true, false, false), false);
        check("a rule's run", NoteEnd.offered(false, false, true, false), false);
        check("Auto handing on", NoteEnd.offered(false, false, false, true), false);

        // what the agent is told
        check("it knows the task", NoteEnd.again(now, true, false), false);
        check("it knows the task, though the chat's hand-over isn't answered yet", NoteEnd.again(now, true, true), false);
        check("stopped before it showed anything", NoteEnd.again(now, false, false), true);
        check("over by itself, in its own conversation", NoteEnd.again(message, false, false), false);
        check("over by itself without a word, and the next starts anew", NoteEnd.again(message, false, true), true);
        check("back in the box", NoteEnd.again(box, false, true), false);
        check("Auto carries the task itself", NoteEnd.again(next, false, true), false);
        check("Send now", NoteEnd.lead(now, null), NoteEnd.STOPPED_FOR);
        check("over by itself", NoteEnd.lead(message, null), NoteEnd.ADDED);
        check("no words to tell", NoteEnd.lead(now, " "), NoteEnd.STOPPED_FOR);
        String told = NoteEnd.lead(now, "Build it\n");
        check("the task again", told.contains(")\nBuild it\n\n") && told.endsWith(NoteEnd.STOPPED_FOR), true);
        told = NoteEnd.lead(message, "Build it");
        check("the task again, nobody stopped it", told.contains(")\nBuild it\n\n") && told.endsWith(NoteEnd.ADDED), true);

        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
