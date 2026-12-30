package app.buddy.assistant;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** Run by tools/gguf-test.sh: headers made here, good ones and hostile ones; or what the files named say. */
public final class GgufTest {
    private static int checks, failed;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (want.equals(got)) return;
        failed++;
        System.out.println("FAIL " + what + "\n  want: " + want + "\n  got:  " + got);
    }

    /** A file as it is written: number and text sizes 8 bytes, the lowest byte first. */
    private static final class Out {
        final ByteArrayOutputStream b = new ByteArrayOutputStream();

        Out n(int bytes, long v) {
            for (int i = 0; i < bytes; i++) b.write((int) (v >> 8 * i));
            return this;
        }

        Out s(String s) {
            byte[] u = s.getBytes(StandardCharsets.UTF_8);
            n(8, u.length);
            b.write(u, 0, u.length);
            return this;
        }
    }

    /** A small model that is right in all but what a case changes. */
    private static final class File1 {
        long version = 3, tensors = 2, keys = 0;
        final Out kv = new Out(), info = new Out();
        int data = 32 * 18 * 2; // (two tensors of 32 by 32 in blocks of 32: 18 bytes each)
        String arch = "llama";

        File1 text(String k, String v) {
            keys++;
            kv.s(k).n(4, 8).s(v);
            return this;
        }

        File1 num(String k, int type, long v) {
            keys++;
            kv.s(k).n(4, type).n(type == 7 ? 1 : type == 2 ? 2 : type == 10 ? 8 : 4, v);
            return this;
        }

        File1 nums(String k, long... v) {
            keys++;
            kv.s(k).n(4, 9).n(4, 4).n(8, v.length);
            for (long x : v) kv.n(4, x);
            return this;
        }

        File1 words(String k, int n) {
            keys++;
            kv.s(k).n(4, 9).n(4, 8).n(8, n);
            for (int i = 0; i < n; i++) kv.s("w" + i);
            return this;
        }

        /** The keys most models have. */
        File1 usual(long context) {
            return text("general.architecture", arch).text("general.type", "model").num(arch + ".context_length", 4, context)
                    .num(arch + ".block_count", 4, 36).num(arch + ".embedding_length", 4, 2560).num(arch + ".attention.head_count", 4, 32)
                    .num(arch + ".attention.head_count_kv", 4, 8).num(arch + ".attention.key_length", 4, 128)
                    .num(arch + ".attention.value_length", 4, 128).num(arch + ".rope.freq_base", 6, 0x49742400)
                    .words("tokenizer.ggml.tokens", 1000).nums("tokenizer.ggml.token_type", new long[1000])
                    .text("tokenizer.chat_template", "{% for m in messages %}{{ m.content }}{% endfor %}");
        }

        File1 tensor(String name, long type, long at, long... by) {
            info.s(name).n(4, by.length);
            for (long d : by) info.n(8, d);
            info.n(4, type).n(8, at);
            return this;
        }

        File1 usualTensors() {
            return tensor("token_embd.weight", 2, 0, 32, 32).tensor("output.weight", 2, 576, 32, 32);
        }

        byte[] bytes() {
            Out o = new Out();
            o.b.write('G');
            o.b.write('G');
            o.b.write('U');
            o.b.write('F');
            o.n(4, version).n(8, tensors).n(8, keys);
            byte[] k = kv.b.toByteArray(), i = info.b.toByteArray();
            o.b.write(k, 0, k.length);
            o.b.write(i, 0, i.length);
            while (o.b.size() % 32 != 0) o.b.write(0);
            o.b.write(new byte[data], 0, data);
            return o.b.toByteArray();
        }
    }

    private static File1 good(long context) {
        return new File1().usual(context).usualTensors();
    }

    private static String read(byte[] f) {
        return read(f, f.length);
    }

    /** "ok", or why not; whatever else is thrown is a bug. */
    private static String read(byte[] f, long size) {
        try {
            Gguf.read(new ByteArrayInputStream(f), size);
            return "ok";
        } catch (Gguf.Refused e) {
            return e.why + (e.why == Gguf.No.SMALL ? " " + e.trained : "");
        } catch (IOException | RuntimeException e) {
            return e.toString();
        }
    }

    public static void main(String[] a) throws Exception {
        if (a.length > 0) {
            for (String f : a) say(new File(f));
            return;
        }
        headers();
        hostile();
        copies();
        places();
        waits();
        contexts();
        names();
        System.out.println("gguf: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void headers() throws Exception {
        byte[] f = good(131072).bytes();
        check("a good one", read(f), "ok");
        check("its size isn't known", read(f, 0), "ok");
        Gguf g = Gguf.read(new ByteArrayInputStream(f), f.length);
        check("trained for", g.trained, 131072L);
        check("its cache: 36 layers, 8 heads, 128 numbers, twice, 2 bytes each", g.perToken, 36L * 8 * 128 * 2 * 2);
        check("where it ends", g.end, (long) f.length);
        check("version 2", read(version(2)), "ok");
        check("version 1", read(version(1)), "NOT_GGUF");
        check("the other byte order", read(version(0x03000000)), "NOT_GGUF");
        check("a photo", read(new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0, 0, 16, 'J', 'F'}), "NOT_GGUF");
        check("nothing in it", read(new byte[0]), "NOT_GGUF");
        check("three bytes", read(new byte[]{'G', 'G', 'U'}), "NOT_GGUF");
        check("no chat template", read(new File1().text("general.architecture", "llama").num("llama.context_length", 4, 32768)
                .usualTensors().bytes()), "NO_CHAT");
        check("an empty chat template", read(new File1().text("general.architecture", "llama").num("llama.context_length", 4, 32768)
                .text("tokenizer.chat_template", "").usualTensors().bytes()), "NO_CHAT");
        check("an embedding model with a template", read(new File1().usual(32768).num("llama.pooling_type", 4, 3).usualTensors().bytes()), "NO_CHAT");
        check("a model that says it doesn't pool", read(new File1().usual(32768).num("llama.pooling_type", 4, 0).usualTensors().bytes()), "ok");
        check("one that doesn't write word by word", read(new File1().usual(32768).num("llama.attention.causal", 7, 0).usualTensors().bytes()), "NO_CHAT");
        check("a vision projector", read(new File1().text("general.architecture", "clip").text("general.type", "mmproj")
                .usualTensors().bytes()), "EXTRA");
        check("an old one that has no type", read(new File1().text("general.architecture", "clip").usualTensors().bytes()), "EXTRA");
        check("an adapter", read(new File1().text("general.architecture", "llama").text("general.type", "adapter")
                .usualTensors().bytes()), "EXTRA");
        File1 words = new File1().usual(32768);
        words.tensors = 0;
        check("a word list alone", read(words.bytes()), "EXTRA");
        check("a part of a split one", read(new File1().usual(32768).num("split.count", 2, 3).usualTensors().bytes()), "PART");
        check("its first part, which has no tensors", read(noTensors(new File1().usual(32768).num("split.count", 2, 3))), "PART");
        check("split into one", read(new File1().usual(32768).num("split.count", 2, 1).usualTensors().bytes()), "ok");
        // all the files of a split one, as a link brings them: the first says what the model is
        byte[] p1 = new File1().usual(32768).num("split.count", 2, 3).num("split.no", 2, 0).usualTensors().bytes(),
                p2 = new File1().num("split.count", 2, 3).num("split.no", 2, 1).num("split.tensors.count", 5, 6).usualTensors().bytes();
        check("the first of three", part(p1, 1, 3), "ok");
        check("without a tensor", part(noTensors(new File1().usual(32768).num("split.count", 2, 3).num("split.no", 2, 0)), 1, 3), "ok");
        check("the second", part(p2, 2, 3), "ok");
        check("in the third's place", part(p2, 3, 3), "DAMAGED");
        check("in the first's", part(p2, 1, 3), "DAMAGED");
        check("the first in the second's", part(p1, 2, 3), "DAMAGED");
        check("one of three as one of two", part(p1, 1, 2), "DAMAGED");
        check("one that isn't split as one of three", part(f, 1, 3), "DAMAGED");
        check("the first without a chat template", part(new File1().text("general.architecture", "llama").num("llama.context_length", 4, 32768)
                .num("split.count", 2, 3).num("split.no", 2, 0).usualTensors().bytes(), 1, 3), "NO_CHAT");
        // what the first bytes of a download say already: never a no that the rest could turn into a yes
        said(p1, 3, "ok");
        said(f, 1, "ok");
        said(new File1().text("general.architecture", "bert").num("bert.context_length", 4, 32768).usualTensors().bytes(), 1, "NO_CHAT");
        said(good(8192).bytes(), 1, "SMALL");
        said(new File1().text("general.architecture", "clip").usualTensors().bytes(), 1, "EXTRA");
        said(p1, 1, "PART");
        check("the names of its files", Gguf.file("own-a", 1, 1) + " " + Gguf.file("own-a", 2, 3) + " " + Gguf.file("own-a", 12, 200),
                "own-a.gguf own-a-00002-of-00003.gguf own-a-00012-of-00200.gguf");
        check("the second cut off", part(Arrays.copyOf(p2, p2.length - 1), 2, 3), "DAMAGED");
        check("a small context", read(good(8192).bytes()), "SMALL 8192");
        check("just enough", read(good(16384).bytes()), "ok");
        check("no context said", read(new File1().text("general.architecture", "llama").text("tokenizer.chat_template", "x")
                .usualTensors().bytes()), "DAMAGED");
        check("no architecture", read(new File1().text("tokenizer.chat_template", "x").usualTensors().bytes()), "DAMAGED");
        // (the keys can come in any order, and a list can say each layer's heads)
        File1 back = new File1().text("tokenizer.chat_template", "x").num("own.context_length", 10, 40960)
                .nums("own.attention.head_count_kv", 4, 0, 4).num("own.attention.head_count", 4, 8).num("own.embedding_length", 4, 1024)
                .num("own.block_count", 4, 3).text("general.architecture", "own").usualTensors();
        g = Gguf.read(new ByteArrayInputStream(back.bytes()), 0);
        check("heads by layer, and the length of a key from the rest", g.perToken, 8L * (128 + 128) * 2);
        check("another alignment", read(aligned(4096)), "ok");
    }

    /** Cut off anywhere (from the fourth byte on), a file is taken for now or refused as the whole one is. */
    private static void said(byte[] f, int count, String whole) {
        Set<String> all = new HashSet<>();
        String last = "";
        for (int n = 4; n <= f.length; n++) {
            try {
                Gguf.begun(new ByteArrayInputStream(f, 0, n), count);
                last = "ok";
            } catch (Gguf.Refused e) {
                last = e.why.toString();
            } catch (IOException | RuntimeException e) {
                last = e.toString();
            }
            all.add(last);
        }
        check("whole", last, whole);
        check("begun", all, new HashSet<>(Arrays.asList("ok", whole)));
    }

    private static String part(byte[] f, int no, int count) {
        try {
            Gguf.read(new ByteArrayInputStream(f), f.length, no, count);
            return "ok";
        } catch (Gguf.Refused e) {
            return e.why.toString();
        } catch (IOException | RuntimeException e) {
            return e.toString();
        }
    }

    private static byte[] version(long v) {
        File1 f = good(32768);
        f.version = v;
        return f.bytes();
    }

    private static byte[] noTensors(File1 f) {
        f.tensors = 0;
        return f.bytes();
    }

    /** A file whose tensors start at the next multiple of align, and lie that far apart. */
    private static byte[] aligned(int align) {
        File1 f = new File1().usual(32768).num("general.alignment", 4, align);
        f.tensor("a", 2, 0, 32, 32).tensor("b", 2, align, 32, 32);
        f.data = 0;
        byte[] head = f.bytes();
        return Arrays.copyOf(head, (head.length + align - 1) / align * align + align + 576);
    }

    private static void hostile() throws Exception {
        byte[] f = good(32768).bytes();
        check("the last byte missing", read(Arrays.copyOf(f, f.length - 1)), "DAMAGED");
        Set<String> said = new HashSet<>();
        for (int n = 4; n < f.length; n += 7) said.add(read(Arrays.copyOf(f, n)) + " " + read(Arrays.copyOf(f, n), 0));
        said.remove("DAMAGED ok"); // (cut off among its tensors, and nobody said how big it is: found once it is copied)
        check("cut off anywhere", said.toString(), "[DAMAGED DAMAGED]");
        check("the same key twice", read(new File1().usual(32768).num("llama.block_count", 4, 1).usualTensors().bytes()), "DAMAGED");
        check("a key without a name", read(new File1().usual(32768).text("", "x").usualTensors().bytes()), "DAMAGED");
        check("the same tensor twice", read(new File1().usual(32768).tensor("a", 2, 0, 32).tensor("a", 2, 32, 32).bytes()), "DAMAGED");
        check("an alignment of 48", read(new File1().usual(32768).num("general.alignment", 4, 48).usualTensors().bytes()), "DAMAGED");
        check("an alignment of 0", read(new File1().usual(32768).num("general.alignment", 4, 0).usualTensors().bytes()), "DAMAGED");
        check("an alignment that is a yes", read(new File1().usual(32768).num("general.alignment", 7, 1).usualTensors().bytes()), "DAMAGED");
        check("a tensor past the end", read(new File1().usual(32768).tensor("a", 2, 0, 32, 32).tensor("b", 2, 1152, 32, 32).bytes()), "DAMAGED");
        check("a tensor of an unknown type past the end", read(new File1().usual(32768).tensor("a", 99, 0, 32).tensor("b", 99, 1 << 20, 32).bytes()), "DAMAGED");
        check("a tensor of an unknown type", read(new File1().usual(32768).tensor("a", 99, 0, 32).tensor("b", 99, 32, 32).bytes()), "ok");
        check("a tensor that starts askew", read(new File1().usual(32768).tensor("a", 2, 0, 32).tensor("b", 2, 40, 32).bytes()), "DAMAGED");
        check("a tensor before the start", read(new File1().usual(32768).tensor("a", 2, 0, 32).tensor("b", 2, -32, 32).bytes()), "DAMAGED");
        check("half a block", read(new File1().usual(32768).tensor("a", 2, 0, 33).tensor("b", 2, 32, 32).bytes()), "DAMAGED");
        check("bigger than a number holds", read(new File1().usual(32768).tensor("a", 0, 0, 1L << 40, 1L << 40).tensor("b", 2, 32, 32).bytes(), 0), "DAMAGED");
        check("its start and its size together", read(new File1().usual(32768).tensor("a", 0, Long.MAX_VALUE - 31, 1L << 20).tensor("b", 2, 32, 32).bytes(), 0), "DAMAGED");
        check("less than nothing", read(new File1().usual(32768).tensor("a", 0, 0, -1).tensor("b", 2, 32, 32).bytes(), 0), "DAMAGED");
        check("five dimensions", read(new File1().usual(32768).tensor("a", 0, 0, 1, 1, 1, 1, 1).tensor("b", 2, 32, 32).bytes()), "DAMAGED");
        for (long n : new long[]{-1, Long.MAX_VALUE, 1L << 40, 1L << 31, 5 << 20}) {
            File1 t = good(32768), k = good(32768);
            t.tensors = n;
            k.keys = n;
            check(n + " tensors", read(t.bytes(), 0), "DAMAGED");
            check(n + " keys", read(k.bytes(), 0), "DAMAGED");
            check("a name of " + n, read(raw(1, new Out().n(8, n)), 0), "DAMAGED");
            check("a text of " + n, read(raw(1, new Out().s("k").n(4, 8).n(8, n)), 0), "DAMAGED");
            check("a list of " + n, read(raw(1, new Out().s("k").n(4, 9).n(4, 8).n(8, n)), 0), "DAMAGED");
            check("a list of " + n + " numbers", read(raw(1, new Out().s("k").n(4, 9).n(4, 10).n(8, n)), 0), "DAMAGED");
        }
        check("a list of lists", read(raw(1, new Out().s("k").n(4, 9).n(4, 9).n(8, 1)), 0), "DAMAGED");
        check("an unknown type", read(raw(1, new Out().s("k").n(4, 13).n(8, 1)), 0), "DAMAGED");
        check("an unknown type in a list", read(raw(1, new Out().s("k").n(4, 9).n(4, 0xffffffffL).n(8, 1)), 0), "DAMAGED");
        // heads and layers no model has: the sum stays a number, and the context the smallest
        File1 big = new File1().text("general.architecture", "x").text("tokenizer.chat_template", "x").num("x.context_length", 10, Long.MAX_VALUE)
                .num("x.block_count", 10, Long.MAX_VALUE).num("x.attention.head_count_kv", 10, Long.MAX_VALUE)
                .num("x.attention.key_length", 10, Long.MAX_VALUE).num("x.attention.value_length", 10, -1).usualTensors();
        Gguf g = Gguf.read(new ByteArrayInputStream(big.bytes()), 0);
        check("a cache beyond all measure", g.perToken > 0 && Gguf.context(g.trained, g.perToken, 1, 15L << 30) == 16384, true);

        // a header that never ends: key after key with a list of 4 million empty texts (the most work for its bytes)
        long t0 = System.nanoTime();
        final long[] given = {0};
        InputStream forever = new InputStream() {
            private byte[] now = new Out().n(4, 0x46554747).n(4, 3).n(8, 1).n(8, 4096).b.toByteArray();
            private long at, zeros;
            private int key;

            @Override
            public int read() {
                given[0]++;
                if (at < now.length) return now[(int) at++] & 255;
                if (zeros-- > 0) return 0;
                now = new Out().s("k" + key++).n(4, 9).n(4, 8).n(8, 4 << 20).b.toByteArray();
                at = 1;
                zeros = 8L * (4 << 20);
                return now[0] & 255;
            }
        };
        String why;
        try {
            Gguf.read(forever, 0);
            why = "ok";
        } catch (Gguf.Refused e) {
            why = e.why.toString();
        }
        check("a header without end", why, "DAMAGED");
        check("read to its limit and no further", given[0] > 127 << 20 && given[0] <= (128 << 20) + (1 << 16), true);
        check("in a few seconds", (System.nanoTime() - t0) / 1_000_000_000 < 20, true);
        // as many tensors as there may be, each with the longest name
        Out many = new Out();
        char[] name = new char[56];
        Arrays.fill(name, 'n');
        for (int i = 0; i < 65536; i++) many.s(new String(name) + String.format("%07d", i)).n(4, 1).n(8, 1).n(4, 0).n(8, 0);
        File1 most = new File1().usual(32768);
        most.tensors = 65536;
        most.info.b.write(many.b.toByteArray(), 0, many.b.size());
        many = null;
        check("65536 tensors", read(most.bytes()), "ok");

        // any byte changed: taken or refused, and never anything else
        Random r = new Random(190);
        said.clear();
        for (int i = 0; i < 20000; i++) {
            byte[] x = f.clone();
            for (int j = r.nextInt(3); j >= 0; j--) x[r.nextInt(x.length)] = (byte) r.nextInt(256);
            said.add(read(x, r.nextBoolean() ? x.length : 0).replaceAll(" .*", ""));
        }
        for (Gguf.No n : Gguf.No.values()) said.remove(n.toString());
        said.remove("ok");
        check("20000 files with bytes changed", said.toString(), "[]");
    }

    /** A file with one key and what follows it. */
    private static byte[] raw(int keys, Out rest) {
        Out o = new Out();
        o.b.write(new byte[]{'G', 'G', 'U', 'F'}, 0, 4);
        o.n(4, 3).n(8, 1).n(8, keys);
        o.b.write(rest.b.toByteArray(), 0, rest.b.size());
        o.b.write(new byte[64], 0, 64);
        return o.b.toByteArray();
    }

    private static void copies() throws Exception {
        byte[] f = Arrays.copyOf(good(32768).bytes(), 3 << 20); // (more than one piece of the copy)
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long[] at = {0};
        Gguf g = Gguf.take(new ByteArrayInputStream(f), out, f.length, n -> at[0] = n);
        check("the copy", Arrays.equals(out.toByteArray(), f), true);
        check("how far it is", at[0], (long) f.length);
        check("its size", g.size, (long) f.length);
        StringBuilder hex = new StringBuilder();
        for (byte x : java.security.MessageDigest.getInstance("SHA-256").digest(f)) hex.append(String.format("%02x", x));
        check("its checksum", g.sha256, hex.toString());

        ByteArrayOutputStream little = new ByteArrayOutputStream();
        byte[] photo = new byte[5 << 20];
        try {
            Gguf.take(new ByteArrayInputStream(photo), little, photo.length, n -> { });
            check("a photo is copied", true, false);
        } catch (Gguf.Refused e) {
            check("a photo", e.why, Gguf.No.NOT_GGUF);
            check("refused after its first bytes", little.size() <= 1 << 16, true);
        }
        byte[] cut = Arrays.copyOf(good(32768).bytes(), good(32768).bytes().length - 100);
        try {
            Gguf.take(new ByteArrayInputStream(cut), new ByteArrayOutputStream(), 0, n -> { });
            check("a cut off one is taken", true, false);
        } catch (Gguf.Refused e) {
            check("cut off, and its size wasn't known", e.why, Gguf.No.DAMAGED);
        }
        out.reset();
        try {
            Gguf.take(new ByteArrayInputStream(f), out, f.length, n -> {
                if (n > 1 << 20) throw new java.util.concurrent.CancellationException();
            });
            check("a stopped copy goes on", true, false);
        } catch (java.util.concurrent.CancellationException e) {
            check("stopped halfway", out.size() < f.length, true);
        }
    }

    /** Into its place as OwnModels puts it there: whole, or nothing is left of it. */
    private static void places() throws Exception {
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("gguf");
        File models = new File(root.toFile(), "root/.buddy/onphone/models");
        byte[] f = good(32768).bytes();
        try {
            check("a good one is taken", place(root, "own-a", f, false), "ok");
            check("and is there", Arrays.toString(models.list()), "[own-a.gguf]");
            check("a photo isn't", place(root, "own-b", new byte[2 << 20], false), "NOT_GGUF");
            check("nor a cut off one", place(root, "own-b", Arrays.copyOf(f, f.length - 1), false), "DAMAGED");
            check("nor one that is stopped", place(root, "own-b", f, true), "java.util.concurrent.CancellationException");
            check("nothing is left of them", Arrays.toString(models.list()), "[own-a.gguf]");
            java.nio.file.Files.createSymbolicLink(new File(models, ".own-c.gguf.buddy-tmp").toPath(), new File(models, "own-a.gguf").toPath());
            check("a link where it is written", place(root, "own-c", good(65536).bytes(), false), "ok");
            check("leads nowhere", Arrays.equals(java.nio.file.Files.readAllBytes(new File(models, "own-a.gguf").toPath()), f), true);
        } finally {
            try (java.util.stream.Stream<java.nio.file.Path> all = java.nio.file.Files.walk(root)) {
                all.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static String place(java.nio.file.Path root, String id, byte[] f, boolean stop) {
        try {
            LinuxPath.write(root.toFile(), "root/.buddy/onphone/models/" + id + ".gguf", out -> Gguf.take(new ByteArrayInputStream(f), out, f.length, n -> {
                if (stop) throw new java.util.concurrent.CancellationException();
            }), 0600);
            return "ok";
        } catch (Gguf.Refused e) {
            return e.why.toString();
        } catch (IOException | RuntimeException e) {
            return e.toString();
        }
    }

    /** A file whose app stops in the middle, as one does that fetches it from the internet, until it goes on. */
    private static final class Slow extends InputStream {
        final java.util.concurrent.CountDownLatch asked = new java.util.concurrent.CountDownLatch(1), on = new java.util.concurrent.CountDownLatch(1),
                closed = new java.util.concurrent.CountDownLatch(1);
        private final InputStream in;
        private int left;

        Slow(byte[] f, int first) {
            in = new ByteArrayInputStream(f);
            left = first;
        }

        /** Waits as a read in the system does: an interrupt doesn't end it. */
        void hang() {
            asked.countDown();
            while (true) {
                try {
                    on.await();
                    return;
                } catch (InterruptedException ignored) {
                }
            }
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) hang();
            int n = in.read(b, off, len);
            left -= n;
            return n;
        }

        @Override
        public int read() {
            throw new IllegalStateException();
        }

        @Override
        public void close() {
            closed.countDown();
        }
    }

    /** Closes it as soon as the app hangs, as Cancel does. */
    private static void cancelled(OtherApp app, Slow file) {
        new Thread(() -> {
            try {
                file.asked.await();
            } catch (InterruptedException ignored) {
            }
            app.close();
        }).start();
    }

    /** The app a file comes from answers late, or never: Cancel doesn't wait for it. */
    private static void waits() throws Exception {
        java.util.concurrent.TimeUnit sec = java.util.concurrent.TimeUnit.SECONDS;
        byte[] f = Arrays.copyOf(good(32768).bytes(), 3 << 20);
        Slow whole = new Slow(f, Integer.MAX_VALUE);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OtherApp app = new OtherApp()) {
            check("its name", app.ask(() -> "a.gguf"), "a.gguf");
            Gguf.take(app.open(() -> whole), out, f.length, n -> { });
        }
        check("a file from another app", Arrays.equals(out.toByteArray(), f), true);
        check("closed after it", whole.closed.await(5, sec), true);

        Slow late = new Slow(f, Integer.MAX_VALUE);
        OtherApp app = new OtherApp();
        cancelled(app, late);
        try {
            app.open(() -> {
                late.hang();
                return late;
            });
            check("one that isn't given is waited for", true, false);
        } catch (java.util.concurrent.CancellationException e) {
            check("cancelled before the file is there", late.closed.getCount(), 1L);
        }
        late.on.countDown();
        check("one that comes after all is closed", late.closed.await(5, sec), true);
        try {
            app.ask(() -> 1);
            check("asked after that", true, false);
        } catch (java.util.concurrent.CancellationException e) {
            check("not asked after that", true, true);
        }

        Slow half = new Slow(f, 1 << 20);
        OtherApp stops = new OtherApp();
        cancelled(stops, half);
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("gguf");
        File models = new File(root.toFile(), "models");
        try {
            InputStream in = stops.open(() -> half);
            LinuxPath.write(root.toFile(), "models/own-a.gguf", o -> Gguf.take(in, o, f.length, n -> { }), 0600);
            check("a copy that stands still is waited for", true, false);
        } catch (java.util.concurrent.CancellationException e) {
            check("cancelled in the middle: nothing is left", Arrays.toString(models.list()), "[]");
        } finally {
            half.on.countDown();
            models.delete();
            root.toFile().delete();
        }
        check("and its file is closed once the app goes on", half.closed.await(5, sec), true);

        try (OtherApp none = new OtherApp()) {
            check("an app that gives none", none.open(() -> null) == null, true);
            try {
                none.open(() -> {
                    throw new java.io.FileNotFoundException("gone");
                });
                check("one that fails", true, false);
            } catch (java.io.FileNotFoundException e) {
                check("its own words", e.getMessage(), "gone");
            }
            try {
                none.ask(() -> {
                    throw new SecurityException("not yours");
                });
                check("one that refuses", true, false);
            } catch (SecurityException e) {
                check("its own words then", e.getMessage(), "not yours");
            }
        }
    }

    private static void contexts() {
        // Qwen3 4B (2.4 GB; 36 layers of 8 heads of 128): 4.8 GB at 32768, 2.4 GB at 16384. Phones say less than they are sold with
        long size = 2_380_000_000L, token = 147456, gb = 1L << 30;
        check("16 GB", Gguf.context(262144, token, size, 15 * gb), 32768);
        check("12 GB", Gguf.context(262144, token, size, 12_100_000_000L), 24576);
        check("8 GB", Gguf.context(262144, token, size, 7 * gb + gb / 2), 16384);
        check("6 GB: the smallest all the same", Gguf.context(262144, token, size, 5 * gb + gb / 2), 16384);
        check("the phone doesn't say", Gguf.context(262144, token, size, 0), 16384);
        check("a small one on 8 GB", Gguf.context(131072, 30000, 800_000_000L, 7 * gb), 32768);
        check("not more than it was trained for", Gguf.context(16384, 30000, 800_000_000L, 15 * gb), 16384);
        check("trained for 30000", Gguf.context(30000, 30000, 800_000_000L, 15 * gb), 24576);
    }

    private static void names() {
        Set<String> there = new HashSet<>();
        check("id", Gguf.id("Qwen3-4B-Instruct-2507-Q4_K_M.gguf", there::contains), "own-qwen3-4b-instruct-2507-q4-k-m");
        there.add("own-a");
        there.add("own-a-2");
        check("a name that is taken", Gguf.id("A.GGUF", there::contains), "own-a-3");
        check("a way out of the folder", Gguf.id("../../etc/passwd.gguf", there::contains), "own-passwd");
        check("no slash at all", Gguf.id("..\\..\\x", there::contains), "own-x");
        check("a command", Gguf.id("$(reboot);`id` \"'&|.gguf", there::contains), "own-reboot-id");
        check("line breaks", Gguf.id("a\nb\0c.gguf", there::contains), "own-a-b-c");
        check("another script", Gguf.id("\u6a21\u578b.gguf", there::contains), "own-model");
        check("only an ending", Gguf.id(".gguf", there::contains), "own-model");
        check("no name", Gguf.id(null, there::contains), "own-model");
        char[] c = new char[500];
        Arrays.fill(c, 'x');
        c[59] = '-';
        check("a long one", Gguf.id(new String(c) + ".gguf", there::contains).length(), 4 + 59);
        Random r = new Random(1);
        boolean plain = true;
        for (int i = 0; i < 20000; i++) {
            StringBuilder s = new StringBuilder();
            for (int j = r.nextInt(80); j >= 0; j--) s.append((char) (r.nextInt(4) == 0 ? r.nextInt(65536) : 32 + r.nextInt(95)));
            plain &= Gguf.id(s.toString(), x -> false).matches("own-[a-z0-9]([a-z0-9.-]{0,58}[a-z0-9])?");
        }
        check("any name gives a plain id", plain, true);
        check("title", Gguf.title("Qwen3-4B Q4_K_M.gguf"), "Qwen3-4B Q4_K_M");
        check("title without breaks and turned text", Gguf.title("a\n\u202egpj.b\u0007 .gguf"), "a gpj.b");
        check("title without what OpenCode would fill in", Gguf.title("Qwen {file:/root/.buddy/x} {env:KEY}.gguf"), "x env:KEY");
        check("title of nothing", Gguf.title("\u200b.gguf"), "GGUF");
        check("a long title", Gguf.title(new String(c)).length(), 80);
    }

    private static void say(File f) throws IOException {
        long t = System.nanoTime();
        try (InputStream in = new FileInputStream(f)) {
            Gguf g = Gguf.read(in, f.length());
            System.out.println(f.getName() + ": trained for " + g.trained + ", " + g.perToken + " bytes a token, ends at " + g.end + " of " + f.length()
                    + ", with 16 GB " + Gguf.context(g.trained, g.perToken, f.length(), 15L << 30) + ", " + (System.nanoTime() - t) / 1_000_000 + " ms");
        } catch (Gguf.Refused e) {
            System.out.println(f.getName() + ": " + e.why + (e.trained > 0 ? " " + e.trained : ""));
        }
    }
}
