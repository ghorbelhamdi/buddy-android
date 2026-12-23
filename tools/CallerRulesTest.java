package app.buddy.assistant;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Which uid is the known app, and which isn't. */
public final class CallerRulesTest {
    private static int checks, failed;

    private static final String CODE = "app.buddy.code";
    private static final String RELEASE = "5d9ab7ef95182d6e5350e422c1eb402ccda51df3c3f3cc416ec4eb55d1fc9e00";
    private static final String STORE = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String OTHER = "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff";
    private static final int OWN = 10_200;

    /** Android's answers, made up: the packages of a uid, and every certificate it is or was signed with. */
    private static final class Phone implements CallerRules.Packages {
        final Map<Integer, String[]> names = new HashMap<>();
        final Map<Integer, Set<String>> certificates = new HashMap<>();
        int asked;

        Phone app(int uid, String[] packages, String... sha256) {
            names.put(uid, packages);
            certificates.put(uid, new HashSet<>(Arrays.asList(sha256)));
            return this;
        }

        @Override
        public String[] of(int uid) {
            return names.get(uid);
        }

        @Override
        public boolean signed(int uid, byte[] sha256) {
            asked++;
            StringBuilder hex = new StringBuilder();
            for (byte b : sha256) hex.append(String.format("%02x", b));
            return certificates.containsKey(uid) && certificates.get(uid).contains(hex.toString());
        }
    }

    private static void check(String what, CallerRules.Caller got, String digest) {
        checks++;
        if (digest == null ? got == null : got != null && CODE.equals(got.pkg) && digest.equals(got.digest)) return;
        failed++;
        System.out.println("FAIL " + what + ": " + (got == null ? "refused" : got.pkg + " " + got.digest));
    }

    private static void check(String what, Object got, Object want) {
        checks++;
        if (want.equals(got)) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got + ", not " + want);
    }

    private static CallerRules rules(Phone p, String... digests) {
        String[] line = new String[digests.length + 1];
        line[0] = CODE;
        System.arraycopy(digests, 0, line, 1, digests.length);
        return new CallerRules(p, OWN, new String[][]{line});
    }

    private static String[] only(String... names) {
        return names;
    }

    public static void main(String[] a) {
        int code = 10_300;
        Phone p = new Phone().app(code, only(CODE), RELEASE);
        check("the known app with the release key", rules(p, STORE, RELEASE).caller(code), RELEASE);
        check("the one from the store", rules(new Phone().app(code, only(CODE), STORE), STORE, RELEASE).caller(code), STORE);
        check("a digest in capitals", rules(p, RELEASE.toUpperCase()).caller(code), RELEASE.toUpperCase());
        check("a known certificate in its signing history", rules(new Phone().app(code, only(CODE), OTHER, STORE), STORE).caller(code), STORE);
        checks++;
        if (rules(p, RELEASE).caller(code).uid != code) {
            failed++;
            System.out.println("FAIL the caller's uid");
        }

        Phone q = new Phone().app(10_301, only("app.buddy.stranger"), RELEASE);
        check("an unknown package, even with the right certificate", rules(q, RELEASE).caller(10_301), null);
        check("the known package with another certificate", rules(new Phone().app(code, only(CODE), OTHER), STORE, RELEASE).caller(code), null);
        check("a uid with two packages, the known one first", rules(new Phone().app(code, only(CODE, "x.y"), RELEASE), RELEASE).caller(code), null);
        check("and the known one last", rules(new Phone().app(code, only("x.y", CODE), RELEASE), RELEASE).caller(code), null);
        check("a uid without a package (an isolated process)", rules(p, RELEASE).caller(99_001), null);
        check("a uid with an empty list of packages", rules(new Phone().app(20_300, only(), RELEASE), RELEASE).caller(20_300), null);
        check("the same app of another user", rules(new Phone().app(1_000_000 + code, only(CODE), RELEASE), RELEASE).caller(1_000_000 + code), null);
        check("Buddy MCP's own uid", rules(new Phone().app(OWN, only(CODE), RELEASE), RELEASE).caller(OWN), null);
        check("no uid", rules(new Phone().app(-1, only(CODE), RELEASE), RELEASE).caller(-1), null);

        Phone none = new Phone().app(code, only(CODE), "", RELEASE);
        check("an empty digest", rules(none, "").caller(code), null);
        check("no digest at all", rules(none).caller(code), null);
        check("a digest cut short", rules(none, RELEASE.substring(2)).caller(code), null);
        check("a digest that is no hex", rules(none, "zz" + RELEASE.substring(2)).caller(code), null);
        check("null for a digest", rules(none, (String) null).caller(code), null);
        checks++;
        if (none.asked != 0) {
            failed++;
            System.out.println("FAIL Android was asked about a digest that can't match");
        }
        check("an empty digest beside a real one", rules(none, "", RELEASE).caller(code), RELEASE);

        // a digest that was kept: does it still stand for the app?
        CallerRules.Caller both = rules(new Phone().app(code, only(CODE), RELEASE, STORE), STORE, RELEASE).caller(code);
        CallerRules now = rules(new Phone().app(code, only(CODE), RELEASE, STORE, OTHER), STORE, RELEASE);
        check("the digest it was known by", now.stands(both, STORE), true);
        check("the other one of its history", now.stands(both, RELEASE), true);
        check("one of its history that isn't on the list", now.stands(both, OTHER), false);
        check("though Android says that it had it", now.signed(both, OTHER), true);
        check("one on the list that it never had", rules(p, STORE, RELEASE).stands(rules(p, RELEASE).caller(code), STORE), false);
        check("an empty one on the list", rules(p, "", RELEASE).stands(rules(p, RELEASE).caller(code), ""), false);
        check("a digest in short", CallerRules.brief(RELEASE), "5D9A B7EF 9518 2D6E");

        System.out.println("caller rules: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
