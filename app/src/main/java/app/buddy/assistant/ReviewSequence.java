package app.buddy.assistant;

/** A manual storage review runs only while Buddy is idle and only after its own backup succeeded. */
final class ReviewSequence {
    interface Steps {
        boolean idle();
        String backup() throws Exception;
        boolean scan();
    }

    String saved;
    boolean failed;

    boolean run(Steps steps) {
        try {
            if (!steps.idle()) return false;
            saved = steps.backup();
            if (saved == null || saved.isEmpty()) throw new IllegalStateException();
            return steps.idle() && steps.scan();
        } catch (Exception e) {
            if (saved == null || saved.isEmpty()) failed = true;
            return false;
        }
    }
}
