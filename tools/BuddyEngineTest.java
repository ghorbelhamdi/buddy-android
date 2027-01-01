package app.buddy.assistant;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

public final class BuddyEngineTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("buddy engine").toFile();
        File exe = new File(dir, BuddyEngine.BINARY);
        File dsp = new File(dir, BuddyEngine.DSP);
        try {
            check(!BuddyEngine.available(BuddyEngine.ID, dir));
            check(exe.createNewFile());
            check(BuddyEngine.available(BuddyEngine.ID, dir));
            check(!BuddyEngine.available("qwen3.5-2b", dir));
            check(Arrays.equals(BuddyEngine.targets("auto", false), new String[]{"gpu", "cpu"}));
            check(BuddyEngine.targets("npu", false).length == 0);
            for (String target : BuddyEngine.targets("auto", false)) {
                boolean gpu = "gpu".equals(target);
                File first = new File(dir, "first.gguf"), second = new File(dir, "second.gguf");
                ProcessBuilder pb = BuddyEngine.launch(dir, first, second, 8772, target, gpu, "private-key");
                List<String> cmd = pb.command();
                check(!cmd.contains("private-key") && "private-key".equals(pb.environment().get("BUDDY_ENGINE_KEY")));
                check((gpu ? "1" : "0").equals(pb.environment().get("BUDDY_THINK")));
                check(cmd.contains("--gpu-output") == gpu && cmd.contains("--thermal") && cmd.contains("--mtp"));
                check(cmd.subList(cmd.size() - 5, cmd.size()).equals(Arrays.asList(
                    first.getAbsolutePath(), second.getAbsolutePath(), "serve", "8772", BuddyEngine.ID)));
                String line = String.join(" ", cmd) + " ";
                check(BuddyEngine.orphan(line, 8772) && !BuddyEngine.orphan(line, 8773));
                check(!BuddyEngine.orphan("other serve 8772 " + BuddyEngine.ID + " ", 8772));
            }
            {
                File one = new File(new File(dir, "models"), "mini.gguf");
                check(BuddyEngine.available(BuddyEngine.MINICPM, dir) && BuddyEngine.runs(BuddyEngine.ID) && !BuddyEngine.runs("qwen3.5-2b"));
                ProcessBuilder pb = BuddyEngine.launchMiniCpm(dir, one, 8772, true, "private-key");
                List<String> cmd = pb.command();
                check(!cmd.contains("private-key") && "private-key".equals(pb.environment().get("BUDDY_ENGINE_KEY")));
                check("1".equals(pb.environment().get("BUDDY_THINK")) && cmd.contains("--gpu-layers") && cmd.contains("--thermal"));
                // the memory for the experts: by what is free, or what the user picked if that fits
                check(cmd.get(cmd.indexOf("--cache-mib") + 1).equals("1800") && cmd.get(cmd.indexOf("--cache-max-mib") + 1).equals("5568"));
                List<String> four = BuddyEngine.launchMiniCpm(dir, one, 8772, true, "private-key", 4096).command();
                check(four.get(four.indexOf("--cache-mib") + 1).equals("4096") && four.get(four.indexOf("--cache-max-mib") + 1).equals("4096"));
                check(BuddyEngine.experts(BuddyEngine.MINICPM, 0, 9000) == 0 && BuddyEngine.experts(BuddyEngine.MINICPM, 5568, 9000) == 5568);
                check(BuddyEngine.experts(BuddyEngine.MINICPM, 5568, 6000) == 4100 && BuddyEngine.experts(BuddyEngine.MINICPM, 4096, 0) == 4096);
                check(BuddyEngine.experts(BuddyEngine.MINICPM, 4096, 1000) == 1800 && BuddyEngine.experts(BuddyEngine.ID, 4096, 8000) == 2800);
                check(BuddyEngine.experts(BuddyEngine.ID, 5568, 14000) == 5120 && BuddyEngine.experts(BuddyEngine.ID, 3072, 5000) == 2048);
                check(cmd.subList(cmd.size() - 6, cmd.size()).equals(Arrays.asList("--shards", "1", one.getAbsolutePath(), "serve", "8772", BuddyEngine.MINICPM)));
                check(new File(dir, BuddyEngine.MINICPM_CACHE).getAbsolutePath().equals(pb.environment().get("BUDDY_SYSTEM_CACHE_DIR")));
                check(pb.environment().get("BUDDY_PROMPT_LOG").endsWith("/" + BuddyEngine.prompts(BuddyEngine.MINICPM))
                        && !BuddyEngine.prompts(BuddyEngine.ID).equals(BuddyEngine.prompts(BuddyEngine.MINICPM)));
                String line = String.join(" ", cmd) + " ";
                check(BuddyEngine.orphan(line, 8772) && !BuddyEngine.orphan(line, 8773));
            }
            // GPU decode path: tried first for Auto and GPU when the overlay sits next to the model files
            check(Arrays.equals(BuddyEngine.targets("auto", false, false), new String[]{"gpu", "cpu"}));
            check(Arrays.equals(BuddyEngine.targets("auto", false, true), new String[]{"layers", "gpu", "cpu"}));
            check(Arrays.equals(BuddyEngine.targets("gpu", false, true), new String[]{"layers", "gpu"}));
            check(Arrays.equals(BuddyEngine.targets("cpu", false, true), new String[]{"cpu"}));
            File overlay = new File(dir, BuddyEngine.OVERLAY);
            check(!BuddyEngine.hasOverlay(dir) && overlay.createNewFile() && BuddyEngine.hasOverlay(dir));
            {
                File first = new File(dir, "first.gguf"), second = new File(dir, "second.gguf");
                ProcessBuilder pb = BuddyEngine.launch(dir, first, second, 8772, "layers", false, "private-key");
                List<String> cmd = pb.command();
                check(cmd.contains("--gpu-layers") && cmd.contains(overlay.getAbsolutePath()) && !cmd.contains("--gpu-output")
                      && !cmd.contains("--npu") && !cmd.contains("private-key"));
                check(cmd.subList(cmd.size() - 5, cmd.size()).equals(Arrays.asList(
                    first.getAbsolutePath(), second.getAbsolutePath(), "serve", "8772", BuddyEngine.ID)));
                check(BuddyEngine.orphan(String.join(" ", cmd) + " ", 8772));
                check("1".equals(pb.environment().get("BUDDY_LOOKUP")) && "5".equals(pb.environment().get("BUDDY_DRAFTS")));
                check("2048".equals(pb.environment().get("BUDDY_PROMPT_CHUNK")) && "8".equals(pb.environment().get("BUDDY_DRAFT_GROUP")));
                check(pb.environment().get("BUDDY_SYSTEM_CACHE_CUT").endsWith("\n" + BuddyEngine.CHAT_FOLDERS));
            }
            Files.delete(overlay.toPath());
            check(!BuddyEngine.hasDsp(dir, "SM8650"));
            check(dsp.createNewFile());
            check(BuddyEngine.hasDsp(dir, "SM8650-AB") && !BuddyEngine.hasDsp(dir, "SM8750"));
            check(Arrays.equals(BuddyEngine.targets("auto", true), new String[]{"adaptive", "gpu", "cpu"}));
            check(Arrays.equals(BuddyEngine.targets("npu", true), new String[]{"npu"}));
            for (String target : new String[]{"adaptive", "npu"}) {
                ProcessBuilder pb = BuddyEngine.launch(dir, new File(dir, "first"), new File(dir, "second"),
                        8772, target, false, "private-key");
                check(pb.command().contains("--npu"));
                check(pb.command().contains("--gpu-output") == "adaptive".equals(target));
                check(dir.getAbsolutePath().equals(pb.environment().get("ADSP_LIBRARY_PATH")));
            }
        } finally {
            Files.deleteIfExists(dsp.toPath());
            Files.deleteIfExists(exe.toPath());
            Files.delete(dir.toPath());
        }
        System.out.println("Buddy Engine optional launcher checks passed");
    }
}
