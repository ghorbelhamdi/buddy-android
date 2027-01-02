package app.buddy.assistant;

import android.content.Context;
import android.text.format.Formatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Settings offered to a paired page. Only rows with a setter accept a change. What only the full Buddy has comes from
 * FullFeatures.webSections, which adds its rows with the methods here.
 */
final class WebSettings {
    final Context c;
    boolean refreshing;
    private final JSONArray rows = new JSONArray();
    private final Map<String, Change> changes = new HashMap<>();

    interface Set {
        void apply(String value) throws Exception;
    }

    interface Switch {
        void apply(boolean on);
    }

    private static final class Change {
        String title, current;
        Set set;
        final Map<String, String> labels = new HashMap<>();
        final java.util.Set<String> ask = new java.util.HashSet<>();
        /** More lines for the phone's card: what the change lets through. The same when the card comes back, or no change. */
        String detail;
        /** What else must be the same when the card comes back (not shown). */
        String state;
        /** For a page read on a worker: a last look on the phone's main thread, right before the change. */
        java.util.function.BooleanSupplier fresh;
    }

    private WebSettings(Context c, String section) throws Exception {
        this.c = c;
        if (section.startsWith("space.")) {
            chatSpace(section.substring(6));
            return;
        }
        if (section.startsWith("chat.") || section.startsWith("chatTools.")) {
            Sessions.Session chat = ChatHub.get(c).sessions.find(section.substring(section.indexOf('.') + 1));
            if (chat == null || chat.incognito || !chat.parent.isEmpty()) throw new IllegalArgumentException();
            if (section.startsWith("chatTools.")) toolList(chat);
            else chatOptions(chat);
            for (Change change : changes.values()) change.title += "\n" + chat.label();
            return;
        }
        switch (section) {
            case "guide": guide(); break;
            case "agents": agents(); break;
            case "models": models(); break;
            case "services": services(); break;
            case "bubble": full("bubble"); break;
            case "voice": voice(); break;
            case "languages": languages(); break;
            case "safety": safety(); break;
            case "permissions": permissions(); break;
            case "buttons": buttons(); break;
            case "rules": rules(); break;
            case "background": background(); break;
            case "tools": tools(); break;
            case "toolList": toolList(null); break;
            case "skills": skills(); break;
            case "servers": servers(); break;
            case "appearance": appearance(); break;
            case "about": about(); break;
            case "licences": row(t(R.string.setup_licences), SetupActivity.licenceText(c)); break;
            case "updates": full("updates"); break;
            case "check": check(); break;
            case "backup": backup(); break;
            case "storage": storage(); break;
            default: throw new IllegalArgumentException();
        }
    }

    static JSONObject read(Context c, String section) throws Exception {
        if ("eleven".equals(section) && ElevenLabs.signedIn(c)) {
            JSONArray voices = new JSONArray();
            for (String[] v : ElevenLabs.voices(c))
                voices.put(new JSONObject().put("value", v[0]).put("label", v[1]));
            return new JSONObject().put("rows", new JSONArray().put(new JSONObject().put("title", c.getString(R.string.voice_elevenlabs_voice))
                    .put("id", "voice").put("current", Prefs.elevenVoiceId(c)).put("choices", voices)));
        }
        if ("rule-options".equals(section)) {
            JSONArray agents = new JSONArray();
            for (Account a : Account.ALL) if (a.runsRules() && SetupState.signedIn(c, a.agent))
                agents.put(new JSONObject().put("id", a.agent).put("name", a.name())
                        .put("checker", RulesActivity.checker(c, a.agent)));
            JSONArray examples = new JSONArray();
            for (int[] e : RulesActivity.EXAMPLES)
                examples.put(new JSONObject().put("name", c.getString(e[0])).put("text", c.getString(e[1])));
            return new JSONObject().put("examples", examples).put("apps", new JSONObject(apps(c, false))).put("agents", agents)
                    .put("seconds", new JSONArray(Rules.SECONDS)).put("limits", new JSONArray(Rules.LIMITS));
        }
        WebSettings page = worker(section) ? new WebSettings(c, section) : WebDevices.onMain(() -> new WebSettings(c, section));
        return page == null ? failed(c) : new JSONObject().put("rows", page.rows).put("refresh", page.refreshing);
    }

    private static boolean worker(String section) {
        // (background: it asks the helper whether it runs, which is not for the phone's main thread)
        return "permissions".equals(section) || "background".equals(section) || "storage".equals(section) || "backup".equals(section)
                || "licences".equals(section) || "updates".equals(section) || "check".equals(section) || section.startsWith("space.");
    }

    static JSONObject failed(Context c) throws Exception {
        return new JSONObject().put("error", c.getString(R.string.web_unchanged));
    }

    static JSONObject write(Context c, JSONObject in, WebDevices.Device device, String key) throws Exception {
        String section = in.getString("section"), id = in.getString("id"), value = in.getString("value");
        if ("server".equals(section) || "skill".equals(section))
            return add(c, "skill".equals(section), id, new JSONObject(value), device, key);
        if ("eleven".equals(section) && ElevenLabs.signedIn(c)) {
            for (String[] voice : ElevenLabs.voices(c)) if (voice[0].equals(value)) {
                if (!WebDevices.on(c) || WebDevices.device(c, key) == null || !ElevenLabs.signedIn(c)) return failed(c);
                Prefs.setElevenVoice(c, value, voice[1]);
                return new JSONObject().put("ok", true);
            }
            return failed(c);
        }
        if ("mirror".equals(section)) {
            JSONObject form = new JSONObject(value);
            String alpine = Mirrors.address(form.getString("alpine"));
            String npm = Mirrors.npm(form.getString("npm"));
            if (alpine == null || npm == null || !WebDevices.confirm(c, device, key, c.getString(R.string.setup_mirror)
                    + "\n" + alpine + "\n" + npm)) return failed(c);
            Prefs.setMirrorCustom(c, alpine, npm);
            Prefs.setMirror(c, Mirrors.CUSTOM);
            Mirrors.apply(c);
            return new JSONObject().put("ok", true);
        }
        if ("service".equals(section)) {
            JSONObject form = new JSONObject(value);
            return credential(c, form.put("id", "+").put("value", form.getString("token")), device, key);
        }
        if ("agents".equals(section) && "removeGo".equals(id) && "go".equals(value))
            return goKey(c, null, device, key);
        if ("credential".equals(section)) return credential(c, in, device, key);
        if ("rule".equals(section)) return rule(c, id, new JSONObject(value), device, key);
        if ("button".equals(section)) {
            if (!("allow".equals(id) || "ask".equals(id)) || value.trim().isEmpty() || value.length() > 150
                    || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) return failed(c);
            String pkg = in.optString("pkg");
            String app = pkg.isEmpty() ? null : apps(c, false).get(pkg);
            if (!pkg.isEmpty() && app == null) return failed(c);
            Guard.Rule rule = new Guard.Rule(value.trim(), pkg.isEmpty() ? null : pkg, app);
            if ("allow".equals(id) && !WebDevices.confirm(c, device, key, c.getString(R.string.perms_never_ask) + "\n" + rule.describe() + "\n" + pkg))
                return failed(c);
            return WebDevices.onMain(() -> {
                Guard.addRule(c, id, rule);
                return new JSONObject().put("ok", true);
            });
        }
        if ("colour".equals(section)) {
            if (!value.matches("#[a-fA-F0-9]{6}")) return failed(c);
            return WebDevices.onMain(() -> {
                Prefs.setAccent(c, Theme.parse(value, Prefs.accent(c)));
                Theme.changed(c);
                WebDevices.changed();
                return new JSONObject().put("ok", true);
            });
        }
        if ("name".equals(section)) {
            return WebDevices.onMain(() -> {
                Prefs.setAssistantName(c, value);
                WebDevices.changed();
                return new JSONObject().put("ok", true);
            });
        }
        if ("licences".equals(section) || "updates".equals(section) || "check".equals(section)) return failed(c);
        if ("storage".equals(section) || "backup".equals(section) || section.startsWith("space.")) {
            Change action = new WebSettings(c, section).changes.get(id);
            if (action == null || !"go".equals(value) || !WebDevices.confirm(c, device, key,
                    action.title + "\n" + action.labels.get(value))) return failed(c);
            synchronized (WebSettings.class) {
                if (!WebDevices.on(c) || WebDevices.device(c, key) == null) return failed(c);
                action.set.apply(value);
            }
            return new JSONObject().put("ok", true);
        }
        boolean slow = worker(section); // (every app's label: not on the phone's main thread)
        Change row = slow ? new WebSettings(c, section).changes.get(id)
                : WebDevices.onMain(() -> new WebSettings(c, section).changes.get(id));
        if (row == null || !row.labels.containsKey(value)) return failed(c);
        boolean ask = row.ask.contains(value);
        String label = row.labels.get(value);
        if (ask && !WebDevices.confirm(c, device, key, row.title + "\n" + label
                + (row.detail == null ? "" : "\n" + row.detail))) return failed(c);
        // A phone edit, deletion or a second browser may have changed what was offered while the card waited.
        Change again = slow ? new WebSettings(c, section).changes.get(id) : null;
        Boolean ok = WebDevices.onMain(() -> {
            if (!WebDevices.on(c) || WebDevices.device(c, key) == null) return false;
            Change now = slow ? again : new WebSettings(c, section).changes.get(id);
            if (now == null || !row.title.equals(now.title) || !row.current.equals(now.current)
                    || !label.equals(now.labels.get(value)) || now.ask.contains(value) && !ask
                    || !java.util.Objects.equals(row.detail, now.detail) || !java.util.Objects.equals(row.state, now.state)
                    || now.fresh != null && !now.fresh.getAsBoolean()) return false;
            now.set.apply(value);
            WebDevices.changed();
            return true;
        });
        return ok == Boolean.TRUE ? new JSONObject().put("ok", true) : failed(c);
    }

    /** Every choice of a list: for a row whose every change is asked on the phone. */
    private static String[] values(java.util.List<String[]> options) {
        ArrayList<String> out = new ArrayList<>();
        for (String[] option : options) if (option[0] != null) out.add(option[0]);
        return out.toArray(new String[0]);
    }

    String t(int res, Object... args) {
        return res == 0 ? "" : args.length == 0 ? c.getString(res) : c.getString(res, args);
    }

    JSONObject row(String title, String info) throws Exception {
        JSONObject r = new JSONObject().put("title", title).put("info", info);
        rows.put(r);
        return r;
    }

    void heading(int title) throws Exception {
        row(t(title), "").put("heading", true);
    }

    void link(int title, int info, String page) throws Exception {
        row(t(title), t(info)).put("page", page);
    }

    void phone(String title, String state) throws Exception {
        row(title, (state.isEmpty() ? "" : state + "\n") + t(R.string.web_on_phone));
    }

    String state(boolean yes) {
        return t(yes ? R.string.common_ready : R.string.rules_tag_off);
    }

    JSONObject choice(String id, String title, String info, String current, String[][] options, Set set,
                      String... ask) throws Exception {
        Change change = new Change();
        change.title = title;
        change.current = current;
        change.set = set;
        java.util.Collections.addAll(change.ask, ask);
        JSONArray list = new JSONArray();
        for (String[] option : options) {
            if (option[0] == null) continue;
            if (option[1] == null || option[1].isEmpty()) option = new String[]{option[0], t(R.string.models_default)};
            change.labels.put(option[0], option[1]);
            list.put(new JSONObject().put("value", option[0]).put("label", option[1]).put("ask", change.ask.contains(option[0])));
        }
        changes.put(id, change);
        return row(title, info).put("id", id).put("current", current).put("choices", list);
    }

    void toggle(String id, int title, int info, boolean current, Switch set, String... ask) throws Exception {
        toggle(id, t(title), t(info), current, set, ask);
    }

    void toggle(String id, String title, String info, boolean current, Switch set, String... ask) throws Exception {
        choice(id, title, info, String.valueOf(current), new String[][]{{"true", t(R.string.chat_linux_tools_turn_on)},
                {"false", t(R.string.rules_tag_off)}}, v -> set.apply("true".equals(v)), ask).put("toggle", true);
    }

    void action(String id, String title, String info, int label, Set set, boolean ask) throws Exception {
        choice(id, title, info, "", new String[][]{{"go", t(label)}}, set, ask ? "go" : "").put("action", true);
    }

    String[][] ready() {
        ArrayList<String[]> list = new ArrayList<>();
        for (Account a : Account.ALL) if (SetupState.signedIn(c, a.agent)) list.add(new String[]{a.agent, a.name()});
        return list.toArray(new String[0][]);
    }

    /** What only the full Buddy has at one place of a page: nothing in an app without it. */
    private void full(String place) throws Exception {
        full(place, null);
    }

    /** chat: the chat whose options the page shows. */
    private void full(String place, Sessions.Session chat) throws Exception {
        FullFeatures full = Edition.full();
        if (full != null) full.webSections(this, place, chat);
    }

    private void guide() throws Exception {
        SetupState steps = new SetupState(c);
        full("guide"); // (step 0, phone control's accessibility service)
        for (int i = 1; i < steps.done.length; i++) {
            if (Edition.ON_DEMAND_SERVICE && i == 3 && !SetupState.needed(c, SetupState.BATTERY)) continue;
            String title = SetupState.step(i);
            if (steps.done[i]) row(title, t(R.string.signin_done));
            else if (i == 1 || i == 2) row(title, Account.nameOf(Prefs.backend(c))).put("page", "agents");
            // (step 0 counts as done with Phone control off: then signing in is all a chat needs)
            else if (i == 4) row(title, t(steps.done[0] && steps.done[2] ? Prefs.accessWanted(c) ? R.string.setup_step_try_body
                    : R.string.main_empty_text : R.string.setup_step_try_wait)).put("page", "new");
            else phone(title, t(R.string.setup_step_background_body));
        }
    }

    private void smallJobs(String backend) throws Exception {
        String agent = Reviewer.harness(c, backend);
        if (agent == null) {
            row(t(R.string.agents_small_none), t(R.string.agents_small_none_info));
            return;
        }
        String model = Prefs.reviewerModel(c, agent);
        Providers.P service = SetupActivity.reviewerService(c, agent);
        String name = service != null ? Models.label(agent, Providers.ref(service, service.defaultModel()))
                : !model.isEmpty() ? Models.label(agent, model) : "claude".equals(agent) ? "Haiku" : t(R.string.agents_small_codex);
        String title = t(R.string.agents_small, name);
        String info = t(model.isEmpty() && service == null ? R.string.agents_small_info_cheap : R.string.agents_small_info,
                Account.nameOf(agent)) + " " + t(R.string.agents_small_names);
        if (service != null) row(title, info);
        else choice("small." + agent, title, info, model, Models.options(agent, true, model).toArray(new String[0][]),
                v -> Prefs.setReviewerModel(c, agent, v), values(Models.options(agent, true, model)));
    }

    private void agentInstall(Account a, boolean ready) throws Exception {
        if (a.updating) {
            refreshing = true;
            String step = UpdateSheet.line(c, a);
            if (a.stoppable && !a.switching) {
                int gen = a.updateGen;
                action("cancel." + a.agent + "." + gen, a.name(), step, R.string.agent_update_cancel,
                        v -> a.stopUpdate(gen, ok -> WebDevices.changed()), false);
            } else row(a.name(), step);
        } else if (a.step == Account.Step.INSTALLING) {
            refreshing = true;
            row(a.name(), UpdateSheet.line(c, a));
        } else if (a.busy()) phone(a.name(), t(R.string.setup_step_signin_title));
        else if (!SetupState.installed(c, a.agent)) {
            action("install." + a.agent, t(R.string.signin_install, a.name()),
                    Ui.downloadNote(c, t(res("signin_install_size_" + a.agent))), R.string.setup_install, v -> a.install(c), true);
        } else {
            String status = t(!ready ? R.string.setup_agent_not_signed_in : SetupState.planSignedIn(c, a.agent)
                    ? R.string.conn_status_signed_in : R.string.conn_status_ready);
            if (!ready) phone(a.name(), status);
            String version = a.version.isEmpty() ? status : status + " · " + a.version;
            if (a.updateFailed) version += "\n" + t(R.string.agent_update_failed, a.name());
            action("update." + a.agent, a.name(), version,
                    a.oldOpencode() ? R.string.signin_update_opencode2 : R.string.signin_check_updates,
                    v -> { if (!AgentUpdates.start(c, a.agent)) throw new IllegalStateException(); }, true);
        }
    }

    private void agents() throws Exception {
        String def = Prefs.backend(c);
        choice("agent", t(R.string.agents_new_chats), "", def, ready(), v -> Prefs.setBackend(c, v));
        toggle("default", R.string.new_chat_default_agent, R.string.new_chat_default_agent_info,
                Prefs.newChatDefaultAgent(c), on -> Prefs.setNewChatDefaultAgent(c, on));
        smallJobs(def);
        link(R.string.agents_connected, R.string.conn_keys_lead, "services");
        link(R.string.onphone_title, R.string.conn_phone_lead, "models");
        heading(R.string.agents_installed);
        for (Account a : Account.ALL) {
            boolean ready = SetupState.signedIn(c, a.agent);
            agentInstall(a, ready);
            if (SetupState.installed(c, a.agent) && !a.busy()) {
                if (a.claude() || a.takesKey()) row(t(a.claude() ? R.string.signin_token_title : R.string.api_keys_key_hint),
                        a.name()).put("credential", "agent:" + a.agent);
                if (a.signsInOpencode()) {
                    row(t(a.goBuddy ? R.string.go_key_change : R.string.go_key_add),
                            t(a.goIn ? R.string.go_key_on : R.string.go_key_info)).put("credential", "opencode:go");
                    if (a.goBuddy) row(t(R.string.go_key_remove_title), t(R.string.go_key_remove_text))
                            .put("id", "removeGo").put("action", true).put("choices", new JSONArray()
                                    .put(new JSONObject().put("value", "go").put("label", t(R.string.go_key_remove))));
                }
                if (a.opencode() && a.consoleIn)
                    action("logout." + a.agent, t(R.string.signin_opencode_sign_out_title), t(R.string.signin_opencode_sign_out_text),
                            R.string.signin_sign_out, v -> a.logoutOpencode(c), false);
                else if (!a.connectsInTerminal() && (SetupState.ownModels(c, a.agent) || ready && a.takesKey()))
                    action("logout." + a.agent, t(R.string.signin_sign_out_title, a.name()), t(R.string.signin_sign_out_text, a.name()),
                            R.string.signin_sign_out, v -> a.logout(c), false);
            }
            if (ready) {
                // Another service's model sends this agent's chats on Default to that service, and leaving the on-phone
                // model ends OpenCode's lite tool list: the phone agrees to those, with the service's name on the card.
                Providers.P now = Providers.of(Models.agentDefault(a.agent));
                boolean lite = a.opencode() && now != null && OnPhone.ID.equals(now.id);
                ArrayList<String[]> models = new ArrayList<>();
                ArrayList<String> ask = new ArrayList<>();
                for (String[] m : Models.options(a.agent, true)) {
                    if (m[0] == null) continue;
                    Providers.P p = Providers.of(m[0]);
                    // (Pi and Hermes with no models of their own: Default is the first service they can use)
                    if (m[0].isEmpty() && ("pi".equals(a.agent) || "hermes".equals(a.agent)) && !SetupState.ownModels(c, a.agent)) {
                        java.util.List<Providers.P> can = Providers.forAgent(a.agent);
                        if (!can.isEmpty()) p = can.get(0);
                    }
                    boolean phone = p != null && OnPhone.ID.equals(p.id);
                    if (p != null && !phone && (now == null || !now.id.equals(p.id)) || lite && !phone) ask.add(m[0]);
                    models.add(p == null || m[0].isEmpty() ? m : new String[]{m[0], p.name + " · "
                            + (m[1] == null || m[1].isEmpty() ? Providers.model(m[0]) : m[1])});
                }
                choice("model." + a.agent, t(R.string.chat_model_title, a.name()), "", Prefs.agentDefault(c, a.agent),
                        models.toArray(new String[0][]), v -> Prefs.setAgentDefault(c, a.agent, v), ask.toArray(new String[0]));
            }
        }
        heading(R.string.setup_mirror);
        ArrayList<String[]> mirrors = new ArrayList<>();
        ArrayList<String> ask = new ArrayList<>();
        for (Mirrors.M m : Mirrors.ALL) {
            mirrors.add(new String[]{m.id, m.id.isEmpty() ? t(R.string.setup_mirror_default) : m.name + " · " + t(m.region)});
            ask.add(m.id);
        }
        if (!Prefs.mirrorCustom(c, false).isEmpty()) {
            mirrors.add(new String[]{Mirrors.CUSTOM, t(R.string.setup_mirror_custom)});
            ask.add(Mirrors.CUSTOM);
        }
        choice("mirror", t(R.string.setup_mirror), t(R.string.setup_mirror_info) + " " + t(R.string.setup_mirror_models), Mirrors.current(c).id,
                mirrors.toArray(new String[0][]), v -> {
                    Prefs.setMirror(c, v);
                    new Thread(() -> Mirrors.apply(c)).start();
                }, ask.toArray(new String[0]));
        row(t(R.string.setup_mirror_custom), t(R.string.setup_mirror_custom_sub)).put("form", "mirror").put("id", "");
        if (GitHub.login != null && !GitHub.login.isEmpty())
            action("github", t(R.string.github_sign_out_title), t(R.string.github_sign_out_text), R.string.signin_sign_out,
                    v -> GitHub.signOut(c), false);
        else phone("GitHub", t(R.string.github_sign_in));
    }

    private void models() throws Exception {
        OnPhone.Model q = OnPhone.model(BuddyEngine.ID);
        // (Buddy Code has only Buddy's own engine: its choices, whether Qwen4 is downloaded or not, as in OnPhonePanel)
        boolean sd = Edition.DOWNLOADED_NATIVE && OnPhone.snapdragon(),
                own = !Edition.DOWNLOADED_NATIVE || q != null && OnPhone.downloaded(c, q) && OnPhone.buddyEngine(c, q);
        ArrayList<String[]> devices = new ArrayList<>();
        if (sd || own) devices.add(new String[]{"auto", t(R.string.onphone_dev_auto)});
        if (sd) devices.add(new String[]{"npu", t(R.string.onphone_dev_npu)});
        if (sd || own) devices.add(new String[]{"gpu", t(R.string.onphone_dev_gpu)});
        devices.add(new String[]{"cpu", t(R.string.onphone_dev_cpu)});
        choice("device", t(R.string.onphone_runs_on), t(own ? R.string.onphone_runs_on_own : R.string.onphone_runs_on_info),
                sd || own ? OnPhone.device(c) : "cpu", devices.toArray(new String[0][]), v -> OnPhone.setDevice(c, v));
        toggle("think", R.string.onphone_think, R.string.onphone_think_short, OnPhone.think(c), on -> OnPhone.setThink(c, on));
        heading(R.string.onphone_models);
        long space = Storage.free(c);
        if (space >= 0) row(t(R.string.onphone_free_space, StorageActivity.size(c, space)), "");
        String running = OnPhone.runningOn(c);
        if (running != null) action("stop", t(R.string.onphone_work_title), running, R.string.chat_stop,
                v -> OnPhone.stopWhenIdle(), false);
        for (OnPhone.Model m : OnPhone.all()) {
            if (!OnPhone.offered(c, m)) continue;
            String size = Formatter.formatShortFileSize(c, m.size);
            String context = t(R.string.models_context, Models.tokens(OnPhone.window(c, m)));
            String about = m.ready ? size + " · " + context : size; // (its context is in the file)
            String info = (m.license.isEmpty() ? about : t(R.string.onphone_size_license, about, m.license)) + "\n" + OnPhone.note(c, m);
            boolean going = m.id.equals(OnPhonePanel.busy), have = OnPhone.downloaded(c, m);
            if (going) {
                refreshing = true;
                int pct = OnPhonePanel.pct(OnPhone.progress(c, m), m.size);
                action("cancel." + m.id, m.name, t(m == OwnModels.coming ? R.string.onphone_copying : R.string.onphone_downloading, pct),
                        R.string.onphone_cancel, v -> OnPhone.cancel(c), false);
            } else if (have) {
                remove(m, t(R.string.onphone_downloaded) + " · " + info);
            } else if (Linux.installed(c) && OnPhonePanel.busy == null && !Parakeet.busy && OnPhone.untested(c, m) == 0) {
                action("download." + m.id, t(R.string.onphone_metered_text, m.name, size), info, R.string.onphone_download,
                        v -> {
                            long need = Math.max(0, m.size - OnPhone.progress(c, m)) + (OnPhone.backendReady(c, m) ? 0 : 300L * 1024 * 1024);
                            if (Linux.root(c).getUsableSpace() < need + 500L * 1024 * 1024) throw new IllegalStateException();
                            OnPhonePanel.begin(c, m, WebDevices::changed);
                        }, true);
            } else phone(m.name, info);
            if (m.own && !going && !have) remove(m, ""); // (its download stopped: it stays listed until the user removes it)
        }
        if (Edition.DOWNLOADED_NATIVE) phone(t(R.string.onphone_add), t(R.string.onphone_add_sub));
    }

    private void remove(OnPhone.Model m, String info) throws Exception {
        action("remove." + m.id, m.name, info, R.string.onphone_delete, v -> new Thread(() -> {
            OnPhone.delete(c, m);
            WebDevices.changed();
        }, "web-model-remove").start(), m.own); // (the only copy, maybe)
        if (m.own) changes.get("remove." + m.id).detail = t(OnPhonePanel.deleteText(m));
    }

    private void routing(Providers.P p) throws Exception {
        String agent = Connections.runsIn(c, p);
        if (agent.isEmpty()) return;
        String model = Connections.chatModel(p, agent);
        if (agent.equals(Prefs.backend(c)) && Connections.uses(c, agent, p)) {
            row(p.name, t(R.string.conn_used_now, Account.nameOf(agent)));
        } else if (SetupState.signedIn(c, agent)) {
            action("new." + p.id, p.name + " · " + Account.nameOf(agent), t(R.string.conn_use_for_new, Account.nameOf(agent)),
                    R.string.agents_change, v -> {
                        Prefs.setAgentDefault(c, agent, Providers.ref(p, model));
                        Prefs.setBackend(c, agent);
                        ChatHub.get(c).changed();
                    }, true);
        }
        for (String a : Connections.AGENTS) if (p.fits(a) && SetupState.installed(c, a)) {
            boolean on = Connections.uses(c, a, p);
            String name = p.name + " · " + Account.nameOf(a);
            if (on && !"opencode".equals(a) && !SetupState.ownModels(c, a))
                row(name, t(R.string.conn_runs_in_keep, Account.nameOf(a)));
            else toggle("route." + p.id + "." + a, name, t(R.string.conn_runs_in), on, enabled -> {
                Prefs.setAgentDefault(c, a, enabled ? Providers.ref(p, model) : "");
                ChatHub.get(c).changed();
            }, "true");
        }
    }

    private void services() throws Exception {
        heading(R.string.agents_connected);
        for (Providers.P p : new ArrayList<>(Providers.all())) {
            if (OnPhone.ID.equals(p.id)) continue;
            refreshing |= Connections.checking(p.id);
            String status = t(Connections.checking(p.id) ? R.string.conn_status_checking : Connections.failed(c, p.id)
                    ? R.string.conn_status_failed : Connections.noTools(c, p.id) ? R.string.conn_status_no_tools
                    : Secrets.has(c, Providers.secretName(p.id)) ? R.string.conn_status_key : R.string.conn_not_checked);
            toggle("use." + p.id, p.name, status + "\n" + t(R.string.api_keys_use_info), !p.off, on -> {
                Providers.setOff(c, p, !on);
                Connections.refreshAgents(c);
                Connections.changed();
            }, "true");
            if (!p.off) {
                routing(p);
                action("check." + p.id, p.name, t(R.string.conn_check_cost), R.string.conn_check_now,
                        v -> Connections.check(c, p), false);
                ArrayList<String[]> list = new ArrayList<>();
                JSONArray models = p.choosable();
                for (int i = 0; i < models.length(); i++) {
                    JSONObject m = models.getJSONObject(i);
                    list.add(new String[]{m.getString("id"), m.optString("name", m.getString("id"))});
                }
                choice("model." + p.id, t(R.string.conn_models) + " · " + p.name, "", p.defaultModel(), list.toArray(new String[0][]), v -> {
                    p.model = v;
                    Providers.save(c, p, null);
                    for (String a : Connections.AGENTS) if (Connections.defaultsTo(a, p)) Prefs.setAgentDefault(c, a, Providers.ref(p, v));
                    Connections.changed();
                });
            }
            if (Connections.signedIn(c, p.id)) phone(p.name, t(R.string.conn_status_signed_in));
            else row(p.name, t(R.string.api_keys_key_hint)).put("credential", p.id);
            action("remove." + p.id, t(R.string.api_keys_remove_title, p.name), t(R.string.api_keys_remove_text), R.string.api_keys_remove,
                    v -> Connections.remove(c, p.id), false);
        }
        heading(R.string.conn_add_title);
        row(t(R.string.api_keys_add), t(R.string.api_keys_addresses_info)).put("form", "service").put("id", "");
        for (String[] preset : Providers.PRESETS)
            row(preset[0], "").put("credential", "+" + preset[0]).put("optional", ServiceEditor.localOnly(preset[1], preset[2]));
    }

    // OpenCode imports and removes its own key on the request thread.
    private static JSONObject goKey(Context c, String value, WebDevices.Device device, String key) throws Exception {
        Account a = Account.of("opencode");
        if (!a.signsInOpencode() || a.busy() || a.updating || !SetupState.installed(c, a.agent)) return failed(c);
        if (value == null) {
            if (!a.goBuddy) return failed(c);
        } else if (!OpenCodeGo.looksLikeKey(value) || !WebDevices.confirm(c, device, key,
                c.getString(a.goBuddy ? R.string.go_key_change : R.string.go_key_add))) return failed(c);
        synchronized (OpenCodeGo.class) {
            if (a.busy() || a.updating || !a.signsInOpencode() || !WebDevices.on(c) || WebDevices.device(c, key) == null)
                return failed(c);
            String why = value == null ? OpenCodeGo.remove(c) : OpenCodeGo.give(c, value);
            a.refresh(c);
            return why == null ? new JSONObject().put("ok", true) : failed(c);
        }
    }

    /** No endpoint changes with a stored credential. Never send the service's reply or exception to the page. */
    private static JSONObject credential(Context c, JSONObject in, WebDevices.Device device, String key) throws Exception {
        String id = in.getString("id"), value = in.getString("value").trim();
        if ((!id.startsWith("+") && value.isEmpty()) || value.length() > 8192 || value.contains("\n") || value.contains("\r")) return failed(c);
        if ("opencode:go".equals(id)) return goKey(c, value, device, key);
        if (id.startsWith("agent:")) {
            String name = id.substring(6);
            if (!Account.known(name) || !SetupState.installed(c, name)) return failed(c);
            Account a = Account.of(name);
            if (a.claude() ? !Account.looksLikeToken(value) : !a.takesKey() || !Account.looksLikeKey(value)) return failed(c);
            if (!WebDevices.confirm(c, device, key, a.name() + " · " + c.getString(a.claude()
                    ? R.string.signin_token_title : R.string.api_keys_key_hint))) return failed(c);
            if (a.busy()) return failed(c);
            if (a.claude()) a.useToken(c, value);
            else {
                java.util.concurrent.CompletableFuture<Boolean> saved = new java.util.concurrent.CompletableFuture<>();
                a.useKey(c, value, error -> saved.complete(error == null));
                if (!saved.get(120, java.util.concurrent.TimeUnit.SECONDS)) return failed(c);
            }
            return new JSONObject().put("ok", true);
        }
        if ("voice:elevenlabs".equals(id)) {
            if (!WebDevices.confirm(c, device, key, "ElevenLabs · " + c.getString(R.string.api_keys_key_hint))) return failed(c);
            ElevenLabs.saveKey(c, value);
            return new JSONObject().put("ok", true);
        }
        boolean add = id.startsWith("+");
        Providers.P p = add ? new Providers.P(Providers.newId("+".equals(id) ? in.getString("name") : id.substring(1))) : Providers.find(id);
        if (p == null || OnPhone.ID.equals(p.id) || !add && Connections.signedIn(c, p.id)) return failed(c);
        if ("+".equals(id)) {
            p.name = in.getString("name").trim();
            p.anthropic = in.getString("anthropic").trim();
            p.openai = in.getString("openai").trim();
            if (p.name.isEmpty() || p.name.length() > 80 || p.name.contains("\n") || p.name.contains("\r")
                    || p.anthropic.isEmpty() && p.openai.isEmpty() || !ServiceEditor.addressOk(p.anthropic)
                    || !ServiceEditor.addressOk(p.openai)) return failed(c);
        } else if (add) {
            for (String[] preset : Providers.PRESETS) if (id.equals("+" + preset[0])) {
                p.name = preset[0];
                p.anthropic = preset[1];
                p.openai = preset[2];
            }
            if (p.name.isEmpty()) return failed(c);
        }
        String an = p.anthropic, oa = p.openai;
        if (value.isEmpty() && !ServiceEditor.localOnly(an, oa)) return failed(c);
        StringBuilder card = new StringBuilder(c.getString(add ? R.string.api_keys_add : R.string.api_keys_key_hint))
                .append(" · ").append(p.name);
        for (String address : new String[]{an, oa}) if (!address.isEmpty()) {
            java.net.URI uri = new java.net.URI(address);
            if (uri.getHost() == null || uri.getUserInfo() != null) return failed(c);
            card.append("\n").append(address); // (whole: one host can hold several services, by their paths)
        }
        if (!WebDevices.confirm(c, device, key, card.toString())) return failed(c);
        JSONArray models = Providers.list(value, an, oa);
        Boolean ok = WebDevices.onMain(() -> {
            if (!WebDevices.on(c) || WebDevices.device(c, key) == null) return false;
            if ((add ? Providers.find(p.id) != null : Providers.find(id) != p) || !an.equals(p.anthropic) || !oa.equals(p.openai)) return false;
            p.models = models;
            Providers.save(c, p, value);
            Connections.setSignedIn(c, p.id, false);
            Connections.saved(c, p, true);
            return true;
        });
        return ok == Boolean.TRUE ? new JSONObject().put("ok", true) : failed(c);
    }

    private void voice() throws Exception {
        boolean mic = c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        phone(t(R.string.chat_talk), mic ? state(true) : t(R.string.voice_mic_needed));
        ArrayList<String[]> in = new ArrayList<>(), out = new ArrayList<>();
        in.add(new String[]{"phone", t(R.string.setup_voice_phone)});
        out.addAll(in);
        if (Edition.DOWNLOADED_NATIVE) in.add(new String[]{"parakeet", "Parakeet"});
        if (SetupState.planSignedIn(c, "claude")) in.add(new String[]{"claude", "Claude"});
        if (SetupState.planSignedIn(c, "codex")) {
            in.add(new String[]{"chatgpt", "ChatGPT"});
            out.add(new String[]{"chatgpt", "ChatGPT"});
        }
        out.add(new String[]{"elevenlabs", "ElevenLabs"});
        // (once its address is set, which is done on the phone; the choice and its card say which server it is)
        if (SpeechServer.ready(c)) out.add(new String[]{"server", SpeechServer.label(c)});
        heading(R.string.voice_you_speak);
        choice("input", t(R.string.setup_voice_input), t(res("setup_voice_input_" + Prefs.voiceEngine(c))), Prefs.voiceEngine(c), in.toArray(new String[0][]), v -> {
            if ("parakeet".equals(Prefs.voiceEngine(c)) && !"parakeet".equals(v)) Parakeet.stopLater();
            Prefs.setVoiceEngine(c, v);
        });
        if (Edition.DOWNLOADED_NATIVE) {
            if (Parakeet.busy) {
                refreshing = true;
                int pct = (int) (100 * Parakeet.progress(c) / Math.max(1L, Parakeet.size()));
                action("cancel", "Parakeet", t(R.string.onphone_downloading, pct), R.string.onphone_cancel,
                        v -> Parakeet.cancelDownload(c), false);
            } else if (Parakeet.downloaded(c)) {
                action("delete", "Parakeet", t(R.string.parakeet_delete_text), R.string.onphone_delete,
                        v -> Parakeet.delete(c, WebDevices::changed), false);
            } else if (Linux.installed(c) && OnPhonePanel.busy == null) {
                long need = Math.max(0, Parakeet.size() - Parakeet.progress(c));
                action("download", t(R.string.onphone_metered_text, "Parakeet", Formatter.formatShortFileSize(c, need)),
                        Mirrors.source(c, t(R.string.parakeet_source)), R.string.onphone_download, v -> {
                            if (Linux.root(c).getUsableSpace() < need + Parakeet.copyRoom(c) + 500L * 1024 * 1024)
                                throw new IllegalStateException();
                            SetupActivity.beginParakeet(c);
                        }, true);
            } else phone("Parakeet", state(false));
        }
        choice("pause", t(R.string.setup_voice_pause), t(R.string.setup_voice_pause_info), String.valueOf(Prefs.voicePauseMs(c)),
                new String[][]{{"0", t(R.string.setup_voice_auto)}, {"1000", t(R.string.rules_seconds, 1)},
                        {"2000", t(R.string.rules_seconds, 2)}, {"3000", t(R.string.rules_seconds, 3)},
                        {"-1", t(R.string.setup_voice_pause_off)}},
                v -> Prefs.setVoicePauseMs(c, Long.parseLong(v)));
        choice("max", t(R.string.setup_voice_max), "", String.valueOf(Prefs.voiceMaxMs(c)),
                new String[][]{{"0", t(R.string.setup_voice_no_limit)}, {"60000", t(R.string.rules_minutes, 1)},
                        {"120000", t(R.string.rules_minutes, 2)}, {"300000", t(R.string.rules_minutes, 5)}},
                v -> Prefs.setVoiceMaxMs(c, Long.parseLong(v)));
        link(R.string.setup_languages, 0, "languages");
        toggle("listen", R.string.setup_pause_listening, R.string.setup_pause_listening_info,
                Prefs.pauseMediaForListening(c), on -> Prefs.setPauseMediaForListening(c, on));
        heading(R.string.voice_buddy_speaks);
        toggle("speak", R.string.setup_read_aloud, R.string.setup_read_aloud_info, Prefs.speakReplies(c), on -> {
            Prefs.setSpeakReplies(c, on);
            if (!on) Voice.stopSpeaking();
        }, Prefs.voiceCards(c) || !"phone".equals(Prefs.speechEngine(c)) ? "true" : "");
        // (the card names the service the replies go to)
        if (!"phone".equals(Prefs.speechEngine(c))) changes.get("speak").detail = t(R.string.setup_voice) + " · "
                + ("chatgpt".equals(Prefs.speechEngine(c)) ? "ChatGPT"
                : "server".equals(Prefs.speechEngine(c)) ? SpeechServer.label(c) : "ElevenLabs");
        // Another speech service gets what Buddy reads aloud (replies, cards): the phone agrees to it.
        ArrayList<String> outside = new ArrayList<>();
        for (String[] o : out) if (!"phone".equals(o[0]) && !o[0].equals(Prefs.speechEngine(c))) outside.add(o[0]);
        choice("output", t(R.string.setup_voice), t(res("setup_voice_output_" + Prefs.speechEngine(c))), Prefs.speechEngine(c), out.toArray(new String[0][]),
                v -> Prefs.setSpeechEngine(c, v), outside.toArray(new String[0]));
        changes.get("output").state = Prefs.speechServer(c); // (its address, changed on the phone while the card waits)
        if ("phone".equals(Prefs.speechEngine(c))) {
            java.util.List<String[]> engines = Voice.engines(c);
            engines.add(0, new String[]{"", t(R.string.setup_tts_system_default)});
            choice("tts", t(R.string.setup_tts_engine), t(R.string.setup_tts_engine_info), Prefs.ttsEngine(c),
                    engines.toArray(new String[0][]), v -> { Prefs.setTtsEngine(c, v); Voice.stopSpeaking(); });
        } else if ("chatgpt".equals(Prefs.speechEngine(c))) {
            choice("voice", "ChatGPT", "", Prefs.speechVoice(c), CodexSpeech.VOICES, v -> Prefs.setSpeechVoice(c, v));
        }
        boolean eleven = ElevenLabs.signedIn(c);
        row("ElevenLabs", t(eleven ? R.string.voice_elevenlabs_signed_in : R.string.voice_elevenlabs_not_signed_in))
                .put("credential", "voice:elevenlabs");
        if (eleven) link(R.string.voice_elevenlabs_voice, R.string.voice_elevenlabs_pick, "eleven");
        else phone(t(R.string.voice_elevenlabs_sign_in), t(R.string.voice_elevenlabs_not_signed_in));
        action("sample", t(R.string.setup_voice), t(R.string.setup_voice_sample, Prefs.assistant(c)), R.string.chat_read_reply, v -> {
            Voice.stopSpeaking();
            Voice.speak(c, t(R.string.setup_voice_sample, Prefs.assistant(c)));
        }, false);
        if (eleven) action("signout", "ElevenLabs", t(R.string.voice_elevenlabs_sign_out_info), R.string.voice_elevenlabs_sign_out,
                v -> ElevenLabs.signOut(c), false);
        if (Prefs.speakReplies(c)) {
            toggle("media", R.string.setup_pause_media, R.string.setup_pause_media_info, Prefs.pauseMediaForSpeech(c),
                    on -> Prefs.setPauseMediaForSpeech(c, on));
            full("voice cards");
        }
        heading(R.string.voice_power);
        full("assist");
        if (!Edition.FULL) row(t(R.string.setup_assist), t(R.string.setup_assist_info)); // (as on the phone)
        else toggle("unlock", R.string.setup_assist_unlocked, R.string.setup_assist_unlocked_info, Prefs.assistUnlockedOnly(c),
                on -> Prefs.setAssistUnlockedOnly(c, on), "false");
        full("voice");
    }

    private void languages() throws Exception {
        ArrayList<String> chosen = new ArrayList<>(java.util.Arrays.asList(Prefs.voiceLangs(c).split(",")));
        choice("default", t(R.string.models_default), "", Prefs.voiceLang(c), Voice.languages(c), v -> {
            if (!chosen.contains(v)) chosen.add(v);
            Prefs.setVoiceLangs(c, android.text.TextUtils.join(",", chosen));
            Prefs.setVoiceLang(c, v);
        });
        for (String[] l : Voice.languages(c)) toggle(l[0], l[1], "", chosen.contains(l[0]), on -> {
            if (on) chosen.add(l[0]);
            else if (chosen.size() > 1) chosen.remove(l[0]);
            Prefs.setVoiceLangs(c, android.text.TextUtils.join(",", chosen));
            if (!chosen.contains(Prefs.voiceLang(c))) Prefs.setVoiceLang(c, chosen.get(0));
        });
    }

    private void safety() throws Exception {
        if (Edition.FULL) heading(R.string.safety_apps);
        link(R.string.setup_app_permissions, R.string.setup_app_permissions_info, "permissions");
        full("new apps");
        heading(R.string.walk_notify);
        link(R.string.setup_rules, R.string.setup_rules_info, "rules");
        toggle("reply", R.string.setup_notice_reply, R.string.setup_notice_reply_info, Prefs.noticeReply(c),
                on -> Prefs.setNoticeReply(c, on), "true");
        heading(R.string.check_linux);
        toggle("dev", R.string.setup_dev_mode, R.string.setup_dev_mode_info, Prefs.devMode(c), on -> Prefs.setDevMode(c, on), "true");
        if (Prefs.devMode(c)) row(t(R.string.chat_linux_tools), t(R.string.setup_dev_mode_warning));
        if (Linux.installed(c)) link(R.string.files_title, R.string.files_row_info, "files");
        full("agents tap");
    }

    private static Map<String,String> apps(Context c, boolean self) {
        android.content.pm.PackageManager pm = c.getPackageManager();
        Map<String,String> apps = new java.util.LinkedHashMap<>();
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER);
        for (android.content.pm.ResolveInfo a : pm.queryIntentActivities(i, 0)) {
            String pkg = a.activityInfo.packageName;
            if (!self && Ids.ours(pkg)) continue;
            apps.put(pkg, String.valueOf(a.loadLabel(pm)));
        }
        return apps;
    }

    private void permissions() throws Exception {
        // an app's mode is set where the screen is used: in Buddy Code that is another app, whatever this one can use
        final boolean modesHere = Edition.full() != null;
        if (modesHere) row(t(R.string.perms_title), t(R.string.perms_modes_intro));
        link(R.string.perms_button_rules, R.string.perms_rules_intro, "buttons");
        ArrayList<String[]> reviewers = new ArrayList<>();
        reviewers.add(new String[]{"same", t(R.string.perms_reviewer_same)});
        for (String id : new String[]{"claude","codex"}) if (SetupState.signedIn(c, id)) {
            reviewers.add(new String[]{id, Account.nameOf(id)});
            choice("model." + id, t(R.string.chat_model_title, Account.nameOf(id)), t(R.string.perms_smart_reviewer),
                    Prefs.reviewerModel(c, id), Models.options(id, true, Prefs.reviewerModel(c, id)).toArray(new String[0][]), v -> Prefs.setReviewerModel(c, id, v),
                    values(Models.options(id, true, Prefs.reviewerModel(c, id))));
        }
        choice("reviewer", t(R.string.perms_smart_reviewer), t(R.string.perms_reviewer_about), Prefs.reviewer(c),
                reviewers.toArray(new String[0][]), v -> Prefs.setReviewer(c, v), values(reviewers));
        if (!modesHere) return;
        heading(R.string.perms_apps);
        String[][] modes = AppPermissionsActivity.modes(c);
        Map<String,String> apps = apps(c, Prefs.agentsTapBuddy(c));
        ArrayList<String> ids = new ArrayList<>(apps.keySet());
        ids.sort((a,b) -> apps.get(a).compareToIgnoreCase(apps.get(b)));
        java.util.Set<String> bulk = new java.util.HashSet<>();
        // This page is read on a worker (every app's label). The phone's main thread looks at the choices the modes
        // come from once more, right before a change: one made on the phone meanwhile is not written over.
        boolean askNew = Prefs.askNewApps(c), auto = Prefs.autonomousDefault(c);
        Map<String,String> chosen = new HashMap<>();
        for (String pkg : ids) {
            String set = Prefs.appSafety(c, pkg);
            chosen.put(pkg, set);
            String[] mode = Guard.modeWhy(c, pkg, apps.get(pkg));
            ArrayList<String> ask = new ArrayList<>();
            for (String[] target : modes) if (WebPolicy.weaker(mode[0], target[0], "smart", "hard", "trust")
                    || "trust".equals(target[0]) || askNew && set == null && !"smart".equals(target[0])) {
                ask.add(target[0]);
                if (!Ids.ours(pkg)) bulk.add(target[0]);
            }
            choice("app." + pkg, apps.get(pkg) + " · " + pkg, mode[1], mode[0], modes,
                    v -> Prefs.setAppSafety(c, pkg, v), ask.toArray(new String[0]));
            changes.get("app." + pkg).fresh = () -> askNew == Prefs.askNewApps(c) && auto == Prefs.autonomousDefault(c)
                    && java.util.Objects.equals(set, Prefs.appSafety(c, pkg));
        }
        choice("all", t(R.string.perms_all_apps), "", "", modes, v -> {
            for (String pkg : ids) if (!Ids.ours(pkg)) Prefs.setAppSafety(c, pkg, v);
        }, bulk.toArray(new String[0]));
        changes.get("all").fresh = () -> {
            if (askNew != Prefs.askNewApps(c) || auto != Prefs.autonomousDefault(c)) return false;
            for (String pkg : ids) if (!java.util.Objects.equals(chosen.get(pkg), Prefs.appSafety(c, pkg))) return false;
            return true;
        };
        action("reset", t(R.string.perms_all_apps), "", R.string.perms_reset_suggested, v -> {
            for (String pkg : ids) if (!Ids.ours(pkg)) Prefs.setAppSafety(c, pkg, null);
        }, true);
    }

    private void buttons() throws Exception {
        toggle("builtin", R.string.perms_builtin_title, R.string.perms_builtin_sub, Prefs.guardBuiltin(c),
                on -> Prefs.setGuardBuiltin(c, on), "false");
        for (String list : new String[]{"ask", "allow"}) {
            boolean ask = "ask".equals(list);
            int title = ask ? R.string.perms_always_ask : R.string.perms_never_ask;
            heading(title);
            int i = 0;
            for (Guard.Rule r : Guard.rules(c, list)) {
                action(list + i++, t(title) + " · " + r.describe(), "", R.string.setup_remove, v -> {
                    java.util.List<Guard.Rule> all = Guard.rules(c, list);
                    all.removeIf(x -> x.label.equals(r.label) && java.util.Objects.equals(x.pkg, r.pkg));
                    Guard.saveRules(c, list, all);
                }, ask);
            }
            row(t(R.string.perms_add), t(title)).put("form", "button").put("id", list);
        }
    }

    private void rules() throws Exception {
        phone(t(R.string.rules_access_title), state(NotificationWatcher.enabled(c)));
        toggle("run", R.string.rules_run, R.string.rules_run_info, Prefs.rulesOn(c), on -> Prefs.setRulesOn(c, on), "true");
        heading(R.string.rules_section);
        // The card for the switch names the rules it starts, and no rule may change while it waits.
        StringBuilder started = new StringBuilder(), all = new StringBuilder();
        for (Rules.Rule r : Rules.all(c)) {
            String runs = runs(c, r);
            String summary = t(r.now() ? R.string.rules_tag_now : r.countdown() ? R.string.rules_approval_countdown : R.string.rules_tag_ask);
            if (r.on) all.append(r.json()).append(runs).append('\n');
            if (runs == null) continue; // a private chat's rule stays on the phone
            if (r.on) started.append(started.length() > 0 ? "\n" : "").append(r.app).append(" · ").append(summary);
            toggle("rule." + r.id, r.app + " · " + summary, r.filters(c), r.on, on -> {
                r.on = on;
                Rules.put(c, r);
                Triggers.get(c).rulesChanged();
            }, "true");
            // The whole rule on the card, as when it is saved: an edit on the phone meanwhile is not switched on unseen.
            changes.get("rule." + r.id).detail = describe(c, r, runs);
            changes.get("rule." + r.id).state = r.json().toString();
            row(t(R.string.rules_edit), r.instruction).put("form", "rule").put("id", r.id)
                    .put("fields", r.json().put("chat", (Object) null)).put("fixed", !r.chat.isEmpty());
            action("delete." + r.id, t(R.string.rules_delete_title), r.app, R.string.rules_delete, v -> Rules.remove(c, r.id), false);
        }
        if (started.length() > 0) changes.get("run").detail = started.toString();
        changes.get("run").state = all.toString();
        if (Rules.all(c).isEmpty()) row(t(R.string.rules_section), t(R.string.rules_empty));
        row(t(R.string.rules_add), t(R.string.rules_intro)).put("form", "rule").put("id", "");
        heading(R.string.rules_activity);
        java.util.List<JSONObject> log = Triggers.log(c);
        if (!log.isEmpty()) action("clear", t(R.string.rules_activity), "", R.string.rules_activity_clear, v -> Triggers.clearLog(c), false);
        else row(t(R.string.rules_activity_empty), "");
        for (int i = 0; i < Math.min(20, log.size()); i++) {
            JSONObject e = log.get(i);
            // The reply and raw failure text can contain private notification data.
            String line = Triggers.secret(e) ? t(R.string.chat_incognito) + " · " + RulesActivity.secretLine(c, e.optString("kind"))
                    : e.optString("app") + " · " + RulesActivity.logLine(c, e.optString("kind"), "…");
            row(line, android.text.format.DateUtils.formatSameDayTime(e.optLong("at"), System.currentTimeMillis(),
                    java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).toString());
        }
    }

    private static boolean contains(int[] list, int value) {
        for (int i : list) if (i == value) return true;
        return false;
    }

    /**
     * Who runs a rule, for the phone's card: a rule bound to a chat runs with that chat's own agent and model, as it
     * is now (see Triggers). Null for a rule of a private chat or of one under it: not for the page. Main thread.
     */
    private static String runs(Context c, Rules.Rule r) {
        ChatHub hub = ChatHub.get(c);
        Sessions.Session bound = r.chat.isEmpty() ? null : hub.sessions.find(r.chat), s = bound;
        for (int i = 0; s != null && i < 10; i++) {
            if (s.incognito) return null;
            s = s.parent.isEmpty() ? null : hub.sessions.find(s.parent);
        }
        return bound == null ? Account.nameOf(r.backend) + " · " + r.model
                : Account.nameOf(bound.backend) + " · " + Models.effective(bound);
    }

    /** A rule as the phone's card shows it: all it does. */
    private static String describe(Context c, Rules.Rule r, String runs) {
        String approval = r.now() ? c.getString(R.string.rules_approval_now) : r.countdown()
                ? c.getString(R.string.rules_tag_countdown, Rules.Rule.duration(c, r.seconds)) : c.getString(R.string.rules_approval_ask);
        String filters = r.filters(c);
        return c.getString(R.string.rules_title) + " · " + approval + "\n" + r.app + " (" + r.pkg + ")\n"
                + (filters == null ? c.getString(R.string.rules_any) : filters) + "\n" + (r.limit == 0 ? c.getString(R.string.rules_tag_no_limit) : c.getString(R.string.rules_tag_limit, r.limit))
                + "\n" + runs + "\n" + r.instruction;
    }

    private static JSONObject rule(Context c, String id, JSONObject input, WebDevices.Device device, String key) throws Exception {
        Rules.Rule old = id.isEmpty() ? null : Rules.find(c, id);
        if (old == null && !id.isEmpty()) return failed(c);
        Rules.Rule r = Rules.Rule.of(input);
        r.id = old == null ? java.util.UUID.randomUUID().toString() : id;
        r.on = old == null || old.on;
        r.chat = old == null ? "" : old.chat;
        r.app = apps(c, false).get(r.pkg);
        r.instruction = r.instruction.trim();
        r.from = r.from.trim();
        r.words = r.words.trim();
        if (r.app == null || r.instruction.isEmpty() || r.instruction.length() > 8000 || !contains(Rules.SECONDS, r.seconds)
                || !contains(Rules.LIMITS, r.limit) || !java.util.Arrays.asList("ask","countdown","now").contains(r.approval)) return failed(c);
        if (!r.chat.isEmpty()) {
            r.backend = old.backend;
            r.model = old.model;
        } else {
            if (!Account.known(r.backend) || !Account.of(r.backend).runsRules() || !SetupState.signedIn(c, r.backend)) return failed(c);
            boolean valid = r.model.isEmpty() || old != null && old.backend.equals(r.backend) && old.model.equals(r.model);
            for (String[] model : Models.options(r.backend, true, r.model)) valid |= r.model.equals(model[0]);
            if (!valid) return failed(c);
        }
        boolean ask = old == null || !old.pkg.equals(r.pkg) || !old.from.equals(r.from) || !old.words.equals(r.words)
                || !old.instruction.equals(r.instruction) || !old.backend.equals(r.backend) || !old.model.equals(r.model)
                || WebPolicy.rule(old.approval, r.approval, old.seconds, r.seconds, old.limit, r.limit);
        String runs = WebDevices.onMain(() -> runs(c, r));
        if (runs == null) return failed(c); // (a private chat's rule: also by an id the page had before)
        if (ask && !WebDevices.confirm(c, device, key, describe(c, r, runs))) return failed(c);
        Boolean ok = WebDevices.onMain(() -> {
            if (!WebDevices.on(c) || WebDevices.device(c, key) == null) return false;
            if (!runs.equals(runs(c, r))) return false; // the bound chat changed its agent, or went private
            Rules.Rule now = Rules.find(c, r.id);
            if (old == null ? now != null : now == null || !old.json().toString().equals(now.json().toString())) return false;
            Rules.put(c, r);
            Triggers.get(c).rulesChanged();
            return true;
        });
        return ok == Boolean.TRUE ? new JSONObject().put("ok", true) : failed(c);
    }

    private void background() throws Exception {
        full("background");
        heading(R.string.browser_section);
        toggle("browser", R.string.browser_switch, R.string.browser_switch_info, Prefs.browser(c), on -> {
            Prefs.setBrowser(c, on);
            if (on) Browser.install(c);
            else new Thread(Browser::stop).start();
        }, "true");
        // (the phone's own switch asks about mobile data first: here the phone's card says it)
        if (!Browser.installed(c) && Ui.metered(c)) changes.get("browser").detail = Browser.meteredNote(c);
        refreshing = Browser.state == Browser.State.INSTALLING || Browser.state == Browser.State.STARTING;
        if (Prefs.browser(c)) phone(t(R.string.browser_section), t(Browser.state == Browser.State.READY ? R.string.browser_state_running
                : Browser.state == Browser.State.INSTALLING ? R.string.browser_state_installing
                : Browser.state == Browser.State.STARTING ? R.string.browser_state_starting
                : Browser.installed(c) ? R.string.browser_state_idle : R.string.browser_state_not_installed)
                + (Browser.version(c).isEmpty() ? "" : " · Chromium " + Browser.version(c)));
        if (Prefs.browser(c)) action("wipe", t(R.string.browser_wipe_title), t(R.string.browser_wipe_body),
                R.string.browser_wipe_action, v -> new Thread(() -> Browser.wipe(c)).start(), true);
        heading(R.string.schedules_title);
        link(R.string.schedules_title, R.string.schedules_row, "plans");
        full("routines");
        heading(R.string.setup_app_permissions);
        full("permissions");
        for (String id : new String[]{SetupState.NOTIFY, SetupState.BATTERY, SetupState.LISTENER,
                SetupState.EXACT, SetupState.BLUETOOTH, SetupState.LOCATION}) {
            if (Edition.ON_DEMAND_SERVICE && SetupState.BATTERY.equals(id) && !SetupState.needed(c, id)) continue;
            phone(SetupState.name(c, id), state(SetupState.granted(c, id)));
        }
    }

    private void tools() throws Exception {
        int count = 0, on = 0;
        for (String[] group : ToolSwitch.groups(Tools.lent())) for (int i = 1; i < group.length; i++) {
            count++;
            if (ToolSwitch.on(c, group[i])) on++;
        }
        row(t(R.string.tools_title), t(R.string.tools_row, on, count)).put("page", "toolList");
        ArrayList<String> skills = new ArrayList<>(), servers = new ArrayList<>();
        if (Linux.installed(c)) for (Skills.Skill skill : Skills.enabled(c)) skills.add("/" + skill.name);
        for (McpServers.S server : McpServers.all()) if (server.on) servers.add(server.id);
        row(t(R.string.skills_title), skills.isEmpty() ? t(R.string.skills_row_none) : String.join(" ", skills)).put("page", "skills");
        row(t(R.string.mcp_title), servers.isEmpty() ? t(R.string.mcp_row_none) : String.join(", ", servers)).put("page", "servers");
        link(R.string.web_title, R.string.web_row, "devices");
        String url = WebDevices.url(c);
        row(t(R.string.web_address_label), url == null ? t(R.string.web_no_tailscale) : url + "\n" + t(R.string.web_pair_how));
        action("disconnect", t(R.string.web_switch), t(R.string.web_switch_info), R.string.rules_tag_off,
                v -> WebDevices.setOn(c, false), false);
        full("screens");
        phone(t(R.string.setup_phone_tools), t(R.string.setup_phone_tools_info));
        if (Edition.ON_DEMAND_SERVICE) toggle("terminal", R.string.core_terminal_switch, R.string.core_terminal_switch_info,
                Prefs.terminalTools(c), OutsideSessions::setTerminalTools, "true");
        heading(R.string.setup_remote_control);
        if (SetupState.planSignedIn(c, "claude") || Prefs.remoteSession(c)) {
            toggle("claude", R.string.setup_remote_session, R.string.setup_remote_session_info, Prefs.remoteSession(c), enabled -> {
                if (enabled && !SetupState.planSignedIn(c, "claude")) return;
                Prefs.setRemoteSession(c, enabled);
                if (enabled) RemoteSession.ensure(c);
                else RemoteSession.stop();
            }, "true");
        } else phone(t(R.string.setup_remote_session), t(R.string.setup_remote_sign_in_first));
        if (SetupState.planSignedIn(c, "codex") || Prefs.codexRemote(c)) {
            toggle("codex", R.string.setup_codex_session, R.string.setup_codex_session_info, Prefs.codexRemote(c), enabled -> {
                if (enabled && !SetupState.planSignedIn(c, "codex")) return;
                Prefs.setCodexRemote(c, enabled);
                if (enabled) CodexRemote.ensure(c);
                else CodexRemote.stop();
            }, "true");
            if (Prefs.codexRemote(c)) phone(t(R.string.setup_codex_pair), "");
        } else phone(t(R.string.setup_codex_session), t(R.string.setup_set_up_first, "Codex"));
        if (Linux.installed(c)) toggle("ssh", R.string.setup_ssh, R.string.setup_ssh_info, Prefs.sshServer(c), enabled -> {
            Prefs.setSshServer(c, enabled);
            if (enabled) SshServer.ensure(c);
            else SshServer.stop();
        }, "true");
        if (Prefs.sshServer(c)) phone(t(R.string.setup_ssh), SshServer.state == SshServer.State.ACTIVE
                ? t(R.string.setup_ssh_active, SshServer.PORT) : state(false));
        java.util.List<Sessions.Session> old = SetupActivity.termuxChats(c);
        old.removeIf(s -> s.incognito || !s.parent.isEmpty());
        if (!old.isEmpty()) action("old", c.getResources().getQuantityString(R.plurals.setup_old_chats_remove, old.size(), old.size()),
                t(R.string.setup_old_chats_remove_body), R.string.setup_remove, v -> {
                    for (Sessions.Session s : old) ChatHub.get(c).delete(s);
                }, true);
        full("outside");
        toggle("tailnet", R.string.setup_tailnet, R.string.setup_tailnet_info, Prefs.tailnetTools(c),
                enabled -> {
                    Prefs.setTailnetTools(c, enabled);
                    if (Edition.ON_DEMAND_SERVICE) Tailnet.hold(c);
                }, "true");
        if (Prefs.tailnetTools(c)) {
            phone(t(R.string.setup_tailnet), t(R.string.setup_tailnet_pair_info));
            for (Tailnet.Device d : Tailnet.devices(c)) action("tail." + d.id, d.name, t(R.string.setup_tailnet),
                    R.string.schedule_remove, v -> Tailnet.remove(c, d.id), false);
        }
    }

    private int res(String name) {
        return c.getResources().getIdentifier(name, "string", c.getPackageName());
    }

    private void chatOptions(Sessions.Session s) throws Exception {
        ChatHub hub = ChatHub.get(c);
        row(s.label(), "").put("chat", s.id);
        full("phone commands", s);
        toggle("awake", R.string.chat_keep_awake, s.background && Prefs.backgroundSharedPower(c)
                ? R.string.chat_keep_awake_bg_info : R.string.chat_keep_awake_short, s.awake, on -> hub.setAwake(s, on));
        if ("opencode".equals(s.backend)) toggle("lite", R.string.chat_lite, Lite.fixed(s)
                ? R.string.chat_lite_short_fixed : R.string.chat_lite_short, Lite.on(s), on -> hub.setLite(s, on), "false");
        link(R.string.tools_chat_title, R.string.tools_chat_intro, "chatTools." + s.id);
        if (Linux.installed(c)) {
            toggle("keep", R.string.chat_linux_files_keep, R.string.chat_linux_files_keep_info, s.keepFiles,
                    on -> hub.setKeepFiles(s, on));
            if (s.running) row(t(R.string.chat_project), t(R.string.chat_folder_busy));
            else {
                ArrayList<String[]> folders = new ArrayList<>();
                folders.add(new String[]{"/", t(R.string.chat_own_folder)});
                folders.add(new String[]{"", t(R.string.files_projects)});
                java.io.File root = FilePlaces.work(c);
                String[] names = root.list();
                if (names != null) for (String name : names) {
                    if (!FilePlaces.offeredProject(name)) continue;
                    FilePlaces.Entry e = FilePlaces.stat(new java.io.File(root, name));
                    if (e != null && e.dir && !e.link && !e.hidden()) folders.add(new String[]{name, name});
                }
                choice("folder", t(R.string.chat_project), t(R.string.chat_project_info), s.ownFolder || s.wantsOwn ? "/" : s.folder,
                        folders.toArray(new String[0][]), v -> {
                            if (!v.isEmpty() && !"/".equals(v)) FilePlaces.folder(c, null, FilePlaces.project(c, v));
                            if (("/".equals(v) ? hub.setOwnFolder(s) : hub.setFolder(s, v)) != null) throw new IllegalStateException();
                        }, folders.stream().filter(a -> !"/".equals(a[0])).map(a -> a[0]).toArray(String[]::new));
            }
        }
        if (!Edition.FULL && !Edition.screenReady() || !hub.approvalsEditable(s)) return; // (other apps' screens, as on the phone)
        heading(R.string.chat_allowed);
        row(t(R.string.chat_allowed), t(s.schedule == null ? R.string.chat_allowed_short : R.string.chat_allowed_kept));
        for (String pkg : new ArrayList<>(s.allowed))
            action("remove." + pkg, pkg, "", R.string.setup_remove, v -> hub.setAllowed(s, pkg, false), false);
        ArrayList<String[]> choices = new ArrayList<>();
        for (Map.Entry<String,String> app : apps(c, false).entrySet()) {
            String pkg = app.getKey();
            if (!s.allowed.contains(pkg) && Guard.allowable(c, pkg)) choices.add(new String[]{pkg, app.getValue() + " · " + pkg});
        }
        choices.sort((a,b) -> a[1].compareToIgnoreCase(b[1]));
        choice("allow", t(R.string.chat_allowed) + " · " + t(R.string.chat_allowed_add), "", "",
                choices.toArray(new String[0][]), v -> hub.setAllowed(s, v, true), choices.stream().map(a -> a[0]).toArray(String[]::new));
    }

    /** A tool's name in the user's language, and the one agents call it by. */
    private String toolName(java.util.List<JSONObject> lent, String tool) {
        String said = ToolSwitch.said(lent, tool, "label");
        return (said.isEmpty() ? t(res("tool_" + tool)) : said) + " · " + tool;
    }

    private void toolList(Sessions.Session chat) throws Exception {
        final java.util.List<JSONObject> lent = Tools.lent();
        if (chat == null) row(t(R.string.tools_title), t(R.string.tools_intro));
        else if (!chat.tools.isEmpty()) {
            // The card names the tools the reset turns on: the same ones when it comes back, or no change.
            ArrayList<String> more = new ArrayList<>();
            for (String tool : chat.tools.keySet()) if (!ToolSwitch.on(c, tool, chat) && ToolSwitch.on(c, tool))
                more.add(toolName(lent, tool));
            java.util.Collections.sort(more);
            action("reset", t(R.string.tools_chat_title), t(R.string.tools_chat_intro), R.string.tools_chat_reset,
                    v -> ChatHub.get(c).clearTools(chat), !more.isEmpty());
            if (!more.isEmpty()) changes.get("reset").detail = String.join("\n", more);
        }
        for (String[] group : ToolSwitch.groups(lent)) {
            int enabled = 0;
            for (int i = 1; i < group.length; i++) if (ToolSwitch.on(c, group[i], chat)) enabled++;
            row(ToolSwitch.LENT.equals(group[0]) ? Tools.lentHeading(c)
                    : t(res("tools_group_" + group[0])), t(R.string.tools_group_on, enabled, group.length - 1))
                    .put("group", group[0]);
            for (int i = 1; i < group.length; i++) {
                String tool = group[i];
                String name = toolName(lent, tool), info = ToolSwitch.said(lent, tool, "info");
                if (ToolSwitch.LOCKED.contains(tool)) row(name, t(R.string.tools_always_on));
                else toggle(tool, name, info.isEmpty() ? t(res("tool_" + tool + "_info")) : info, ToolSwitch.on(c, tool, chat), on -> {
                    if (chat == null) ToolSwitch.set(c, tool, on);
                    else ChatHub.get(c).setTool(chat, tool, on == ToolSwitch.on(c, tool) ? null : on);
                }, "true");
                if (chat == null && "sms_list".equals(tool)) toggle("codes", R.string.tools_sms_codes, R.string.tools_sms_codes_info,
                        Prefs.smsCodes(c), on -> Prefs.setSmsCodes(c, on), "true");
            }
        }
    }

    private void skills() throws Exception {
        if (!Linux.installed(c)) {
            phone(t(R.string.skills_title), t(R.string.skills_need_linux));
            return;
        }
        row(t(R.string.skills_write), t(R.string.skills_write_info)).put("form", "skill").put("id", "");
        phone(t(R.string.skills_import), t(R.string.skills_how));
        for (Skills.Skill s : Skills.all(c)) skill(s);
        java.util.List<Skills.Skill> claude = Skills.claudeOnly(c);
        if (!claude.isEmpty()) {
            heading(R.string.skills_claude_only);
            row(t(R.string.skills_claude_info), "");
        }
        for (Skills.Skill s : claude) skill(s);
    }

    /** Agents follow a skill's instructions: giving it to one takes the phone's OK, with what the skill says it does. */
    private void skill(Skills.Skill s) throws Exception {
        String name = "/" + s.name, id = (s.claude ? "claude/" : "") + s.name; // (no folder's name has a slash)
        String does = s.description.isEmpty() ? null : s.description;
        if (s.buddys() && !s.hasSwitch()) {
            row(name, t(R.string.skills_buddys));
            return;
        }
        if (s.hasSwitch()) {
            toggle("on." + id, name, s.description, s.on, on -> {
                if (!Skills.setOn(s, on)) throw new IllegalStateException();
            }, "true");
            changes.get("on." + id).detail = does;
        }
        if (s.claude) {
            action("share." + id, name, "", R.string.skills_share, v -> Skills.share(c, s), true);
            changes.get("share." + id).detail = does;
        }
        if (!s.buddys()) action("remove." + id, name, s.hasSwitch() ? t(R.string.skills_delete_text) : s.description,
                R.string.skills_delete, v -> Skills.delete(s), false);
    }

    private void servers() throws Exception {
        row(t(R.string.mcp_title), t(R.string.mcp_intro));
        row(t(R.string.mcp_add), t(R.string.mcp_note)).put("form", "server").put("id", "");
        for (McpServers.S s : new ArrayList<>(McpServers.all())) {
            if (s.command != null) { // a command is written, changed and first checked on the phone alone
                if (s.checked) {
                    toggle("on." + s.id, s.id, t(R.string.mcp_tools_count, s.tools.length()) + "\n" + t(R.string.mcp_use_info),
                            s.on, on -> McpServers.setOn(c, s, on), "true");
                    changes.get("on." + s.id).detail = McpStdio.line(s.command); // (what the card lets run)
                }
                phone(t(R.string.mcp_kind_command) + " · " + s.id, s.checked ? "" : t(R.string.mcp_not_checked));
                action("remove." + s.id, s.id, t(R.string.mcp_command_remove_text), R.string.setup_remove, v -> McpServers.remove(c, s.id), false);
                continue;
            }
            boolean saved = Secrets.has(c, McpServers.secretName(s.id));
            toggle("on." + s.id, s.id, t(R.string.mcp_tools_count, s.tools.length()) + "\n" + t(R.string.mcp_use_info),
                    s.on, on -> McpServers.setOn(c, s, on), "true");
            row(t(R.string.mcp_save) + " · " + s.id, t(saved ? R.string.conn_status_key : R.string.mcp_key_hint))
                    .put("form", "server").put("id", s.id);
            if (saved) action("key." + s.id, s.id + " · " + t(R.string.api_keys_key_hint), t(R.string.mcp_remove_text),
                    R.string.setup_remove, v -> McpServers.save(c, s, ""), false);
            action("remove." + s.id, s.id, t(R.string.mcp_remove_text), R.string.setup_remove, v -> McpServers.remove(c, s.id), false);
        }
        phone(t(R.string.mcp_import), "");
        phone(t(R.string.mcp_export), "");
    }

    private static JSONObject add(Context c, boolean skill, String id, JSONObject form, WebDevices.Device device, String key)
            throws Exception {
        String name = form.optString("name").trim();
        if (skill) {
            String description = form.getString("description").trim(), body = form.getString("instruction").trim();
            if (!Linux.installed(c) || Skills.slug(name).isEmpty() || Skills.OWN.equals(Skills.slug(name))
                    || description.isEmpty() || body.isEmpty() || description.length() > 500 || body.length() > 8000
                    || !WebDevices.confirm(c, device, key, c.getString(R.string.skills_write) + " · /" + Skills.slug(name)
                    + "\n" + description + "\n" + body)) return failed(c);
            Skills.create(c, name, description, body);
        } else {
            boolean create = id.isEmpty();
            McpServers.S s = create ? new McpServers.S(McpServers.slug(name)) : McpServers.find(id);
            if (s == null || s.command != null || create && !McpServers.free(s.id)) return failed(c);
            if (create) s.url = form.getString("url").trim();
            String url = s.url, token = form.getString("token").trim();
            java.net.URI uri = new java.net.URI(url);
            if (!McpServers.addressOk(url) || uri.getHost() == null || uri.getUserInfo() != null
                    || token.length() > 8192 || token.contains("\n") || token.contains("\r")) return failed(c);
            if (!WebDevices.confirm(c, device, key, c.getString(R.string.mcp_title) + " · " + s.id + "\n"
                    + url + "\n" + c.getString(R.string.mcp_note))) return failed(c);
            boolean keep = !create && token.isEmpty();
            JSONArray tools = McpServers.discover(url, keep ? McpServers.header(c, id) : McpServers.header(token));
            synchronized (McpServers.class) {
                if (!WebDevices.on(c) || WebDevices.device(c, key) == null) return failed(c);
                if (create ? !McpServers.free(s.id) : McpServers.find(id) != s || !url.equals(s.url)) return failed(c);
                s.tools = tools;
                McpServers.save(c, s, keep ? null : token);
            }
        }
        return new JSONObject().put("ok", true);
    }

    private void appearance() throws Exception {
        choice("mode", t(R.string.setup_theme_mode), "", Prefs.themeMode(c), Theme.modes(c), v -> {
            Prefs.setThemeMode(c, v);
            Theme.changed(c);
        });
        ArrayList<String[]> accents = new ArrayList<>(java.util.Arrays.asList(Theme.accents(c)));
        if (android.os.Build.VERSION.SDK_INT >= 31) accents.add(new String[]{"wallpaper", t(R.string.setup_wallpaper_colour)});
        String hex = Theme.hex(Prefs.accent(c));
        choice("accent", t(R.string.setup_accent), hex, Prefs.accentFromWallpaper(c) ? "wallpaper" : hex,
                accents.toArray(new String[0][]), v -> {
                    if ("wallpaper".equals(v)) Prefs.setAccentFromWallpaper(c);
                    else Prefs.setAccent(c, Theme.parse(v, Prefs.accent(c)));
                    Theme.changed(c);
                });
        row(t(R.string.setup_custom_colour), hex).put("form", "colour").put("id", "hex");
        choice("surface", t(R.string.setup_surface), t(R.string.setup_surface_note), Prefs.surface(c), Theme.surfaces(c), v -> {
            Prefs.setSurface(c, v);
            Theme.changed(c);
        });
        if (Face.saved(c)) choice("face", t(R.string.setup_face), "", Prefs.face(c),
                new String[][]{{"buddy", t(R.string.setup_face_buddy)}, {"picture", t(R.string.setup_face_picture)}}, v -> {
                    Prefs.setFace(c, v);
                    ScreenLayer screen = BuddyCore.get().screen();
                    if (screen != null) screen.faceChanged();
                });
        phone(t(R.string.setup_face_change), t(Face.picture(c) == null ? R.string.setup_face_buddy : R.string.setup_face_picture));
        full("face");
        row(t(R.string.setup_name), Prefs.assistant(c)).put("form", "name").put("id", "name").put("name", Prefs.assistantName(c));
        toggle("thinking", R.string.setup_thinking_open, R.string.setup_thinking_open_info, Prefs.thinkingOpen(c),
                on -> Prefs.setThinkingOpen(c, on));
    }

    static JSONObject palette(Context c) throws Exception {
        Theme.load(c);
        return new JSONObject().put("tone", Theme.isDark(c) ? "dark" : "light")
                .put("bg", Theme.hex(Ui.BG)).put("card", Theme.hex(Ui.CARD)).put("card2", Theme.hex(Ui.CARD2))
                .put("side", Theme.hex(Ui.NAV)).put("text", Theme.hex(Ui.TEXT)).put("soft", Theme.hex(Ui.TEXT2))
                .put("muted", Theme.hex(Ui.MUTED)).put("accent", Theme.hex(Ui.ACCENT)).put("accent-text", Theme.hex(Ui.ACCENT_TEXT))
                .put("bubble", Theme.hex(Ui.USER)).put("bubble-text", Theme.hex(Ui.TEXT)).put("on-accent", Theme.hex(Ui.ON_ACCENT));
    }

    private void about() throws Exception {
        link(R.string.backup_title, R.string.backup_row, "backup");
        link(R.string.storage_title, R.string.storage_row, "storage");
        full("update rows");
        row(t(R.string.setup_help), t(R.string.setup_help_info)).put("url", Edition.GUIDE_URL);
        link(R.string.check_title, R.string.check_info, "check");
        link(R.string.setup_licences, 0, "licences");
        row(t(R.string.setup_privacy_policy), "").put("url", Edition.PRIVACY_URL);
        row("Buddy", BuildInfo.VERSION);
    }

    void result(int name, boolean ok, String why) throws Exception {
        if (ok) row(t(name), state(true));
        else phone(t(name), why);
    }

    // No account output, shell errors, tokens or device report in a browser.
    private void check() throws Exception {
        full("check phone control");
        if (SetupState.rulesWanted(c)) result(R.string.check_notifications, SetupState.granted(c, SetupState.LISTENER),
                t(R.string.check_notifications_bad));
        if (!Edition.ON_DEMAND_SERVICE || SetupState.needed(c, SetupState.BATTERY)) result(R.string.check_battery, SetupState.batteryOk(c), t(R.string.check_battery_bad));
        // (as in Check Buddy: the server alone, Phone control without its service has its own row above)
        result(R.string.check_server, CheckActivity.health(c), McpServer.noPort(c));
        if (Linux.installed(c)) {
            long start = System.currentTimeMillis();
            boolean ok = false;
            try {
                ok = Linux.exec(c, "true", 20).trim().endsWith("[exit 0]");
            } catch (Exception ignored) {
            }
            if (ok) row(t(R.string.check_linux), t(R.string.check_linux_ok, (System.currentTimeMillis() - start) / 1000.0));
            else phone(t(R.string.check_linux), t(R.string.check_linux_bad, "…"));
            result(R.string.check_helper, CheckActivity.helperCurrent(c), t(R.string.check_helper_bad));
        } else row(t(R.string.check_linux), t(R.string.check_linux_missing)).put("page", "agents");
        full("check background");
        String agent = Prefs.backend(c);
        row(Account.nameOf(agent), t(!SetupState.installed(c, agent) ? R.string.setup_agent_not_installed
                : SetupState.signedIn(c, agent) ? R.string.conn_status_ready : R.string.setup_agent_not_signed_in)).put("page", "agents");
        String problem = null;
        for (String h : new String[]{"github.com", CheckActivity.agentHost(agent)}) {
            try {
                java.net.InetAddress.getByName(h);
            } catch (Exception e) {
                problem = t(R.string.check_network_bad, h);
                break;
            }
        }
        row(t(R.string.check_network), problem == null ? state(true) : problem);
        long free = Storage.free(c);
        row(t(R.string.check_space), t(free >= CheckActivity.SPACE_NEEDED ? R.string.check_space_ok : R.string.check_space_bad,
                StorageActivity.size(c, free))).put("page", "storage");
    }

    private void backup() throws Exception {
        String hermes = SetupState.installed(c, "hermes") ? "\n" + t(R.string.backup_hermes) : "";
        action("make", t(R.string.backup_title), t(R.string.backup_intro) + "\n" + t(R.string.backup_left_out) + hermes + "\n" + t(R.string.backup_passwords),
                R.string.backup_now, v -> Backup.create(c), true);
        action("restore", t(R.string.backup_restore_title), t(R.string.backup_restore_text) + "\n" + t(R.string.web_on_phone),
                R.string.backup_restore, v -> {
                    if (Backup.running()) throw new IllegalStateException();
                    Hidden.startOnUserScreen(c, new android.content.Intent(c, BackupActivity.class)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("pick", true),
                            t(R.string.backup_restore));
                }, true);
        java.util.List<StorageActivity.BackupFile> backups = StorageActivity.backups(c);
        int n = backups.size();
        row(t(R.string.storage_backups), c.getResources().getQuantityString(R.plurals.storage_backups_count, n, n));
        for (StorageActivity.BackupFile file : backups) {
            String id = file.uri.getLastPathSegment();
            action("remove." + id, t(R.string.storage_backup_delete) + "\n" + file.name, StorageActivity.size(c, file.size),
                    R.string.main_delete_action, v -> {
                        for (StorageActivity.BackupFile now : StorageActivity.backups(c))
                            if (file.uri.equals(now.uri) && file.name.equals(now.name) && file.time == now.time && file.size == now.size
                                    && !Backup.running() && c.getContentResolver().delete(file.uri, null, null) == 1) return;
                        throw new IllegalStateException();
                    }, true);
        }
    }

    private void part(int title, long size) throws Exception {
        if (size > 0) row(t(title), StorageActivity.size(c, size));
    }

    private void chatSpace(String id) throws Exception {
        Storage.Chat ch = WebDevices.onMain(() -> {
            ChatHub hub = ChatHub.get(c);
            Sessions.Session s = hub.sessions.find(id);
            return s == null || s.incognito || !s.parent.isEmpty() ? null : Storage.snapshot(hub, s);
        });
        if (ch == null) throw new IllegalArgumentException();
        FilePlaces.Tally stop = new FilePlaces.Tally();
        Storage.Records records = Linux.installed(c) ? new Storage.Records(c, stop) : null;
        Storage.Parts p = Storage.measure(c, ch, records, stop, true);
        row(ch.label, t(R.string.storage_chat_total, ch.agent, StorageActivity.size(c, p.all()))).put("chat", id);
        if (ch.sharedFolder) row(t(R.string.storage_chat_works_in, ch.folder), t(R.string.storage_chat_shared));
        if (ch.own != null) row(t(R.string.storage_chat_folder), ch.folder + " · " + StorageActivity.size(c, p.folder));
        if (ch.own != null || ch.sharedFolder || p.incoming > 0)
            row(t(R.string.files_title), "").put("files", id);
        part(R.string.storage_chat_incoming, p.incoming);
        part(R.string.storage_chat_attachments, p.attachments + p.linuxAttachments);
        if (p.steps > 0 && !ch.running) {
            action("steps", t(R.string.storage_steps_title) + " · " + ch.label,
                    StorageActivity.size(c, p.steps) + "\n" + t(R.string.storage_steps_body_one), R.string.main_delete_action, v -> {
                        Boolean idle = WebDevices.onMain(() -> {
                            Sessions.Session s = ChatHub.get(c).sessions.find(id);
                            return s != null && !s.incognito && !s.running && s.parent.isEmpty();
                        });
                        if (idle != Boolean.TRUE) throw new IllegalStateException();
                        StepLog.deleteChat(c, id);
                    }, true);
        } else part(R.string.storage_steps, p.steps);
        if (p.record > 0 || p.recordInDb) row(t(R.string.storage_chat_records),
                p.record > 0 ? StorageActivity.size(c, p.record) : t(R.string.storage_chat_record_db, ch.agent));
        part(R.string.storage_chat_working, p.working);
        part(R.string.storage_chat_messages, p.messages);
        part(R.string.storage_chat_team, p.team);
        if (!ch.running) row(t(R.string.storage_delete_chat), ch.label).put("remove", ch.id)
                .put("folder", ch.own != null && p.folder > 0 ? ch.folder : "")
                .put("records", p.record > 0 ? StorageActivity.size(c, p.record)
                        : p.recordInDb ? t(R.string.storage_chat_record_db, ch.agent) : "");
    }

    private void storage() throws Exception {
        long total = Storage.total(c), free = Storage.free(c);
        row(total < 0 ? t(R.string.storage_title) : t(R.string.storage_uses, StorageActivity.size(c, total)),
                free < 0 ? "" : t(R.string.storage_free, StorageActivity.size(c, free)));
        link(R.string.storage_backups, R.string.storage_backups_info, "backup");
        heading(R.string.storage_shared);
        for (Map.Entry<String,java.io.File[]> part : Storage.sharedParts(c).entrySet()) {
            String key = part.getKey();
            long bytes = 0;
            for (java.io.File file : part.getValue()) bytes += Storage.size(file, null);
            String size = StorageActivity.size(c, bytes);
            if ("models".equals(key) || "projects".equals(key)) {
                boolean models = "models".equals(key);
                row(t(models ? R.string.storage_models : R.string.files_projects), size).put("page", models ? "models" : "files");
            } else if (key.startsWith("agent:")) row(Account.nameOf(key.substring(6)), size);
            else if ("browser".equals(key) || "android".equals(key)) phone(t(res("storage_" + key)), size);
            else {
                boolean steps = "steps".equals(key), tmp = "tmp".equals(key);
                String title = t(res("storage_" + key));
                if (bytes == 0) row(title, size);
                else action(key, title, steps ? size + "\n" + t(R.string.storage_steps_body) :
                                t(tmp ? R.string.storage_tmp_body : R.string.storage_caches_body, size),
                        steps ? R.string.main_delete_action : R.string.storage_clear, v -> {
                            if (steps) {
                                java.util.Set<String> running = Storage.runningNow(c);
                                if (running == null) throw new IllegalStateException();
                                Storage.deleteSteps(c, running);
                            } else if (Storage.busyNow(c, tmp) || (tmp ? Storage.clearTmp(c) : Storage.clearCaches(c)) != null)
                                throw new IllegalStateException();
                        }, true);
            }
        }
        heading(R.string.storage_chats);
        java.util.List<Storage.Chat> chats = WebDevices.onMain(() -> Storage.snapshot(ChatHub.get(c)));
        FilePlaces.Tally stop = new FilePlaces.Tally();
        Storage.Records records = Linux.installed(c) ? new Storage.Records(c, stop) : null;
        if (chats != null) for (Storage.Chat chat : chats) if (!chat.incognito) {
            Storage.Parts parts = Storage.measure(c, chat, records, stop, true);
            row(chat.label, t(R.string.storage_chat_total, chat.agent, StorageActivity.size(c, parts.all()))
                    + (chat.archived ? " · " + t(R.string.main_archived_title) : "")).put("page", "space." + chat.id);
        }
    }
}
