package app.buddy.assistant;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * llama.cpp's engine, from the archive downloaded in Buddy's Linux to the folder it runs from (OnPhone.engineDir), which is
 * outside that Linux: what the agents can write to is never started. The bytes that are unpacked are the ones that were
 * checked. No Android here: tools/engine-files-test.sh tries it.
 */
final class EngineFiles {
    private EngineFiles() {
    }

    /** Copies from to to, and says whether the bytes written have this SHA-256. */
    static boolean copy(File from, File to, String sha256) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) {
                md.update(b, 0, n);
                out.write(b, 0, n);
            }
        }
        StringBuilder hex = new StringBuilder();
        for (byte x : md.digest()) hex.append(String.format("%02x", x));
        return hex.toString().equals(sha256);
    }

    /** Puts llama-server and its libraries from the unpacked archive into to/bin and to/lib. Throws with why it can't. */
    static void pick(File unpacked, File to) throws IOException {
        File server = find(unpacked, 0);
        if (server == null) throw new IOException("The engine has no llama-server.");
        File top = server.getParentFile(), bin = new File(to, "bin"), lib = new File(to, "lib");
        File[] libs = (top.getName().equals("bin") ? new File(top.getParentFile(), "lib") : top).listFiles();
        if (!bin.mkdirs() || !lib.mkdirs()) throw new IOException("Couldn't make the engine's folder.");
        trim(server, new File(bin, "llama-server"));
        for (File f : libs == null ? new File[0] : libs) {
            String n = f.getName();
            if (!f.isFile() || !n.matches("lib.*\\.so")) continue;
            if (n.endsWith("-impl.so") && !n.equals("libllama-server-impl.so")) continue; // (the other programs' parts)
            trim(f, new File(lib, n));
        }
        if (!new File(lib, "libllama.so").isFile()) throw new IOException("The engine has no libllama.so.");
    }

    private static File find(File dir, int depth) {
        File f = new File(dir, "llama-server");
        if (f.isFile()) return f;
        File[] in = dir.listFiles(File::isDirectory);
        if (in != null && depth < 4) for (File d : in) if ((f = find(d, depth + 1)) != null) return f;
        return null;
    }

    /**
     * Copies a program or library without its debug symbols, which are most of the official build (about 230 MB, 30 without):
     * what is loaded, then the section table with only the sections that are loaded, as Android's loader looks there too.
     * One this doesn't know (the NPU's own, 32-bit) is copied whole.
     */
    static void trim(File from, File to) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(from, "r"); RandomAccessFile out = new RandomAccessFile(to, "rw")) {
            out.setLength(0);
            long size = in.length(), end = size;
            byte[] head = new byte[64], table = null;
            if (size >= 64) in.readFully(head);
            ByteBuffer h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
            boolean elf64 = h.getInt(0) == 0x464c457f && head[4] == 2 && head[5] == 1;
            long ph = h.getLong(32), sh = h.getLong(40);
            int phs = h.getShort(56) & 0xffff, shs = h.getShort(60) & 0xffff, names = h.getShort(62) & 0xffff;
            if (elf64 && h.getShort(54) == 56 && h.getShort(58) == 64 && names < shs
                    && ph > 0 && ph + 56L * phs <= size && sh > 0 && sh + 64L * shs <= size) {
                long kept = Math.max(64, ph + 56L * phs);
                ByteBuffer p = read(in, ph, 56 * phs);
                for (int i = 0; i < phs; i++) kept = Math.max(kept, p.getLong(56 * i + 8) + p.getLong(56 * i + 32));
                ByteBuffer s = read(in, sh, 64 * shs);
                List<Integer> away = new ArrayList<>();
                for (int i = 1; i < shs; i++) {
                    int type = s.getInt(64 * i + 4);
                    if ((s.getLong(64 * i + 8) & 2) != 0) { // (loaded, but for .bss, which has no bytes)
                        if (type != 8) kept = Math.max(kept, s.getLong(64 * i + 24) + s.getLong(64 * i + 32));
                    } else if (i != names) away.add(i);
                }
                long nameSize = s.getLong(64 * names + 32), at = kept, tableAt = (kept + nameSize + 7) & ~7L;
                if (kept <= size && nameSize >= 0 && nameSize < 1 << 20 && s.getLong(64 * names + 24) + nameSize <= size
                        && tableAt + 64L * shs < size) {
                    byte[] n = read(in, s.getLong(64 * names + 24), (int) nameSize).array();
                    for (int i : away) for (int b = 0; b < 64; b++) s.put(64 * i + b, (byte) 0);
                    s.putLong(64 * names + 24, at);
                    out.seek(at);
                    out.write(n);
                    out.seek(tableAt);
                    table = s.array();
                    out.write(table);
                    h.putLong(40, tableAt);
                    end = kept;
                }
            }
            in.seek(0);
            out.seek(0);
            byte[] b = new byte[65536];
            for (long left = end; left > 0; ) {
                int n = in.read(b, 0, (int) Math.min(b.length, left));
                if (n < 0) throw new IOException("The engine's files are cut off.");
                out.write(b, 0, n);
                left -= n;
            }
            if (table != null) {
                out.seek(0);
                out.write(head);
            }
        }
    }

    private static ByteBuffer read(RandomAccessFile in, long at, int size) throws IOException {
        byte[] b = new byte[size];
        in.seek(at);
        in.readFully(b);
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }
}
