package app.buddy.assistant;

/** Run by tools/vpnhint-test.sh. */
public final class VpnHintTest {
    private static int checks, failed;

    private static void eq(String what, boolean want, boolean got) {
        checks++;
        if (want == got) return;
        failed++;
        System.out.println("FAIL " + what + ": want " + want);
    }

    public static void main(String[] a) {
        for (String h : new String[]{"100.64.0.1", "100.100.1.2", "100.127.255.254", "pc.tail1234.ts.net", "PC.Tail1234.TS.net"})
            eq("Tailscale's: " + h, true, VpnHint.tailscale(h));
        for (String h : new String[]{"100.63.0.1", "100.128.0.1", "10.0.0.5", "192.168.1.20", "ts.net", "myts.net",
                "pc.ts.net.example.com", "100.64.0.1.example.com", "100.99999999999.1.1", "", null})
            eq("not Tailscale's: " + h, false, VpnHint.tailscale(h));

        // network, no VPN
        eq("Tailscale address", true, VpnHint.says(true, false, "100.101.102.103", null));
        eq("Tailscale name", true, VpnHint.says(true, false, "pc.tail1234.ts.net", null));
        eq("home address", false, VpnHint.says(true, false, "192.168.1.20", null));
        eq("home address, last through a VPN", true, VpnHint.says(true, false, "192.168.1.20", "192.168.1.20"));
        eq("public address", false, VpnHint.says(true, false, "api.example.com", null));
        eq("public address, last through a VPN", true, VpnHint.says(true, false, "api.example.com", "API.example.com"));
        eq("the service has another address since", false, VpnHint.says(true, false, "api.example.com", "10.0.0.5"));
        eq("no host", false, VpnHint.says(true, false, null, null));
        // a VPN is on, or there is no network at all
        eq("VPN on", false, VpnHint.says(true, true, "100.101.102.103", "100.101.102.103"));
        eq("no network", false, VpnHint.says(false, false, "100.101.102.103", "100.101.102.103"));

        eq("nothing said yet", false, VpnHint.off("PC"));
        VpnHint.failed("PC", true);
        eq("said", true, VpnHint.off("PC"));
        eq("of that service only", false, VpnHint.off("Other"));
        VpnHint.failed("PC", false);
        eq("failed again, with the VPN on", false, VpnHint.off("PC"));
        VpnHint.failed("PC", true);
        VpnHint.reached("PC");
        eq("reached", false, VpnHint.off("PC"));

        System.out.println(failed == 0 ? "OK (" + checks + " checks)" : failed + " of " + checks + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
