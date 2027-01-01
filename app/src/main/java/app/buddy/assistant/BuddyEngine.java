package app.buddy.assistant;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Buddy's own engine, the only one that runs Qwen4 and MiniCPM5: a program packaged in the APK. A build without it
 * doesn't offer them (see OnPhone.offered).
 */
final class BuddyEngine {
    /** Qwen4's model id: in the model list, the engine's command line and the chats that use it. */
    static final String ID = "qwen4-35b-a3b";
    /** MiniCPM5's: one file, everything on the GPU, nothing beside it to download. */
    static final String MINICPM = "minicpm5-15b";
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
    static final String MINICPM_CACHE = "engine-cache-minicpm5";

    /** The folder of this model's saved starts, and the log of its requests' shapes (in the on-phone folder). */
    static String cache(String model) {
        return MINICPM.equals(model) ? MINICPM_CACHE : "engine-cache";
    }

    static String prompts(String model) {
        return MINICPM.equals(model) ? "engine-prompts-minicpm5.log" : "engine-prompts.log";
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
        return runs(model) && new File(nativeDir, BINARY).isFile();
    }

    /** It is one of the models this engine runs. */
    static boolean runs(String model) {
        return ID.equals(model) || MINICPM.equals(model);
    }

    /**
     * MiniCPM5: its file as the makers publish it. As many of its experts in memory as fit beside 1.6 GB for the other
     * apps (all of them take 5.5 GB), the others read from storage when a token needs them.
     */
    static ProcessBuilder launchMiniCpm(File nativeDir, File model, int port, boolean think, String key) {
        return launchMiniCpm(nativeDir, model, port, think, key, 0);
    }

    /** experts: the memory for them in MiB (see experts()), or 0: as much as is free, within limits. */
    static ProcessBuilder launchMiniCpm(File nativeDir, File model, int port, boolean think, String key, int experts) {
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Missing local model key.");
        File dir = model.getParentFile().getParentFile();
        List<String> cmd = new ArrayList<>(Arrays.asList("/system/bin/linker64",
                new File(nativeDir, BINARY).getAbsolutePath(), "--thermal", "--gpu-layers",
                "--cache-mib", experts > 0 ? "" + experts : "1800", "--cache-max-mib", experts > 0 ? "" + experts : "5568", "--readers", "8", "--shards", "1",
                model.getAbsolutePath(), "serve", Integer.toString(port), MINICPM));
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true).directory(nativeDir);
        java.util.Map<String, String> env = pb.environment();
        env.put("LD_LIBRARY_PATH", nativeDir.getAbsolutePath() + ":/system/lib64:/vendor/lib64");
        env.put("BUDDY_ENGINE_KEY", key);
        env.put("BUDDY_THINK", think ? "1" : "0");
        env.put("BUDDY_KEEP_TOOLS", "1");
        env.put("BUDDY_LOOKUP", "1");
        // (a folder of its own: the saved states in the other one are Qwen4's, and its card counts them)
        env.put("BUDDY_SYSTEM_CACHE_DIR", new File(dir, MINICPM_CACHE).getAbsolutePath());
        env.put("BUDDY_SYSTEM_CACHE_CUT", "\nToday's date: \n" + CHAT_FOLDERS);
        env.put("BUDDY_STATUS_FILE", new File(dir, STATUS).getAbsolutePath());
        env.put("BUDDY_SKIN_LIMIT_FILE", new File(dir, LIMIT).getAbsolutePath());
        env.put("BUDDY_ERROR_LOG", new File(dir, "engine-errors.log").getAbsolutePath());
        env.put("BUDDY_PROMPT_LOG", new File(dir, prompts(MINICPM)).getAbsolutePath());
        return pb;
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
        return launch(nativeDir, first, second, port, target, think, key, 0);
    }

    /** What the user may pick for the experts, in MiB. The last one holds all of MiniCPM5's. */
    static final int[] EXPERTS = {2048, 3072, 4096, 5120, 5568};

    /**
     * The memory for the experts when the user picked an amount: that, or what is free (MiB; 0: unknown) beside the rest of
     * the engine and a little for the phone, and never less than the model's least. 0: nothing was picked.
     */
    static int experts(String model, int picked, long free) {
        if (picked <= 0) return 0;
        boolean mini = MINICPM.equals(model);
        int least = mini ? 1800 : 2048, most = mini ? 5568 : 5120;
        long fits = free <= 0 ? most : free - (mini ? 1300 : 4600) - 600;
        return (int) Math.max(least, Math.min(Math.min(picked, most), fits));
    }

    static ProcessBuilder launch(File nativeDir, File first, File second, int port, String target,
                                 boolean think, String key, int experts) {
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Missing local model key.");
        boolean adaptive = "adaptive".equals(target);
        boolean npu = adaptive || "npu".equals(target);
        if ("layers".equals(target)) {
            // every layer on the GPU (Vulkan), routed experts from the 2-bit overlay through a cache of 2 to 4 GiB, by the memory that is free (5 left too little for other apps, such as a screen recorder), MTP drafts
            File overlay = overlay(first.getParentFile());
            if (!overlay.isFile()) throw new IllegalArgumentException("Missing expert overlay.");
            List<String> cmd = new ArrayList<>(Arrays.asList("/system/bin/linker64",
                    new File(nativeDir, BINARY).getAbsolutePath(), "--gguf-dot", "--mtp", "--thermal",
                    "--cache-mib", experts > 0 ? "" + experts : "2048", "--cache-max-mib", experts > 0 ? "" + experts : "4096", "--readers", "8", "--gpu-layers", "--overlay", overlay.getAbsolutePath(),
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
        return cmd.contains("/" + BINARY + " ") && (cmd.endsWith(" serve " + port + " " + ID + " ") || cmd.endsWith(" serve " + port + " " + MINICPM + " "));
    }

    private BuddyEngine() {}
}
