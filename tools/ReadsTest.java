package app.buddy.assistant;

import java.util.ArrayList;
import java.util.List;

/** Each chat's last read of its screen (Reads.java). */
public final class ReadsTest {
    private static int n, bad;

    static void is(String what, Object got, Object want) {
        n++;
        if (String.valueOf(got).equals(String.valueOf(want))) return;
        bad++;
        System.out.println("FAIL " + what + "\n  got  " + got + "\n  want " + want);
    }

    public static void main(String[] args) {
        List<String> gone = new ArrayList<>();
        Reads<String> r = new Reads<>(gone::add);
        is("nothing read yet", r.of("a").nodes, "[]");
        r.anew("a", 5).nodes.add("a0");
        r.anew("b", 7).nodes.add("b0");
        is("another chat's read leaves this one's", r.of("a").nodes + " " + r.of("a").display, "[a0] 5");
        is("and has its own", r.of("b").nodes + " " + r.of("b").display, "[b0] 7");
        r.anew("a", 0).nodes.add("user0");
        is("its own next read takes its place, on another display too", r.of("a").nodes + " " + r.of("a").display + " " + gone, "[user0] 0 [a0]");
        is("no caller named", r.of(null).nodes + " " + (r.of(null) == r.of("")), "[] true");
        gone.clear();
        r = new Reads<>(gone::add);
        for (int i = 0; i < Reads.MOST; i++) r.anew("c" + i, i).nodes.add("n" + i);
        r.of("c0"); // (used again: it stays)
        is("as many as it keeps", gone, "[]");
        Reads.Read<String> last = r.anew("new", 9);
        last.nodes.add("x");
        is("the one not used for longest goes", gone + " " + r.of("c0").nodes + " " + r.of("new").nodes, "[n1] [n0] [x]");
        System.out.println("reads: " + n + " checks, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }
}
