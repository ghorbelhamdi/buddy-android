package app.buddy.assistant;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Buddy's own engine, the only one that runs Qwen4: a program packaged in the APK. A build without it doesn't offer
 * Qwen4 (see OnPhone.offered).
 */
final class BuddyEngine {
    /** Qwen4's model id: in the model list, the engine's command line and the chats that use it. */
    static final String ID = "qwen4-35b-a3b";
    /** The window the engine gives a chat (its own limit: Reference::context in forward.hpp). */
    static final int CONTEXT = 32768;
    static final String BINARY = "libbuddyengine.so";
    static final String DSP = "libbuddy_q8_skel.so";
    /** 2-bit expert overlay next to the model files: enables the GPU decode path ("layers"). */
    static final String OVERLAY = "experts-q8-2bit.bme";
    /** TEST ONLY: smaller experts, put there by hand; used instead of OVERLAY when the file is in the folder. */
    static final String SMALLER = "experts-m.bme";
    /** The file holding how warm the phone may get (see OnPhone.setSkinLimit): the engine reads it every second. */
    static final String LIMIT = "engine-limit";
    /** How agents see the chats' own folders (Buddy's Linux path of the workspace's chats folder). */
    static final String CHAT_FOLDERS = "/root/.buddy/work/chats/";

    /** Live progress the engine rewrites after every step (see OnPhone.workLine), in the on-phone folder. */
    static final String STATUS = "engine-status";

    /**
     * The free memory a start nobody asked for needs (WarmUp), in bytes: the smallest expert cache of 2 GiB, about
     * 3.5 GiB beside it (measured while a long prompt is read), and 1 GiB that stays for the other apps, which Android
     * would close otherwise.
     */
    static final long ROOM = (2048L + 3584 + 1024) << 20;

    /** free: as Android reports it (0: it doesn't say). */
    static boolean hasRoom(long free) {
        return free <= 0 || free >= ROOM;
    }

    static boolean hasOverlay(File models) {
        return overlay(models).isFile();
    }

    static File overlay(File models) {
        File small = new File(models, SMALLER);
        return small.isFile() ? small : new File(models, OVERLAY);
    }

    /** As targets(pick, dsp), with the GPU decode path tried first for Auto and GPU when the overlay is present. */
    static String[] targets(String pick, boolean dsp, boolean overlay) {
        String[] base = targets(pick, dsp);
        if (!overlay || !("auto".equals(pick) || "gpu".equals(pick))) return base;
        String[] all = new String[base.length + 1];
        all[0] = "layers";
        System.arraycopy(base, 0, all, 1, base.length);
        return all;
    }

    static boolean available(String model, File nativeDir) {
        return ID.equals(model) && new File(nativeDir, BINARY).isFile();
    }

    static boolean hasDsp(File nativeDir, String soc) {
        return soc != null && soc.toUpperCase(java.util.Locale.ROOT).startsWith("SM8650")
                && new File(nativeDir, DSP).isFile();
    }

    static String[] targets(String pick, boolean dsp) {
        if ("auto".equals(pick)) return dsp ? new String[]{"adaptive", "gpu", "cpu"} : new String[]{"gpu", "cpu"};
        if ("npu".equals(pick) && dsp) return new String[]{"npu"};
        if ("cpu".equals(pick) || "gpu".equals(pick)) return new String[]{pick};
        return new String[0];
    }

    static ProcessBuilder launch(File nativeDir, File first, File second, int port, String target,
                                 boolean think, String key) {
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Missing local model key.");
        boolean adaptive = "adaptive".equals(target);
        boolean npu = adaptive || "npu".equals(target);
        if ("layers".equals(target)) {
            // every layer on the GPU (Vulkan), routed experts from the 2-bit overlay through a cache of 2 to 4 GiB, by the memory that is free (5 left too little for other apps, such as a screen recorder), MTP drafts
            File overlay = overlay(first.getParentFile());
            if (!overlay.isFile()) throw new IllegalArgumentException("Missing expert overlay.");
            List<String> cmd = new ArrayList<>(Arrays.asList("/system/bin/linker64",
                    new File(nativeDir, BINARY).getAbsolutePath(), "--gguf-dot", "--mtp", "--thermal",
                    "--cache-mib", "2048", "--cache-max-mib", "4096", "--readers", "8", "--gpu-layers", "--overlay", overlay.getAbsolutePath(),
                    first.getAbsolutePath(), second.getAbsolutePath(), "serve", Integer.toString(port), ID));
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true).directory(nativeDir);
            pb.environment().put("LD_LIBRARY_PATH", nativeDir.getAbsolutePath() + ":/system/lib64:/vendor/lib64");
            pb.environment().put("BUDDY_ENGINE_KEY", key);
            pb.environment().put("BUDDY_THINK", think ? "1" : "0");
            // an agent's long system prompt is read once and its state kept on disk (one file, next to the models)
            pb.environment().put("BUDDY_SYSTEM_CACHE_DIR", new File(first.getParentFile().getParentFile(), "engine-cache").getAbsolutePath());
            // where a chat's own details start in an agent's system prompt (its folder, work/chats/<name>): the part
            // before is the same for all chats, so the first chat already keeps that part
            // (one a line, the first found counts: OpenCode's date line comes just before the folder, and changes daily)
            pb.environment().put("BUDDY_SYSTEM_CACHE_CUT", "\nToday's date: \n" + CHAT_FOLDERS);
            pb.environment().put("BUDDY_STATUS_FILE", new File(first.getParentFile().getParentFile(), STATUS).getAbsolutePath());
            pb.environment().put("BUDDY_SKIN_LIMIT_FILE", new File(first.getParentFile().getParentFile(), LIMIT).getAbsolutePath());
            // the shape of each request (token counts, tool names; no text): the Preload card reads it (OnPhone.preloaded)
            pb.environment().put("BUDDY_PROMPT_LOG", new File(first.getParentFile().getParentFile(), "engine-prompts.log").getAbsolutePath());
            pb.environment().put("BUDDY_ERROR_LOG", new File(first.getParentFile().getParentFile(), "engine-errors.log").getAbsolutePath());
            // The engine's faster paths, off in the engine itself: a prompt read in tiles and blocks with the CPU side
            // ahead of the GPU (a long prompt reads about half as fast without them), the speed shown over 8 seconds,
            // and tool calls kept as the model wrote them, so the next request goes on from the kept conversation.
            pb.environment().put("BUDDY_PROMPT_TILE", "32");
            pb.environment().put("BUDDY_DELTA_BLOCK", "8");
            pb.environment().put("BUDDY_ATTN_VEC", "1");
            pb.environment().put("BUDDY_Q5_PAIRS", "1");
            pb.environment().put("BUDDY_PROMPT_CPU", "1");
            pb.environment().put("BUDDY_WRITE_WINDOW", "8");
            pb.environment().put("BUDDY_KEEP_TOOLS", "1");
            // text that repeats something earlier in the chat (edited code, tool calls) is drafted from there
            pb.environment().put("BUDDY_LOOKUP", "1");
            // up to five drafted tokens a step instead of three: faster, most of all on text that repeats. (A saved
            // system cache fits either way: it holds only the state of tokens already read.)
            pb.environment().put("BUDDY_DRAFTS", "5");
            // a long prompt in steps of 2,048 tokens instead of 1,024 (each expert is then read from storage half as
            // often), its tokens given to the draft block eight at a time
            pb.environment().put("BUDDY_PROMPT_CHUNK", "2048");
            pb.environment().put("BUDDY_DRAFT_GROUP", "8");
            return pb;
        }
        if (!npu && !"gpu".equals(target) && !"cpu".equals(target)) throw new IllegalArgumentException("Unsupported device.");
        if (npu && !new File(nativeDir, DSP).isFile()) throw new IllegalArgumentException("Missing Hexagon module.");
        List<String> cmd = new ArrayList<>(Arrays.asList("/system/bin/linker64",
                new File(nativeDir, BINARY).getAbsolutePath(), "--gguf-dot", "--parallel-experts", "--mtp", "--thermal"));
        // Vulkan is eligible only for vocabulary scoring when the GPU is cooler.
        if (adaptive || "gpu".equals(target)) cmd.add("--gpu-output");
        if (npu) cmd.add("--npu");
        cmd.addAll(Arrays.asList(first.getAbsolutePath(), second.getAbsolutePath(), "serve",
                Integer.toString(port), ID));
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true).directory(nativeDir);
        pb.environment().put("LD_LIBRARY_PATH", nativeDir.getAbsolutePath() + ":/system/lib64:/vendor/lib64");
        if (npu) pb.environment().put("ADSP_LIBRARY_PATH", nativeDir.getAbsolutePath());
        pb.environment().put("BUDDY_ENGINE_KEY", key);
        pb.environment().put("BUDDY_THINK", think ? "1" : "0");
        pb.environment().put("BUDDY_STATUS_FILE", new File(first.getParentFile().getParentFile(), STATUS).getAbsolutePath());
        pb.environment().put("BUDDY_SKIN_LIMIT_FILE", new File(first.getParentFile().getParentFile(), LIMIT).getAbsolutePath());
        return pb;
    }

    static boolean orphan(String cmd, int port) {
        return cmd.contains("/" + BINARY + " ") && cmd.endsWith(" serve " + port + " " + ID + " ");
    }

    private BuddyEngine() {}
}
