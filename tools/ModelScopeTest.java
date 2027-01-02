package app.buddy.assistant;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** ModelScope's list against the models Buddy offers (run by tools/modelscope-test.sh). */
public final class ModelScopeTest {
    private static int n, failed;

    private static void check(String what, boolean ok) {
        n++;
        if (ok) return;
        failed++;
        System.out.println("FAIL " + what);
    }

    public static void main(String[] args) throws Exception {
        String code = "";
        for (String f : new String[]{"OnPhone", "Parakeet"})
            code += new String(Files.readAllBytes(Paths.get("app/src/main/java/app/buddy/assistant/" + f + ".java")), StandardCharsets.UTF_8);
        code = code.replaceAll("(?s)EngineVersion TESTED = .*?;", ""); // (a program, which is on GitHub only)
        code = code.replace("BuddyEngine.OVERLAY + \" ", "\"experts-q8-2bit.bme "); // (its name is in BuddyEngine)
        Set<String> seen = new HashSet<>();
        for (String[] f : ModelScope.FILES) {
            String at = ModelScope.address(f[0]), name = f[1].substring(f[1].lastIndexOf('/') + 1);
            check(name + ": a whole checksum", f[0].matches("[0-9a-f]{64}"));
            check(name + ": listed once", seen.add(f[0]));
            // one version, by its number: "master" there changes, and a model of many GB would fail only at its end
            check(name + ": one version of a repository there", at.matches(
                    "https://(modelscope\\.cn|www\\.modelscope\\.ai)/models/[A-Za-z0-9._-]+/[A-Za-z0-9._-]+/resolve/[0-9a-f]{40}/([A-Za-z0-9._-]+/)*[A-Za-z0-9._-]+"));
            check(name + ": a file Buddy offers, by the same name", Pattern.compile("\"" + Pattern.quote(name) + "[\" ][^{}]{0,120}?" + f[0]).matcher(code).find());
        }
        // (a model's checksum stands after its size, a further file's after its name; the programs' are ENGINE's and LIBS')
        Matcher all = Pattern.compile("(?:[0-9]L,|\"[0-9]+\",|\\.gguf|\\.bme)\\s*\"? ?\"?([0-9a-f]{64})").matcher(code);
        int offered = 0;
        for (; all.find(); offered++) check(all.group(1).substring(0, 12) + ": a file Buddy offers is there", ModelScope.address(all.group(1)) != null);
        check("all of Buddy's files seen: " + offered, offered == ModelScope.FILES.length);
        check("another file: none", ModelScope.address("0") == null && ModelScope.address("") == null);
        if (args.length > 0 && args[0].equals("live")) live();
        System.out.println("modelscope: " + n + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static String sha(InputStream in) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        byte[] b = new byte[16384];
        int all = 0;
        for (int k; (k = in.read(b)) > 0 && (all += k) < 1 << 20; ) d.update(b, 0, k);
        StringBuilder s = new StringBuilder();
        for (byte x : d.digest()) s.append(String.format("%02x", x & 255));
        return s.toString();
    }

    /** Asks the site for four bytes of each file, side by side: is it there, and is what it keeps the one with that checksum? */
    private static void live() throws Exception {
        List<Thread> all = new ArrayList<>();
        for (String[] f : ModelScope.FILES) {
            Thread t = new Thread(() -> {
                String said;
                boolean ok = false;
                try {
                    HttpURLConnection h = (HttpURLConnection) new URL(ModelScope.address(f[0])).openConnection();
                    h.setConnectTimeout(20_000);
                    h.setReadTimeout(20_000);
                    h.setRequestProperty("User-Agent", "Buddy");
                    h.setRequestProperty("Range", "bytes=0-3");
                    int code = h.getResponseCode();
                    // (its store names each file by its checksum: /ab/cd/ef…)
                    Matcher m = Pattern.compile("/lfs-objects/([0-9a-f]{2})/([0-9a-f]{2})/([0-9a-f]{60})").matcher(h.getURL().toString());
                    boolean big = m.find();
                    if (!big) { // (a small file comes from the site itself, whole)
                        h.disconnect();
                        h = (HttpURLConnection) new URL(ModelScope.address(f[0])).openConnection();
                        h.setConnectTimeout(20_000);
                        h.setReadTimeout(20_000);
                        h.setRequestProperty("User-Agent", "Buddy");
                    }
                    String kept = big ? m.group(1) + m.group(2) + m.group(3) : sha(h.getInputStream());
                    said = code + " " + h.getHeaderField("Content-Range") + " " + h.getURL().getHost() + " " + kept.substring(0, 12);
                    ok = (big ? code == 206 : h.getResponseCode() == 200) && kept.equals(f[0]);
                    h.disconnect();
                } catch (Exception e) {
                    said = String.valueOf(e);
                }
                synchronized (ModelScopeTest.class) {
                    System.out.println(f[1].substring(f[1].lastIndexOf('/') + 1) + ": " + said);
                    check(f[1] + ": there", ok);
                }
            });
            t.start();
            all.add(t);
        }
        for (Thread t : all) t.join();
    }
}
