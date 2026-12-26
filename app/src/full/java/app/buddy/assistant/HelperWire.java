package app.buddy.assistant;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * What Buddy and its background helper (Shell) say to each other on 127.0.0.1. Both have the key the helper fetched at
 * its start (HelperKeys); it is never sent, both only prove that they know it. One request per connection:
 *   Buddy:  "BUDDY2 nonce", and an empty line
 *   helper: "BUDDY2 nonce proof"                 Buddy goes on only if that is right
 *   Buddy:  "proof command"                      the helper does it only if that is right
 *   helper: "proof OK …" or "proof ERR …", and for some commands the bytes it announced
 * A proof is HMAC-SHA256(key, who and what | both nonces | what is said), so none fits another connection, another
 * command or the other side. The empty line is for a helper of Buddy 3.0 and older: it takes the two lines for a wrong
 * token and a command, and answers "ERR no" at once.
 *
 * Plain Java with nothing of Android in it: tools/helper-wire-test.sh runs both ends on a computer.
 */
final class HelperWire {
    private static final String HELLO = "BUDDY2 ";
    private static final int NONCE = 32, PROOF = 64, LINE = 65536 + PROOF + 1;

    private HelperWire() {
    }

    /** Whoever listens there didn't prove that it is this Buddy's helper: an older one, or something else. */
    static final class Stranger extends IOException {
        Stranger() {
            super("no answer");
        }
    }

    /** A fresh random value of that many bytes, in hex. */
    static String random(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        return hex(b);
    }

    // ------------------------------------------------------------------ Buddy's side

    /** Sent and proved, not answered yet: what the answer is checked with. */
    static final class Asked {
        private final InputStream in;
        private final String key, nonces;

        private Asked(InputStream in, String key, String nonces) {
            this.in = in;
            this.key = key;
            this.nonces = nonces;
        }

        /** What came after "OK ", or the bytes it announced where the command is one that has them. */
        byte[] answer(boolean bytes) throws IOException {
            byte[] line = line(in);
            if (line == null || line.length <= PROOF) throw new IOException("no answer");
            String proof = new String(line, 0, PROOF, StandardCharsets.UTF_8);
            byte[] said = java.util.Arrays.copyOfRange(line, PROOF + 1, line.length);
            String text = new String(said, StandardCharsets.UTF_8);
            byte[] body = new byte[0];
            if (bytes && text.startsWith("OK ")) {
                try {
                    body = new byte[Integer.parseInt(text.substring(3).trim())];
                } catch (NumberFormatException | NegativeArraySizeException e) {
                    throw new IOException("no answer");
                }
                for (int at = 0, r; at < body.length; at += r) {
                    r = in.read(body, at, body.length - at);
                    if (r < 0) throw new IOException("cut off");
                }
            }
            if (!same(proof, proof(key, "answer", nonces, said, body))) throw new Stranger();
            if (!text.startsWith("OK")) throw new IOException(text.startsWith("ERR ") ? text.substring(4) : "no answer");
            return bytes ? body : text.length() > 3 ? text.substring(3).getBytes(StandardCharsets.UTF_8) : new byte[0];
        }
    }

    /** Asks for one command. The command goes out only once the other end has proved that it knows the key. */
    static Asked ask(InputStream in, OutputStream out, String key, String command) throws IOException {
        String mine = random(NONCE / 2);
        out.write((HELLO + mine + "\n\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        byte[] line = line(in);
        String[] a = line == null ? new String[0] : new String(line, StandardCharsets.UTF_8).split(" ", -1);
        if (a.length != 3 || !HELLO.trim().equals(a[0]) || !nonce(a[1])) throw new Stranger();
        String nonces = mine + a[1];
        if (!same(a[2], proof(key, "helper", nonces))) throw new Stranger();
        int end = command.indexOf('\n'); // (a command is one line)
        byte[] cmd = (end < 0 ? command : command.substring(0, end)).getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write((proof(key, "buddy", nonces, cmd) + " ").getBytes(StandardCharsets.UTF_8));
        b.write(cmd);
        b.write('\n');
        out.write(b.toByteArray());
        out.flush();
        return new Asked(in, key, nonces);
    }

    // ------------------------------------------------------------------ the helper's side

    /** A command that came from this Buddy, and the way back. */
    static final class Request {
        final String command;
        private final OutputStream out;
        private final String key, nonces;

        private Request(String command, OutputStream out, String key, String nonces) {
            this.command = command;
            this.out = out;
            this.key = key;
            this.nonces = nonces;
        }

        void answer(String line, byte[] body) throws IOException {
            byte[] said = line.getBytes(StandardCharsets.UTF_8);
            if (body == null) body = new byte[0];
            out.write((proof(key, "answer", nonces, said, body) + " ").getBytes(StandardCharsets.UTF_8));
            out.write(said);
            out.write('\n');
            out.write(body);
            out.flush();
        }
    }

    /** The command on this connection, or null when it isn't this Buddy's (it has been told no). */
    static Request take(InputStream in, OutputStream out, String key) throws IOException {
        byte[] hello = line(in), empty = line(in);
        String h = hello == null ? "" : new String(hello, StandardCharsets.UTF_8);
        if (empty == null || empty.length > 0 || !h.startsWith(HELLO) || !nonce(h.substring(HELLO.length()))) return no(out);
        String mine = random(NONCE / 2), nonces = h.substring(HELLO.length()) + mine;
        out.write((HELLO + mine + " " + proof(key, "helper", nonces) + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        byte[] line = line(in);
        if (line == null || line.length <= PROOF) return no(out);
        byte[] cmd = java.util.Arrays.copyOfRange(line, PROOF + 1, line.length);
        if (!same(new String(line, 0, PROOF, StandardCharsets.UTF_8), proof(key, "buddy", nonces, cmd))) return no(out);
        return new Request(new String(cmd, StandardCharsets.UTF_8), out, key, nonces);
    }

    private static Request no(OutputStream out) throws IOException {
        out.write("ERR no\n".getBytes(StandardCharsets.UTF_8));
        out.flush();
        return null;
    }

    // ------------------------------------------------------------------ both

    private static String proof(String key, String what, String nonces, byte[]... said) throws IOException {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            m.update((what + "\n" + nonces + "\n").getBytes(StandardCharsets.UTF_8));
            for (byte[] s : said) {
                m.update((s.length + "\n").getBytes(StandardCharsets.UTF_8));
                m.update(s);
            }
            return hex(m.doFinal());
        } catch (GeneralSecurityException | IllegalArgumentException e) { // (an empty key)
            throw new IOException(e);
        }
    }

    private static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean nonce(String s) {
        return s.matches("[0-9a-f]{" + NONCE + "}");
    }

    private static String hex(byte[] b) {
        StringBuilder t = new StringBuilder();
        for (byte x : b) t.append(String.format("%02x", x));
        return t.toString();
    }

    /** One line without its end, or null when there is none or it is too long. */
    private static byte[] line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) >= 0; ) {
            if (c == '\n') return b.toByteArray();
            if (b.size() > LINE) return null;
            b.write(c);
        }
        return b.size() == 0 ? null : b.toByteArray();
    }
}
