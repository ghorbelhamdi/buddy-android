package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static app.buddy.assistant.Ui.*;

/**
 * A group of chats (see ChatGroups): its name, the instructions its chats get, and what its new chats start with. Also the
 * sheets that put a chat into a group and make a new one. All of it is off-limits to agents, even when they may tap Buddy's
 * screens: they'd write their own instructions.
 */
public class GroupActivity extends Screen {
    static final String EXTRA_GROUP = "group";

    private ChatHub hub;
    private String id;
    private EditText name, prompt;
    private LinearLayout starts;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        hub = ChatHub.get(this);
        id = getIntent().getStringExtra(EXTRA_GROUP);
        ChatGroups.Group g = group();
        if (g == null) {
            finish();
            return;
        }
        LinearLayout root = column(this);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(R.string.groups_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());

        ScrollView sv = new ScrollView(this);
        LinearLayout body = column(this);
        body.setPaddingRelative(0, 0, 0, dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        // (each box has an id: Android brings back what was typed after a turn or a fold)
        body.addView(sectionLabel(this, getString(R.string.groups_name)));
        name = nameBox(this, g.name);
        name.setId(R.id.group_name);
        name.setBackground(outlined(this, CARD, 12, OUTLINE, 1));
        body.addView(name, inset(this));

        body.addView(sectionLabel(this, getString(R.string.groups_prompt)));
        prompt = box(this, g.prompt);
        prompt.setId(R.id.group_prompt);
        prompt.setContentDescription(getString(R.string.groups_prompt));
        prompt.setHint(R.string.groups_prompt_hint);
        prompt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        prompt.setMinLines(5);
        prompt.setGravity(Gravity.TOP | Gravity.START);
        prompt.setFilters(new InputFilter[]{new InputFilter.LengthFilter(ChatGroups.MAX_PROMPT)});
        prompt.setBackground(outlined(this, CARD, 12, OUTLINE, 1));
        body.addView(prompt, inset(this));
        TextView about = text(this, getString(R.string.groups_prompt_info), 13, MUTED);
        about.setPaddingRelative(dp(this, 20), dp(this, 8), dp(this, 20), 0);
        body.addView(about, full());

        body.addView(sectionLabel(this, getString(R.string.groups_new_chats)));
        starts = rowGroup(this, CARD, 16);
        body.addView(starts, inset(this));

        LinearLayout end = rowGroup(this, CARD, 50);
        LinearLayout delete = row(this);
        delete.setMinimumHeight(dp(this, 52));
        delete.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 12));
        delete.setBackgroundResource(ripple(this, false));
        delete.addView(text(this, getString(R.string.groups_delete), 15, ERR), weight1());
        delete.setOnClickListener(v -> confirmSheet(this, getString(R.string.groups_delete_title, shownName()),
                getString(R.string.groups_delete_text), getString(R.string.main_delete_action), true, true, () -> {
                    hub.deleteChatGroup(id);
                    finish();
                }));
        end.addView(lead(delete, icon(this, R.drawable.ms_delete, ERR, 22)));
        LinearLayout.LayoutParams ep = inset(this);
        ep.topMargin = dp(this, 28);
        body.addView(end, ep);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame));
    }

    private ChatGroups.Group group() {
        return ChatGroups.find(Prefs.chatGroups(this), id);
    }

    /** The name in the box, or the one it has while the box is empty. */
    private String shownName() {
        String n = ChatGroups.name(name.getText().toString());
        ChatGroups.Group g = group();
        return n.isEmpty() && g != null ? g.name : n;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!isFinishing()) fill();
    }

    /** What is in the boxes is kept as soon as the page is left, however that happens; an emptied name isn't. */
    @Override
    protected void onPause() {
        if (name != null) {
            String n = ChatGroups.name(name.getText().toString()), p = ChatGroups.prompt(prompt.getText().toString());
            ChatGroups.Group g = group();
            if (g != null && (!n.isEmpty() && !n.equals(g.name) || !p.equals(g.prompt))) hub.editChatGroup(id, x -> {
                if (!n.isEmpty()) x.name = n;
                x.prompt = p;
            });
        }
        super.onPause();
    }

    /** The agent its new chats start with and, for one agent, the model and the effort. */
    private void fill() {
        ChatGroups.Group g = group();
        starts.removeAllViews();
        if (g == null) return;
        boolean auto = ChatGroups.AUTO.equals(g.agent), one = !g.agent.isEmpty() && !auto;
        String none = getString(R.string.groups_agent_usual);
        String line = g.agent.isEmpty() ? getString(R.string.groups_agent_usual_info)
                : (auto ? Auto.anyReady(this) : SetupState.signedIn(this, g.agent)) ? null : getString(R.string.main_new_chat_not_signed_in);
        starts.addView(linkRow(this, getString(R.string.team_agent), line,
                auto ? getString(R.string.auto_name) : one ? Account.nameOf(g.agent) : none, v -> {
                    List<String[]> all = new ArrayList<>();
                    all.add(new String[]{"", none, getString(R.string.groups_agent_usual_info)});
                    if (auto || Auto.anyReady(this)) all.add(new String[]{ChatGroups.AUTO, getString(R.string.auto_name), getString(R.string.auto_new_chat_sub)});
                    for (Account a : Account.ALL)
                        if (a.agent.equals(g.agent) || SetupState.signedIn(this, a.agent)) all.add(new String[]{a.agent, a.name(), a.tagline()});
                    PickSheet.show(this, getString(R.string.team_agent), null, all.toArray(new String[0][]), g.agent, null, true, picked -> {
                        if (!picked.equals(g.agent)) edit(x -> {
                            x.agent = picked;
                            x.model = x.effort = "";
                        });
                    }, null);
                }));
        if (!one) return;
        starts.addView(linkRow(this, getString(R.string.chat_model), null, Models.label(g.agent, g.model),
                v -> ownModelSheet(this, g.agent, g.model, Models.defaultHint(g.agent), picked -> edit(x -> {
                    x.model = picked;
                    if (!TeamEffort.has(x.effort, Models.efforts(x.agent, picked))) x.effort = "";
                }))));
        String[][] levels = Models.efforts(g.agent, g.model);
        if (levels != null) starts.addView(linkRow(this, getString(R.string.chat_effort), null, Models.effortLabel(g.effort),
                v -> PickSheet.show(this, getString(R.string.chat_effort), null, levels, g.effort, null, true,
                        picked -> edit(x -> x.effort = picked), null)));
    }

    private void edit(Consumer<ChatGroups.Group> change) {
        hub.editChatGroup(id, change);
        fill();
    }

    // ------------------------------------------------------------------ sheets

    static void open(Activity a, String group) {
        a.startActivity(new Intent(a, GroupActivity.class).putExtra(EXTRA_GROUP, group));
    }

    /**
     * Which group: none, one of them, or a new one, which is named first. picked gets its id, "" for none. page: a new one's
     * page opens then, for what else it has (not over a sheet that is still to be finished).
     */
    static void pick(Activity a, String current, boolean page, Consumer<String> picked) {
        List<String[]> all = new ArrayList<>();
        List<ChatGroups.Group> groups = Prefs.chatGroups(a);
        all.add(new String[]{"", a.getString(R.string.groups_none)});
        for (ChatGroups.Group g : groups) all.add(new String[]{g.id, g.name});
        all.add(new String[]{"+", a.getString(R.string.groups_new)});
        PickSheet.show(a, a.getString(R.string.groups_title), a.getString(R.string.groups_about), all.toArray(new String[0][]),
                ChatGroups.find(groups, current) == null ? "" : current, null, true, id -> {
                    if ("+".equals(id)) create(a, page, picked);
                    else picked.accept(id);
                }, null);
    }

    private static void create(Activity a, boolean page, Consumer<String> made) {
        LinearLayout c = column(a);
        sheetTitle(c, a.getString(R.string.groups_new), null);
        EditText name = nameBox(a, "");
        name.setBackground(outlined(a, BG, 12, OUTLINE, 1));
        LinearLayout.LayoutParams np = full();
        np.topMargin = dp(a, 12);
        c.addView(name, np);
        Button save = button(a, a.getString(R.string.chat_rename_save), true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 52));
        sp.topMargin = dp(a, 14);
        c.addView(save, sp);
        Dialog d = bottomSheet(a, protect(c));
        save.setOnClickListener(v -> {
            String n = ChatGroups.name(name.getText().toString());
            if (n.isEmpty()) return;
            d.dismiss();
            String id = ChatHub.get(a).newChatGroup(n).id;
            made.accept(id);
            if (page) open(a, id);
        });
        name.setOnEditorActionListener((v, action, ev) -> {
            save.performClick();
            return true;
        });
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.show();
        name.requestFocus();
    }

    private static EditText nameBox(Activity a, String value) {
        EditText e = box(a, value);
        e.setContentDescription(a.getString(R.string.groups_name));
        e.setHint(R.string.groups_name);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(ChatGroups.MAX_NAME)});
        return e;
    }

    private static EditText box(Activity a, String value) {
        EditText e = new EditText(a);
        caret(e);
        e.setText(value);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        e.setTextSize(15);
        e.setTypeface(sans(a, 400));
        e.setPaddingRelative(dp(a, 12), dp(a, 12), dp(a, 12), dp(a, 12));
        return e;
    }
}
