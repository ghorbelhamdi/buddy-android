package app.buddy.assistant;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;

/** A watch and a phone that only have two pipes between them (WatchWire), and somebody at the pipes. */
public final class WatchWireTest {
    private static int checks, failed;

    private static synchronized void check(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(want).equals(String.valueOf(got))) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got + ", not " + want);
    }

    /** One direction of a connection, with somebody at it who can change a byte, keep a copy, or cut it off. */
    private static final class Pipe {
        private byte[] waiting = new byte[0];
        private boolean over, broken;
        /** Everything written, as the other side gets it. */
        private final ByteArrayOutputStream copy = new ByteArrayOutputStream();
        /** The byte that is changed on the way, by its place from the start; -1 for none. */
        int flip = -1, mask = 1;
        /** Held back: written, but not passed on. */
        boolean hold;
        int read;

        final OutputStream out = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                write(new byte[]{(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] b, int from, int length) throws IOException {
                put(Arrays.copyOfRange(b, from, from + length));
            }
        };
        final InputStream in = new InputStream() {
            @Override
            public int read() throws IOException {
                byte[] b = new byte[1];
                return read(b, 0, 1) < 0 ? -1 : b[0] & 0xFF;
            }

            @Override
            public int read(byte[] b, int from, int length) throws IOException {
                return take(b, from, length);
            }
        };

        private synchronized void put(byte[] b) throws IOException {
            if (over) throw new IOException("bt socket closed");
            int at = flip - copy.size();
            if (at >= 0 && at < b.length) b[at] ^= (byte) mask;
            copy.write(b, 0, b.length);
            if (!hold) pass(b);
        }

        /** Hands these bytes to the reader, whoever they are from. */
        synchronized void pass(byte[] b) {
            waiting = join(waiting, b);
            notifyAll();
        }

        private synchronized int take(byte[] b, int from, int length) throws IOException {
            while (waiting.length == 0 && !over) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
            }
            if (waiting.length == 0) {
                if (broken) throw new IOException("bt socket closed, read return: -1");
                return -1;
            }
            // in pieces, as Bluetooth hands them over
            int n = Math.min(Math.min(length, waiting.length), 7);
            System.arraycopy(waiting, 0, b, from, n);
            waiting = Arrays.copyOfRange(waiting, n, waiting.length);
            read += n;
            return n;
        }

        /** The end, as newer versions of Android report it (-1) or as the older ones do (an IOException). */
        synchronized void end(boolean asException) {
            if (!over) broken = asException;
            over = true;
            notifyAll();
        }

        synchronized byte[] all() {
            return copy.toByteArray();
        }
    }

    /** A connection: what the watch says and what the phone says. */
    private static final class Wires {
        final Pipe toPhone = new Pipe(), toWatch = new Pipe();

        void close() {
            toPhone.end(true);
            toWatch.end(true);
        }
    }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (byte[] p : parts) all.write(p, 0, p.length);
        return all.toByteArray();
    }

    private static byte[] sha(byte[]... parts) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(join(parts));
    }

    private static byte[] random(int length) {
        byte[] b = new byte[length];
        new java.util.Random().nextBytes(b);
        return b;
    }

    private interface Work {
        void run() throws Exception;
    }

    /** Why a piece of work ended: "ok", "refused 0", "gone" for a connection that ended, or what else went wrong. */
    private static String outcome(Work w) {
        try {
            w.run();
            return "ok";
        } catch (WatchWire.Refused e) {
            return "refused " + (e.why == WatchWire.WRONG ? "wrong" : e.why == WatchWire.UNKNOWN ? "unknown" : e.why == WatchWire.NO_WINDOW
                    ? "no window" : e.why == WatchWire.VERSION ? "version" : e.why == WatchWire.DENIED ? "denied"
                    : e.why == WatchWire.ADDRESS ? "address" : "" + e.why);
        } catch (WatchWire.TooBig e) {
            return "too big";
        } catch (IOException e) {
            return "gone";
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    /** One end at work on a thread of its own. It hangs up when it is done unless it got a link. */
    private static final class End extends Thread {
        private final Wires wires;
        private final Work work;
        volatile String outcome = "running";

        End(Wires wires, Work work) {
            this.wires = wires;
            this.work = work;
            setDaemon(true);
            start();
        }

        @Override
        public void run() {
            outcome = WatchWireTest.outcome(work);
            if (!"ok".equals(outcome)) wires.close();
        }

        String result() throws InterruptedException {
            join(20_000);
            return outcome;
        }
    }

    /** A pairing with two people at the screens, or one who says yes to everything. */
    private static final class Pairing {
        final Wires wires = new Wires();
        volatile String watchCode, phoneCode, name, watch, phone;
        volatile WatchWire.Link watchLink, phoneLink;
        volatile byte[] watchKey, phoneKey;

        /** compares: the user looks at the two codes and says no when they differ. */
        Pairing run(String called, boolean compares) throws Exception {
            CountDownLatch codes = new CountDownLatch(2);
            End w = new End(wires, () -> {
                try {
                    WatchWire.WatchPairing p = WatchWire.pair(wires.toWatch.in, wires.toPhone.out, called);
                    watchCode = p.code;
                    codes.countDown();
                    p.phoneSaidYes();
                    codes.await();
                    if (compares && !p.code.equals(phoneCode)) throw new IOException("the user tapped Cancel");
                    watchLink = p.finish();
                    watchKey = p.key;
                } finally {
                    codes.countDown();
                }
            });
            End p = new End(wires, () -> {
                WatchWire.PhonePairing pairing;
                try {
                    WatchWire.Caller c = WatchWire.meet(wires.toPhone.in, wires.toWatch.out);
                    if (!c.pairs) throw new IOException("not a pairing");
                    pairing = c.pair();
                    name = pairing.name;
                    phoneCode = pairing.code;
                } finally {
                    codes.countDown();
                }
                Thread owner = new Thread(() -> outcome(() -> {
                    codes.await();
                    if (compares && !pairing.code.equals(watchCode)) pairing.deny();
                    else pairing.approve();
                }));
                owner.start();
                WatchWire.Proven proven = pairing.proven();
                phoneKey = pairing.key;
                phoneLink = proven.accept();
            });
            watch = w.result();
            phone = p.result();
            return this;
        }
    }

    /** A watch that was added earlier says hello, and the phone answers with the key it has for it. */
    private static final class Hello {
        final Wires wires = new Wires();
        final byte[] id = random(WatchWire.ID), key = random(WatchWire.KEY);
        volatile String watch, phone;
        volatile WatchWire.Link watchLink, phoneLink;

        Hello run(byte[] phonesKey) throws Exception {
            End w = new End(wires, () -> watchLink = WatchWire.hello(wires.toWatch.in, wires.toPhone.out, id, key));
            End p = new End(wires, () -> {
                WatchWire.Caller c = WatchWire.meet(wires.toPhone.in, wires.toWatch.out);
                if (c.pairs || !Arrays.equals(c.id, id) || phonesKey == null) c.refuse(WatchWire.UNKNOWN);
                else phoneLink = c.prove(phonesKey).accept();
            });
            watch = w.result();
            phone = p.result();
            return this;
        }
    }

    private static Hello linked() throws Exception {
        Hello h = new Hello();
        h.run(h.key);
        if (h.watchLink == null || h.phoneLink == null) throw new IllegalStateException("no link: " + h.watch + ", " + h.phone);
        return h;
    }

    // ------------------------------------------------------------ pairing

    private static void pairing() throws Exception {
        Pairing p = new Pairing().run("My watch", true);
        check("pairing: the watch", p.watch, "ok");
        check("pairing: the phone", p.phone, "ok");
        check("pairing: the same code", p.watchCode, p.phoneCode);
        check("pairing: six digits", p.watchCode.matches("[0-9]{6}"), true);
        check("pairing: the same key", Arrays.equals(p.watchKey, p.phoneKey) && p.watchKey.length == WatchWire.KEY, true);
        check("pairing: the same id", Arrays.equals(p.watchLink.id, p.phoneLink.id) && p.watchLink.id.length == WatchWire.ID, true);
        check("pairing: the name", p.name, "My watch");
        // the bytes themselves: how many there are of each message, and the code from all of them up to the watch's key
        byte[] w = p.wires.toPhone.all(), f = p.wires.toWatch.all();
        check("pairing: bytes to the phone", w.length, 100 + 81 + 31 + 32);
        check("pairing: bytes to the watch", f.length, 82 + 41 + 17 + 33);
        byte[] t = sha(Arrays.copyOf(w, 100), Arrays.copyOf(f, 82), Arrays.copyOfRange(w, 100, 181));
        BigInteger n = new BigInteger(1, Arrays.copyOf(sha("buddy-watch code".getBytes("US-ASCII"), t), 8));
        check("pairing: the code is what the bytes say", p.watchCode, String.format("%06d", n.mod(BigInteger.valueOf(1_000_000)).intValue()));
        String said = new String(join(w, f), StandardCharsets.ISO_8859_1);
        check("pairing: the key isn't sent", said.contains(new String(p.watchKey, StandardCharsets.ISO_8859_1)), false);
        talk("pairing: frames after it", p.watchLink, p.phoneLink);
        // the key works for the next connection
        Hello h = new Hello();
        System.arraycopy(p.watchLink.id, 0, h.id, 0, WatchWire.ID);
        System.arraycopy(p.watchKey, 0, h.key, 0, WatchWire.KEY);
        check("pairing: the next hello", h.run(p.phoneKey).watch + ", " + h.phone, "ok, ok");

        Pairing q = new Pairing().run("My watch", true);
        check("pairing: another key each time", Arrays.equals(p.watchKey, q.watchKey), false);

        check("name: signs that aren't shown", new Pairing().run(" Sami's <b>\u202Ewatch</b>\n\u0007(2) ", true).name, "Samis bwatchb2");
        check("name: other letters", new Pairing().run("Montre d\u2019\u00C9lo\u00EFse 2", true).name, "Montre d\u00C9lo\u00EFse 2");
        check("name: at most 40 characters", new Pairing().run(new String(new char[90]).replace('\0', 'x'), true).name.length(), 40);
        // 60 bytes are 20 of these characters, and none is cut in half
        check("name: cut between characters", new Pairing().run("a" + new String(new char[30]).replace('\0', '\u6642'), true).name,
                "a" + new String(new char[19]).replace('\0', '\u6642'));
        check("name: none", new Pairing().run(null, true).name, "");
        check("name: none that can be shown", new Pairing().run("\uD83D\uDE00\uD83D\uDE00", true).name, "");
    }

    /** Every byte of the pairing, changed on its way: never a link, whatever the people say, and two codes if any. */
    private static void changedPairing() throws Exception {
        int to = 100 + 81 + 31 + 32, from = 82 + 41 + 17 + 33;
        for (int i = 0; i < to + from; i++) {
            boolean toPhone = i < to;
            int at = toPhone ? i : i - to;
            for (boolean compares : new boolean[]{false, true}) {
                Pairing p = new Pairing();
                Pipe pipe = toPhone ? p.wires.toPhone : p.wires.toWatch;
                pipe.flip = at;
                pipe.mask = compares ? 1 : 0x80;
                p.run("My watch", compares);
                String what = "pairing with byte " + at + " to the " + (toPhone ? "phone" : "watch") + " changed: ";
                check(what + "the watch has a link", p.watchLink != null, false);
                // (the phone's last message is its own proof: it can't know that the watch got another one)
                if (toPhone || at < from - 33) check(what + "the phone has a link", p.phoneLink != null, false);
                if (at < (toPhone ? 181 : 82) && p.watchCode != null && p.phoneCode != null) {
                    check(what + "the codes are the same", p.watchCode.equals(p.phoneCode), false);
                }
                if (toPhone && at >= 7 && at < 39) check(what + "the phone shows a code", p.phoneCode, null);
            }
        }
    }

    private static void answers() throws Exception {
        // the owner says no
        Wires a = new Wires();
        End watch = new End(a, () -> WatchWire.pair(a.toWatch.in, a.toPhone.out, "w").phoneSaidYes());
        WatchWire.PhonePairing p = WatchWire.meet(a.toPhone.in, a.toWatch.out).pair();
        p.deny();
        check("no on the phone: the phone", outcome(p::proven), "gone");
        check("no on the phone: the watch", watch.result(), "refused denied");
        int sent = a.toWatch.all().length;
        p.approve();
        check("a yes after the no does nothing", a.toWatch.all().length, sent);

        // the watch gives up before anybody has said anything
        Wires b = new Wires();
        End gives = new End(b, () -> {
            WatchWire.pair(b.toWatch.in, b.toPhone.out, "w");
            throw new IOException("Cancel");
        });
        WatchWire.PhonePairing q = WatchWire.meet(b.toPhone.in, b.toWatch.out).pair();
        check("Cancel on the watch: the phone hears it", outcome(q::proven), "gone");
        check("Cancel on the watch", gives.result(), "gone");

        // a yes on the phone alone: the watch proves nothing without the tap on it
        Wires c = new Wires();
        WatchWire.WatchPairing[] its = new WatchWire.WatchPairing[1];
        End waits = new End(c, () -> {
            its[0] = WatchWire.pair(c.toWatch.in, c.toPhone.out, "w");
            check("a proof before the phone's yes", outcome(its[0]::finish), "IllegalStateException");
            its[0].phoneSaidYes();
        });
        WatchWire.PhonePairing r = WatchWire.meet(c.toPhone.in, c.toWatch.out).pair();
        r.approve();
        check("yes on the phone alone", waits.result(), "ok");
        check("yes on the phone alone: nothing came from the watch", c.toPhone.all().length, 181);
        c.close();
        check("yes on the phone alone: the phone doesn't add it", outcome(r::proven), "gone");

        // the phone hasn't said yes, and the other side has the id and the key all the same
        Wires d = new Wires();
        new End(d, () -> WatchWire.pair(d.toWatch.in, d.toPhone.out, "w"));
        WatchWire.PhonePairing s = WatchWire.meet(d.toPhone.in, d.toWatch.out).pair();
        new End(d, () -> WatchWire.hello(d.toWatch.in, d.toPhone.out, s.id, s.key));
        check("a proof without the owner's yes", outcome(s::proven), "refused wrong");
        d.close();
    }

    /** What a pairing has to refuse in the other side's key, and that the watch can't change its key once it was named. */
    private static void points() throws Exception {
        BigInteger prime = new BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16);
        BigInteger gx = new BigInteger("6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296", 16);
        BigInteger gy = new BigInteger("4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5", 16);
        byte[] good = point(4, gx, gy);
        byte[][] bad = {point(4, BigInteger.ONE, BigInteger.ONE), point(4, BigInteger.ZERO, BigInteger.ZERO), point(4, gx, gy.add(BigInteger.ONE)),
                point(4, gx, gy.add(prime).mod(BigInteger.ONE.shiftLeft(256))), point(4, prime, gy), point(2, gx, gy), point(0, gx, gy), new byte[65],
                point(4, BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE), BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE))};
        check("a point on the curve", toPhone(good, good), "ok");
        check("a point on the curve, from the phone", toWatch(good), "ok");
        check("the point's mirror image", toPhone(point(4, gx, prime.subtract(gy)), null), "ok");
        for (int i = 0; i < bad.length; i++) {
            check("point " + i + " to the phone", toPhone(bad[i], null), "refused wrong");
            check("point " + i + " to the watch", toWatch(bad[i]), "refused wrong");
        }
        check("another point than the promised one", toPhone(good, bad[0]), "refused wrong");
        check("the mirror image of the promised one", toPhone(good, point(4, gx, prime.subtract(gy))), "refused wrong");
    }

    private static byte[] point(int form, BigInteger x, BigInteger y) {
        byte[] b = new byte[65];
        b[0] = (byte) form;
        for (int i = 0; i < 32; i++) {
            b[32 - i] = x.shiftRight(8 * i).byteValue();
            b[64 - i] = y.shiftRight(8 * i).byteValue();
        }
        return b;
    }

    /** The phone gets a promise of one point, then the other one (null: the same). */
    private static String toPhone(byte[] promised, byte[] sent) throws Exception {
        Wires w = new Wires();
        byte[] nonce = random(16);
        w.toPhone.pass(join(opening(1, 1, 2), sha(promised, nonce), new byte[61], sent == null ? promised : sent, nonce));
        return outcome(() -> WatchWire.meet(w.toPhone.in, w.toWatch.out).pair());
    }

    private static String toWatch(byte[] point) {
        Wires w = new Wires();
        w.toWatch.pass(join(new byte[]{1}, point, random(16)));
        return outcome(() -> WatchWire.pair(w.toWatch.in, w.toPhone.out, "w"));
    }

    private static byte[] opening(int low, int high, int mode) {
        return new byte[]{'B', 'W', 'C', 'H', (byte) low, (byte) high, (byte) mode};
    }

    // ------------------------------------------------------------ hello

    private static void hello() throws Exception {
        Hello h = linked();
        check("hello: bytes to the phone", h.wires.toPhone.all().length, 31 + 32);
        check("hello: bytes to the watch", h.wires.toWatch.all().length, 17 + 33);
        check("hello: the version", h.watchLink.version + ", " + h.phoneLink.version, "1, 1");
        talk("hello: frames after it", h.watchLink, h.phoneLink);

        Hello wrong = new Hello().run(random(WatchWire.KEY));
        check("another key: the phone", wrong.phone, "refused wrong");
        check("another key: the watch", wrong.watch, "gone");
        check("another key: the phone says nothing after its nonce", wrong.wires.toWatch.all().length, 17);
        Hello unknown = new Hello().run(null);
        check("an id nobody knows: the watch", unknown.watch, "refused unknown");
        check("an id nobody knows: one byte", unknown.wires.toWatch.all().length, 1);

        for (int i = 0; i < 63 + 50; i++) {
            boolean toPhone = i < 63;
            for (int mask : new int[]{1, 0x80, 0xFF}) {
                Hello c = new Hello();
                Pipe pipe = toPhone ? c.wires.toPhone : c.wires.toWatch;
                pipe.flip = toPhone ? i : i - 63;
                pipe.mask = mask;
                c.run(c.key);
                String what = "hello with byte " + pipe.flip + " to the " + (toPhone ? "phone" : "watch") + " changed: ";
                check(what + "the watch has a link", c.watchLink != null, false);
                if (toPhone || pipe.flip < 17) check(what + "the phone has a link", c.phoneLink != null, false);
            }
        }

        // somebody who has no key answers the watch with its own proof
        Wires m = new Wires();
        End watch = new End(m, () -> WatchWire.hello(m.toWatch.in, m.toPhone.out, random(8), random(32)));
        eat(m.toPhone, 31);
        m.toWatch.pass(join(new byte[]{1}, random(16)));
        m.toWatch.pass(join(new byte[]{1}, eat(m.toPhone, 32)));
        check("the watch's own proof sent back", watch.result(), "refused wrong");
        // the bytes of an earlier hello, again: the phone's nonce is another
        Wires again = new Wires();
        again.toPhone.pass(h.wires.toPhone.all());
        check("an earlier hello repeated", outcome(() -> WatchWire.meet(again.toPhone.in, again.toWatch.out).prove(h.key)), "refused wrong");

        // the phone's reasons
        check("no window", refused(true, WatchWire.NO_WINDOW), "refused no window");
        check("another address", address(), "refused address");
        check("a byte that is no reason", answered(0xF6), "refused wrong");
        check("a version nobody asked for", answered(2), "refused wrong");
        check("version 0", answered(0), "refused wrong");

        check("not a watch", meets("GET / HTTP/1.1\r\n\r\n".getBytes("US-ASCII")), "refused wrong");
        check("an opening for nothing known", meets(join(opening(1, 1, 3), new byte[24])), "refused wrong");
        check("a name longer than its place", meets(join(opening(1, 1, 2), new byte[32], new byte[]{61}, new byte[60])), "refused wrong");
        check("a name with less than no length", meets(join(opening(1, 1, 2), new byte[32], new byte[]{-1}, new byte[60])), "refused wrong");
    }

    private static byte[] eat(Pipe p, int length) throws IOException {
        byte[] b = new byte[length];
        for (int have = 0; have < length; ) {
            int n = p.in.read(b, have, length - have);
            if (n < 0) throw new EOFException();
            have += n;
        }
        return b;
    }

    /** What the watch hears when the phone refuses it at once. */
    private static String refused(boolean pairs, int why) throws Exception {
        Wires w = new Wires();
        End watch = new End(w, () -> {
            if (pairs) WatchWire.pair(w.toWatch.in, w.toPhone.out, "w");
            else WatchWire.hello(w.toWatch.in, w.toPhone.out, random(8), random(32));
        });
        WatchWire.meet(w.toPhone.in, w.toWatch.out).refuse(why);
        return watch.result();
    }

    private static String address() throws Exception {
        Wires w = new Wires();
        byte[] key = random(32);
        End watch = new End(w, () -> WatchWire.hello(w.toWatch.in, w.toPhone.out, random(8), key));
        WatchWire.meet(w.toPhone.in, w.toWatch.out).prove(key).refuse(WatchWire.ADDRESS);
        return watch.result();
    }

    private static String answered(int first) {
        Wires w = new Wires();
        w.toWatch.pass(join(new byte[]{(byte) first}, new byte[100]));
        return outcome(() -> WatchWire.hello(w.toWatch.in, w.toPhone.out, random(8), random(32)));
    }

    private static String meets(byte[] first) {
        Wires w = new Wires();
        w.toPhone.pass(first);
        w.toPhone.end(false);
        return outcome(() -> WatchWire.meet(w.toPhone.in, w.toWatch.out));
    }

    private static void versions() throws Exception {
        check("versions 1-1 and 1-1", versions(1, 1, 1, 1), "ok, ok: 1");
        check("versions 1-3 and 2-5", versions(1, 3, 2, 5), "ok, ok: 3");
        check("versions 2-5 and 1-3", versions(2, 5, 1, 3), "ok, ok: 3");
        check("an old watch", versions(1, 1, 2, 3), "refused version, refused version: none");
        check("an old phone", versions(2, 3, 1, 1), "refused version, refused version: none");
        // whoever makes both believe that the other is older is found out
        Wires w = new Wires();
        w.toPhone.flip = 5; // the newest version the watch speaks: 3 becomes 2
        byte[] id = random(8), key = random(32);
        End watch = new End(w, () -> WatchWire.hello(w.toWatch.in, w.toPhone.out, id, key, 1, 3));
        End phone = new End(w, () -> WatchWire.meet(w.toPhone.in, w.toWatch.out, 1, 3).prove(key));
        check("a watch made to look older", phone.result() + ", " + watch.result(), "refused wrong, gone");
    }

    private static String versions(int watchLow, int watchHigh, int phoneLow, int phoneHigh) throws Exception {
        Wires w = new Wires();
        byte[] id = random(8), key = random(32);
        WatchWire.Link[] link = new WatchWire.Link[1];
        End watch = new End(w, () -> link[0] = WatchWire.hello(w.toWatch.in, w.toPhone.out, id, key, watchLow, watchHigh));
        End phone = new End(w, () -> WatchWire.meet(w.toPhone.in, w.toWatch.out, phoneLow, phoneHigh).prove(key).accept());
        return watch.result() + ", " + phone.result() + ": " + (link[0] == null ? "none" : link[0].version);
    }

    /** The connection ends after any number of bytes, in either way: an IOException on both ends, at once. */
    private static void ends() throws Exception {
        Hello whole = linked();
        for (boolean asException : new boolean[]{false, true}) {
            String how = asException ? " (an exception)" : " (-1)";
            for (int i = 0; i < 63; i++) {
                Wires w = new Wires();
                w.toPhone.pass(Arrays.copyOf(whole.wires.toPhone.all(), i));
                w.toPhone.end(asException);
                check("the watch is gone after " + i + " bytes" + how,
                        outcome(() -> WatchWire.meet(w.toPhone.in, w.toWatch.out).prove(whole.key)), "gone");
            }
            for (int i = 0; i < 17; i++) {
                Wires w = new Wires();
                w.toWatch.pass(Arrays.copyOf(whole.wires.toWatch.all(), i));
                w.toWatch.end(asException);
                check("the phone is gone after " + i + " bytes" + how,
                        outcome(() -> WatchWire.hello(w.toWatch.in, w.toPhone.out, whole.id, whole.key)), "gone");
            }
            // a frame of 5 + 16 + 11 bytes, cut anywhere
            for (int i = 0; i < 32; i++) {
                Hello h = linked();
                h.wires.toPhone.hold = true;
                h.watchLink.out.json("{\"id\":1234}");
                byte[] all = h.wires.toPhone.all(), frame = Arrays.copyOfRange(all, 63, all.length);
                if (i == 0) check("a frame's bytes", frame.length, 32);
                h.wires.toPhone.pass(Arrays.copyOf(frame, i));
                h.wires.toPhone.end(asException);
                check("a frame cut after " + i + " bytes" + how, outcome(h.phoneLink.in::read), "gone");
                check("nothing to read after that" + how, outcome(h.phoneLink.in::read), "gone");
            }
        }
        Hello h = linked();
        h.wires.close();
        check("writing to nobody", outcome(() -> h.watchLink.out.json("{}")), "gone");
        check("writing again", outcome(() -> h.watchLink.out.json("{}")), "gone");
    }

    // ------------------------------------------------------------ frames

    /** Something of every kind, each way. */
    private static void talk(String what, WatchWire.Link watch, WatchWire.Link phone) throws Exception {
        byte[] sound = random(WatchWire.AUDIO_FRAME), picture = random(WatchWire.PICTURE_MAX);
        watch.out.json("{\"op\":\"front\",\"on\":true}");
        watch.out.write(WatchWire.AUDIO, sound, 0, sound.length);
        watch.out.write(WatchWire.AUDIO, sound, 100, 50);
        phone.out.write(WatchWire.PICTURE, picture, 0, picture.length);
        phone.out.json("{\"title\":\"\u00C9t\u00E9 \u6642 \uD83D\uDE00\"}");
        WatchWire.Frame a = phone.in.read(), b = phone.in.read(), c = phone.in.read(), d = watch.in.read(), e = watch.in.read();
        check(what, a.kind + " " + a.json(), "1 {\"op\":\"front\",\"on\":true}");
        check(what + ": sound", b.kind + " " + Arrays.equals(b.data, sound), "2 true");
        check(what + ": a part of an array", c.kind + " " + Arrays.equals(c.data, Arrays.copyOfRange(sound, 100, 150)), "2 true");
        check(what + ": a picture", d.kind + " " + Arrays.equals(d.data, picture), "3 true");
        check(what + ": other letters", e.json(), "{\"title\":\"\u00C9t\u00E9 \u6642 \uD83D\uDE00\"}");
    }

    /** The frames the watch writes, caught on the way instead of passed on. */
    private static byte[][] caught(Hello h, String... messages) throws IOException {
        byte[][] frames = new byte[messages.length][];
        h.wires.toPhone.hold = true;
        for (int i = 0; i < messages.length; i++) {
            int from = h.wires.toPhone.all().length;
            h.watchLink.out.json(messages[i]);
            byte[] all = h.wires.toPhone.all();
            frames[i] = Arrays.copyOfRange(all, from, all.length);
        }
        return frames;
    }

    private static void frames() throws Exception {
        Hello h = linked();
        byte[][] f = caught(h, "{\"n\":0}", "{\"n\":1}", "{\"n\":2}");
        h.wires.toPhone.pass(f[0]);
        check("the first frame", h.phoneLink.in.read().json(), "{\"n\":0}");
        h.wires.toPhone.pass(f[0]);
        check("the same frame again", outcome(h.phoneLink.in::read), "refused wrong");
        h.wires.toPhone.pass(f[1]);
        check("and then nothing more", outcome(h.phoneLink.in::read), "gone");

        h = linked();
        f = caught(h, "{\"n\":0}", "{\"n\":1}");
        h.wires.toPhone.pass(f[1]);
        check("the second frame first", outcome(h.phoneLink.in::read), "refused wrong");

        h = linked();
        f = caught(h, "{\"n\":0}", "{\"n\":1}", "{\"n\":2}");
        h.wires.toPhone.pass(join(f[0], f[2]));
        h.phoneLink.in.read();
        check("a frame left out", outcome(h.phoneLink.in::read), "refused wrong");

        h = linked();
        f = caught(h, "{\"n\":0}");
        h.wires.toWatch.pass(f[0]);
        check("the watch's own frame sent back", outcome(h.watchLink.in::read), "refused wrong");
        Hello other = linked();
        other.wires.toPhone.pass(f[0]);
        check("a frame of another connection", outcome(other.phoneLink.in::read), "refused wrong");

        // every byte of a frame, the kind and the length too
        for (int i = 0; i < 28; i++) {
            Hello c = linked();
            byte[] frame = caught(c, "{\"n\":0}")[0];
            frame[i] ^= 1;
            c.wires.toPhone.pass(frame);
            c.wires.toPhone.end(true);
            String got = outcome(c.phoneLink.in::read);
            // (a longer frame than was sent never comes to its end)
            check("a frame with byte " + i + " changed", got.equals("refused wrong") || i == 3 && got.equals("gone"), true);
        }

        // the length is looked at before anything is set aside for it, and before any more is read
        int[] lengths = {-1, Integer.MIN_VALUE, Integer.MAX_VALUE, 0, 15, WatchWire.JSON_TO_PHONE + 17};
        for (int length : lengths) {
            Hello c = linked();
            int before = c.wires.toPhone.read;
            c.wires.toPhone.pass(join(head(1, length), new byte[64]));
            check("a frame of " + length + " bytes", outcome(c.phoneLink.in::read), "refused wrong");
            check("a frame of " + length + " bytes: only its head is read", c.wires.toPhone.read - before, 5);
        }
        String[] kinds = {"sound for the watch", "a picture for the phone", "too much sound", "too big a picture", "too much of a kind nobody knows"};
        int[][] tries = {{2, 16, 0}, {3, 16, 1}, {2, WatchWire.AUDIO_MAX + 17, 1}, {3, WatchWire.PICTURE_MAX + 17, 0}, {9, WatchWire.JSON_TO_PHONE + 17, 1}};
        for (int i = 0; i < tries.length; i++) {
            Hello c = linked();
            (tries[i][2] == 1 ? c.wires.toPhone : c.wires.toWatch).pass(join(head(tries[i][0], tries[i][1]), new byte[64]));
            check(kinds[i], outcome((tries[i][2] == 1 ? c.phoneLink : c.watchLink).in::read), "refused wrong");
        }

        // a full frame passes, one byte more isn't sent, and the connection goes on
        Hello c = linked();
        byte[] full = new byte[WatchWire.JSON_TO_WATCH + 1];
        for (int kind : new int[]{WatchWire.JSON, WatchWire.PICTURE, 9}) {
            int most = WatchWire.limit(kind, false);
            check("kind " + kind + ", a byte too many", outcome(() -> c.phoneLink.out.write(kind, full, 0, most + 1)), "too big");
            check("kind " + kind + ", as much as fits", outcome(() -> c.phoneLink.out.write(kind, full, 0, most)), "ok");
        }
        check("sound for the watch isn't sent", outcome(() -> c.phoneLink.out.write(WatchWire.AUDIO, full, 0, 1)), "too big");
        check("a picture for the phone isn't sent", outcome(() -> c.watchLink.out.write(WatchWire.PICTURE, full, 0, 1)), "too big");
        c.phoneLink.out.write(WatchWire.JSON, full, 0, 0);
        check("a full message", c.watchLink.in.read().data.length, WatchWire.JSON_TO_WATCH);
        check("a full picture", c.watchLink.in.read().data.length, WatchWire.PICTURE_MAX);
        WatchWire.Frame empty = c.watchLink.in.read();
        check("a kind nobody knows is left out, and the next one read", empty.kind + " " + empty.data.length, "1 0");
        char[] long3 = new char[WatchWire.TEXT_MAX];
        Arrays.fill(long3, '\u6642');
        check("8000 characters of three bytes", outcome(() -> c.watchLink.out.json("{\"text\":\"" + new String(long3) + "\"}")), "too big");
        c.watchLink.out.json("{}");
        check("and the watch goes on", c.phoneLink.in.read().json(), "{}");

        // two threads that write at once: every frame still opens, each once
        Hello two = linked();
        Thread[] writers = new Thread[2];
        for (int i = 0; i < 2; i++) {
            String text = "{\"w\":" + i + "}";
            writers[i] = new Thread(() -> check("a writer of two", outcome(() -> {
                for (int k = 0; k < 500; k++) two.phoneLink.out.json(text);
            }), "ok"));
            writers[i].start();
        }
        int[] got = new int[2];
        for (int k = 0; k < 1000; k++) got[two.watchLink.in.read().json().charAt(5) - '0']++;
        check("two writers", got[0] + " " + got[1], "500 500");
    }

    private static byte[] head(int kind, int length) {
        return new byte[]{(byte) kind, (byte) (length >> 24), (byte) (length >> 16), (byte) (length >> 8), (byte) length};
    }

    // ------------------------------------------------------------ JSON and the small things

    private static String json(String s) {
        return outcome(() -> check("JSON stays as it is", WatchWire.json(s.getBytes(StandardCharsets.UTF_8)), s));
    }

    private static String times(String s, int n) {
        return new String(new char[n]).replace("\0", s);
    }

    private static void json() {
        String[] fine = {"{}", "", "{\"a\":[1,-2.5e+10,true,false,null,{\"b\":\"c\"}]}", " {\n\t\"a\" : \"\" , \"b\":[ ]\r\n} ",
                "{\"t\":\"[[[[[[[[[[[[{{{{{{{{{{{{ ' # /* \\\" \\\\\"}", "{\"\\\\\":\"\\\\\\\"[\"}", "{\"t\":\"" + times("[", 9000) + "\"}",
                times("[", 8) + times("]", 8), "[" + times("[],", 5000) + "[]]", "{\"t\":\"\u6642 \uD83D\uDE00 \\u005B\"}"};
        for (String s : fine) check("JSON: " + s.substring(0, Math.min(40, s.length())), json(s), "ok");
        String hidden = times("[", 16_000) + "\"";
        String[] bad = {times("[", 9) + times("]", 9), times("[", 16_000), times("{\"a\":", 3000), "{\"a\":" + times("[", 8) + times("]", 8) + "}",
                // what Android's parser would take, and what would hide the brackets behind it
                "['\"'," + hidden, "[a\"," + hidden, "[1\"," + hidden, "[true \"," + hidden, "[/*\"*/" + hidden, "[//\"\n" + hidden,
                "[#\"\n" + hidden, "{\"a\"=1}", "[1;2]", "[\"a\"\"b\"]",
                "[{}\"b\"]", "[\"a", "[\"a\\", "[\"a\\\"", "]", "{}}", "\uFEFF{}", "\u0000", "[\u00A0]", "GET /"};
        for (String s : bad) check("JSON: " + s.substring(0, Math.min(40, s.length())), json(s), "refused wrong");
    }

    private static void small() {
        check("the code on a screen", WatchWire.shown("004913"), "004\u00A0913");
        byte[] all = new byte[256];
        for (int i = 0; i < 256; i++) all[i] = (byte) i;
        String hex = WatchWire.hex(all);
        check("hex", hex.substring(0, 6) + hex.substring(506), "000102fdfeff");
        check("hex and back", Arrays.equals(WatchWire.bytes(hex), all), true);
        check("not hex", Arrays.toString(WatchWire.bytes("0G")) + Arrays.toString(WatchWire.bytes("abc")) + Arrays.toString(WatchWire.bytes("AB"))
                + Arrays.toString(WatchWire.bytes(null)), "nullnullnullnull");
        check("a message's number", WatchWire.number().matches("[0-9a-f]{16}"), true);
        check("a message's number is new", WatchWire.number().equals(WatchWire.number()), false);
    }

    /** Which of the two apps on a phone a watch tries, and when the other one gets its turn. */
    private static void services() {
        String full = "a2a88b5f-61d5-4495-8caf-5b6028c7c869", code = "668019e1-f4b3-47c0-8c1e-045b3073625e";
        check("the full Buddy's service", WatchWire.SERVICE, full); // (another number, and no watch finds its phone again)
        check("Buddy Code's service", WatchWire.SERVICE_CODE, code);
        String both = "[" + full + ", " + code + "]", turned = "[" + code + ", " + full + "]";
        for (String saved : new String[]{"", null, full, code}) {
            check("adding a phone, saved " + saved, Arrays.toString(WatchWire.services(saved, true, false)), both);
            check("adding a phone with Buddy Code's app, saved " + saved, Arrays.toString(WatchWire.services(saved, true, true)), turned);
        }
        for (boolean own : new boolean[]{false, true}) {
            check("a phone with Buddy", Arrays.toString(WatchWire.services(full, false, own)), "[" + full + "]");
            check("a phone with Buddy Code", Arrays.toString(WatchWire.services(code, false, own)), "[" + code + "]");
            check("a phone from before there were two", Arrays.toString(WatchWire.services("", false, own)), own ? turned : both);
        }
        for (int why : new int[]{WatchWire.NO_WINDOW, WatchWire.UNKNOWN}) check("the other app after " + why, WatchWire.other(why), true);
        for (int why : new int[]{WatchWire.DENIED, WatchWire.VERSION, WatchWire.ADDRESS, WatchWire.WRONG}) {
            check("no other app after " + why, WatchWire.other(why), false);
        }
    }

    public static void main(String[] args) throws Exception {
        Thread late = new Thread(() -> {
            try {
                Thread.sleep(300_000);
            } catch (InterruptedException e) {
                return;
            }
            System.out.println("WatchWire: still not done after 5 minutes");
            Runtime.getRuntime().halt(1);
        });
        late.setDaemon(true);
        late.start();
        pairing();
        answers();
        points();
        hello();
        versions();
        ends();
        frames();
        json();
        small();
        services();
        changedPairing();
        System.out.println(failed == 0 ? "WatchWire: all " + checks + " checks pass" : failed + " of " + checks + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
