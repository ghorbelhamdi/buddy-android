package app.buddy.assistant;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The AI chip (TPU) of a Pixel with a Tensor G5, for the one model Google publishes compiled for it: Google's LiteRT-LM runs
 * it, in a program of its own (TpuServer). llama.cpp has no code for this chip, nor for its GPU that gives right answers.
 * Its three libraries come from Google's own Maven server, each checked, and run from a folder outside Buddy's Linux.
 */
final class TpuEngine {
    static final String ID = "gemma-4-e2b-tpu";
    /** Compiled into the model: it can't be more. */
    static final int CONTEXT = 4096;
    /** Of the earlier chat, in bytes, what such a window has room for beside the instructions, the tools and the answer. */
    static final int HISTORY = 2_400;
    /** Raise it with every change of LIBS: the folder is then fetched anew. */
    private static final String VERSION = "litertlm-0.21.0 litert-2.5.0";
    private static final String FROM = "https://dl.google.com/android/maven2/com/google/ai/edge/";
    /** {library, its archive, the archive's SHA-256, and its size in bytes}. */
    private static final String[][] LIBS = {
            {"liblitertlm_jni.so", "litertlm/litertlm-android/0.21.0/litertlm-android-0.21.0.aar",
                    "d1a875b6087d9eacbc9bc08a8e516f3a4165184ab65b0a31cb4dfc22f086650b", "9777517"},
            {"libLiteRt.so", "litert/litert-ynnpack/2.5.0/litert-ynnpack-2.5.0.aar",
                    "65caeba494f78e7e7181a708eb670a4cd8ac7366b4e136e5f0ffbe1f0ce9aff4", "12255923"},
            {"libLiteRtDispatch_GoogleTensor.so",
                    "litert/litert-npu-runtime-google-tensor/2.5.0/litert-npu-runtime-google-tensor-2.5.0.aar",
                    "59d8d5ca02987f7b593085f4796626ed3fb3dff72fff93322b928eca937c519c", "532941"},
    };
    private static final String NOTE = "version";

    private TpuEngine() {
    }

    static boolean runs(String model) {
        return ID.equals(model);
    }

    /** This phone has the chip the model was compiled for (a file for one Tensor doesn't run on another). */
    static boolean chip() {
        return Edition.DOWNLOADED_NATIVE && OnPhone.tensor();
    }

    private static File dir(Context c) {
        return new File(c.getNoBackupFilesDir(), "onphone/tpu");
    }

    static boolean ready(Context c) {
        if (!chip()) return false;
        for (String[] l : LIBS) if (!new File(dir(c), l[0]).isFile()) return false;
        try {
            return VERSION.equals(new String(java.nio.file.Files.readAllBytes(new File(dir(c), NOTE).toPath()), java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            return false;
        }
    }

    /** Bytes of the archives that are through, while they're fetched (the one on its way: OnPhone.engineProgress). */
    static volatile long fetched;

    static long size() {
        long n = 0;
        for (String[] l : LIBS) n += Long.parseLong(l[3]);
        return n;
    }

    /** Fetches one archive into Buddy's Linux: null when it's there, else why not (OnPhone.get). */
    interface Fetch {
        String get(String url, String sha256);
    }

    /** Fetches the libraries; null once they're in place. archive: where fetch puts each one. */
    static String fetch(Context c, File archive, Fetch fetch) {
        File to = dir(c), fresh = new File(to.getParentFile(), "tpu.new"), tmp = new File(to.getParentFile(), "tpu.aar");
        Linux.deleteTree(fresh);
        fetched = 0;
        try {
            if (!fresh.mkdirs()) return "Couldn't make the engine's folder.";
            for (String[] l : LIBS) {
                String err = fetch.get(FROM + l[1], l[2]);
                if (err != null) return err;
                boolean right = EngineFiles.copy(archive, tmp, l[2]); // (what is unpacked is what was checked)
                //noinspection ResultOfMethodCallIgnored
                archive.delete();
                if (!right) return "The download didn't match its checksum. Try again.";
                fetched += Long.parseLong(l[3]);
                unpack(tmp, "jni/arm64-v8a/" + l[0], new File(fresh, l[0]));
            }
            java.nio.file.Files.write(new File(fresh, NOTE).toPath(), VERSION.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Linux.deleteTree(to);
            return fresh.renameTo(to) ? null : "Couldn't put the engine in place.";
        } catch (IOException | RuntimeException e) {
            return String.valueOf(e.getMessage());
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            Linux.deleteTree(fresh);
        }
    }

    private static void unpack(File zip, String name, File to) throws IOException {
        try (ZipInputStream in = new ZipInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(zip), 65536))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (!name.equals(e.getName())) continue;
                try (OutputStream out = new java.io.FileOutputStream(to)) {
                    copy(in, out);
                }
                // (Android loads code an app downloaded only from files nobody can write to)
                if (!to.setReadOnly()) throw new IOException("Couldn't protect " + to.getName() + ".");
                return;
            }
        }
        throw new IOException("The archive has no " + name + ".");
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] b = new byte[65536];
        for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
    }

    static void delete(Context c) {
        Linux.deleteTree(dir(c));
        Linux.deleteTree(cache(c));
    }

    private static File cache(Context c) {
        return new File(c.getCacheDir(), "tpu");
    }

    /** TpuServer with this model, as a program beside Buddy: Android's own launcher for Java programs, with Buddy's APK. */
    static ProcessBuilder launch(Context c, File model, int port, String key) {
        //noinspection ResultOfMethodCallIgnored
        cache(c).mkdirs();
        ProcessBuilder pb = new ProcessBuilder("/system/bin/app_process64", "-Djava.class.path=" + c.getPackageCodePath(), "/system/bin",
                TpuServer.class.getName(), String.valueOf(port), ID, model.getAbsolutePath(), dir(c).getAbsolutePath(),
                cache(c).getAbsolutePath(), String.valueOf(CONTEXT)).redirectErrorStream(true);
        pb.environment().put("LLAMA_API_KEY", key);
        return pb;
    }

    /** Is this command line one of TpuServer's on this port (one left behind when Buddy was closed)? */
    static boolean orphan(String cmd, int port) {
        return cmd.contains(" " + TpuServer.class.getName() + " " + port + " ");
    }
}
