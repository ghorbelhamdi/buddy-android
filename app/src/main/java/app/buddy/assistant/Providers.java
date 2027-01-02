package app.buddy.assistant;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The services saved in Buddy (Settings → Agents and models): a key at a service online (OpenRouter, Anthropic,
 * OpenAI, DeepSeek…) or a server of the user's own (Ollama, LM Studio, llama.cpp), each with an Anthropic-style address
 * (Claude Code, OpenCode, Pi), an OpenAI-style one (OpenCode, Pi, and Codex when it has the Responses API), or both,
 * and the models it lists. A chat picks one of its models in the model sheet ("@id/model"); an agent can also use one
 * by default. Keys stay in Secrets and never enter Buddy's Linux: the agents talk to Relay, which adds them. Linux
 * only gets $D/providers/&lt;id&gt;.json (no key), so buddy-run knows how to point each agent there.
 */
final class Providers {
    static final class P {
        final String id;
        String name = "", anthropic = "", openai = "";
        /** [{id, name, window, efforts}] (see Relay.models). */
        JSONArray models = new JSONArray();
        /** The model a chat on Default uses when this service is an agent's default ("": the first listed). */
        String model = "";
        /** The models the pickers show (empty: all of them; OpenRouter lists hundreds). */
        java.util.Set<String> shown = new java.util.LinkedHashSet<>();
        /** Switched off by the user: its key stays saved, but no chat or agent uses it and Buddy doesn't call it. */
        boolean off;

        /** A server on this phone or the user's own network (Ollama, LM Studio, llama.cpp…). */
        boolean local() {
            return isLocal(openai.isEmpty() ? anthropic : openai);
        }

        P(String id) {
            this.id = id;
        }

        /**
         * At an address known to have no Responses API (a preset marked "chat": its address answered 404 there when
         * asked, 2026-11-24), so Codex can't use it; OpenCode and Pi, which send Chat Completions, can.
         */
        boolean chatOnly() {
            String mine = openai.replaceAll("/+$", "");
            if (mine.isEmpty()) return false;
            for (String[] pre : PRESETS) if ("chat".equals(pre[3]) && pre[2].replaceAll("/+$", "").equals(mine)) return true;
            return false;
        }

        /** Can this agent use it? */
        boolean fits(String agent) {
            // models on this phone: OpenCode only, where their chats get lite mode (see Lite)
            if (OnPhone.ID.equals(id)) return "opencode".equals(agent);
            if ("claude".equals(agent)) return !anthropic.isEmpty();
            // an OpenAI-style service is taken to have the Responses API (if not, the agent says so), except the ones
            // known to have none (see chatOnly)
            if ("codex".equals(agent)) return !openai.isEmpty() && !chatOnly();
            // OpenCode, Pi and Hermes take either kind of address (the OpenAI-style one when it has both: Chat Completions)
            return ("opencode".equals(agent) || "pi".equals(agent) || "hermes".equals(agent)) && (!anthropic.isEmpty() || !openai.isEmpty());
        }

        /** The models the pickers offer: the ones picked to show, or the ones that can chat. chosen: as in choosable. */
        JSONArray offered(String... chosen) {
            if (shown.isEmpty()) return choosable(chosen);
            JSONArray out = new JSONArray();
            for (int i = 0; i < models.length(); i++) {
                JSONObject m = models.optJSONObject(i);
                if (m != null && shown.contains(m.optString("id"))) out.put(m);
            }
            return out.length() == 0 ? choosable(chosen) : out;
        }

        /** The models worth picking from: those that can chat, and any chosen already (here, or by the caller: chosen). */
        JSONArray choosable(String... chosen) {
            if (OnPhone.ID.equals(id)) return models; // (the ones on this phone all can: a file's name says nothing, see Gguf)
            java.util.Set<String> keep = new java.util.HashSet<>(shown);
            keep.add(model);
            for (String m : chosen) keep.add(m);
            return pickable(models, keep);
        }

        String defaultModel() {
            if (!model.isEmpty() || models.length() == 0) return model;
            List<String> chat = OnPhone.ID.equals(id) ? new ArrayList<>() : chatModels(offered()); // (as in choosable)
            return chat.isEmpty() ? offered().optJSONObject(0).optString("id") : chat.get(0);
        }

        JSONObject modelInfo(String m) {
            for (int i = 0; i < models.length(); i++) {
                JSONObject o = models.optJSONObject(i);
                if (o != null && o.optString("id").equals(m)) return o;
            }
            return null;
        }

        String host() {
            String h = android.net.Uri.parse(!openai.isEmpty() ? openai : anthropic).getHost();
            return h == null ? "" : h;
        }
    }

    /** Presets for the editor: name, Anthropic-style address, OpenAI-style address, Chat Completions only. */
    static final String[][] PRESETS = {
            {"DeepSeek", "https://api.deepseek.com/anthropic", "https://api.deepseek.com", ""},
            {"OpenRouter", "https://openrouter.ai/api", "https://openrouter.ai/api/v1", ""}, // (has a Responses API: asked 2026-11-24)
            {"AI/ML API", "", "https://api.aimlapi.com/v1", ""}, // (has a Responses API: asked 2026-12-14; models: see Relay)
            {"Anthropic", "https://api.anthropic.com", "", ""},
            {"OpenAI", "", "https://api.openai.com/v1", ""},
            // (each address as the service's own docs give it; "chat" where they show no Responses API there)
            {"Google AI Studio", "", "https://generativelanguage.googleapis.com/v1beta/openai", "chat"},
            {"Mistral", "", "https://api.mistral.ai/v1", ""},
            {"xAI", "", "https://api.x.ai/v1", ""},
            {"Groq", "", "https://api.groq.com/openai/v1", ""},
            {"Cerebras", "", "https://api.cerebras.ai/v1", "chat"},
            // your own server: on this phone as given, or on a PC with its address on your network instead of localhost
            {"Ollama", "", "http://localhost:11434/v1", ""},
            {"LM Studio", "", "http://localhost:1234/v1", ""},
            {"llama.cpp", "", "http://localhost:8080/v1", ""},
    };

    /**
     * An address on this phone or on the user's own network (private IPv4 ranges, Tailscale's 100.64/10, *.local,
     * a device's full Tailscale name): plain http is accepted there, and no API key is needed.
     */
    static boolean isLocal(String url) {
        return localHost(url == null || url.isEmpty() ? null : android.net.Uri.parse(url).getHost());
    }

    static boolean localHost(String h) {
        if (h == null) return false;
        h = h.toLowerCase(java.util.Locale.ROOT);
        if (h.equals("localhost") || h.endsWith(".local")) return true;
        // (device.tailnet.ts.net, whole: the host comes decoded, and "example.com/.ts.net" is no device)
        if (h.matches("([a-z0-9-]+\\.){2,}ts\\.net")) return true;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)\\.(\\d+)\\.\\d+\\.\\d+").matcher(h);
        if (!m.matches()) return false;
        int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2));
        return a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b >= 16 && b <= 31)
                || (a == 100 && b >= 64 && b <= 127);
    }

    private static List<P> cache;

    private Providers() {
    }

    static synchronized List<P> all() {
        if (cache != null) return cache;
        cache = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(Prefs.providers(BuddyApp.context()));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                P p = new P(o.getString("id"));
                p.name = o.optString("name");
                p.anthropic = o.optString("anthropic");
                p.openai = o.optString("openai");
                p.model = o.optString("model");
                p.off = o.optBoolean("off");
                JSONArray m = o.optJSONArray("models");
                if (m != null) p.models = m;
                JSONArray sh = o.optJSONArray("shown");
                for (int j = 0; sh != null && j < sh.length(); j++) p.shown.add(sh.getString(j));
                cache.add(p);
            }
        } catch (Exception ignored) {
        }
        return cache;
    }

    static synchronized P find(String id) {
        for (P p : all()) if (p.id.equals(id)) return p;
        return null;
    }

    /** The services this agent can use now: the ones that fit it and aren't switched off. */
    static synchronized List<P> forAgent(String agent) {
        List<P> out = new ArrayList<>();
        for (P p : all()) if (!p.off && p.fits(agent)) out.add(p);
        return out;
    }

    /**
     * Switches a service off or on again (on its screen). Off, its key and settings stay, but the pickers
     * don't offer it, an agent that used it by default goes back to its own (and returns to it when it's on again),
     * a chat set to one of its models says so instead of running, and Buddy doesn't ask it for its models.
     */
    static synchronized void setOff(Context c, P p, boolean off) {
        p.off = off;
        try {
            store(c);
        } catch (Exception ignored) {
        }
    }

    /** A chat's model when it's a service's: "@id/model". */
    static String ref(P p, String model) {
        return "@" + p.id + "/" + model;
    }

    /** "@id/model" → the service, or null (a plan model, or a service since removed). */
    static P of(String ref) {
        if (ref == null || !ref.startsWith("@") || ref.indexOf('/') < 0) return null;
        return find(ref.substring(1, ref.indexOf('/')));
    }

    /** "@id/model" → "model". */
    static String model(String ref) {
        return ref.substring(ref.indexOf('/') + 1);
    }

    static String secretName(String id) {
        return "provider_" + id;
    }

    /** Adds or updates a service (key: null keeps the saved one), then writes Linux's view of the list. */
    static synchronized void save(Context c, P p, String key) throws Exception {
        if (key != null) Secrets.put(c, secretName(p.id), key.trim());
        if (find(p.id) == null) all().add(p);
        store(c);
    }

    static synchronized void remove(Context c, String id) {
        P p = find(id);
        if (p == null) return;
        all().remove(p);
        Secrets.remove(c, secretName(id));
        Relay.forgetVpn(c, id);
        for (Account a : Account.ALL) { // an agent that used it by default goes back to its own
            if (id.equals(idOf(Prefs.agentDefault(c, a.agent)))) Prefs.setAgentDefault(c, a.agent, "");
        }
        try {
            store(c);
        } catch (Exception ignored) {
        }
    }

    static String idOf(String ref) {
        return ref.startsWith("@") && ref.indexOf('/') > 0 ? ref.substring(1, ref.indexOf('/')) : "";
    }

    /** The files for Buddy's Linux again as this build writes them (a field added since), once at start. */
    static void rewrite(Context c) {
        try {
            store(c);
        } catch (Exception ignored) {
        }
    }

    /**
     * Saves the list (no keys) and gives Buddy's Linux one file per service: its kind of address and its models. Each
     * file is replaced in place and only a removed service's goes, so a run starting meanwhile always finds its file.
     */
    private static synchronized void store(Context c) throws Exception {
        JSONArray a = new JSONArray();
        for (P p : all()) a.put(json(p).put("models", p.models));
        Prefs.setProviders(c, a.toString());
        String at = "root/.buddy/providers";
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (P p : all()) keep.add(p.id + ".json");
        if (!Linux.installed(c)) return;
        String[] old = LinuxPath.folder(Linux.root(c), at).list();
        if (old != null) for (String f : old) if (!keep.contains(f)) LinuxPath.delete(Linux.root(c), at + "/" + f);
        for (P p : all()) {
            // Anthropic's and OpenAI's own models take pictures; elsewhere only the ones the service says do
            // (Pi leaves pictures out for a model that isn't known to take them)
            boolean pictures = !p.openai.isEmpty() ? Relay.isOpenAi(p.openai) : Relay.xApiKey(true, p.anthropic);
            JSONObject windows = new JSONObject();
            for (int i = 0; i < p.models.length(); i++) {
                JSONObject m = p.models.getJSONObject(i);
                windows.put(m.getString("id"), new JSONObject().put("name", m.optString("name"))
                        .put("window", m.optLong("window")).put("image", pictures || m.optBoolean("image")));
            }
            LinuxPath.write(Linux.root(c), at + "/" + p.id + ".json", new JSONObject().put("name", p.name)
                    .put("anthropic", !p.anthropic.isEmpty())
                    .put("openai", p.openai.isEmpty() ? "" : p.chatOnly() ? "chat" : "responses")
                    .put("openai_own", !p.openai.isEmpty() && Relay.isOpenAi(p.openai)) // Codex keeps its extras there
                    .put("local", p.local()) // a model on the user's computer: the agents wait longer for it
                    .put("models", windows).toString(), 0600);
        }
    }

    private static JSONObject json(P p) throws Exception {
        return new JSONObject().put("id", p.id).put("name", p.name).put("anthropic", p.anthropic).put("openai", p.openai)
               .put("model", p.model).put("shown", new JSONArray(p.shown)).put("off", p.off);
    }

    /** Asks the service for its models (OpenAI-style address first: it lists more) and keeps them. */
    static void fetch(Context c, P p) throws Exception {
        String key = Secrets.get(c, secretName(p.id));
        if (key == null) return;
        JSONArray m = list(key, p.anthropic, p.openai);
        if (m.toString().equals(p.models.toString())) return; // nothing new: the files stay as they are
        p.models = m;
        store(c);
    }

    /** The models at these addresses, with this key: straight from the app. */
    static JSONArray list(String key, String anthropic, String openai) throws Exception {
        Exception first = null;
        if (!openai.isEmpty()) {
            try {
                return Relay.models(false, key, openai);
            } catch (Exception e) {
                first = e;
            }
        }
        if (!anthropic.isEmpty()) {
            try {
                return Relay.models(true, key, anthropic);
            } catch (Exception e) {
                if (first == null) first = e;
            }
        }
        throw first != null ? first : new Exception(BuddyApp.str(R.string.signin_api_models_none));
    }

    /**
     * The optional Check now, off the main thread: one very small request per address, reported in the service's own
     * words. Nothing depends on it: a problem it doesn't find shows as the agent's error on first use. Returns the
     * report, the OpenAI-style address that answered, if it needs /v1 added, and "bad" when an address didn't clearly
     * work. Throws when the key lists no models.
     */
    static String[] check(String key, String anthropic, String openai) throws Exception {
        JSONArray models = list(key, anthropic, openai);
        StringBuilder out = new StringBuilder();
        String better = "";
        boolean bad = false;
        if (!anthropic.isEmpty()) {
            Relay.Probe m = ask(2, key, anthropic, models);
            bad = !Relay.YES.equals(m.result);
            out.append(line(BuddyApp.str(R.string.api_keys_anthropic_hint), m, false));
        }
        if (!openai.isEmpty()) {
            Relay.Probe r = null;
            boolean chat = false;
            for (String b : bases(openai)) {
                r = ask(0, key, b, models);
                chat = Relay.NO.equals(r.result) && !Relay.NO.equals(ask(1, key, b, models).result);
                if (chat || !Relay.NO.equals(r.result)) {
                    if (!b.equals(openai.replaceAll("/+$", ""))) better = b;
                    break;
                }
            }
            bad |= !chat && !Relay.YES.equals(r.result);
            if (out.length() > 0) out.append('\n');
            out.append(line(BuddyApp.str(R.string.api_keys_openai_hint), r, chat));
        }
        return new String[]{out.toString(), better, bad ? "bad" : ""};
    }

    private static String line(String label, Relay.Probe p, boolean chat) {
        if (chat) return BuddyApp.str(R.string.api_keys_check_chat, label);
        if (Relay.YES.equals(p.result)) return BuddyApp.str(R.string.api_keys_check_ok, label);
        return BuddyApp.str(Relay.NO.equals(p.result) ? R.string.api_keys_check_none : R.string.api_keys_check_unsure, label, p.detail);
    }

    /** The address as given, then with /v1 added or at the service's root. */
    private static List<String> bases(String base) {
        String b = base.replaceAll("/+$", "");
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        out.add(b);
        if (!b.matches(".*/v\\d+(beta)?$")) out.add(b + "/v1");
        return new ArrayList<>(out);
    }

    /** A test (0 Responses, 1 Chat Completions, 2 Anthropic-style), with a second model if the first was turned down. */
    private static Relay.Probe ask(int kind, String key, String base, JSONArray models) throws Exception {
        List<String> chat = chatModels(models);
        if (chat.isEmpty() && models.length() > 0) chat.add(models.optJSONObject(0).optString("id"));
        Relay.Probe p = new Relay.Probe();
        for (int i = 0; i < Math.min(2, chat.size()); i++) {
            String m = chat.get(i);
            p = kind == 0 ? Relay.responses(key, base, m) : kind == 1 ? Relay.chat(key, base, m) : Relay.messages(key, base, m);
            if (!p.model) break;
        }
        return p;
    }

    /** Can a model of this id chat? Services list embedding, speech, picture and live voice models too. */
    static boolean chats(String id) {
        return !id.toLowerCase(java.util.Locale.ROOT).matches(".*(embed|whisper|tts|image|dall-e|moderation|audio|realtime|transcribe|sora|babbage|davinci"
                + "|turbo-instruct|rerank|guard|ocr|(?<![a-z])live(?![a-z])).*");
    }

    /** The listed models that can chat. */
    static List<String> chatModels(JSONArray models) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < models.length(); i++) {
            JSONObject m = models.optJSONObject(i);
            if (m != null && chats(m.optString("id"))) out.add(m.optString("id"));
        }
        return out;
    }

    /** The list without the models that can't chat, except the ones in keep; all of it when none can. */
    static JSONArray pickable(JSONArray models, java.util.Set<String> keep) {
        if (chatModels(models).isEmpty()) return models;
        JSONArray out = new JSONArray();
        for (int i = 0; i < models.length(); i++) {
            JSONObject m = models.optJSONObject(i);
            if (m != null && (chats(m.optString("id")) || keep.contains(m.optString("id")))) out.put(m);
        }
        return out;
    }

    /** A saved service this agent can't use, while another can: why setup is still waiting for this agent. */
    static P mismatch(String agent) {
        // (models on this phone aren't a key: they're OpenCode's only, see OnPhone)
        if (!forAgent(agent).isEmpty()) return null;
        for (P p : all()) {
            if (OnPhone.ID.equals(p.id)) continue;
            for (Account a : Account.ALL) if (p.fits(a.agent)) return p;
        }
        return null;
    }

    static void refresh(Context c) {
        refresh(c, null);
    }

    /**
     * Fresh model lists, in the background: a server on the user's own computer or network each time (a model pulled
     * there a minute ago shows up; asking costs nothing), online services at most every 10 minutes. changed runs on
     * the main thread when a list came back different, so an open picker can show it.
     */
    static void refresh(Context c, Runnable changed) {
        long now = System.currentTimeMillis();
        List<P> todo = new ArrayList<>();
        synchronized (Providers.class) {
            boolean online = now - refreshedAt >= 600_000, local = now - localRefreshedAt >= 5_000;
            if (online) refreshedAt = now;
            if (local) localRefreshedAt = now;
            // (models on this phone come from Buddy itself: OnPhone lists them, its engine runs only while used)
            for (P p : all()) if (!p.off && !OnPhone.ID.equals(p.id) && (p.local() ? local : online)) todo.add(p);
            // a picker opened while a fetch runs (one started as the screen came back): it hears how that one ends
            if (changed != null && (inFlight > 0 || !todo.isEmpty())) waiting.add(changed);
            if (todo.isEmpty()) return;
            inFlight++;
        }
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            boolean any = false;
            for (P p : todo) {
                String before = p.models.toString();
                try {
                    fetch(app, p);
                } catch (Exception ignored) { // the list stays as it was
                }
                any |= !before.equals(p.models.toString());
            }
            List<Runnable> tell = new ArrayList<>();
            synchronized (Providers.class) {
                fetchedNew |= any;
                if (--inFlight == 0) {
                    if (fetchedNew) tell.addAll(waiting);
                    waiting.clear();
                    fetchedNew = false;
                }
            }
            android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
            for (Runnable r : tell) main.post(r);
        }, "providers").start();
    }

    private static long refreshedAt, localRefreshedAt;
    private static int inFlight;
    private static boolean fetchedNew;
    private static final List<Runnable> waiting = new ArrayList<>();

    /**
     * For a Claude Code run outside a chat (the smart reviewer) when Claude Code has no plan: shell lines that set the
     * relay's address for its default service (or the first it can use), with every model name mapped to that service's
     * model, and read a token for it (McpServer.job) from their input. "" otherwise.
     */
    static String claudeEnv(Context c) {
        if (SetupState.ownModels(c, "claude")) return "";
        P p = of(Models.agentDefault("claude"));
        if (p == null && !forAgent("claude").isEmpty()) p = forAgent("claude").get(0);
        if (p == null) return "";
        String m = p.defaultModel();
        if (!m.matches("[A-Za-z0-9._:/-]+")) m = "";
        String models = m.isEmpty() ? "" : " ANTHROPIC_MODEL=" + m + " ANTHROPIC_DEFAULT_OPUS_MODEL=" + m
                + " ANTHROPIC_DEFAULT_SONNET_MODEL=" + m + " ANTHROPIC_DEFAULT_HAIKU_MODEL=" + m;
        return "read -r ANTHROPIC_AUTH_TOKEN; unset ANTHROPIC_API_KEY; export ANTHROPIC_AUTH_TOKEN ANTHROPIC_BASE_URL="
                + Relay.url(p.id, true) + models + "; ";
    }

    /** A new id: short, from the name, unique. */
    static synchronized String newId(String name) {
        String base = name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        if (base.isEmpty()) base = "key";
        if (base.length() > 20) base = base.substring(0, 20);
        String id = base;
        for (int n = 2; find(id) != null; n++) id = base + "-" + n;
        return id;
    }

    /**
     * The key saved per agent before services (2.2.19 builds before release): becomes a service, and the agent's default
     * if it had a default model. Runs once.
     */
    static synchronized void migrate(Context c) {
        for (String agent : new String[]{"claude", "codex"}) {
            String old = "api_key_" + agent;
            String key = Secrets.get(c, old);
            if (key == null) continue;
            String base = Prefs.apiBase(c, agent);
            P p = null;
            for (P q : all()) { // DeepSeek for both agents: one service with both addresses
                String h = android.net.Uri.parse(base).getHost();
                if (h != null && h.equals(q.host()) && key.equals(Secrets.get(c, secretName(q.id)))) p = q;
            }
            try {
                if (p == null) {
                    String host = android.net.Uri.parse(base).getHost();
                    String name = base.isEmpty() ? "claude".equals(agent) ? "Anthropic" : "OpenAI"
                            : host == null ? "API" : host.replaceFirst("^api\\.", "").replaceFirst("\\..*$", "");
                    name = name.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + name.substring(1);
                    p = new P(newId(name));
                    p.name = name;
                }
                if ("claude".equals(agent)) p.anthropic = base.isEmpty() ? "https://api.anthropic.com" : base;
                else p.openai = base.isEmpty() ? "https://api.openai.com/v1" : base;
                for (String[] pr : PRESETS) { // a known service: its name and both its addresses
                    String h = android.net.Uri.parse(!pr[2].isEmpty() ? pr[2] : pr[1]).getHost();
                    if (h == null || !h.equals(p.host()) || isLocal(pr[2])) continue; // a local server isn't one service
                    p.name = pr[0];
                    if (p.anthropic.isEmpty()) p.anthropic = pr[1];
                    if (p.openai.isEmpty()) p.openai = pr[2];
                }
                String f = "root/.buddy/" + agent + "-key", model = LinuxPath.text(Linux.root(c), f, 1000);
                model = model == null ? "" : model.trim();
                if (!model.isEmpty()) {
                    p.model = model;
                    Prefs.setAgentDefault(c, agent, ref(p, model));
                } else if (!Prefs.agentPlan(c, agent) && !Prefs.agentToken(c, agent)) {
                    Prefs.setAgentDefault(c, agent, ref(p, ""));
                }
                save(c, p, key);
                Secrets.remove(c, old);
                Prefs.setApiBase(c, agent, "");
                LinuxPath.delete(Linux.root(c), f);
                LinuxPath.delete(Linux.root(c), "root/.buddy/" + agent + "-models");
                Prefs.setKeyModels(c, agent, "");
            } catch (Exception ignored) {
            }
        }
    }
}
