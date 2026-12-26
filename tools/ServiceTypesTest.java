package app.buddy.assistant;

/** Run by tools/service-types-test.sh. */
public final class ServiceTypesTest {
    private static final int SPECIAL = 1 << 30, MIC = 1 << 7, DEVICE = 1 << 4;
    private static int failed;

    private static void check(String what, int got, int want) {
        if (got == want) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got + ", not " + want);
    }

    public static void main(String[] args) {
        for (int sdk = 30; sdk <= 37; sdk++) {
            boolean typed = sdk >= 34;
            String on = " on API " + sdk;
            check("nothing yet" + on, ServiceTypes.of(false, false, false, sdk), SPECIAL);
            check("work" + on, ServiceTypes.of(false, true, false, sdk), SPECIAL);
            check("a call" + on, ServiceTypes.of(false, true, true, sdk), SPECIAL | MIC);
            check("a watch" + on, ServiceTypes.of(true, false, false, sdk), typed ? DEVICE : SPECIAL);
            check("a watch and work" + on, ServiceTypes.of(true, true, false, sdk), typed ? DEVICE | SPECIAL : SPECIAL);
            check("a watch and a call" + on, ServiceTypes.of(true, true, true, sdk), typed ? DEVICE | SPECIAL | MIC : SPECIAL | MIC);
            for (int i = 0; i < 8; i++) { // every refusal ends at the special use, and then at nothing
                int t = ServiceTypes.of((i & 1) != 0, (i & 2) != 0, (i & 4) != 0, sdk), last = 0;
                for (int tries = 0; t != 0; t = ServiceTypes.less(t)) {
                    last = t;
                    if (++tries > 3) {
                        check("tries" + on, tries, 3);
                        break;
                    }
                }
                check("the last try" + on, last, SPECIAL);
            }
        }
        check("a call that is refused with a watch", ServiceTypes.less(DEVICE | SPECIAL | MIC), DEVICE | SPECIAL);
        check("a watch that is refused", ServiceTypes.less(DEVICE), SPECIAL);
        if (failed > 0) System.exit(1);
        System.out.println("service types: ok");
    }
}
