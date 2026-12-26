package app.buddy.assistant;

import android.app.Dialog;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static app.buddy.assistant.Ui.*;

/**
 * Settings → MCP servers (issue #25): the user's own MCP servers. Add one by its address (and its key, if it has one)
 * or by a command that Buddy runs in its Linux (issue #43), see the tools it offers, switch it off and on, and move the list in or out as other MCP
 * clients write it. See McpServers for how the agents reach them.
 */
public class McpServersActivity extends Screen {
    /** Stands for a value that is saved and not shown. */
    private static final String HIDDEN = "••••••••";

    private LinearLayout body;
    /** The rows of the servers that run as a command: what they say changes while the page is open. */
    private final Map<McpServers.S, ListRow> commands = new HashMap<>();
    /** A command being tried now. */
    private McpLocal.Check check;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(R.string.mcp_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 16), dp(this, 4), dp(this, 16), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame)); // agents never see or change keys, even when they may tap Buddy's screens
    }

    @Override
    protected void onResume() {
        super.onResume();
        McpLocal.listener = () -> runOnUiThread(() -> {
            for (Map.Entry<McpServers.S, ListRow> e : commands.entrySet()) e.getValue().sub(line(e.getKey()));
        });
        render();
    }

    @Override
    protected void onPause() {
        McpLocal.listener = null;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (check != null) check.cancel(); // (nobody is left to see how it went)
        super.onDestroy();
    }

    private void render() {
        body.removeAllViews();
        commands.clear();
        body.addView(words(text(this, getString(R.string.mcp_intro), 13, MUTED)), full());
        body.addView(words(text(this, getString(R.string.mcp_note), 13, TEXT)), gap(10));
        List<McpServers.S> all = new ArrayList<>(McpServers.all());
        if (all.isEmpty()) body.addView(words(text(this, getString(R.string.mcp_none), 15, TEXT)), gap(18));
        LinearLayout g = rowGroup(this, CARD, 16);
        for (McpServers.S s : all) {
            ListRow row = linkRow(this, s.id, line(s), null, v -> editor(s));
            if (s.command != null) commands.put(s, row);
            g.addView(row, full());
        }
        if (!all.isEmpty()) body.addView(g, gap(16));
        Button add = button(this, getString(R.string.mcp_add), all.isEmpty());
        add.setOnClickListener(v -> editor(null));
        body.addView(add, tall(14));
        Button in = button(this, getString(R.string.mcp_import), false);
        in.setOnClickListener(v -> importSheet());
        body.addView(in, tall(8));
        if (!all.isEmpty()) {
            Button out = button(this, getString(R.string.mcp_export), false);
            out.setOnClickListener(v -> {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText("mcp", McpServers.exported()));
                Toast.makeText(this, R.string.mcp_exported, Toast.LENGTH_LONG).show();
            });
            body.addView(out, tall(8));
        }
    }

    /** How a server stands, under its name. */
    private String line(McpServers.S s) {
        String tools = getString(R.string.mcp_tools_count, s.tools.length());
        if (s.command == null) return (s.on ? "" : getString(R.string.api_keys_off) + " · ") + s.host() + " · " + tools;
        String command = s.host();
        if (command.length() > 60) command = command.substring(0, 60) + "…";
        if (!s.checked) return getString(R.string.mcp_not_checked) + " · " + command;
        if (!s.on) return getString(R.string.api_keys_off) + " · " + command + " · " + tools;
        McpLocal.State now = McpLocal.state(s.id);
        String error = McpLocal.error(s.id);
        if (now == McpLocal.State.FAILED) return error.substring(error.lastIndexOf('\n') + 1); // (its last words; all of them in the sheet)
        return getString(now == McpLocal.State.RUNNING ? R.string.mcp_running : now == McpLocal.State.STARTING ? R.string.mcp_starting
                : R.string.mcp_resting) + " · " + command + " · " + tools;
    }

    /** A paragraph on the page itself, in line with the headings. */
    private TextView words(TextView t) {
        t.setPaddingRelative(dp(this, 4), 0, dp(this, 4), 0);
        return t;
    }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, top);
        return p;
    }

    /** A button across the page (44dp high by itself). */
    private LinearLayout.LayoutParams tall(int top) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, top);
        return p;
    }

    /** A field that shows all of a long command, or one value a line. */
    private EditText longField(String hint, boolean lines) {
        EditText et = field(hint, false);
        if (lines) et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        et.setHorizontallyScrolling(false); // (as high as its text: what is agreed to is in sight, the sheet scrolls)
        et.setMaxLines(Integer.MAX_VALUE);
        et.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        return et;
    }

    private EditText field(String hint, boolean secret) {
        EditText et = new EditText(this);
        Ui.caret(et);
        et.setHint(hint);
        et.setHintTextColor(MUTED);
        et.setTextColor(TEXT);
        et.setTypeface(mono(this, 400));
        et.setTextSize(14);
        et.setSingleLine(true);
        et.setInputType(secret ? android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                : android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        if (secret) et.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        et.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        et.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        return et;
    }

    /** Add a server, or change one: its tools are asked for before it's saved, so what's saved is known to work. */
    private void editor(final McpServers.S s) {
        if (s != null && s.command != null) {
            commandEditor(s);
            return;
        }
        final boolean adding = s == null;
        LinearLayout c = column(this);
        sheetTitle(c, adding ? getString(R.string.mcp_add) : s.id, null);
        final EditText name = field("weather", false);
        final EditText url = field("https://…/mcp", false);
        final boolean saved = !adding && Secrets.has(this, McpServers.secretName(s.id));
        final EditText key = field(saved ? "••••••••" : "", true);
        final Dialog[] sheet = new Dialog[1];
        if (adding) {
            c.addView(kind("address", () -> {
                sheet[0].dismiss();
                commandEditor(null);
            }), gap(14));
            OtherDevicesActivity.labelled(c, getString(R.string.mcp_name_hint), name, 14);
        } else {
            url.setText(s.url);
            LinearLayout use = switchRow(this, getString(R.string.mcp_use), getString(R.string.mcp_use_info), s.on, on -> {
                McpServers.setOn(this, s, on);
                render();
            });
            use.setPaddingRelative(0, dp(this, 8), 0, dp(this, 4));
            c.addView(use, gap(8));
        }
        OtherDevicesActivity.labelled(c, getString(R.string.mcp_url_hint), url, 10);
        OtherDevicesActivity.labelled(c, getString(saved ? R.string.api_keys_key_keep_hint : R.string.mcp_key_hint), key, 10);
        c.addView(text(this, getString(R.string.mcp_key_info), 13, MUTED), gap(6));
        // Buddy's cards don't cover what it adds: said where the user decides, as the page says it
        if (adding) c.addView(text(this, getString(R.string.mcp_note), 13, TEXT), gap(12));
        LinearLayout foot = column(this); // (how the check went stays in sight with the buttons)
        final TextView status = OtherDevicesActivity.said(this);
        foot.addView(status, full());
        final Button save = button(this, getString(R.string.mcp_save), true);
        if (adding) foot.addView(sheetButtons(this, save), gap(8));
        else {
            Button remove = dangerButton(this, getString(R.string.api_keys_remove));
            foot.addView(sheetButtons(this, remove, save), gap(8));
            remove.setOnClickListener(v -> confirmSheet(this, getString(R.string.api_keys_remove_title, s.id),
                    getString(R.string.mcp_remove_text), getString(R.string.api_keys_remove), true, true, () -> {
                        sheet[0].dismiss();
                        McpServers.remove(this, s.id);
                        render();
                    }));
        }
        // what the server offers: every tool with its description, as the agents get them
        final LinearLayout tools = column(this);
        c.addView(tools, gap(16));
        if (!adding) showTools(tools, s.tools);
        sheet[0] = footerSheet(this, c, foot, true);
        sheet[0].show();
        save.setOnClickListener(v -> {
            final String id = adding ? McpServers.slug(name.getText().toString()) : s.id;
            final String address = url.getText().toString().trim(), k = key.getText().toString().trim();
            if (adding && !McpServers.free(id)) {
                name.requestFocus();
                Toast.makeText(this, id.isEmpty() ? R.string.mcp_need_name : R.string.mcp_name_taken, Toast.LENGTH_LONG).show();
                return;
            }
            if (!McpServers.addressOk(address)) {
                url.requestFocus();
                Toast.makeText(this, R.string.signin_api_base_bad, Toast.LENGTH_LONG).show();
                return;
            }
            final String useKey = !k.isEmpty() ? k : adding ? null : Secrets.get(this, McpServers.secretName(s.id));
            save.setEnabled(false);
            status.setVisibility(View.VISIBLE);
            status.setTextColor(MUTED);
            status.setText(R.string.mcp_checking);
            new Thread(() -> {
                JSONArray found = null;
                String err = null;
                try {
                    found = McpServers.discover(address, McpServers.header(useKey));
                } catch (Exception e) {
                    err = e.getMessage() == null ? e.toString() : e.getMessage();
                }
                final JSONArray list = found;
                final String error = err;
                runOnUiThread(() -> {
                    save.setEnabled(true);
                    if (list == null) { // the server's own words: nothing is saved
                        status.setTextColor(ERR);
                        status.setText(getString(R.string.api_keys_failed, error));
                        return;
                    }
                    McpServers.S q = adding ? new McpServers.S(id) : s;
                    q.url = address;
                    q.tools = list;
                    try {
                        McpServers.save(this, q, k.isEmpty() ? null : k);
                    } catch (Exception e) {
                        status.setTextColor(ERR);
                        status.setText(getString(R.string.api_keys_failed, e.getMessage()));
                        return;
                    }
                    render();
                    if (adding) {
                        sheet[0].dismiss();
                        Toast.makeText(this, getString(R.string.mcp_saved, id, list.length()),
                                Toast.LENGTH_LONG).show();
                    } else {
                        status.setText(getString(R.string.mcp_saved, id, list.length()));
                        showTools(tools, list);
                    }
                });
            }, "mcp-check").start();
        });
    }

    /** What a new server is added by; the other one opens its own sheet. */
    private LinearLayout kind(String on, Runnable other) {
        return segmented(this, new String[][]{{"address", getString(R.string.mcp_kind_address)},
                {"command", getString(R.string.mcp_kind_command)}}, on, false, v -> other.run());
    }

    /** The same for a server that runs as a command: it is started and asked for its tools before it's saved. */
    private void commandEditor(final McpServers.S s) {
        final boolean adding = s == null;
        final Dialog[] sheet = new Dialog[1];
        LinearLayout c = column(this);
        sheetTitle(c, adding ? getString(R.string.mcp_add) : s.id, null);
        final EditText name = field("files", false);
        final LinearLayout use = column(this);
        if (adding) {
            c.addView(kind("command", () -> {
                sheet[0].dismiss();
                editor(null);
            }), gap(14));
        } else {
            useRow(use, s);
            c.addView(use, gap(8));
        }
        // above the command: what running it means has to be read before it is written
        c.addView(text(this, getString(R.string.mcp_command_note), 13, TEXT), gap(12));
        if (adding) OtherDevicesActivity.labelled(c, getString(R.string.mcp_name_hint), name, 12);
        final EditText line = longField("npx -y @modelcontextprotocol/server-everything", false);
        final EditText folder = field("/root", false);
        final EditText env = longField("API_KEY=…", true);
        if (!adding) {
            line.setText(McpStdio.line(s.command));
            folder.setText(s.folder);
            env.setText(s.checked ? hidden(s.env) : shown(s));
        }
        OtherDevicesActivity.labelled(c, getString(R.string.mcp_kind_command), line, 12);
        c.addView(text(this, getString(R.string.mcp_command_info), 13, MUTED), gap(6));
        OtherDevicesActivity.labelled(c, getString(R.string.mcp_env_hint), env, 12);
        c.addView(text(this, getString(R.string.mcp_env_info), 13, MUTED), gap(6));
        OtherDevicesActivity.labelled(c, getString(R.string.mcp_folder_hint), folder, 12);

        LinearLayout foot = column(this);
        final TextView status = OtherDevicesActivity.said(this);
        foot.addView(status, full());
        // what the server prints while it downloads and starts; not read out line by line
        final TextView output = monoText(this, "", 12, MUTED);
        output.setMaxLines(6);
        output.setVisibility(View.GONE);
        foot.addView(output, gap(6));
        final Button save = button(this, getString(R.string.mcp_save), true);
        final Button cancel = button(this, getString(android.R.string.cancel), false);
        cancel.setVisibility(View.GONE);
        cancel.setOnClickListener(v -> {
            if (check != null) check.cancel();
        });
        foot.addView(cancel, tall(8));
        final Button remove = dangerButton(this, getString(R.string.api_keys_remove));
        if (adding) foot.addView(sheetButtons(this, save), gap(8));
        else {
            foot.addView(sheetButtons(this, remove, save), gap(8));
            remove.setOnClickListener(v -> confirmSheet(this, getString(R.string.api_keys_remove_title, s.id),
                    getString(R.string.mcp_command_remove_text), getString(R.string.api_keys_remove), true, true, () -> {
                        sheet[0].dismiss();
                        McpServers.remove(this, s.id);
                        render();
                    }));
            String error = McpLocal.error(s.id);
            if (s.on && !error.isEmpty()) failed(status, error);
        }
        final LinearLayout tools = column(this);
        c.addView(tools, gap(16));
        if (!adding) showTools(tools, s.tools);
        sheet[0] = footerSheet(this, c, foot, true);
        sheet[0].setOnDismissListener(d -> {
            if (check != null) check.cancel();
        });
        sheet[0].show();
        save.setOnClickListener(v -> {
            final String id = adding ? McpServers.slug(name.getText().toString()) : s.id;
            if (adding && !McpServers.free(id)) {
                name.requestFocus();
                Toast.makeText(this, id.isEmpty() ? R.string.mcp_need_name : R.string.mcp_name_taken, Toast.LENGTH_LONG).show();
                return;
            }
            final List<String> command = McpStdio.words(line.getText().toString());
            if (command == null || command.isEmpty() || command.get(0).isEmpty()) {
                line.requestFocus();
                Toast.makeText(this, command == null ? R.string.mcp_command_quote : R.string.mcp_need_command, Toast.LENGTH_LONG).show();
                return;
            }
            final Map<String, String> values;
            try {
                values = values(env.getText().toString(), s);
            } catch (Exception e) {
                env.requestFocus();
                Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                return;
            }
            final String in = folder.getText().toString().trim();
            save.setEnabled(false);
            remove.setEnabled(false);
            cancel.setVisibility(View.VISIBLE);
            status.setVisibility(View.VISIBLE);
            status.setTextColor(MUTED);
            status.setText(R.string.mcp_command_checking);
            output.setText("");
            // (a server may print faster than the screen can be drawn: one update waits at a time)
            final java.util.concurrent.atomic.AtomicReference<String> latest = new java.util.concurrent.atomic.AtomicReference<>();
            final McpLocal.Check[] now = new McpLocal.Check[1];
            now[0] = new McpLocal.Check(id, command, in, values, said -> {
                if (latest.getAndSet(said) == null) output.postDelayed(() -> {
                    String text = latest.getAndSet(null);
                    if (check != now[0] || text == null) return;
                    String[] lines = text.split("\n");
                    output.setVisibility(View.VISIBLE);
                    output.setText(String.join("\n", java.util.Arrays.copyOfRange(lines, Math.max(0, lines.length - 6), lines.length)));
                }, 200);
            });
            check = now[0];
            final android.content.Context app = getApplicationContext();
            new Thread(() -> {
                JSONArray found = null;
                String err = null;
                try {
                    found = now[0].run(app);
                } catch (Exception e) {
                    err = e.getMessage() == null ? e.toString() : e.getMessage();
                }
                final JSONArray list = found;
                final String error = err;
                runOnUiThread(() -> {
                    if (check == now[0]) check = null;
                    save.setEnabled(true);
                    remove.setEnabled(true);
                    cancel.setVisibility(View.GONE);
                    output.setVisibility(View.GONE);
                    if (now[0].cancelled()) { // (also when it was closed: nothing is saved then)
                        status.setVisibility(View.GONE);
                        return;
                    }
                    if (list == null) {
                        failed(status, error);
                        return;
                    }
                    if (adding && !McpServers.free(id)) { // (added meanwhile, on the web page)
                        failed(status, getString(R.string.mcp_name_taken));
                        return;
                    }
                    if (!adding && McpServers.find(id) != s) { // (removed there: it doesn't come back)
                        sheet[0].dismiss();
                        render();
                        return;
                    }
                    McpServers.S q = adding ? new McpServers.S(id) : s;
                    try {
                        McpServers.save(this, q, command, in, values, list);
                    } catch (Exception e) {
                        failed(status, e.getMessage());
                        return;
                    }
                    render();
                    if (adding) {
                        sheet[0].dismiss();
                        Toast.makeText(this, getString(R.string.mcp_saved, id, list.length()), Toast.LENGTH_LONG).show();
                    } else {
                        status.setText(getString(R.string.mcp_saved, id, list.length()));
                        env.setText(hidden(q.env));
                        useRow(use, q);
                        showTools(tools, list);
                    }
                });
            }, "mcp-check").start();
        });
    }

    /** The switch, once the command was checked. */
    private void useRow(LinearLayout into, McpServers.S s) {
        into.removeAllViews();
        if (!s.checked) {
            into.addView(text(this, getString(R.string.mcp_check_first), 13, TEXT), full());
            return;
        }
        LinearLayout use = switchRow(this, getString(R.string.mcp_use), getString(R.string.mcp_use_info), s.on, on -> {
            McpServers.setOn(this, s, on);
            render();
        });
        use.setPaddingRelative(0, dp(this, 8), 0, dp(this, 4));
        into.addView(use, full());
    }

    /** The server's own words. */
    private void failed(TextView status, String error) {
        status.setVisibility(View.VISIBLE);
        status.setTextColor(ERR);
        status.setText(getString(R.string.remote_start_failed, error));
    }

    private static String hidden(List<String> names) {
        StringBuilder b = new StringBuilder();
        for (String n : names) b.append(b.length() == 0 ? "" : "\n").append(n).append('=').append(HIDDEN);
        return b.toString();
    }

    /**
     * The values of a command that was not checked yet: it comes from a pasted list, and a value can decide what runs as
     * much as the command does (NODE_OPTIONS, LD_PRELOAD), so the user reads them before agreeing to it.
     */
    private String shown(McpServers.S s) {
        try {
            StringBuilder b = new StringBuilder();
            for (Map.Entry<String, String> e : McpServers.env(this, s).entrySet())
                b.append(b.length() == 0 ? "" : "\n").append(e.getKey()).append('=').append(e.getValue());
            return b.toString();
        } catch (java.io.IOException e) { // (it can't be read: the check says so, and nothing runs)
            return hidden(s.env);
        }
    }

    /** The KEY=value lines; a value left hidden is the saved one. Throws with what is wrong, never with a value in it. */
    private Map<String, String> values(String typed, McpServers.S s) throws Exception {
        Map<String, String> env = new LinkedHashMap<>(), saved = null;
        String[] lines = typed.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i].trim();
            if (l.isEmpty()) continue;
            int eq = l.indexOf('=');
            String key = eq < 0 ? "" : l.substring(0, eq).trim(), value = l.substring(eq + 1).trim();
            if (!McpStdio.envName(key) || !McpStdio.oneLine(value)) throw new Exception(getString(R.string.mcp_env_bad, i + 1));
            if (value.equals(HIDDEN)) {
                if (s == null || !s.env.contains(key)) throw new Exception(getString(R.string.mcp_env_bad, i + 1)); // (nothing is behind it)
                if (saved == null) saved = McpServers.env(this, s);
                value = saved.get(key);
            }
            env.put(key, value);
        }
        return env;
    }

    private void showTools(LinearLayout into, JSONArray list) {
        into.removeAllViews();
        if (list.length() == 0) return;
        TextView many = sectionLabel(this, getString(R.string.mcp_tools_count, list.length()));
        many.setPaddingRelative(0, 0, 0, 0); // (in line with the sheet's other texts)
        into.addView(many);
        for (int i = 0; i < list.length(); i++) {
            JSONObject t = list.optJSONObject(i);
            if (t == null) continue;
            TextView n = monoText(this, t.optString("sig", t.optString("name")), 13, TEXT);
            n.setPaddingRelative(0, dp(this, 8), 0, 0);
            into.addView(n, full());
            String d = t.optString("description");
            if (!d.isEmpty()) into.addView(text(this, d, 12, MUTED), full());
        }
    }

    /** Paste a list as other MCP clients keep it. */
    private void importSheet() {
        LinearLayout c = column(this);
        sheetTitle(c, getString(R.string.mcp_import), getString(R.string.mcp_import_info));
        final EditText box = new EditText(this);
        Ui.caret(box);
        box.setHint("{\"mcpServers\": {\"name\": {\"url\": \"https://…\"}, \"other\": {\"command\": \"npx\", \"args\": [\"-y\", \"…\"]}}}");
        box.setHintTextColor(MUTED);
        box.setTextColor(TEXT);
        box.setTypeface(mono(this, 400));
        box.setTextSize(13);
        box.setMinLines(5);
        box.setGravity(Gravity.TOP);
        box.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        box.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        box.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        c.addView(box, gap(12));
        Button go = button(this, getString(R.string.mcp_import), true);
        c.addView(text(this, getString(R.string.mcp_note), 13, TEXT), gap(12));
        final Dialog d = footerSheet(this, c, sheetButtons(this, go), true);
        go.setOnClickListener(v -> {
            try {
                int[] n = McpServers.imported(this, box.getText().toString());
                d.dismiss();
                render();
                Toast.makeText(this, getString(R.string.mcp_imported, n[0], n[1]), Toast.LENGTH_LONG).show();
                if (n[0] > 0) McpServers.fillIn(this, () -> runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) render();
                }));
            } catch (Exception e) {
                Toast.makeText(this, getString(R.string.api_keys_failed, e.getMessage()), Toast.LENGTH_LONG).show();
            }
        });
        d.show();
    }
}
