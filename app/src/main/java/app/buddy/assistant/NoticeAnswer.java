package app.buddy.assistant;

import java.util.function.BooleanSupplier;

/** When an answer from a card's notice counts (see CoreNotice). No Android here: tools/notice-test.sh runs it. */
final class NoticeAnswer {
    interface Sleep {
        void ms(long ms) throws InterruptedException;
    }

    private static final long LOOK_MS = 100;

    private NoticeAnswer() {
    }

    /** Is the phone unlocked now, or within waitMs? Blocks for up to that long: not for the main thread. */
    static boolean unlocks(BooleanSupplier locked, long waitMs, Sleep sleep) {
        for (long waited = 0; ; waited += LOOK_MS) {
            if (!locked.getAsBoolean()) return true;
            if (waited >= waitMs) return false;
            try {
                sleep.ms(LOOK_MS);
            } catch (InterruptedException e) {
                return false;
            }
        }
    }
}
