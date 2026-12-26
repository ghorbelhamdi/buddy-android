package app.buddy.assistant;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Both ends of HelperWire over a socket, and others in the place of either. Run by tools/helper-wire-test.sh. */
public final class HelperWireTest {
    private static final String KEY = HelperWire.random(32), OTHER = HelperWire.random(32);
    private static int checks, failed;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(want).equals(String.valueOf(got))) return;
        failed++;
        System.out.println("FAIL " + what + "\n  got  " + got + "\n  want " + want);
    }

    private interface End {
        void serve(InputStream in, OutputStream out) throws Exception;
    }

    /** All that reached the other end. */
    private static final ByteArrayOutputStream heard = new ByteArrayOutputStream();

    private static String ask(End end, String command, boolean bytes) throws Exception {
        heard.reset();
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")); Socket c = new Socket("127.0.0.1", ss.getLocalPort())) {
            Thread t = new Thread(() -> {
                try (Socket s = ss.accept()) {
                    InputStream in = s.getInputStream();
                    end.serve(new InputStream() {
                        @Override
                        public int read() throws IOException {
                            int b = in.read();
                            if (b >= 0) heard.write(b);
                            return b;
                        }
                    }, s.getOutputStream());
                } catch (Exception ignored) {
                }
            });
            t.start();
            c.setSoTimeout(5000);
            try {
                return "=" + new String(HelperWire.ask(c.getInputStream(), c.getOutputStream(), KEY, command).answer(bytes), StandardCharsets.UTF_8);
            } catch (HelperWire.Stranger e) {
                return "stranger";
            } catch (IOException e) {
                return "error " + e.getMessage();
            } finally {
                c.close();
                t.join();
            }
        }
    }

    private static End helper(String key) {
        return (in, out) -> {
            HelperWire.Request r = HelperWire.take(in, out, key);
            if (r == null) return;
            byte[] body = r.command.startsWith("exec") ? r.command.toUpperCase().getBytes(StandardCharsets.UTF_8) : null;
            if ("bad".equals(r.command)) r.answer("ERR not today", null);
            else r.answer("OK " + (body == null ? "did " + r.command : body.length), body);
        };
    }

    /** A helper of Buddy 3.0: a token, then a command. */
    private static final End OLD = (in, out) -> {
        String token = line(in), cmd = line(in);
        out.write(("the token".equals(token) ? "OK did " + cmd + "\n" : "ERR no\n").getBytes(StandardCharsets.UTF_8));
    };

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c; (c = in.read()) >= 0 && c != '\n'; ) b.append((char) c);
        return b.toString();
    }

    /** The real helper with what it says changed on the way. */
    private static End changed(java.util.function.UnaryOperator<String> change) {
        return (in, out) -> {
            ByteArrayOutputStream said = new ByteArrayOutputStream();
            helper(KEY).serve(in, new OutputStream() {
                @Override
                public void write(int b) {
                    said.write(b);
                }

                @Override
                public void flush() throws IOException {
                    out.write(change.apply(said.toString("ISO-8859-1")).getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                    said.reset();
                }
            });
        };
    }

    /** What the helper says to somebody's lines, sent as they are; hello: "$" stands for the nonce it answered with. */
    private static String raw(String... lines) throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")); Socket c = new Socket("127.0.0.1", ss.getLocalPort())) {
            boolean[] done = {false};
            Thread t = new Thread(() -> {
                try (Socket s = ss.accept()) {
                    done[0] = HelperWire.take(s.getInputStream(), s.getOutputStream(), KEY) != null;
                } catch (Exception ignored) {
                }
            });
            t.start();
            c.setSoTimeout(5000);
            String last = "";
            for (String l : lines) {
                c.getOutputStream().write(l.getBytes(StandardCharsets.UTF_8));
                last = line(c.getInputStream());
            }
            c.shutdownOutput();
            t.join();
            return last.replaceAll("[0-9a-f]{32,}", "x") + (done[0] ? " DONE" : "");
        }
    }

    public static void main(String[] a) throws Exception {
        check("a command and its answer", ask(helper(KEY), "ping", false), "=did ping");
        check("one with bytes", ask(helper(KEY), "exec\t5\tabc", true), "=EXEC\t5\tABC");
        check("letters of any language", ask(helper(KEY), "text\tc\tمرحبا é 😀", false), "=did text\tc\tمرحبا é 😀");
        check("why it wasn't done", ask(helper(KEY), "bad", false), "error not today");
        check("only the first line is the command", ask(helper(KEY), "a\nquit", false), "=did a");
        char[] big = new char[65000];
        Arrays.fill(big, 'x');
        check("a long command", ask(helper(KEY), new String(big), false), "=did " + new String(big));

        check("somebody without the key isn't the helper", ask(helper(OTHER), "exec\t5\tsecret", true), "stranger");
        check("and hears neither the key nor the command", heard.toString("UTF-8").contains(KEY) || heard.toString("UTF-8").contains("exec"), false);
        check("one that says yes to everything", ask((in, out) -> {
            line(in);
            out.write("OK 16 1\n".getBytes(StandardCharsets.UTF_8));
        }, "ping", false), "stranger");
        check("Buddy's own words sent back prove nothing", ask((in, out) -> {
            String hello = line(in);
            out.write((hello + " " + hello.substring(7) + hello.substring(7) + "\n").getBytes(StandardCharsets.UTF_8));
        }, "ping", false), "stranger");
        check("an answer that was changed", ask(changed(s -> s.replace("did", "DID")), "ping", false), "stranger");
        check("its bytes too", ask(changed(s -> s.replace("ABC", "ABD")), "exec\t5\tabc", true), "stranger");
        check("an older helper says no at once", ask(OLD, "ping", false), "stranger");

        String n = HelperWire.random(16), p = HelperWire.random(32);
        check("a command without the key isn't done", raw("BUDDY2 " + n + "\n\n", p + " exec\t5\tabc\n"), "ERR no");
        check("nor the old way", raw("the token\nexec\t5\tabc\n"), "ERR no");
        check("nor with an empty hello", raw("\n\n"), "ERR no");

        // all that was sent on one connection, sent again on another
        ask(helper(KEY), "ping", false);
        String[] sent = heard.toString("UTF-8").split("\n");
        check("nor with an earlier connection's proof", raw(sent[0] + "\n\n", sent[2] + "\n"), "ERR no");
        System.out.println("helper wire: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
