package app.buddy.assistant;

/** Days of unlocks through FirstUnlock, with what Events keeps of a chat: the day its run was last taken. */
public final class UnlockTest {
    private static int checks, failed;

    private static void check(String what, boolean got, boolean want) {
        checks++;
        if (got == want) return;
        failed++;
        System.out.println("FAIL " + what + ": got " + got);
    }

    private static int at(String time) {
        String[] p = time.split(":");
        return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
    }

    /** One chat's schedule, as Events and ChatHub.setSchedule use the two rules. */
    private static final class Chat {
        int from, day = 1, ran;

        Chat(String from) {
            this.from = at(from);
        }

        boolean unlock(String time) {
            if (ran == day || !FirstUnlock.counts(at(time), from)) return false;
            ran = day;
            return true;
        }

        void save(String time, String from) {
            this.from = at(from);
            if (FirstUnlock.again(at(time), this.from)) ran = 0;
        }
    }

    public static void main(String[] a) {
        Chat c = new Chat("6:00");
        check("6:00: 00:30 is too early", c.unlock("00:30"), false);
        check("6:00: 05:59 is too early", c.unlock("05:59"), false);
        check("6:00: 06:00 counts, and the early ones used nothing up", c.unlock("06:00"), true);
        check("6:00: once a day", c.unlock("07:15"), false);
        c.day++;
        check("6:00: the next night is too early again", c.unlock("00:30"), false);
        check("6:00: 07:15 counts", c.unlock("07:15"), true);

        c = new Chat("0:00");
        check("no time set: 00:30 counts, as before", c.unlock("00:30"), true);
        check("no time set: once a day", c.unlock("07:15"), false);
        c.save("08:00", "0:00");
        check("no time set: a save brings no second run", c.unlock("08:01"), false);
        c.day++;
        check("no time set: midnight counts", c.unlock("0:00"), true);

        c = new Chat("0:00");
        check("the run at 00:30 nobody wanted", c.unlock("00:30"), true);
        c.save("00:40", "6:00");
        check("6:00 set at 00:40: 00:45 is too early", c.unlock("00:45"), false);
        check("6:00 set at 00:40: 07:15 still runs", c.unlock("07:15"), true);
        check("6:00 set at 00:40: once", c.unlock("08:00"), false);

        c = new Chat("6:00");
        check("the morning's run", c.unlock("07:15"), true);
        c.save("07:30", "7:00");
        check("7:00 set at 07:30: no second run", c.unlock("07:31"), false);
        c.save("07:30", "7:30");
        check("7:30 set at 07:30: no second run", c.unlock("07:31"), false);
        c.save("20:00", "8:00");
        check("8:00 set in the evening: no second run", c.unlock("20:05"), false);
        c.day++;
        check("8:00: the next morning, 07:15 is too early", c.unlock("07:15"), false);
        check("8:00: the next morning, 08:10 counts", c.unlock("08:10"), true);

        c = new Chat("6:00");
        check("the morning's run again", c.unlock("07:15"), true);
        c.save("07:30", "9:00");
        check("9:00 set at 07:30, a time still to come: not before it", c.unlock("08:59"), false);
        check("9:00 set at 07:30: it runs then", c.unlock("09:05"), true);

        System.out.println("first unlock: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
