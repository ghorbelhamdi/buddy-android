package app.buddy.assistant;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * What a watch and the phone say to each other over Bluetooth: pairing, the proof that both know the key, and the sealed
 * frames after it. Both apps compile this class. Numbers are big-endian; SHA and HMAC are SHA-256; a | b is a, then b.
 *
 * The watch begins with the opening: "BWCH", the oldest and the newest version it speaks, and what it wants, HELLO or
 * PAIR. Up to its proof, whatever the phone says starts with one byte: the version both go by, or why it refuses.
 *
 * Hello, on every connection. T is the SHA of all bytes so far, in both directions.
 *   watch: opening, its id, nonce         phone: version, nonce
 *   watch: HMAC(key, "watch" | T)         phone, only if that is right: version, HMAC(key, "phone" | T)
 *
 * Pair, only while the phone's window for it is open.
 *   watch: opening, SHA(point | nonce), name         phone: version, point, nonce         watch: point, nonce
 *   T is the SHA of all bytes so far. Both show the code, SHA("buddy-watch code" | T) as six digits, and never send it:
 *   it is the same on both only if nobody in between changed a byte, and that is what the user says, on both.
 *   The key is HMAC(ECDH on P-256, "buddy-watch key" | T), so it is never sent either.
 *   phone, after the owner's yes: version, the watch's new id, HMAC(key, "id" | T | id)
 *   watch, after the tap on "Same code": Hello with that id and that key, on the same connection.
 *
 * Frames, from then on: the kind (1 byte), how long the sealed part is (4), and that part: AES-GCM with the key
 * HMAC(key, "w2p" | T) or HMAC(key, "p2w" | T), the frame's number in its direction as the nonce and the first 5 bytes
 * as what is sealed with it. A frame that was changed, repeated, left out or sent back opens for nobody.
 *
 * Nothing here has a time limit, as a Bluetooth read has none: the caller closes the socket from another thread, and what
 * waited ends with an IOException. Every IOException means that this connection is over, except TooBig. A Refused says why.
 *
 * Plain Java with nothing of Android in it, so tools/watch-wire-test.sh runs it on a computer, and only what Android 6 has
 * (tools/api_check.py looks at the finished watch app).
 */
final class WatchWire {
    /**
     * The services the phone listens on and the watch connects to: the full Buddy's, and Buddy Code's. With one for both, a
     * watch would reach whichever of the two apps began to listen first (Edition.WATCH_SERVICE). They never change.
     */
    static final UUID SERVICE = UUID.fromString("a2a88b5f-61d5-4495-8caf-5b6028c7c869"),
            SERVICE_CODE = UUID.fromString("668019e1-f4b3-47c0-8c1e-045b3073625e");
    /** The oldest and the newest version of the protocol this class speaks. */
    static final int LOW = 1, HIGH = 1;

    /** What the watch wants of the connection: the last byte of its opening. */
    private static final int HELLO = 1, PAIR = 2;

    /** Refused.why: what came is no Buddy's, or it was changed on the way. Never sent. */
    static final int WRONG = 0;
    /**
     * Refused.why as the phone sends it, in one byte that proves nothing: a watch may say it in words, but never forgets
     * its key or starts pairing because of it. The phone doesn't know this watch; its window for pairing is closed; no
     * version both speak; the owner said no; the watch has another Bluetooth address than when it was added.
     */
    static final int UNKNOWN = 0xF1, NO_WINDOW = 0xF2, VERSION = 0xF3, DENIED = 0xF4, ADDRESS = 0xF5;

    static final int ID = 8, KEY = 32;
    private static final int NONCE = 16, SHA = 32, POINT = 65, TAG = 16, HEAD = 5, NAME = 60;

    /** The kinds of frames. One that isn't known here is left out, so a later version can add some. */
    static final int JSON = 1, AUDIO = 2, PICTURE = 3;
    /** How many bytes a frame may hold, before it is sealed. Sound goes to the phone only, pictures to the watch only. */
    static final int JSON_TO_PHONE = 16 * 1024, JSON_TO_WATCH = 256 * 1024, AUDIO_MAX = 8 * 1024, PICTURE_MAX = 128 * 1024;
    /** How deep JSON may be nested. */
    static final int DEPTH_MAX = 8;

    /**
     * For the callers' clocks: a connection has this long until the key is proven, and this long while a code waits for
     * the user; a write that takes longer than the third is stuck.
     */
    static final long PROVE_MS = 10_000, PAIR_MS = 180_000, STUCK_MS = 15_000;
    /** The microphone's sound: 16 bit, one channel, little-endian, 80 ms in a frame, two minutes at most. */
    static final int AUDIO_HZ = 16_000, AUDIO_FRAME = 2560, TALK_MAX_BYTES = 120 * AUDIO_HZ * 2;
    /** How long a message to an agent may be, in characters. Its frame may be full before that: see TooBig. */
    static final int TEXT_MAX = 8000;

    private static final byte[] MAGIC = {'B', 'W', 'C', 'H'};
    private static final SecureRandom RANDOM = new SecureRandom();

    private WatchWire() {
    }

    /**
     * The services a watch tries, in this order: only the one its phone was added with, or, while a phone is being added,
     * both. The one of the app the watch app came with is first. A watch that was added before there were two has none saved.
     */
    static UUID[] services(String saved, boolean pairs, boolean code) {
        if (!pairs) for (UUID u : new UUID[]{SERVICE, SERVICE_CODE}) if (u.toString().equals(saved)) return new UUID[]{u};
        return code ? new UUID[]{SERVICE_CODE, SERVICE} : new UUID[]{SERVICE, SERVICE_CODE};
    }

    /** One of the two apps refused for this reason, so it may be the other one that the watch is for. */
    static boolean other(int why) {
        return why == NO_WINDOW || why == UNKNOWN;
    }

    /** The other side said no, or what it said is wrong. The connection is over either way. */
    static final class Refused extends IOException {
        final int why;

        Refused(int why, String what) {
            super(what);
            this.why = why;
        }
    }

    /** A message doesn't fit in a frame. Nothing of it was sent, and the connection goes on. */
    static final class TooBig extends IOException {
        TooBig(int kind, int length) {
            super(length + " bytes are too many for a frame of kind " + kind);
        }
    }

    // ------------------------------------------------------------ the watch

    /**
     * The watch says who it is and proves that it knows the key, and so does the phone. Blocks. Refused with UNKNOWN when
     * the phone doesn't know this watch, with WRONG when somebody else answers.
     */
    static Link hello(InputStream in, OutputStream out, byte[] id, byte[] key) throws IOException {
        return hello(in, out, id, key, LOW, HIGH);
    }

    static Link hello(InputStream in, OutputStream out, byte[] id, byte[] key, int low, int high) throws IOException {
        Talk talk = new Talk(in, out);
        talk.say(MAGIC, new byte[]{(byte) low, (byte) high, HELLO}, id, random(NONCE));
        int version = version(talk, low, high);
        talk.hear(NONCE);
        byte[] t = talk.soFar();
        talk.say(hmac(key, "watch", t));
        version(talk, version, version);
        if (!MessageDigest.isEqual(talk.hear(SHA), hmac(key, "phone", t))) throw new Refused(WRONG, "the phone has another key");
        return new Link(in, out, id, key, t, version, false);
    }

    /**
     * The watch starts pairing and gets the code to show. Blocks for as long as the phone takes to answer, which asks
     * nobody for that. Refused with NO_WINDOW when "Add a watch" isn't open on the phone.
     *
     * @param name what the phone shows for this watch: the first 60 bytes of it
     */
    static WatchPairing pair(InputStream in, OutputStream out, String name) throws IOException {
        return pair(in, out, name, LOW, HIGH);
    }

    static WatchPairing pair(InputStream in, OutputStream out, String name, int low, int high) throws IOException {
        Talk talk = new Talk(in, out);
        KeyPair own = keyPair();
        byte[] point = point(own.getPublic()), nonce = random(NONCE);
        // the watch commits itself to its key before it sees the phone's, so nobody in between can try keys until the
        // two codes are the same
        talk.say(MAGIC, new byte[]{(byte) low, (byte) high, PAIR}, sha(point, nonce), named(name));
        int version = version(talk, low, high);
        byte[] theirs = talk.hear(POINT);
        talk.hear(NONCE);
        PublicKey phone = publicKey(theirs);
        talk.say(point, nonce);
        byte[] t = talk.soFar();
        return new WatchPairing(talk, low, high, version, t, agree(own, phone, t));
    }

    /**
     * The watch's side of a pairing whose code is on the screen. One thread calls phoneSaidYes(), waits until the user has
     * tapped "Same code", and calls finish(). For Cancel, or when the time is up, any thread closes the socket.
     */
    static final class WatchPairing {
        /** Six digits: shown(code) on the screen, never sent. */
        final String code;
        /** The key to keep once finish() has returned, together with the id. */
        final byte[] key;
        private final Talk talk;
        private final int low, high, version;
        private final byte[] t;
        private byte[] id;

        private WatchPairing(Talk talk, int low, int high, int version, byte[] t, byte[] key) throws IOException {
            this.talk = talk;
            this.low = low;
            this.high = high;
            this.version = version;
            this.t = t;
            this.key = key;
            code = code(t);
        }

        /** Blocks until the owner has answered on the phone: returns after a yes, Refused with DENIED after a no. */
        void phoneSaidYes() throws IOException {
            version(talk, version, version);
            byte[] given = talk.hear(ID);
            if (!MessageDigest.isEqual(talk.hear(SHA), hmac(key, "id", t, given))) throw new Refused(WRONG, "the phone has another key");
            id = given;
        }

        /**
         * After the user's tap on "Same code", and only then: the phone keeps the watch as soon as it has this proof. The
         * link's id and the key are for hello() from now on. Blocks.
         */
        Link finish() throws IOException {
            if (id == null) throw new IllegalStateException("the phone hasn't said yes");
            return hello(talk.in, talk.out, id, key, low, high);
        }
    }

    // ------------------------------------------------------------ the phone

    /**
     * The phone hears what a new connection wants. Blocks for its first message. A watch with no version in common hears
     * so before this throws.
     */
    static Caller meet(InputStream in, OutputStream out) throws IOException {
        return meet(in, out, LOW, HIGH);
    }

    static Caller meet(InputStream in, OutputStream out, int low, int high) throws IOException {
        Talk talk = new Talk(in, out);
        if (!Arrays.equals(talk.hear(MAGIC.length), MAGIC)) throw new Refused(WRONG, "not a watch");
        byte[] b = talk.hear(3);
        int version = Math.min(b[1] & 0xFF, high), want = b[2];
        if (version < Math.max(b[0] & 0xFF, low)) {
            refuse(talk, VERSION);
            throw new Refused(VERSION, "the watch speaks versions " + (b[0] & 0xFF) + " to " + (b[1] & 0xFF));
        }
        if (want != HELLO && want != PAIR) throw new Refused(WRONG, "an opening for " + want);
        return new Caller(talk, low, high, version, want == PAIR);
    }

    /** Who is on a new connection, by its own words: nothing is proven yet. For one thread. */
    static final class Caller {
        /** It wants to be added: pair(). Otherwise it says it is the watch with this id: prove(). */
        final boolean pairs;
        /** The id it gives, or null when it wants to be added. */
        final byte[] id;
        /** The name it gives, or null when it says it was added before. */
        final String name;
        private final Talk talk;
        private final int low, high, version;
        private final byte[] promised;

        private Caller(Talk talk, int low, int high, int version, boolean pairs) throws IOException {
            this.talk = talk;
            this.low = low;
            this.high = high;
            this.version = version;
            this.pairs = pairs;
            id = pairs ? null : talk.hear(ID);
            promised = pairs ? talk.hear(SHA) : null;
            name = pairs ? name(talk.hear(1 + NAME)) : null;
            if (!pairs) talk.hear(NONCE);
        }

        /**
         * No, and why: UNKNOWN or NO_WINDOW. Returns when the watch has hung up, so that closing the socket doesn't
         * overtake the answer; the caller's clock runs on meanwhile.
         */
        void refuse(int why) {
            WatchWire.refuse(talk, why);
        }

        /** Has the watch prove that it knows this key. Blocks. Refused with WRONG when it doesn't. */
        Proven prove(byte[] key) throws IOException {
            if (pairs) throw new IllegalStateException("it has no key yet");
            talk.say(new byte[]{(byte) version}, random(NONCE));
            byte[] t = talk.soFar();
            if (!MessageDigest.isEqual(talk.hear(SHA), hmac(key, "watch", t))) throw new Refused(WRONG, "the watch has another key");
            return new Proven(talk, id, key, t, version);
        }

        /** The exchange up to the code. Only while the window for it is open. Blocks, but waits for no person. */
        PhonePairing pair() throws IOException {
            if (!pairs) throw new IllegalStateException("it says it was added before");
            KeyPair own = keyPair();
            talk.say(new byte[]{(byte) version}, point(own.getPublic()), random(NONCE));
            byte[] point = talk.hear(POINT), nonce = talk.hear(NONCE);
            if (!Arrays.equals(sha(point, nonce), promised)) throw new Refused(WRONG, "not the key the watch promised");
            byte[] t = talk.soFar();
            return new PhonePairing(talk, low, high, version, name, t, agree(own, publicKey(point), t));
        }
    }

    /**
     * The phone's side of a pairing whose code is on the screen. The connection's own thread calls proven() at once and
     * stays in it, so it also hears when the watch gives up; the owner's yes or no comes from another thread meanwhile
     * (approve(), deny()), not the main one, as writing can block. When the time is up, any thread closes the socket.
     */
    static final class PhonePairing {
        /** What the watch calls itself, "" if nothing of it can be shown. */
        final String name;
        /** Six digits: shown(code) on the screen, never sent. */
        final String code;
        /** What the phone keeps for this watch once proven() has returned. */
        final byte[] id = random(ID), key;
        private final Talk talk;
        private final int low, high, version;
        private final byte[] t;
        private final AtomicBoolean answered = new AtomicBoolean();
        private volatile boolean approved;

        private PhonePairing(Talk talk, int low, int high, int version, String name, byte[] t, byte[] key) throws IOException {
            this.talk = talk;
            this.low = low;
            this.high = high;
            this.version = version;
            this.name = name;
            this.t = t;
            this.key = key;
            code = code(t);
        }

        /** The owner's yes: the watch gets its id. The first answer counts, a later one does nothing. */
        void approve() throws IOException {
            if (!answered.compareAndSet(false, true)) return;
            approved = true; // (before the watch hears it: its answer may come at once)
            send(talk.out, new byte[]{(byte) version}, id, hmac(key, "id", t, id));
        }

        /** The owner's no. The watch hangs up when it hears it, which ends proven(). */
        void deny() throws IOException {
            if (answered.compareAndSet(false, true)) send(talk.out, new byte[]{(byte) DENIED});
        }

        /**
         * Blocks until the watch has proven the key, which it can only do after approve() and the tap on "Same code". An
         * IOException means it gave up. Then the caller keeps the watch, and only when that worked accepts the Proven.
         */
        Proven proven() throws IOException {
            Caller again = meet(talk.in, talk.out, low, high);
            if (!approved || again.pairs || !Arrays.equals(again.id, id)) throw new Refused(WRONG, "not the watch that is being added");
            return again.prove(key);
        }
    }

    /**
     * A watch that has proven its key, and that waits for the phone's proof. Now is the time to compare its address, to
     * keep a new watch, and to close an older connection of this one. Then accept() or refuse(ADDRESS). For one thread.
     */
    static final class Proven {
        final byte[] id;
        private final Talk talk;
        private final byte[] key, t;
        private final int version;

        private Proven(Talk talk, byte[] id, byte[] key, byte[] t, int version) {
            this.talk = talk;
            this.id = id;
            this.key = key;
            this.t = t;
            this.version = version;
        }

        Link accept() throws IOException {
            talk.say(new byte[]{(byte) version}, hmac(key, "phone", t));
            return new Link(talk.in, talk.out, id, key, t, version, true);
        }

        /** As Caller.refuse. */
        void refuse(int why) {
            WatchWire.refuse(talk, why);
        }
    }

    // ------------------------------------------------------------ after the proof

    /** A connection whose two ends know each other. One thread reads (in), another writes (out). */
    static final class Link {
        final byte[] id;
        final int version;
        final Reader in;
        final Writer out;

        private Link(InputStream in, OutputStream out, byte[] id, byte[] key, byte[] t, int version, boolean phone) throws IOException {
            this.id = id;
            this.version = version;
            byte[] toPhone = hmac(key, "w2p", t), toWatch = hmac(key, "p2w", t);
            this.in = new Reader(in, new Seal(Cipher.DECRYPT_MODE, phone ? toPhone : toWatch), phone);
            this.out = new Writer(out, new Seal(Cipher.ENCRYPT_MODE, phone ? toWatch : toPhone), !phone);
        }
    }

    static final class Frame {
        /** JSON, AUDIO or PICTURE. */
        final int kind;
        final byte[] data;

        private Frame(int kind, byte[] data) {
            this.kind = kind;
            this.data = data;
        }

        /** The text of a JSON frame, which is safe to parse. */
        String json() throws IOException {
            return WatchWire.json(data);
        }
    }

    /** What comes from the other side, in order. For one thread; after an IOException there is nothing more to read. */
    static final class Reader {
        private final InputStream in;
        private final Seal seal;
        private final boolean toPhone;
        private boolean over;

        private Reader(InputStream in, Seal seal, boolean toPhone) {
            this.in = in;
            this.seal = seal;
            this.toPhone = toPhone;
        }

        /** The next frame of a known kind. Blocks. */
        Frame read() throws IOException {
            if (over) throw new EOFException("the connection is over");
            over = true; // (until a whole frame is here)
            while (true) {
                byte[] head = readFully(in, HEAD);
                int kind = head[0] & 0xFF;
                // (a length from 2 GB on reads as less than nothing, and nothing is set aside for one over the limit)
                int length = (head[1] & 0xFF) << 24 | (head[2] & 0xFF) << 16 | (head[3] & 0xFF) << 8 | head[4] & 0xFF;
                if (length < TAG || length - TAG > limit(kind, toPhone)) {
                    throw new Refused(WRONG, "a frame of kind " + kind + " with " + length + " bytes");
                }
                byte[] data = seal.run(head, readFully(in, length), 0, length);
                if (kind != JSON && kind != AUDIO && kind != PICTURE) continue;
                over = false;
                return new Frame(kind, data);
            }
        }
    }

    /**
     * What goes to the other side. One thread writes; a second one would wait here, as long as the Bluetooth write takes.
     * After an IOException other than TooBig nothing more can be written.
     */
    static final class Writer {
        private final OutputStream out;
        private final Seal seal;
        private final boolean toPhone;
        private boolean over;

        private Writer(OutputStream out, Seal seal, boolean toPhone) {
            this.out = out;
            this.seal = seal;
            this.toPhone = toPhone;
        }

        /** One JSON message, as JSONObject.toString() writes it. */
        void json(String text) throws IOException {
            byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
            write(JSON, utf8, 0, utf8.length);
        }

        /** One frame. Blocks while the other side doesn't read. */
        synchronized void write(int kind, byte[] data, int from, int length) throws IOException {
            if (length > limit(kind, toPhone)) throw new TooBig(kind, length);
            if (over) throw new EOFException("the connection is over");
            over = true; // (until the whole frame is written: half of one can't be mended)
            int sealed = length + TAG;
            byte[] head = {(byte) kind, (byte) (sealed >> 24), (byte) (sealed >> 16), (byte) (sealed >> 8), (byte) sealed};
            send(out, head, seal.run(head, data, from, length));
            over = false;
        }
    }

    /** The most a frame of this kind may hold; -1 for one that doesn't go this way at all. */
    static int limit(int kind, boolean toPhone) {
        if (kind == AUDIO) return toPhone ? AUDIO_MAX : -1;
        if (kind == PICTURE) return toPhone ? -1 : PICTURE_MAX;
        return toPhone ? JSON_TO_PHONE : JSON_TO_WATCH;
    }

    /** Seals or opens one direction's frames, which are numbered from 0: each number is used once, so no nonce is. */
    private static final class Seal {
        private final int mode;
        private final SecretKeySpec key;
        private long number;

        Seal(int mode, byte[] key) {
            this.mode = mode;
            this.key = new SecretKeySpec(key, "AES");
        }

        byte[] run(byte[] head, byte[] data, int from, int length) throws IOException {
            byte[] iv = new byte[12];
            for (int i = 0; i < 8; i++) iv[4 + i] = (byte) (number >> 56 - 8 * i);
            number++;
            try {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(mode, key, new GCMParameterSpec(8 * TAG, iv));
                c.updateAAD(head);
                return c.doFinal(data, from, length);
            } catch (GeneralSecurityException e) {
                throw new Refused(WRONG, "a frame that doesn't open: " + e);
            }
        }
    }

    // ------------------------------------------------------------ both

    /** The code as both screens show it. The space keeps the two halves on one line, and in order in Arabic too. */
    static String shown(String code) {
        return code.substring(0, 3) + "\u00A0" + code.substring(3);
    }

    /** A new number for a message, which stays the same when the message is sent again: 16 hex digits. */
    static String number() {
        return hex(random(8));
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(2 * b.length);
        for (byte x : b) s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }

    /** The bytes hex() wrote down, or null when it's no such text. */
    static byte[] bytes(String hex) {
        if (hex == null || hex.length() % 2 != 0) return null;
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) {
            int high = "0123456789abcdef".indexOf(hex.charAt(2 * i)), low = "0123456789abcdef".indexOf(hex.charAt(2 * i + 1));
            if (high < 0 || low < 0) return null;
            b[i] = (byte) (high << 4 | low);
        }
        return b;
    }

    /**
     * A JSON message's text, once it is safe to parse. Android's parser calls itself for every level, so a few thousand
     * brackets would end the whole app. It also takes what isn't JSON (other quotes, comments, words without quotes), in
     * which brackets could hide from the count, so all of that is refused.
     */
    static String json(byte[] utf8) throws IOException {
        String s = new String(utf8, StandardCharsets.UTF_8);
        int depth = 0;
        char last = ','; // the last character that isn't a space or in a string
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') continue;
            if (c == '"') {
                if ("{[,:".indexOf(last) < 0) throw new Refused(WRONG, "JSON with a quote in the wrong place");
                for (i++; i < s.length() && s.charAt(i) != '"'; i++) if (s.charAt(i) == '\\') i++;
                if (i >= s.length()) throw new Refused(WRONG, "JSON that ends in a text");
            } else if (c == '{' || c == '[') {
                if (++depth > DEPTH_MAX) throw new Refused(WRONG, "JSON nested too deep");
            } else if (c == '}' || c == ']') {
                if (--depth < 0) throw new Refused(WRONG, "JSON with a bracket too many");
            } else if (",:0123456789+-.eEtrufalsn".indexOf(c) < 0) {
                throw new Refused(WRONG, "not JSON");
            }
            last = c;
        }
        return s;
    }

    // ------------------------------------------------------------ the bytes

    /** The two streams before the proof, and all that went over them so far. For one thread. */
    private static final class Talk {
        final InputStream in;
        final OutputStream out;
        private final ByteArrayOutputStream said = new ByteArrayOutputStream();

        Talk(InputStream in, OutputStream out) {
            this.in = in;
            this.out = out;
        }

        byte[] hear(int length) throws IOException {
            byte[] b = readFully(in, length);
            said.write(b, 0, length);
            return b;
        }

        void say(byte[]... parts) throws IOException {
            byte[] b = send(out, parts);
            said.write(b, 0, b.length);
        }

        byte[] soFar() throws IOException {
            return sha(said.toByteArray());
        }
    }

    /** The first byte of what the phone says: the version, or its no. */
    private static int version(Talk talk, int low, int high) throws IOException {
        int b = talk.hear(1)[0] & 0xFF;
        if (b >= UNKNOWN && b <= ADDRESS) throw new Refused(b, "the phone said no: " + Integer.toHexString(b));
        if (b < low || b > high) throw new Refused(WRONG, "not Buddy on the phone");
        return b;
    }

    /** One byte, then what the watch still says until it hangs up. Only a little: an opening is no longer than this. */
    private static void refuse(Talk talk, int why) {
        try {
            send(talk.out, new byte[]{(byte) why});
            for (int i = 0; i < 256; i++) if (talk.in.read() < 0) return;
        } catch (IOException e) {
            // it is gone
        }
    }

    /** The end of the stream comes as an IOException or as -1, by the version of Android: here it is always the first. */
    private static byte[] readFully(InputStream in, int length) throws IOException {
        byte[] b = new byte[length];
        for (int have = 0; have < length; ) {
            int n = in.read(b, have, length - have);
            if (n < 0) throw new EOFException("the other side is gone, " + have + " of " + length + " bytes came");
            have += n;
        }
        return b;
    }

    /** All parts in one write, so that Bluetooth doesn't make a packet of each. Returns what was sent. */
    private static byte[] send(OutputStream out, byte[]... parts) throws IOException {
        byte[] all = join(parts);
        out.write(all);
        out.flush();
        return all;
    }

    private static byte[] join(byte[]... parts) {
        int length = 0;
        for (byte[] p : parts) length += p.length;
        byte[] all = new byte[length];
        int at = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, all, at, p.length);
            at += p.length;
        }
        return all;
    }

    /** A name as it is sent: its length, and always 60 bytes, so that no message before the proof has a length to believe. */
    private static byte[] named(String name) {
        byte[] b = new byte[1 + NAME];
        if (name == null) return b;
        int length = 0;
        for (int i = 0; i < name.length(); ) {
            int next = i + Character.charCount(name.codePointAt(i));
            byte[] c = name.substring(i, next).getBytes(StandardCharsets.UTF_8);
            if (length + c.length > NAME) break;
            System.arraycopy(c, 0, b, 1 + length, c.length);
            length += c.length;
            i = next;
        }
        b[0] = (byte) length;
        return b;
    }

    /** A name as it may be shown: letters, numbers and a few signs, 40 characters, as a paired browser's. */
    private static String name(byte[] b) throws IOException {
        if ((b[0] & 0xFF) > NAME) throw new Refused(WRONG, "a name that is too long");
        String s = new String(b, 1, b[0], StandardCharsets.UTF_8).replaceAll("[^\\p{L}\\p{N} ._-]", "").trim();
        return s.length() > 40 ? s.substring(0, 40).trim() : s;
    }

    private static byte[] random(int length) {
        byte[] b = new byte[length];
        RANDOM.nextBytes(b);
        return b;
    }

    // ------------------------------------------------------------ the arithmetic

    /** The code, in the digits 0 to 9 whatever the language: both screens have to show the same. */
    private static String code(byte[] t) throws IOException {
        byte[] first = Arrays.copyOf(sha("buddy-watch code".getBytes(StandardCharsets.US_ASCII), t), 8);
        int n = new BigInteger(1, first).mod(BigInteger.valueOf(1_000_000)).intValue();
        return Integer.toString(1_000_000 + n).substring(1);
    }

    private static byte[] sha(byte[]... parts) throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256").digest(join(parts));
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    private static byte[] hmac(byte[] key, String use, byte[]... parts) throws IOException {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            m.update(use.getBytes(StandardCharsets.US_ASCII));
            for (byte[] p : parts) m.update(p);
            return m.doFinal();
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    private static KeyPair keyPair() throws IOException {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            return g.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    /** The key two sides share after pairing. */
    private static byte[] agree(KeyPair own, PublicKey theirs, byte[] t) throws IOException {
        try {
            KeyAgreement a = KeyAgreement.getInstance("ECDH");
            a.init(own.getPrivate());
            a.doPhase(theirs, true);
            return hmac(a.generateSecret(), "buddy-watch key", t);
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    /** P-256: the field's prime and the b of y² = x³ - 3x + b. */
    private static final BigInteger P = new BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16),
            B = new BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16);
    /** What a public key's encoding has before the point, for a key on P-256. */
    private static final byte[] ON_P256 = {0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x02,
            0x01, 0x06, 0x08, 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x03, 0x01, 0x07, 0x03, 0x42, 0x00};

    /** A public key as it is sent: 4, x and y. The curve isn't named: there is only the one. */
    private static byte[] point(PublicKey key) {
        ECPoint w = ((ECPublicKey) key).getW();
        byte[] b = new byte[POINT];
        b[0] = 4;
        put(w.getAffineX(), b, 1);
        put(w.getAffineY(), b, 33);
        return b;
    }

    private static void put(BigInteger n, byte[] into, int at) {
        byte[] b = n.toByteArray(); // (without leading zeros, or with one too many)
        int length = Math.min(b.length, 32);
        System.arraycopy(b, b.length - length, into, at + 32 - length, length);
    }

    /** The other side's key, only if it is a point on P-256: another one could give away the own key, bit by bit. */
    private static PublicKey publicKey(byte[] point) throws IOException {
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(point, 1, 33)), y = new BigInteger(1, Arrays.copyOfRange(point, 33, 65));
        BigInteger right = x.multiply(x).subtract(BigInteger.valueOf(3)).multiply(x).add(B).mod(P);
        if (point[0] != 4 || x.compareTo(P) >= 0 || y.compareTo(P) >= 0 || !y.multiply(y).mod(P).equals(right)) {
            throw new Refused(WRONG, "not a point on the curve");
        }
        try {
            return KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(join(ON_P256, point)));
        } catch (GeneralSecurityException e) {
            throw new Refused(WRONG, "not a key: " + e);
        }
    }
}
