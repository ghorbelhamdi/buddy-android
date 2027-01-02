package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Writes what an app's agents are told into a folder, a file for each text, for tools/prompt-diff.sh: the prompts, the
 * skill, the guide, the server's instructions, the live voice's prompt and the lists of tools. It runs against the
 * app's own classes on a computer, with stand-ins for Android and for what those lists ask the phone.
 *
 * AgentTexts <the app's files at that commit> <github|play> <on|off: agents can use the phone's screen> <folder to write>
 */
final class AgentTexts {
    private static Path root, out;

    public static void main(String[] a) throws Exception {
        root = Paths.get(a[0]);
        boolean full = !a[1].equals("play"), screen = a[2].equals("on");
        out = Paths.get(a[3]);
        Files.createDirectories(out);

        Field unsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        sun.misc.Unsafe make = (sun.misc.Unsafe) unsafe.get(null); // (Android's constructors have no code here)
        BuddyCore core = (BuddyCore) make.allocateInstance(BuddyCore.class);
        BuddyCore.core = core;
        if (screen) {
            Object tools = make.allocateInstance(Class.forName("app.buddy.assistant.ScreenTools"));
            Method list = ToolProvider.class.getDeclaredMethod("list", JSONArray.class);
            core.layer = (ScreenLayer) Proxy.newProxyInstance(AgentTexts.class.getClassLoader(), new Class<?>[]{ScreenLayer.class},
                    (p, m, args) -> {
                        if (m.getName().equals("list")) return list.invoke(tools, args);
                        if (m.getName().equals("ready") || m.getName().equals("local")) return true;
                        if (m.getName().equals("state")) return 0;
                        return m.getReturnType() == boolean.class ? (Object) false : null;
                    });
        }

        // the prompts: put together from their parts, or whole in one file as they were before
        String parts = null;
        for (String p : new String[]{"screen/res/raw/screen_prompt.md", "full/res/raw/screen_prompt.md", "full/res/raw/full_prompt.md"}) {
            Path f = root.resolve("app/src/" + p);
            if (Files.exists(f) && full && screen) parts = parts == null ? PromptParts.join(read(f)) : PromptParts.join(parts, read(f));
        }
        String edition = "app/src/" + (full ? "full" : "play") + "/assets/linux-edition/";
        for (String n : new String[]{"system-prompt.md", "lite-prompt.md", "small-prompt.md", "browser-prompt.md"}) {
            if (Files.exists(root.resolve("linux/" + n))) write(n, fill(read(root.resolve("linux/" + n)), parts)); // (an older commit has fewer)
        }
        String off = full && !screen ? "-off" : "";
        Path install = root.resolve(edition + "android-app-install" + off + ".md");
        write("SKILL.md", read(root.resolve("linux/android-app/SKILL.md")) + (Files.exists(install) ? read(install) : ""));
        Path guide = root.resolve(edition + "GUIDE.md");
        write("GUIDE.md", read(Files.exists(guide) ? guide : root.resolve("linux/GUIDE.md")));
        write("AGENTS.md", read(root.resolve("linux/AGENTS.md")));
        Path lite = root.resolve(edition + "lite-install" + off + ".md");
        if (Files.exists(lite)) write("lite-install.md", read(lite));
        if (parts != null) {
            Map<String, String> with = PromptParts.blocks(parts), without = PromptParts.blocks(null);
            write("screen-prompt.md", PromptParts.added(read(root.resolve("linux/system-prompt.md")), with, without) + "\n"
                    + PromptParts.added(read(root.resolve("linux/browser-prompt.md")), with, without) + "\n");
        }

        write("mcp-instructions.txt", text("McpServer", screen ? "INSTRUCTIONS" : "NO_SCREEN"));
        write("live-voice.txt", text("CodexLive", screen ? "PROMPT" : "NO_SCREEN"));

        // the tools as an agent gets them, and as a lite chat does: on Qwen4's fixed list, and with nothing or everything
        // loaded, with a team and without
        tools("tools.json", all(core));
        Sessions.Session chat = (Sessions.Session) make.allocateInstance(Sessions.Session.class);
        Field groups = Sessions.Session.class.getDeclaredField("liteGroups");
        Set<String> loaded = Collections.synchronizedSet(new LinkedHashSet<>());
        make.putObject(chat, make.objectFieldOffset(groups), loaded);
        for (int team = 0; team < 2; team++) {
            if (team == 1) chat.team = (Team) make.allocateInstance(Team.class);
            String n = team == 1 ? "-team" : "";
            loaded.clear();
            Models.ref = "@onphone/qwen4-35b-a3b";
            tools("tools-qwen4" + n + ".json", Lite.filter(all(core), chat));
            Models.ref = "@onphone/another";
            tools("tools-lite" + n + ".json", Lite.filter(all(core), chat));
            for (String g : new String[]{"screen", "info", "quick", "browser", "schedule", "advanced"}) loaded.add(g);
            tools("tools-lite-loaded" + n + ".json", Lite.filter(all(core), chat));
        }
    }

    /** Every tool with nothing switched off: without a layer for the screen, those that need one aren't offered (ToolSwitch). */
    private static JSONArray all(BuddyCore core) throws Exception {
        JSONArray list = new Tools(core).list(), out = new JSONArray();
        for (int i = 0; i < list.length(); i++) {
            JSONObject t = list.getJSONObject(i);
            if (core.layer != null || !ToolSwitch.needsScreen(t.optString("name"))) out.put(t);
        }
        return out;
    }

    /** The prompt with its marks filled, where it has any (Helper.prompt). */
    private static String fill(String base, String parts) throws Exception {
        if (!base.contains("{{")) return base;
        Map<String, String> blocks = PromptParts.blocks(parts);
        Field guide = Edition.class.getDeclaredField("GUIDE_URL");
        guide.setAccessible(true);
        blocks.put("guide", (String) guide.get(null));
        return PromptParts.fill(base, blocks);
    }

    /** A text a class keeps in a field. */
    private static String text(String type, String field) throws Exception {
        Field f = Class.forName("app.buddy.assistant." + type).getDeclaredField(field);
        f.setAccessible(true);
        return (String) f.get(null);
    }

    private static void tools(String name, JSONArray list) throws Exception {
        StringBuilder b = new StringBuilder(); // (a line each, so a difference shows which)
        JSONArray given = Tools.forAgent(list);
        for (int i = 0; i < given.length(); i++) b.append(given.getJSONObject(i)).append('\n');
        write(name, b.toString());
    }

    private static String read(Path f) throws IOException {
        return new String(Files.readAllBytes(f), StandardCharsets.UTF_8);
    }

    private static void write(String name, String text) throws IOException {
        Files.write(out.resolve(name), text.getBytes(StandardCharsets.UTF_8));
    }
}
