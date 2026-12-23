package app.buddy.assistant;

/**
 * Which unlock is a schedule's "first unlock of the day" (see Events). The day starts at midnight, so a look at the
 * phone at 00:30 would be it: with an earliest time set, only an unlock from then on counts. Times are minutes after
 * midnight. Plain Java, so a computer can test it (tools/unlock-test.sh).
 */
final class FirstUnlock {
    private FirstUnlock() {
    }

    /** Does an unlock at this minute count, with this earliest time (0: any does)? One that doesn't uses nothing up. */
    static boolean counts(int minute, int from) {
        return minute >= from;
    }

    /**
     * A schedule is saved at this minute, with this earliest time: may it still run today, though today's run is used
     * up? Yes while that time is still to come: 6:00 set at 00:40, after the run at 00:30 nobody wanted, still runs in
     * the morning. Once it has passed, a changed time brings no second run.
     */
    static boolean again(int minute, int from) {
        return minute < from;
    }
}
