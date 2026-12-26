package app.buddy.assistant;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Whether "Can't reach <service>" may add that the VPN is off (#156). It states a fact, and only where it is likely the
 * reason: there is a network, no VPN is on, and the server is on Tailscale or was last reached through a VPN. The relay
 * finds out and tells it here before it tells the chat; WorkLine picks the text.
 */
final class VpnHint {
    /** The services the line says it of now, by name (as the chat's line knows them). */
    private static final Set<String> OFF = ConcurrentHashMap.newKeySet();

    private VpnHint() {
    }

    /** An address only Tailscale leads to: 100.64.0.0/10, or a device's name under ts.net. */
    static boolean tailscale(String host) {
        String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
        if (h.endsWith(".ts.net")) return true;
        if (!h.matches("100\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}")) return false;
        int b = Integer.parseInt(h.split("\\.")[1]);
        return b >= 64 && b <= 127;
    }

    /** throughVpn: the host the service was last reached at through a VPN, or null when it was reached without one. */
    static boolean says(boolean network, boolean vpn, String host, String throughVpn) {
        return network && !vpn && host != null && (tailscale(host) || host.equalsIgnoreCase(throughVpn));
    }

    /** A request couldn't connect to the service. */
    static void failed(String service, boolean vpnOff) {
        if (vpnOff) OFF.add(service);
        else OFF.remove(service);
    }

    static void reached(String service) {
        OFF.remove(service);
    }

    static boolean off(String service) {
        return OFF.contains(service);
    }
}
