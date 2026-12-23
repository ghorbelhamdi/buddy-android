package app.buddy.assistant;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Tests ReportQueue, the reports of replies on their way to the developer: tools/report-test.sh runs it. */
public class ReportQueueTest {
    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    static final class Disk implements ReportQueue.Store {
        String lines = "";

        @Override
        public String load() {
            return lines;
        }

        @Override
        public void save(String s) {
            lines = s;
        }
    }

    /** A server that answers with status, not at all (0), or breaks the connection's own code (-1). */
    static final class Server implements ReportQueue.Post {
        int status;
        final List<String> got = new ArrayList<>();
        int asked;
        String keptMeanwhile;
        Disk disk;

        @Override
        public int send(String body) throws IOException {
            asked++;
            if (disk != null) keptMeanwhile = disk.lines;
            if (status == 0) throw new IOException("offline");
            if (status < 0) throw new IllegalStateException("broken");
            if (status / 100 == 2) got.add(body);
            return status;
        }
    }

    public static void main(String[] a) throws Exception {
        Disk disk = new Disk();
        Server server = new Server();
        server.disk = disk;
        ReportQueue q = new ReportQueue(disk, server);

        // it arrives: nothing stays, and it was on the disk while it was under way
        server.status = 201;
        check(q.send("{\"n\":1}", false) == ReportQueue.Result.SENT, "sent");
        check("{\"n\":1}".equals(server.keptMeanwhile), "kept while it was sent");
        check(q.waiting() == 0 && disk.lines.isEmpty(), "nothing left");

        // offline: it waits, also over a restart, and goes with the next round
        server.status = 0;
        check(q.send("{\"n\":2}", false) == ReportQueue.Result.QUEUED, "queued");
        check(q.send("{\"n\":3}", false) == ReportQueue.Result.QUEUED, "queued too");
        q = new ReportQueue(disk, server);
        check(q.waiting() == 2, "both waited over a restart");
        server.asked = 0;
        q.retry();
        check(server.asked == 1 && q.waiting() == 2, "no answer ends the round");
        server.status = 500;
        server.asked = 0;
        q.retry();
        check(server.asked == 2 && q.waiting() == 2, "a refusal doesn't");
        server.status = 200;
        q.retry();
        check(q.waiting() == 0 && server.got.subList(1, 3).equals(java.util.Arrays.asList("{\"n\":2}", "{\"n\":3}")), "both went, the oldest first");
        server.status = 302;
        check(q.send("{\"n\":4}", false) == ReportQueue.Result.QUEUED, "a redirect isn't an arrival");
        server.status = 200;
        q.retry();

        // a failure that isn't the network's counts as not sent too
        server.status = -1;
        check(q.send("{\"n\":5}", false) == ReportQueue.Result.QUEUED, "queued after a failure of another kind");
        q.retry();
        check(q.waiting() == 1, "and still waiting after a round of it");
        server.status = 200;
        q.retry();
        check(q.waiting() == 0, "sent in the end");

        // an incognito chat's is never written down
        server.status = 0;
        check(q.send("{\"secret\":1}", true) == ReportQueue.Result.QUEUED, "queued in memory");
        check(disk.lines.isEmpty() && "".equals(server.keptMeanwhile) && q.waiting() == 1, "not on the disk");
        check(new ReportQueue(disk, server).waiting() == 0, "gone with the process");
        server.status = 200;
        q.retry();
        check(q.waiting() == 0, "sent once online");

        // too many: the new one is said to be lost, unless it gets through
        server.status = 0;
        for (int i = 0; i < ReportQueue.MAX; i++) check(q.send("{\"i\":" + i + "}", i % 2 == 0) == ReportQueue.Result.QUEUED, "room for " + i);
        check(q.send("{\"i\":\"over\"}", false) == ReportQueue.Result.FULL && q.waiting() == ReportQueue.MAX, "full");
        server.status = 200;
        check(q.send("{\"i\":\"over\"}", false) == ReportQueue.Result.SENT, "but sent when it can be");

        check("ab".equals(ReportQueue.clip("abc", 2)) && "a".equals(ReportQueue.clip("aé", 2)) && "aé".equals(ReportQueue.clip("aé", 3)), "clip");
        check("".equals(ReportQueue.clip("\uD83D\uDE00", 3)) && "\uD83D\uDE00".equals(ReportQueue.clip("\uD83D\uDE00x", 4)), "clip keeps a character whole");

        if (a.length > 0) { // the real function, on this machine
            String report = "{\"app\":\"app.buddy.code\",\"version\":\"1\",\"agent\":\"Codex\",\"model\":\"\",\"reason\":\"wrong\",\"note\":\"é\",\"reply\":\"1+1=3\"}";
            check(ReportQueue.post(a[0], report) == 201, "the endpoint takes a report");
            check(ReportQueue.post(a[0], "{}") == 400, "and only a report");
            StringBuilder large = new StringBuilder(report.substring(0, report.length() - 2));
            for (int i = 0; i < 40 * 1024; i++) large.append('x');
            check(ReportQueue.post(a[0], large + "\"}") == 413, "not one over 32 KB");
        }
        System.out.println("Report queue passed");
    }
}
