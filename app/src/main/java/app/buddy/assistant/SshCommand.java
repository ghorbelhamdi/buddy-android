package app.buddy.assistant;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Termux command that lets Termux into Buddy's Linux (SshServer), as plain text: tools/ssh-command-test.sh runs it
 * with a stand-in ssh and curl.
 */
final class SshCommand {
    private static final Pattern HOST_KEY = Pattern.compile("(ssh-ed25519 [A-Za-z0-9+/]+={0,3})(?:\\s.*)?", Pattern.DOTALL);

    private SshCommand() {
    }

    /** The key in the server's ssh_host_ed25519_key.pub, without its comment; null when there is none. */
    static String hostKey(String pub) {
        Matcher m = HOST_KEY.matcher(pub == null ? "" : pub);
        return m.matches() ? m.group(1) : null;
    }

    /**
     * Sends Termux's key with the one-time code, then sets up `ssh <host>`: each Buddy app's Linux has a name of its own
     * in Termux's ssh config (Edition.SSH_HOST), with that app's port, so setting up one never takes over the name of
     * another installed beside it. The server's own key comes with the command: whatever else may answer on the port,
     * Termux signs in to Buddy's Linux only.
     */
    static String of(String code, int buddyPort, String host, int port, String hostKey) {
        String at = "[127.0.0.1]:" + port;
        return "{ command -v ssh && command -v curl; } >/dev/null || pkg install -y openssh curl;"
                + " mkdir -p ~/.ssh && { [ -f ~/.ssh/id_ed25519 ] || ssh-keygen -q -t ed25519 -N '' -f ~/.ssh/id_ed25519; }"
                + " && curl -sS --fail-with-body -H 'Authorization: Bearer " + code + "' --data-binary @$HOME/.ssh/id_ed25519.pub"
                + " http://127.0.0.1:" + buddyPort + "/ssh-key"
                + " && { grep -qx 'Host " + host + "' ~/.ssh/config 2>/dev/null"
                + " || printf '\\nHost " + host + "\\n  HostName 127.0.0.1\\n  Port " + port + "\\n  User root\\n' >> ~/.ssh/config; }"
                // (an earlier key goes: Buddy's Linux was installed anew)
                + " && { ssh-keygen -f ~/.ssh/known_hosts -R '" + at + "' >/dev/null 2>&1; echo '" + at + " " + hostKey + "' >> ~/.ssh/known_hosts; }"
                + " && ssh -o StrictHostKeyChecking=yes " + host + " true";
    }
}
