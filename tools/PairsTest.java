package app.buddy.assistant;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Which apps the user lets use the screen (PairBook), and which request a dialog may show. */
public final class PairsTest {
    private static int checks, failed;

    private static final String CODE = "app.buddy.code";
    private static final String RELEASE = "5d9ab7ef95182d6e5350e422c1eb402ccda51df3c3f3cc416ec4eb55d1fc9e00";
    private static final String STORE = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String OTHER = "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff";
    private static final int OWN = 10_200, UID = 10_300;
    private static final long INSTALLED = 1_700_000_000_000L, NOW = INSTALLED + 5000;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(want).equals(String.valueOf(got))) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got + ", not " + want);
    }

    /** A phone where Buddy Code has these certificates, now or earlier, and a Buddy MCP that knows those. */
    private static CallerRules rules(String[] signedWith, String... known) {
        Set<String> has = new HashSet<>(Arrays.asList(signedWith));
        String[] line = new String[known.length + 1];
        line[0] = CODE;
        System.arraycopy(known, 0, line, 1, known.length);
        return new CallerRules(new CallerRules.Packages() {
            @Override
            public String[] of(int uid) {
                return uid == UID ? new String[]{CODE} : null;
            }

            @Override
            public boolean signed(int uid, byte[] sha256) {
                StringBuilder hex = new StringBuilder();
                for (byte b : sha256) hex.append(String.format("%02x", b));
                return uid == UID && has.contains(hex.toString());
            }
        }, OWN, new String[][]{line});
    }

    private static String[] by(String... sha256) {
        return sha256;
    }

    private static PairBook.Request request(CallerRules r, long installed, long at) {
        return new PairBook.Request(r.caller(UID), installed, at);
    }

    /** A book with Buddy Code paired by the certificate it is known by there. */
    private static PairBook paired(CallerRules r) {
        PairBook b = new PairBook("");
        b.pair(request(r, INSTALLED, 1), NOW);
        return b;
    }

    private static String list(PairBook b) {
        StringBuilder s = new StringBuilder();
        for (PairBook.Pair p : b.all()) {
            s.append(p.pkg).append('/').append(p.digest.substring(0, 4)).append('/').append(p.installed - INSTALLED).append('/')
                    .append(p.allowed - INSTALLED).append('/').append(p.used == 0 ? "never" : p.used - INSTALLED).append(' ');
        }
        return s.toString().trim();
    }

    public static void main(String[] a) {
        certificates();
        again();
        gone();
        kept();
        requests();
        System.out.println("pairs: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void certificates() {
        CallerRules release = rules(by(RELEASE), RELEASE, STORE), store = rules(by(STORE), RELEASE, STORE);
        check("nobody at first", new PairBook("").paired(release.caller(UID), INSTALLED, release), false);
        PairBook b = paired(release);
        check("paired", b.paired(release.caller(UID), INSTALLED, release), true);
        check("the same package with the other known certificate isn't", b.paired(store.caller(UID), INSTALLED, store), false);
        check("nor an app that was installed anew", b.paired(release.caller(UID), INSTALLED + 1, release), false);
        check("nor one that isn't installed", b.paired(release.caller(UID), 0, release), false);

        CallerRules without = rules(by(RELEASE), RELEASE, "");
        check("beside an empty certificate the real one still counts", paired(without).paired(without.caller(UID), INSTALLED, without), true);
        check("an empty one matches nothing: no caller", rules(by(STORE, ""), RELEASE, "").caller(UID), null);
        // a book that has an empty digest all the same (nothing writes one)
        PairBook empty = new PairBook("");
        empty.pair(new PairBook.Request(new CallerRules.Caller(UID, CODE, ""), INSTALLED, 1), NOW);
        check("and no pair", empty.paired(without.caller(UID), INSTALLED, without), false);

        // the certificate it was paired with is known no more, and Buddy Code has both in its history
        CallerRules both = rules(by(RELEASE, STORE), RELEASE, STORE), taken = rules(by(RELEASE, STORE), STORE);
        check("a digest taken out of the list", paired(both).paired(taken.caller(UID), INSTALLED, taken), false);
        // its key was changed with a proof, and the new one stands first in the list
        CallerRules newer = rules(by(RELEASE, STORE), STORE, RELEASE);
        check("a key changed with a proof", newer.caller(UID).digest + b.paired(newer.caller(UID), INSTALLED, newer), STORE + true);
        check("is no other app", b.changed(newer.caller(UID), newer), false);
        check("a digest the list never had", paired(rules(by(OTHER), OTHER)).paired(release.caller(UID), INSTALLED, release), false);
    }

    private static void again() {
        CallerRules release = rules(by(RELEASE), RELEASE, STORE), store = rules(by(STORE), RELEASE, STORE);
        PairBook b = new PairBook("");
        check("nothing to compare the first one with", b.changed(release.caller(UID), release), false);
        b.pair(request(release, INSTALLED, 1), NOW);
        check("the same certificate", b.changed(release.caller(UID), release), false);
        check("another one", b.changed(store.caller(UID), store), true);
        b.used(CODE, NOW + 10);
        check("used", list(b), CODE + "/5d9a/0/5000/5010");
        b.pair(request(store, INSTALLED + 7, 2), NOW + 100);
        check("pairing again replaces the pair", list(b), CODE + "/0011/7/5100/never");
        check("the old one counts no more", b.paired(release.caller(UID), INSTALLED, release), false);
        check("the new one does", b.paired(store.caller(UID), INSTALLED + 7, store), true);
        check("and is the one to compare with", b.changed(store.caller(UID), store) + " " + b.changed(release.caller(UID), release), "false true");
    }

    private static void gone() {
        CallerRules release = rules(by(RELEASE), RELEASE, STORE), store = rules(by(STORE), RELEASE, STORE);
        PairBook b = paired(release);
        check("removed", b.remove(CODE) + " " + b.has(CODE) + " " + list(b), "true false ");
        check("not paired then", b.paired(release.caller(UID), INSTALLED, release), false);
        check("nothing left to remove", b.remove(CODE), false);
        b.used(CODE, NOW);
        check("a late word of it brings nothing back", list(b), "");
        check("its certificate is still known", b.changed(release.caller(UID), release), false);
        check("so another one is noticed", b.changed(store.caller(UID), store), true);
        check("also once it was kept", new PairBook(b.text()).changed(store.caller(UID), store), true);

        Map<String, Long> phone = new HashMap<>();
        phone.put(CODE, INSTALLED);
        b = paired(release);
        check("an installed app stays", b.stale(p -> phone.getOrDefault(p, 0L)) + " " + b.has(CODE), "[] true");
        phone.put(CODE, INSTALLED + 1);
        check("one installed anew goes", b.stale(p -> phone.getOrDefault(p, 0L)) + " " + b.has(CODE), "[" + CODE + "] false");
        b = paired(release);
        phone.clear();
        check("one that is gone too", b.stale(p -> phone.getOrDefault(p, 0L)) + " " + b.has(CODE), "[" + CODE + "] false");
        check("and its certificate is still known", b.changed(store.caller(UID), store), true);
    }

    private static void kept() {
        CallerRules release = rules(by(RELEASE), RELEASE);
        PairBook b = paired(release);
        b.used(CODE, NOW + 10);
        PairBook read = new PairBook(b.text());
        check("kept and read again", list(read), CODE + "/5d9a/0/5000/5010");
        check("paired as before", read.paired(release.caller(UID), INSTALLED, release), true);
        check("the same text", read.text(), b.text());
        check("an empty book", new PairBook("").text(), "");
        check("lines it doesn't know", new PairBook("what is this\npair a\n\n").text(), "");
    }

    private static void requests() {
        CallerRules r = rules(by(RELEASE), RELEASE);
        PairBook b = new PairBook("");
        check("no request, no dialog", b.take(1000), null);
        PairBook.Request first = request(r, INSTALLED, 1000);
        b.ask(first);
        check("a dialog takes the request", b.take(1500) == first, true);
        check("the next one finds none", b.take(1500), null);
        check("an open dialog keeps it, however long", b.outdated(first), false);
        PairBook.Request second = request(r, INSTALLED, 500_000);
        b.ask(second);
        check("until a newer one comes", b.outdated(first) + " " + b.outdated(second), "true false");
        check("also once a dialog has that one", (b.take(500_001) == second) + " " + b.outdated(first), "true true");
        PairBook.Request third = request(r, INSTALLED, 600_000);
        b.ask(third);
        check("just in time", b.take(600_000 + PairBook.REQUEST_MS - 1) == third, true);
        b.ask(third);
        check("nobody took it within 2 minutes", b.take(600_000 + PairBook.REQUEST_MS), null);
        check("and it is gone", b.take(600_001), null);
        b.ask(first);
        b.ask(second);
        check("only the newest counts", b.take(500_001) == second, true);
        // Android ended the process under the dialog: a new book, and the request from the dialog's own notes
        check("in a new process", new PairBook("").outdated(first), false);
        check("a request makes no pair", list(b), "");
    }
}
