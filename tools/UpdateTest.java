package app.buddy.assistant;

/** UpdateProgress on the lines linux/buddy-progress printed for real updates, see tools/update-test.sh. */
final class UpdateTest {
    private static int checks, failed;

    private static void is(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(got).equals(String.valueOf(want))) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got + ", want " + want);
    }

    private static int pct(UpdateProgress p, long now) {
        float s = p.look(now, true).share;
        return s < 0 ? -1 : (int) Math.floor(s * 100 + 0.001);
    }

    public static void main(String[] a) {
        UpdateProgress p = new UpdateProgress();
        p.start(0);
        is("at first nothing is known", pct(p, 1000), -1);
        is("looking for the version", p.look(1000, true).phase, UpdateProgress.FIND);
        is("looking takes a while: no waiting said", p.look(60_000, true).waiting, false);
        is("offline while looking", p.look(5000, false).waiting, true);

        // Codex, from npm: 164 MB
        long mb = 1_000_000, t = 164 * mb;
        for (int s = 0; s <= 10; s++) p.read("download " + s * 8 * mb + " " + t, 6000 + s * 1000);
        UpdateProgress.Look l = p.look(16_000, true);
        is("half of the download", pct(p, 16_000), 43);
        is("its bytes", l.done + "/" + l.total, 80 * mb + "/" + t);
        is("its speed", l.speed, 8 * mb);
        is("it isn't waiting", l.waiting, false);
        is("no network", p.look(19_500, false).waiting, true);
        is("no network just now", p.look(17_000, false).waiting, false);
        is("nothing comes though there is a network", p.look(36_500, true).waiting, true);
        is("no speed while it waits", p.look(36_500, true).speed, 0L);
        p.read("download " + 164 * mb + " " + t, 40_000);
        is("all of it", pct(p, 40_000), 90);
        p.read("install 0 0", 41_000);
        is("installing", pct(p, 41_000) + " " + p.look(41_000, true).phase, "90 " + UpdateProgress.INSTALL);
        is("installing never waits for a network", p.look(99_000, false).waiting, false);
        p.check();
        is("checking", pct(p, 42_000), 95);
        p.read("download 1 2", 42_500);
        is("a late line changes nothing", p.look(42_500, true).phase, UpdateProgress.CHECK);
        p.lists();
        is("its lists", pct(p, 43_000), 98);

        // Hermes: an archive without a size, its packages, the files compiled
        p.start(0);
        p.read("download " + 64 * mb + " 0", 5000);
        is("no size: no share", pct(p, 5000), -1);
        is("no size: what came", p.look(5000, true).done, 64 * mb);
        p.read("install 0 0", 18_000);
        is("unpacking: no share", pct(p, 18_000), -1);
        p.read("packages 21000000 42000000", 58_000);
        is("half of the packages", pct(p, 58_000), 10);
        is("packages after unpacking", p.look(58_000, true).phase, UpdateProgress.PACKAGES);
        p.read("place 44 88", 80_000);
        is("half of them in place", pct(p, 80_000), 32);
        p.read("install 4724 9448", 90_000);
        is("half of the files", pct(p, 90_000), 70);

        // an updater that says nothing
        p.start(0);
        p.read("install 0 0", 0);
        p.check();
        p.lists();
        is("never known, to the end", pct(p, 5000), -1);

        // a first install: Buddy's Linux, the tools (38 MB), then the agent
        p.install(0);
        is("Linux first", p.look(1000, true).phase + " " + pct(p, 1000), UpdateProgress.LINUX + " -1");
        is("unpacking it: no waiting said", p.look(60_000, true).waiting, false);
        is("offline: said", p.look(4000, false).waiting, true);
        p.read("tools 1 2", 4000);
        is("no tools before their step", p.look(4000, true).phase, UpdateProgress.LINUX);
        p.tools(5000);
        p.read("tools 13000000 38000000", 6000);
        is("the tools: how much", p.look(6000, true).done + "/" + p.look(6000, true).total, "13000000/38000000");
        is("the tools: no share", pct(p, 6000), -1);
        p.read("tools 38000000 38000000", 7000);
        is("all the tools: still no share", pct(p, 7000), -1);
        is("a big one unpacks: no waiting said", p.look(60_000, true).waiting, false);
        p.start(9000);
        is("then the agent", p.look(9000, true).phase, UpdateProgress.FIND);
        p.read("tools 1 2", 9000);
        is("the tools are over", p.look(9000, true).phase, UpdateProgress.FIND);
        p.read("download 50 100", 10_000);
        is("half of the agent", pct(p, 10_000), 45);
        int was = 45;
        boolean back = false;
        for (String one : new String[]{"download 0 80", "download 80 80", "install 0 0"}) { // (another file, from its start)
            p.read(one, 11_000);
            back |= pct(p, 11_000) < was;
            was = pct(p, 11_000);
        }
        is("the bar never goes back", back, false);

        // the size turns out to be another file's
        p.start(0);
        p.read("download 50 100", 1000);
        p.read("download 120 0", 2000);
        is("a wrong size is dropped", pct(p, 2000), -1);
        p.read("download 30 20", 3000);
        is("more than all is not believed", p.look(3000, true).done, 120L);
        p.read("download x 20", 3000);
        p.read("", 3000);
        is("nonsense is left", p.look(3000, true).done, 120L);
        System.out.println("update progress: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
