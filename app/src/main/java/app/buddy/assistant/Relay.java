package app.buddy.assistant;

import android.content.Context;
import android.net.Uri;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * An agent's requests to a service saved in Buddy (Settings → Agents and models), with its API key: the agent is
 * pointed at http://127.0.0.1:&lt;McpServer.PORT&gt;/llm/&lt;service&gt;/a/… (its Anthropic-style address) or …/o/…
 * (its OpenAI-style one), with Buddy's per-install token, and this sends each request on with the real key, streaming
 * the reply back. The key stays in Buddy's encrypted storage (Secrets) and never enters Buddy's Linux, so no agent,
 * command or page it reads can see it or send it anywhere.
 */
final class Relay {
    static final String PATH = "/llm/";

    private Relay() {
    }

    /** Where an agent in Buddy's Linux sends its requests for this service: its Anthropic-style or OpenAI-style API. */
    static String url(String service, boolean anthropic) {
        return "http://127.0.0.1:" + McpServer.PORT + PATH + service + (anthropic ? "/a" : "/o");
    }

    private static String trim(String b) {
        return b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
    }

    /** Anthropic's own API takes the key as x-api-key; other services (and OpenAI) as a bearer token. */
    static boolean xApiKey(boolean anthropic, String base) {
        return anthropic && "api.anthropic.com".equals(Uri.parse(base).getHost());
    }

    /**
     * The service's models, straight from the app (the key is here): [{id, name, window, efforts, image}], window the
     * context size in tokens (0 if not said), efforts the reasoning levels it lists, image when it says the model takes
     * pictures. Services keep the list in different places
     * (DeepSeek's Anthropic-style address has none, its main one has), so the usual ones are tried in turn. Throws with
     * the service's own error when none answers.
     */
    static org.json.JSONArray models(boolean anthropic, String key, String given) throws Exception {
        String b = trim(given);
        Uri u = Uri.parse(b);
        String origin = u.getScheme() + "://" + u.getEncodedAuthority();
        boolean aiml = isAimlApi(b);
        // AI/ML API says each model's type and capabilities only in its full list (see parseModels)
        String all = aiml ? "?include=all" : "";
        java.util.Set<String> tries = new java.util.LinkedHashSet<>(java.util.Arrays.asList(
                b + "/v1/models" + all, b + "/models" + all, origin + "/v1/models" + all, origin + "/models" + all));
        String error = null;
        for (String t : tries) {
            HttpURLConnection con = (HttpURLConnection) new URL(t).openConnection();
            con.setConnectTimeout(15_000);
            con.setReadTimeout(30_000);
            con.setInstanceFollowRedirects(false);
            if (anthropic) con.setRequestProperty("anthropic-version", "2023-06-01");
            if (xApiKey(anthropic, b)) con.setRequestProperty("x-api-key", key);
            else if (!key.isEmpty()) con.setRequestProperty("Authorization", "Bearer " + key); // a local server needs none
            try {
                int code = con.getResponseCode();
                InputStream in = code >= 400 ? con.getErrorStream() : con.getInputStream();
                // (AI/ML API's full list, prices and all, is already 3.6 MB: cut short, it wouldn't read as a list)
                String body = in == null ? "" : read(in, 32 << 20);
                if (code >= 400) {
                    if (error == null || code != 404) error = code + " " + hideKey(body.trim(), key);
                    continue;
                }
                org.json.JSONArray list = parseModels(body, aiml);
                if (list.length() > 0) {
                    runningContext(list, origin, anthropic, key, b);
                    return list;
                }
            } catch (org.json.JSONException ignored) { // not a model list
            } finally {
                con.disconnect();
            }
        }
        throw new Exception(error != null ? error : BuddyApp.str(R.string.signin_api_models_none));
    }

    /**
     * A llama.cpp server's model list has no context size Buddy reads (it names the one the model was trained with,
     * not the one the server runs it with, which is what counts and is often much smaller). The server says the
     * running one at /props. Without a size the agent can't tell when a chat is about to overrun the server and has
     * to be shortened. Asked only of the user's own server (this phone or their network), and only for models whose
     * size the list left out; if the server has no /props or it says nothing, the list stays as it is.
     */
    private static void runningContext(org.json.JSONArray list, String origin, boolean anthropic, String key, String b) {
        if (!Providers.isLocal(origin)) return;
        boolean unknown = false;
        for (int i = 0; i < list.length(); i++) unknown |= list.optJSONObject(i).optLong("window") <= 0;
        if (!unknown) return;
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(origin + "/props").openConnection();
            con.setConnectTimeout(3_000);
            con.setReadTimeout(5_000);
            con.setInstanceFollowRedirects(false);
            // (the key, as for the list: a server started with one may ask for it here too)
            if (xApiKey(anthropic, b)) con.setRequestProperty("x-api-key", key);
            else if (!key.isEmpty()) con.setRequestProperty("Authorization", "Bearer " + key);
            if (con.getResponseCode() != 200) return;
            org.json.JSONObject settings = new org.json.JSONObject(read(con.getInputStream()))
                    .optJSONObject("default_generation_settings");
            long window = settings == null ? 0 : settings.optLong("n_ctx", 0);
            if (window <= 0) return;
            for (int i = 0; i < list.length(); i++) {
                org.json.JSONObject m = list.optJSONObject(i);
                if (m.optLong("window") <= 0) m.put("window", window);
            }
        } catch (Exception ignored) { // not a llama.cpp server
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /** What a test request to a service's API found: it answered, it has no such API, or no clear answer. */
    static final String YES = "yes", NO = "no", UNSURE = "unsure";

    /** What a test request found; detail is the service's own answer when it wasn't a clear yes. */
    static final class Probe {
        String result = UNSURE, detail = "";
        int code;
        /** The service turned down the model, which says nothing about the API. */
        boolean model;
    }

    /** Does this OpenAI-style address have the Responses API, which Codex needs? */
    static Probe responses(String key, String base, String model) throws Exception {
        return probe(false, key, trim(base) + "/responses", new org.json.JSONObject().put("model", model)
                .put("input", "Hi").put("max_output_tokens", 16).toString());
    }

    /** Does this OpenAI-style address have Chat Completions? */
    static Probe chat(String key, String base, String model) throws Exception {
        return probe(false, key, trim(base) + "/chat/completions", new org.json.JSONObject().put("model", model)
                .put("max_tokens", 1).put("messages", new org.json.JSONArray()
                        .put(new org.json.JSONObject().put("role", "user").put("content", "Hi"))).toString());
    }

    /** Is this an Anthropic-style address? */
    static Probe messages(String key, String base, String model) throws Exception {
        return probe(true, key, trim(base) + "/v1/messages", new org.json.JSONObject().put("model", model)
                .put("max_tokens", 1).put("messages", new org.json.JSONArray()
                        .put(new org.json.JSONObject().put("role", "user").put("content", "Hi"))).toString());
    }

    /**
     * One very small request (it may use a tiny bit of API credit). Only a real answer means yes, and only "there's
     * nothing at this address" means no: a limit, an outage or a rejected model says nothing about the API itself.
     */
    private static Probe probe(boolean anthropic, String key, String url, String json) {
        Probe p = new Probe();
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(15_000);
            con.setReadTimeout(30_000);
            con.setInstanceFollowRedirects(false);
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json");
            if (anthropic) con.setRequestProperty("anthropic-version", "2023-06-01");
            if (xApiKey(anthropic, url)) con.setRequestProperty("x-api-key", key);
            else if (!key.isEmpty()) con.setRequestProperty("Authorization", "Bearer " + key); // a local server needs none
            try (OutputStream o = con.getOutputStream()) {
                o.write(json.getBytes(StandardCharsets.UTF_8));
            }
            p.code = con.getResponseCode();
            if (p.code >= 200 && p.code < 300) {
                p.result = YES;
                return p;
            }
            InputStream in = con.getErrorStream();
            String body = in == null ? "" : read(in);
            String said = errorText(body);
            p.detail = hideKey(p.code + " " + (said.isEmpty() ? body.trim() : said), key);
            if (p.detail.length() > 300) p.detail = p.detail.substring(0, 300);
            p.model = said.toLowerCase(Locale.ROOT).matches("(?s).*(model|deployment).*");
            // a 404 about the model (OpenAI's for an unknown one) doesn't mean the API isn't there
            if ((p.code == 404 || p.code == 405 || p.code == 501) && !p.model) p.result = NO;
            return p;
        } catch (Exception e) {
            p.detail = hideKey(String.valueOf(e.getMessage()), key);
            return p;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /** The error a service's JSON answer states, "" if it isn't one: a web page's words about models mean nothing. */
    static String errorText(String body) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(body.trim());
            org.json.JSONObject e = o.optJSONObject("error");
            if (e != null) return (e.optString("code") + " " + e.optString("message")).trim();
            String s = o.optString("error");
            return s.isEmpty() ? o.optString("message") : s;
        } catch (Exception e) {
            return "";
        }
    }

    /** A service's words with the key taken out: some repeat it in their errors ("Your api key: ... is invalid"). */
    static String hideKey(String text, String key) {
        return key == null || key.trim().length() < 4 ? text : text.replace(key.trim(), "•••");
    }

    /** What a limit on a whole request names: not one of its fields ("messages[0].name", "tools.0.description"). */
    private static final java.util.regex.Pattern WHOLE = java.util.regex.Pattern.compile(
            "(?i)(?<![\\w.\\[\\]])(?:messages|prompt|input|context|conversation|request|payload)(?![\\w\\[]|\\.\\w)");
    private static final java.util.regex.Pattern CHARACTERS = java.util.regex.Pattern.compile("(?i)([0-9][0-9,_]*)[ -]*characters?\\b");
    /** A limit below this many characters is a name's or a description's: no service takes requests that short. */
    private static final long WHOLE_MIN = 8000;

    /** Does this error say that the request as a whole is longer than the service takes, in characters? */
    private static boolean tooLong(String message) {
        if (!java.util.regex.Pattern.compile(
                "(?i)\\b(?:characters?[ -]+limit|limit of [0-9,]+ characters?|(?:maximum|max) (?:of )?[0-9,]+ characters?)\\b")
                .matcher(message).find() || !WHOLE.matcher(message).find()) return false;
        java.util.regex.Matcher n = CHARACTERS.matcher(message);
        boolean number = false;
        while (n.find()) {
            number = true;
            String digits = n.group(1).replaceAll("[,_]", "");
            if (digits.length() > 9 || Long.parseLong(digits) >= WHOLE_MIN) return true;
        }
        return !number;
    }

    /** This service takes requests up to a number of characters only: Pi keeps less of a chat there (buddy-run). */
    private static void shortRequests(Context c, String service) {
        java.io.File f = new java.io.File(Linux.root(c), "root/.buddy/short-requests/" + service);
        if (f.exists()) return;
        try {
            Linux.write(f, "");
        } catch (Exception ignored) { // (the next refusal notes it)
        }
    }

    // Pi recognises a context overflow and compacts the session before retrying once (#134).
    static String overflowHint(int code, String body) {
        if (code != 400 && code != 413) return body;
        String suffix = " (context window exceeded)";
        String trimmed = body.trim();
        try {
            org.json.JSONObject root = trimmed.startsWith("{") ? new org.json.JSONObject(trimmed) : null;
            org.json.JSONObject error = root == null ? null : root.optJSONObject("error");
            if (error == null) error = root;
            String field = error != null && !error.has("message") ? "error" : "message";
            if (error != null && !(error.opt(field) instanceof String)) return body;
            String message = error == null ? body : error.getString(field);
            if (message.endsWith(suffix) || !tooLong(message)) return body;
            if (error != null && error.optString("param").matches(".*[.\\[].*")) return body; // (one field's limit)
            if (error == null) return trimmed.startsWith("[") || trimmed.startsWith("\"") ? body : body + suffix;
            error.put(field, message + suffix);
            return root.toString();
        } catch (org.json.JSONException ignored) {
            return body;
        }
    }

    private static String read(InputStream in) throws Exception {
        return read(in, 4 << 20);
    }

    private static String read(InputStream in, int most) throws Exception {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        int n;
        while ((n = in.read(buf)) > 0 && o.size() < most) o.write(buf, 0, n);
        return o.toString("UTF-8");
    }

    /**
     * {data: [...]} (OpenAI, Anthropic, most others), {models: [...]} or a bare array, as [{id, name, window, efforts}].
     * aiml: AI/ML API's full list, which has its picture, video and speech models too, and each model once per API it
     * serves it by: only the Chat Completions entries of models that take tools, which is what the agents need.
     */
    private static org.json.JSONArray parseModels(String body, boolean aiml) throws org.json.JSONException {
        String t = body.trim();
        org.json.JSONArray a;
        if (t.startsWith("[")) a = new org.json.JSONArray(t);
        else {
            org.json.JSONObject o = new org.json.JSONObject(t);
            a = o.optJSONArray("data");
            if (a == null) a = o.optJSONArray("models");
        }
        org.json.JSONArray out = new org.json.JSONArray();
        if (a == null) return out;
        // (a cap only against a runaway list: at 300 a service with many models, such as an Azure AI Foundry with its
        // whole catalogue or OpenRouter, lost the rest, and the agents' files were rewritten without them)
        for (int i = 0; i < a.length() && out.length() < 5000; i++) {
            org.json.JSONObject m = a.optJSONObject(i);
            String id = m == null ? "" : m.optString("id", "");
            if (id.isEmpty()) continue;
            if (aiml && !("openai/chat-completions".equals(m.optString("type"))
                    && has(m.optJSONArray("capabilities"), "tools"))) continue;
            // (AI/ML API keeps the name and context size under "info")
            org.json.JSONObject info = m.optJSONObject("info");
            String name = m.optString("display_name", m.optString("name", info != null ? info.optString("name", id) : id));
            long window = info == null ? 0 : info.optLong("contextLength", 0);
            for (String k : new String[]{"context_window", "context_length", "max_input_tokens", "max_context_length", "max_ctx"}) {
                if (window > 0) break;
                window = m.optLong(k, 0);
            }
            org.json.JSONObject effort = m.optJSONObject("effort");
            org.json.JSONArray levels = effort == null ? null : effort.optJSONArray("supported_levels");
            org.json.JSONObject o = new org.json.JSONObject().put("id", id).put("name", name.isEmpty() ? id : name)
                    .put("window", window).put("efforts", levels == null ? new org.json.JSONArray() : levels);
            // what it takes in, where the service says (OpenRouter: architecture.input_modalities, AI/ML API:
            // modalities.input)
            org.json.JSONObject arch = m.optJSONObject("architecture"), modes = m.optJSONObject("modalities");
            if (has(arch == null ? null : arch.optJSONArray("input_modalities"), "image")
                    || has(modes == null ? null : modes.optJSONArray("input"), "image")) o.put("image", true);
            out.put(o);
        }
        return out;
    }

    private static boolean has(org.json.JSONArray a, String s) {
        for (int i = 0; a != null && i < a.length(); i++) if (s.equals(a.optString(i))) return true;
        return false;
    }

    /** AI/ML API (aimlapi.com): its model list needs sorting out (see parseModels). */
    static boolean isAimlApi(String base) {
        String h = Uri.parse(base).getHost();
        return h != null && (h.equals("aimlapi.com") || h.endsWith(".aimlapi.com"));
    }

    /**
     * Does the relay change this request's body (see handle)? Then it needs all of it in memory; any other request's
     * body goes on to the service as it comes in, whatever its size.
     */
    static boolean rewrites(String rawPath) {
        String[] parts = rawPath.substring(PATH.length()).split("/", 3);
        Providers.P p = parts.length >= 2 ? Providers.find(parts[0]) : null;
        if (p == null || !"o".equals(parts[1])) return false;
        // a model on this phone: which one the engine runs comes from the chat (or, for no chat, the request itself)
        // (and a warm-up's, whose answer is cut short)
        if (OnPhone.ID.equals(p.id)) return McpServer.CALLER_CHAT.get() == null || Lite.WARM_ID.equals(McpServer.CALLER_CHAT.get());
        return parts.length == 3 && ("/" + parts[2]).startsWith("/responses") && !isOpenAi(p.openai);
    }

    /** rawPath: /llm/deepseek/a/v1/messages?beta=true. Already checked to carry Buddy's token. */
    static void handle(Context c, String method, String rawPath, Map<String, String> headers, byte[] body,
                       OutputStream out) throws Exception {
        handle(c, method, rawPath, headers, body, null, body.length, out);
    }

    /** As above; with body null, the request's body (length bytes) is still to be read, and goes on as it comes. */
    static void handle(Context c, String method, String rawPath, Map<String, String> headers, byte[] body,
                       InputStream from, long length, OutputStream out) throws Exception {
        String[] ps = rawPath.substring(PATH.length()).split("/", 3);
        if (!OnPhone.ID.equals(ps[0])) {
            handle0(c, method, rawPath, headers, body, from, length, out);
            return;
        }
        try { // a model on this phone counts as answering from OnPhone.ensure until here: not stopped as idle meanwhile
            handle0(c, method, rawPath, headers, body, from, length, out);
        } finally {
            OnPhone.endIfBegun();
        }
    }

    /** The request with an answer of one token at most; null when it can't be read. */
    private static byte[] oneToken(byte[] body) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(new String(body, StandardCharsets.UTF_8));
            o.remove("max_completion_tokens");
            return o.put("max_tokens", 1).toString().getBytes(StandardCharsets.UTF_8);
        } catch (org.json.JSONException | RuntimeException e) {
            return null;
        }
    }

    private static void handle0(Context c, String method, String rawPath, Map<String, String> headers, byte[] body,
                                InputStream from, long length, OutputStream out) throws Exception {
        String[] parts = rawPath.substring(PATH.length()).split("/", 3);
        Providers.P p = parts.length >= 2 ? Providers.find(parts[0]) : null;
        boolean anthropic = parts.length >= 2 && "a".equals(parts[1]);
        String base = p == null ? "" : anthropic ? p.anthropic : "o".equals(parts[1]) ? p.openai : "";
        String key = p == null ? null : Secrets.get(c, Providers.secretName(p.id));
        if (p != null && p.off) { // the user switched this service off (on its screen): nothing goes to it
            if (body == null) drain(from, length);
            error(out, 403, "permission_error", p.name + " is switched off in Buddy. Switch it on in Buddy's Settings, "
                    + "under Agents and models, or pick another model for this chat.");
            return;
        }
        if (key == null || base.isEmpty()) {
            if (body == null) drain(from, length); // the caller reads the answer only once its request is through
            error(out, 401, "No key saved in Buddy for this service. Add it in Buddy's Settings, under Agents and models.");
            return;
        }
        String rest = parts.length == 3 ? "/" + parts[2] : "";
        if (OnPhone.ID.equals(p.id)) { // a model on this phone: Buddy runs it, started now if need be
            String model = "";
            String chat = McpServer.CALLER_CHAT.get();
            Sessions.Session warm = Lite.warm; // (the warm-up's chat isn't in the list: see WarmUp)
            Sessions.Session ses = chat == null ? null
                    : warm != null && Lite.WARM_ID.equals(chat) ? warm : ChatHub.get(c).sessions.find(chat);
            String ref = ses == null ? "" : Models.effective(ses);
            if (OnPhone.ID.equals(Providers.idOf(ref))) model = Providers.model(ref);
            try {
                if (model.isEmpty() && body != null && body.length > 0) {
                    model = new org.json.JSONObject(new String(body, StandardCharsets.UTF_8)).optString("model");
                }
            } catch (Exception ignored) {
            }
            String err = model.isEmpty() // (the chat moved to another model meanwhile: the engine may be stopped)
                    ? "This chat's model isn't one on this phone anymore. Send your message again."
                    : OnPhone.ensure(c, model);
            if (chat != null && Lite.WARM_ID.equals(chat)) {
                if (err == null && (warm == null || WarmUp.givingWay())) err = OnPhone.PRELOAD_STOPPED; // (while the model loaded)
                // one word of an answer is all it may write: the run only makes the engine read the prompt, and has the
                // tools of a real chat in it, which the model must never get to call
                if (err == null) body = oneToken(body);
                if (err == null && body == null) err = "The preload's request couldn't be read.";
            }
            if (err != null) {
                if (body == null && from != null) drain(from, length); // the caller reads the answer only once its request is through
                error(out, 503, "api_error", err);
                return;
            }
        }
        // Codex sends MCP tools grouped as "namespace" tools, which only OpenAI's own API knows; other services
        // drop them and the model never sees the phone tools. Those get them as plain tools, and calls back as Codex
        // wants them (flat name → namespace + name).
        Map<String, String[]> flat = null;
        if (body != null && !anthropic && rest.startsWith("/responses") && !isOpenAi(base) && body.length > 0) {
            flat = new java.util.HashMap<>();
            byte[] b = flattenTools(body, flat);
            if (flat.isEmpty()) flat = null;
            else body = b;
        }
        HttpURLConnection con = (HttpURLConnection) new URL(trim(base) + rest).openConnection();
        con.setRequestMethod(method);
        con.setConnectTimeout(30_000);
        con.setReadTimeout((Providers.isLocal(base) ? 15 : 10) * 60_000); // a local model can read for long (ChatHub waits as long)
        con.setInstanceFollowRedirects(false);
        for (Map.Entry<String, String> h : headers.entrySet()) {
            String n = h.getKey();
            // the agent's stand-in token and the connection's own headers don't go on
            if (n.equals("authorization") || n.equals("x-api-key") || n.equals("host") || n.equals("content-length")
                    || n.equals("connection") || n.equals("transfer-encoding") || n.equals("accept-encoding")) continue;
            con.setRequestProperty(n, h.getValue());
        }
        if (xApiKey(anthropic, base)) con.setRequestProperty("x-api-key", key);
        else if (!key.isEmpty()) con.setRequestProperty("Authorization", "Bearer " + key); // a local server needs none
        long size = body == null ? length : body.length;
        if (size > 0) { // (before connect: it can't be set any more once there is a connection)
            con.setDoOutput(true);
            con.setFixedLengthStreamingMode(size);
        }
        if (!OnPhone.ID.equals(p.id)) { // (the engine on this phone has messages of its own)
            try {
                con.connect();
            } catch (java.io.IOException e) {
                // no network, a dropped VPN, a PC asleep, a wrong address: the chat says which server, and the agent gets
                // the reason (not Auto.relayBusy: with no network the next agent would fare no better)
                unreachable(c, p.name);
                if (body == null) drain(from, length); // the caller reads the answer only once its request is through
                String why = e.getMessage() == null ? e.toString() : e.getMessage();
                error(out, 502, "api_error", p.name + " can't be reached: " + hideKey(why, key));
                return;
            }
            unreachable(c, null); // (now, not at its answer: a local model can take minutes to begin that)
        }
        if (body != null && size > 0) {
            try (OutputStream o = con.getOutputStream()) {
                o.write(body);
            }
        } else if (body == null && size > 0) { // as it comes in: a chat's pictures make a request tens of MB
            long left = length;
            try (OutputStream o = con.getOutputStream()) {
                byte[] buf = new byte[64 * 1024];
                while (left > 0) {
                    int n = from.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n == -1) throw new java.io.IOException("unexpected end of body");
                    o.write(buf, 0, n);
                    left -= n;
                }
            } catch (java.io.IOException e) { // the service hung up early (it answers "too large" that way): its answer follows
                if (left > 0) drain(from, left);
            }
        }
        int code = con.getResponseCode();
        unreachable(c, null); // (the chat's other requests may have failed to connect since this one did)
        // a service at its limit: Auto (issue #32) moves the chat on if the run then fails, until the time it gave
        // (any other answer after it means the agent's retry got through: only a run whose last answer was 429 counts)
        // (402: out of credits, as OpenRouter says it; no time given)
        if (code == 429 || code == 402) Auto.relayLimited(McpServer.CALLER_CHAT.get(), p.id, con.getHeaderFields());
        // (502, 503, 529: the service or the model behind it overloaded right now: the message moves on, nothing marked)
        else if (code == 502 || code == 503 || code == 529) Auto.relayBusy(McpServer.CALLER_CHAT.get(), p.id);
        else Auto.relayAnswered(McpServer.CALLER_CHAT.get(), p.id);
        StringBuilder h = new StringBuilder("HTTP/1.1 ").append(code).append(" Relayed\r\n");
        for (Map.Entry<String, List<String>> e : con.getHeaderFields().entrySet()) {
            String n = e.getKey();
            if (n == null) continue;
            String l = n.toLowerCase(Locale.ROOT);
            if (l.equals("content-length") || l.equals("content-encoding") || l.equals("transfer-encoding")
                    || l.equals("connection") || l.startsWith("x-android")) continue;
            for (String v : e.getValue()) h.append(n).append(": ").append(v).append("\r\n");
        }
        h.append("Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n");
        out.write(h.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
        // as it arrives: replies stream token by token
        try (InputStream in = code >= 400 ? con.getErrorStream() : con.getInputStream()) {
            if (in != null && code >= 400) { // an error may quote the key back, and the agent must never see it
                String plain = hideKey(read(in), key), hinted = overflowHint(code, plain);
                if (!hinted.equals(plain)) shortRequests(c, p.id);
                byte[] said = hinted.getBytes(StandardCharsets.UTF_8);
                if (said.length > 0) {
                    out.write((Integer.toHexString(said.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(said);
                    out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                }
            } else if (in != null && flat != null) {
                String type = con.getContentType();
                if (type != null && type.contains("json")) { // not streamed: the whole reply, however it's laid out
                    byte[] b = unflatten(read(in), flat).getBytes(StandardCharsets.UTF_8);
                    out.write((Integer.toHexString(b.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(b);
                    out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                } else unflattenStream(in, out, flat);
            } else if (in != null) {
                byte[] buf = new byte[16 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write((Integer.toHexString(n) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(buf, 0, n);
                    out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                }
            }
        } finally {
            con.disconnect();
        }
        out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    /** The calling chat's request couldn't connect to this service's server, or it did (null): for the chat's line. */
    private static void unreachable(Context c, String service) {
        String chat = McpServer.CALLER_CHAT.get();
        // (a try left over from a run that has ended says nothing about the chat's next one)
        if (chat != null && !McpServer.over(McpServer.CALLER_RUN.get())) ChatHub.get(c).unreachable(chat, service);
    }

    /** OpenAI's own API, which knows Codex's namespace tools. */
    static boolean isOpenAi(String base) {
        String h = Uri.parse(base).getHost();
        return h != null && (h.equals("api.openai.com") || h.endsWith(".openai.azure.com"));
    }

    /** A Codex request with its namespace tools (and earlier calls to them) made plain; flat: plain name → {namespace, name}. */
    static byte[] flattenTools(byte[] body, Map<String, String[]> flat) {
        try {
            org.json.JSONObject req = new org.json.JSONObject(new String(body, StandardCharsets.UTF_8));
            org.json.JSONArray tools = req.optJSONArray("tools");
            if (tools == null) return body;
            org.json.JSONArray out = new org.json.JSONArray();
            for (int i = 0; i < tools.length(); i++) {
                org.json.JSONObject t = tools.optJSONObject(i);
                if (t == null || !"namespace".equals(t.optString("type"))) {
                    out.put(t);
                    continue;
                }
                String ns = t.optString("name");
                org.json.JSONArray sub = t.optJSONArray("tools");
                for (int j = 0; sub != null && j < sub.length(); j++) {
                    org.json.JSONObject f = sub.optJSONObject(j);
                    if (f == null) continue;
                    String name = f.optString("name"), plain = plainName(ns, name);
                    flat.put(plain, new String[]{ns, name});
                    org.json.JSONObject g = new org.json.JSONObject(f.toString()).put("type", "function").put("name", plain);
                    g.remove("defer_loading");
                    out.put(g);
                }
            }
            if (flat.isEmpty()) return body;
            req.put("tools", out);
            org.json.JSONArray input = req.optJSONArray("input");
            for (int i = 0; input != null && i < input.length(); i++) {
                org.json.JSONObject it = input.optJSONObject(i);
                if (it != null && it.has("namespace") && it.optString("type").endsWith("_call")) {
                    it.put("name", plainName(it.optString("namespace"), it.optString("name")));
                    it.remove("namespace");
                }
            }
            return req.toString().getBytes(StandardCharsets.UTF_8);
        } catch (org.json.JSONException e) {
            return body; // not what Codex sends: passed on as it is
        }
    }

    /** mcp__phone + open_app → mcp__phone__open_app (Codex's apps already start their names with "_"). */
    private static String plainName(String ns, String name) {
        String n = name.startsWith("_") ? ns + name : ns + "__" + name;
        // OpenAI-style services take names of up to 64 characters
        return n.length() <= 64 ? n : n.substring(0, 55) + "_" + Integer.toHexString(n.hashCode() & 0xfffffff);
    }

    /** The reply's events, line by line, with each call to a flattened tool given back its namespace. */
    private static void unflattenStream(InputStream in, OutputStream out, Map<String, String[]> flat) throws Exception {
        java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        StringBuilder chunk = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) {
            if (line.startsWith("data:")) line = "data: " + unflatten(line.substring(5).trim(), flat);
            chunk.append(line).append('\n');
            if (line.isEmpty() || !r.ready()) { // an event ends: send it on now
                byte[] b = chunk.toString().getBytes(StandardCharsets.UTF_8);
                out.write((Integer.toHexString(b.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(b);
                out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
                chunk.setLength(0);
            }
        }
    }

    static String unflatten(String json, Map<String, String[]> flat) {
        if (!json.contains("_call\"") || !json.contains("\"name\"")) return json; // argument deltas carry no name
        try {
            org.json.JSONObject o = new org.json.JSONObject(json);
            boolean[] changed = {false};
            fix(o.optJSONObject("item"), flat, changed);
            org.json.JSONObject resp = o.optJSONObject("response");
            org.json.JSONArray items = resp != null ? resp.optJSONArray("output") : o.optJSONArray("output");
            for (int i = 0; items != null && i < items.length(); i++) fix(items.optJSONObject(i), flat, changed);
            return changed[0] ? o.toString() : json;
        } catch (org.json.JSONException e) {
            return json;
        }
    }

    private static void fix(org.json.JSONObject item, Map<String, String[]> flat, boolean[] changed)
            throws org.json.JSONException {
        if (item == null || item.has("namespace")) return;
        String[] real = flat.get(item.optString("name"));
        if (real == null) return;
        item.put("namespace", real[0]).put("name", real[1]);
        changed[0] = true;
    }

    /**
     * An agent's request was larger than the relay passes on (and than the services take). The agent shows this to
     * the user as its own API error, so it says what helps.
     */
    static void tooLarge(OutputStream out, long size, int max) throws Exception {
        error(out, 413, "request_too_large", "This request is " + (size >> 20) + " MB; Buddy has to rewrite requests to this "
                + "service and can do that up to " + (max >> 20) + " MB. A chat's pictures travel with every request: "
                + "use Compact now in the chat, or start a new chat.");
    }

    /** Reads n bytes and throws them away. */
    private static void drain(InputStream in, long n) {
        try {
            byte[] buf = new byte[64 * 1024];
            while (n > 0) {
                int r = in.read(buf, 0, (int) Math.min(buf.length, n));
                if (r == -1) return;
                n -= r;
            }
        } catch (java.io.IOException ignored) {
        }
    }

    private static void error(OutputStream out, int code, String message) throws Exception {
        error(out, code, "authentication_error", message);
    }

    private static void error(OutputStream out, int code, String type, String message) throws Exception {
        byte[] b = new org.json.JSONObject().put("type", "error").put("error", new org.json.JSONObject()
                .put("type", type).put("message", message)).toString().getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 " + code + " Error\r\nContent-Type: application/json\r\nContent-Length: " + b.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }
}
