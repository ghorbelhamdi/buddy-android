package app.buddy.assistant;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.function.Predicate;

/**
 * A GGUF file the user adds as a model of their own (OwnModels), before the engine gets to see it: whether it is a model
 * that can chat, what its header says about it, and what Buddy calls it. The file can come from anywhere, so nothing in
 * it is taken for granted: each length is checked before anything is read or kept, and a header that is too big or
 * doesn't add up ends the reading. Only what Buddy needs is kept. The format is in ggml's docs/gguf.md; what is checked is
 * what the engine's own reader checks (llama.cpp b12800, ggml/src/gguf.cpp), with limits it doesn't have. No Android here:
 * tools/gguf-test.sh tries it.
 */
final class Gguf {
    /** Why a file isn't taken: PART of a split model, an EXTRA to one (a vision projector, an adapter), SMALL: its context. */
    enum No {NOT_GGUF, DAMAGED, PART, EXTRA, NO_CHAT, SMALL}

    static final class Refused extends IOException {
        final No why;
        /** SMALL: how many tokens it was trained for. */
        final long trained;

        Refused(No why) {
            this(why, 0);
        }

        Refused(No why, long trained) {
            super(why.name());
            this.why = why;
            this.trained = trained;
        }
    }

    /** What an added model's id starts with: no model of Buddy's list does. */
    static final String OWN = "own-";
    /** The least a chat of Buddy's needs (its tools alone take a good part of it), and what else an added model may get. */
    static final int MIN_CONTEXT = 16384;
    private static final int[] CONTEXTS = {32768, 24576, MIN_CONTEXT};

    // (a real header is 6 to 16 MB: the model's whole word list is in it)
    private static final long MAX_HEADER = 128L << 20;
    private static final int MAX_KEYS = 4096, MAX_TENSORS = 65536, MAX_KEY = 1024, MAX_STRING = 4 << 20, MAX_ITEMS = 4 << 20;
    /** Lists of numbers up to this long are added up (one number a layer), the longer ones passed over. */
    private static final int MAX_LAYERS = 4096;

    /** How many tokens it was trained to work with at once. */
    long trained;
    /** The memory a token of context takes, in bytes: calculated from the header, more than some kinds of model need. */
    long perToken;
    /** Where the last tensor ends: a shorter file is cut off. */
    long end;
    /** After take: the file's size and checksum. */
    long size;
    String sha256 = "";

    private Gguf() {
    }

    /**
     * Copies the file and reads its header on the way, so one that isn't taken ends after its first bytes. size: what the
     * other app says it is (0: it doesn't say). copied: told how far it is after each piece; may throw to stop it.
     */
    static Gguf take(InputStream in, OutputStream out, long size, LongConsumer copied) throws IOException {
        final MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        final long[] n = {0};
        InputStream copy = new InputStream() {
            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int got = in.read(b, off, len);
                if (got <= 0) return got;
                out.write(b, off, got);
                md.update(b, off, got);
                copied.accept(n[0] += got);
                return got;
            }

            @Override
            public int read() throws IOException {
                byte[] b = new byte[1];
                return read(b, 0, 1) < 0 ? -1 : b[0] & 255;
            }
        };
        Gguf g = read(copy, size);
        byte[] b = new byte[1 << 20];
        while (copy.read(b, 0, b.length) > 0) continue;
        if (n[0] < g.end) throw new Refused(No.DAMAGED);
        g.size = n[0];
        StringBuilder hex = new StringBuilder();
        for (byte x : md.digest()) hex.append(String.format("%02x", x));
        g.sha256 = hex.toString();
        return g;
    }

    // ------------------------------------------------------------------ the header

    /** The values' types, by number. */
    private static final int UINT32 = 4, STRING = 8, ARRAY = 9;
    /** The bytes of one, by type (0: a string or a list), and which are whole numbers. */
    private static final int[] WIDTH = {1, 1, 2, 2, 4, 4, 4, 1, 0, 0, 8, 8, 8};
    private static final String FLOATS = " 6 12 ";
    /** The tensors' types, by number: values in a block, and its bytes (null: one that is gone). */
    private static final int[][] TENSOR = {{1, 4}, {1, 2}, {32, 18}, {32, 20}, null, null, {32, 22}, {32, 24}, {32, 34}, {32, 36},
            {256, 84}, {256, 110}, {256, 144}, {256, 176}, {256, 210}, {256, 292}, {256, 66}, {256, 74}, {256, 98}, {256, 50},
            {32, 18}, {256, 110}, {256, 82}, {256, 136}, {1, 1}, {1, 2}, {1, 4}, {1, 8}, {1, 8}, {256, 56}, {1, 2}, null, null, null,
            {256, 54}, {256, 66}, null, null, null, {32, 17}, {64, 36}, {128, 18}, {64, 18}, {1, 1}};

    /** Reads the header from the file's start. Throws Refused when it isn't a model Buddy can chat with. */
    static Gguf read(InputStream in, long size) throws IOException {
        return read(in, size, 1, 1);
    }

    /**
     * As above for file no of a model split into count (from 1). What the model is, only the first file says; with several,
     * it may hold nothing else.
     */
    static Gguf read(InputStream in, long size, int no, int count) throws IOException {
        Bytes h = new Bytes(in, size);
        long magic;
        try {
            magic = h.number(4);
        } catch (Refused e) {
            throw new Refused(No.NOT_GGUF);
        }
        if (magic != 0x46554747L) throw new Refused(No.NOT_GGUF); // "GGUF"
        long version = h.number(4);
        if (version != 2 && version != 3) throw new Refused(No.NOT_GGUF); // (the engine reads no other, nor the other byte order)
        long tensors = h.number(8), keys = h.number(8);
        if (tensors < 0 || tensors > MAX_TENSORS || keys < 0 || keys > MAX_KEYS) throw new Refused(No.DAMAGED);

        String arch = "", kind = "";
        boolean template = false;
        Map<String, Long> numbers = new HashMap<>(), sums = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (long i = 0; i < keys; i++) {
            String key = h.string(MAX_KEY);
            if (key.isEmpty() || !seen.add(key)) throw new Refused(No.DAMAGED);
            int type = h.type();
            if (type == STRING) {
                if (key.equals("general.architecture")) arch = h.string(MAX_KEY);
                else if (key.equals("general.type")) kind = h.string(MAX_KEY);
                else {
                    boolean some = h.text() > 0;
                    if (key.equals("tokenizer.chat_template")) template = some;
                }
            } else if (type == ARRAY) {
                int of = h.type();
                long n = h.number(8);
                if (of == ARRAY || n < 0 || n > MAX_ITEMS) throw new Refused(No.DAMAGED);
                if (of == STRING) {
                    for (long j = 0; j < n; j++) h.text();
                } else if (whole(of) && n <= MAX_LAYERS) {
                    long sum = 0;
                    for (long j = 0; j < n; j++) sum += fair(h.number(WIDTH[of]));
                    sums.put(key, sum);
                } else {
                    h.skip(n * WIDTH[of]);
                }
            } else if (whole(type)) {
                numbers.put(key, h.number(WIDTH[type]));
                if (key.equals("general.alignment") && type != UINT32) throw new Refused(No.DAMAGED);
            } else {
                h.skip(WIDTH[type]);
            }
        }
        long split = numbers.getOrDefault("split.count", 0L);
        if (count == 1 && split > 1) throw new Refused(No.PART);
        if (count > 1 && (split != count || numbers.getOrDefault("split.no", -1L) != no - 1)) throw new Refused(No.DAMAGED);
        Gguf g = new Gguf();
        if (no == 1) {
            if (tensors == 0 && count == 1 || !kind.isEmpty() && !kind.equals("model") || arch.equals("clip")) throw new Refused(No.EXTRA);
            if (arch.isEmpty()) throw new Refused(No.DAMAGED);
            // (an embedding model can bring a chat template of the model it was made from, but it pools what it reads)
            if (!template || numbers.getOrDefault(arch + ".pooling_type", 0L) != 0
                    || numbers.getOrDefault(arch + ".attention.causal", 1L) == 0) throw new Refused(No.NO_CHAT);
            g.trained = numbers.getOrDefault(arch + ".context_length", 0L);
            if (g.trained <= 0) throw new Refused(No.DAMAGED);
            if (g.trained < MIN_CONTEXT) throw new Refused(No.SMALL, g.trained);
            g.perToken = perToken(arch, numbers, sums);
        }

        long align = numbers.getOrDefault("general.alignment", 32L);
        if (align <= 0 || Long.bitCount(align) != 1) throw new Refused(No.DAMAGED);
        long last = 0;
        Set<String> names = new HashSet<>();
        try {
            for (long i = 0; i < tensors; i++) {
                if (!names.add(h.string(63))) throw new Refused(No.DAMAGED);
                long dims = h.number(4);
                if (dims > 4) throw new Refused(No.DAMAGED);
                long[] by = {1, 1, 1, 1};
                for (int d = 0; d < dims; d++) if ((by[d] = h.number(8)) < 0) throw new Refused(No.DAMAGED);
                long type = h.number(4), at = h.number(8);
                if (at < 0 || at % align != 0) throw new Refused(No.DAMAGED);
                last = Math.max(last, Math.addExact(at, bytes(type, by)));
            }
            g.end = tensors == 0 ? h.at : Math.addExact((h.at + align - 1) / align * align, last);
        } catch (ArithmeticException e) { // (bigger than any file)
            throw new Refused(No.DAMAGED);
        }
        if (size > 0 && g.end > size) throw new Refused(No.DAMAGED);
        return g;
    }

    /** The start of a file (the first of count) that is still on its way: only what is wrong for sure, however it goes on. */
    static void begun(InputStream in, int count) throws IOException {
        try {
            read(in, 0, 1, count);
        } catch (Refused e) {
            if (e.why != No.DAMAGED) throw e; // (that is also what one that ends in the middle is)
        }
    }

    /** A tensor's size in the file. 0 for a type this doesn't know: then only its start is checked, and the engine says the rest. */
    private static long bytes(long type, long[] by) throws Refused {
        int[] t = type < TENSOR.length ? TENSOR[(int) type] : null;
        if (t == null) return 0;
        if (by[0] % t[0] != 0) throw new Refused(No.DAMAGED);
        long n = Math.multiplyExact(by[0] / t[0], (long) t[1]);
        for (int d = 1; d < 4; d++) n = Math.multiplyExact(n, by[d]);
        return n;
    }

    private static boolean whole(int type) {
        return WIDTH[type] > 0 && !FLOATS.contains(" " + type + " ");
    }

    /** A number of the header that goes into the sum below: one no model has is cut to size, so nothing overflows. */
    private static long fair(long n) {
        return Math.max(0, Math.min(n, 1L << 20));
    }

    /** Each layer keeps a key and a value for every token, of 2 bytes a number (llama.cpp's default, which Buddy leaves). */
    private static long perToken(String arch, Map<String, Long> numbers, Map<String, Long> sums) {
        String a = arch + ".attention.";
        long heads = fair(numbers.getOrDefault(a + "head_count", 0L));
        long one = heads == 0 ? 0 : fair(numbers.getOrDefault(arch + ".embedding_length", 0L)) / heads;
        long layers = fair(numbers.getOrDefault(arch + ".block_count", 0L));
        long all = sums.containsKey(a + "head_count_kv") ? sums.get(a + "head_count_kv") // (one number a layer)
                : fair(numbers.getOrDefault(a + "head_count_kv", heads)) * layers;
        long key = fair(numbers.getOrDefault(a + "key_length", one)), value = fair(numbers.getOrDefault(a + "value_length", one));
        return Math.min(all * (key + value) * 2, 1L << 40);
    }

    /** The file's bytes, one after the other, with how far it is. */
    private static final class Bytes {
        private final InputStream in;
        private final long size;
        private final byte[] b = new byte[1 << 16];
        private int pos, end;
        long at;

        Bytes(InputStream in, long size) {
            this.in = in;
            this.size = size;
        }

        /** There can be n bytes more: asked before any is read, or room is made for them. */
        private void room(long n) throws Refused {
            if (n < 0 || n > MAX_HEADER - at || size > 0 && n > size - at) throw new Refused(No.DAMAGED);
        }

        private void fill() throws IOException {
            pos = 0;
            end = in.read(b, 0, b.length);
            if (end <= 0) {
                end = 0;
                throw new Refused(No.DAMAGED);
            }
        }

        /** A whole number, the lowest byte first. (One of 8 bytes that is too big comes out below zero.) */
        long number(int bytes) throws IOException {
            room(bytes);
            long v = 0;
            for (int i = 0; i < bytes; i++) {
                if (pos == end) fill();
                v |= (b[pos++] & 255L) << 8 * i;
            }
            at += bytes;
            return v;
        }

        int type() throws IOException {
            long t = number(4);
            if (t >= WIDTH.length) throw new Refused(No.DAMAGED);
            return (int) t;
        }

        void skip(long n) throws IOException {
            room(n);
            at += n;
            while (n > 0) {
                if (pos == end) fill();
                int k = (int) Math.min(n, end - pos);
                pos += k;
                n -= k;
            }
        }

        /** Passes over a text; how long it is. */
        long text() throws IOException {
            long n = number(8);
            if (n > MAX_STRING) throw new Refused(No.DAMAGED);
            skip(n);
            return n;
        }

        String string(int max) throws IOException {
            long n = number(8);
            if (n > max) throw new Refused(No.DAMAGED);
            room(n);
            byte[] s = new byte[(int) n];
            for (int i = 0; i < s.length; i++) {
                if (pos == end) fill();
                s[i] = b[pos++];
            }
            at += n;
            return new String(s, StandardCharsets.UTF_8);
        }
    }

    // ------------------------------------------------------------------ what Buddy makes of it

    /**
     * The context an added model runs with: the biggest it was trained for whose memory, with the file's, stays within half
     * of the phone's. That half is a calculation and not a measurement: Android and the apps in use need the rest. With
     * none that fits, the smallest: the engine says itself when it doesn't start.
     */
    static int context(long trained, long perToken, long size, long ram) {
        for (int c : CONTEXTS) if (c <= trained && size + perToken * c <= ram / 2) return c;
        return MIN_CONTEXT;
    }

    /**
     * The model's id from the file's name: it is the copy's file name too, and goes into JSON, addresses and the agents'
     * command lines, so only plain small letters, digits, dots and dashes stay.
     */
    static String id(String file, Predicate<String> taken) {
        String n = stem(file).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.]+", "-").replaceAll("\\.{2,}", ".");
        if (n.length() > 60) n = n.substring(0, 60);
        n = n.replaceAll("^[-.]+|[-.]+$", "");
        if (n.isEmpty()) n = "model"; // (a name in another script)
        String id = OWN + n;
        for (int i = 2; taken.test(id); i++) id = OWN + n + "-" + i;
        return id;
    }

    /** The name of file no of an added model: when it is split into several, the engine finds the others by the first one's. */
    static String file(String id, int no, int count) {
        return id + (count == 1 ? "" : String.format(Locale.ROOT, "-%05d-of-%05d", no, count)) + ".gguf";
    }

    /**
     * The name Buddy shows: the file's, without its ending, line breaks and marks that turn the text around. Nor braces:
     * the name goes into OpenCode's config, which puts a file or a variable in place of {file:path} and {env:NAME}.
     */
    static String title(String file) {
        String n = plain(stem(file));
        return n.isEmpty() ? "GGUF" : n;
    }

    /** A text from outside in one line, as in title; at most 80 characters. */
    static String plain(String s) {
        String n = s.replaceAll("[\\p{Cntrl}\\p{Cf}\\s{}]+", " ").trim();
        return n.codePointCount(0, n.length()) > 80 ? n.substring(0, n.offsetByCodePoints(0, 80)).trim() : n;
    }

    private static String stem(String file) {
        String n = file == null ? "" : file.substring(file.lastIndexOf('/') + 1);
        return n.toLowerCase(Locale.ROOT).endsWith(".gguf") ? n.substring(0, n.length() - 5) : n;
    }
}
