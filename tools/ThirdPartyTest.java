package app.buddy.assistant;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/** Reads third_party/README.md as the licences sheet does; run by tools/third-party-test.sh. */
public class ThirdPartyTest {
    public static void main(String[] args) throws Exception {
        String readme = new String(Files.readAllBytes(Paths.get("third_party/README.md")), "UTF-8");
        List<ThirdParty.Part> parts = ThirdParty.parts(readme);
        int rows = 0;
        for (String l : readme.split("\n")) if (l.startsWith("|")) rows++;
        check(parts.size() == rows - 2, "every row of the table is a part: " + parts.size() + " of " + (rows - 2));
        for (ThirdParty.Part p : parts) {
            check(!p.name.isEmpty() && !p.version.isEmpty() && !p.licence.isEmpty(), "name, version and licence: " + p.file);
            check(p.url.startsWith("https://"), "a source: " + p.name);
            check(Files.exists(Paths.get("third_party", p.file)), "its licence text is there: " + p.file);
            clean(p.name);
            clean(p.licence);
        }
        List<String> notes = ThirdParty.notes(readme);
        check(notes.size() >= 2, "the paragraphs around the table");
        for (String n : notes) clean(n);
        check(String.join(" ", notes).contains("ONNX Runtime (MIT)"), "Parakeet's credits are in them");
        System.out.println("ThirdParty: all passed (" + parts.size() + " parts)");
    }

    private static void clean(String s) {
        check(!s.contains("`") && !s.contains("**") && !s.contains("](") && !s.contains("|") && !s.contains("\n"), "no Markdown left: " + s);
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
