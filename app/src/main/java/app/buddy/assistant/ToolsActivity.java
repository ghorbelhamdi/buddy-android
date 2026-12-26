package app.buddy.assistant;

import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import static app.buddy.assistant.Ui.*;

/**
 * Settings → Tools and connections → Tools: every phone tool, grouped, each with a switch (see ToolSwitch). With a chat (Chat
 * options → Tools) the same list for that chat alone: a switch there is the chat's own choice, the others follow
 * Settings.
 */
public class ToolsActivity extends Screen {
    static final String EXTRA_CHAT = "chat";
    private LinearLayout body;
    /** The chat whose tools these are, or null for Settings. */
    private Sessions.Session chat;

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
        String id = getIntent().getStringExtra(EXTRA_CHAT);
        if (id != null) {
            chat = ChatHub.get(this).sessions.find(id);
            if (chat == null) { // deleted meanwhile
                finish();
                return;
            }
        }
        TextView t = title(this, getString(chat == null ? R.string.tools_title : R.string.tools_chat_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 20), dp(this, 4), dp(this, 20), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame)); // the user's own: an agent must never turn a tool back on
        build();
    }

    /** The tools another app lends this one, as the page shows them now. */
    private java.util.List<org.json.JSONObject> lent = java.util.Collections.emptyList();
    /** The groups shown open (each starts folded: 57 switches in one list were a long scroll to find one). */
    private final java.util.Set<String> open = new java.util.HashSet<>();

    /** A group's icon and colour: {group, drawable, colour}. */
    private Object[] look(String group) {
        int violet = DARK ? 0xFFB9A8F0 : 0xFF6A52C8;
        switch (group) {
            case ToolSwitch.LENT:
            case "screen": return new Object[]{R.drawable.ms_smartphone, ACCENT_TEXT};
            case "apps": return new Object[]{R.drawable.ms_open_in_new, OK};
            case "info": return new Object[]{R.drawable.ms_notifications, EngineUi.AMBER};
            case "quick": return new Object[]{R.drawable.bd_bolt, EngineUi.AMBER};
            case "talk": return new Object[]{R.drawable.ms_chat_bubble, violet};
            case "browser": return new Object[]{R.drawable.ms_public, ACCENT_TEXT};
            case "schedule": return new Object[]{R.drawable.ms_schedule, violet};
            default: return new Object[]{R.drawable.ms_terminal, OK};
        }
    }

    private void build() {
        body.removeAllViews();
        lent = Tools.lent();
        final String[][] groups = ToolSwitch.groups(lent);
        // all of them at a glance: how many are on, and in a chat the way back to what Settings says
        int all = 0, allOn = 0;
        for (String[] g : groups) {
            for (int i = 1; i < g.length; i++) {
                all++;
                if (ToolSwitch.on(this, g[i], chat)) allOn++;
            }
        }
        LinearLayout sum = column(this);
        sum.setBackground(rounded(this, CARD, 18));
        sum.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        LinearLayout sh = row(this);
        sh.setGravity(Gravity.BOTTOM);
        TextView big = text(this, String.valueOf(allOn), 30, TEXT);
        big.setTypeface(sans(this, 700));
        sh.addView(big);
        TextView of = text(this, " " + getString(R.string.tools_of_on, all), 14, MUTED);
        of.setPaddingRelative(0, 0, 0, dp(this, 5));
        sh.addView(of, weight1());
        sum.addView(sh, full());
        EngineUi.SegBar sb = new EngineUi.SegBar(this);
        float part = all == 0 ? 0 : (float) allOn / all;
        sb.set(new float[]{part, 1 - part}, new int[]{OK, CARD2});
        LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 8));
        sbp.topMargin = dp(this, 8);
        sum.addView(sb, sbp);
        TextView intro = text(this, getString(chat == null ? R.string.tools_intro : R.string.tools_chat_intro), 12, MUTED);
        intro.setPaddingRelative(0, dp(this, 10), 0, 0);
        sum.addView(intro, full());
        if (chat != null && !chat.tools.isEmpty()) { // back to what Settings says, for every tool
            android.widget.Button same = button(this, getString(R.string.tools_chat_reset), false);
            same.setTextColor(ACCENT_TEXT);
            same.setBackground(rounded(this, ACCENT_SOFT, 12));
            same.setOnClickListener(v -> {
                ChatHub.get(this).clearTools(chat);
                build();
            });
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44));
            sp.topMargin = dp(this, 10);
            sum.addView(same, sp);
        }
        body.addView(sum, full());

        for (String[] g : groups) {
            int on = 0, own = 0;
            for (int i = 1; i < g.length; i++) {
                if (ToolSwitch.on(this, g[i], chat)) on++;
                if (chat != null && chat.tools.containsKey(g[i])) own++;
            }
            final int n = g.length - 1;
            final boolean shown = open.contains(g[0]);
            Object[] look = look(g[0]);
            int color = (Integer) look[1];
            LinearLayout box = group(this);
            // the group's head: what it is, how many of its tools are on; a tap folds it open or shut
            LinearLayout head = row(this);
            head.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 12), dp(this, 12));
            head.setBackgroundResource(ripple(this, false));
            head.addView(tintTile(this, (Integer) look[0], color));
            LinearLayout names = column(this);
            LinearLayout nh = row(this);
            String label = ToolSwitch.LENT.equals(g[0]) ? Tools.lentHeading(this)
                    : str("tools_group_" + g[0], g[0]);
            nh.addView(title(this, label, 15), weight1());
            nh.addView(text(this, getString(R.string.tools_group_on, on, n)
                    + (own > 0 ? " · " + getString(R.string.tools_chat_own) : ""), 12, own > 0 ? ACCENT_TEXT : MUTED));
            names.addView(nh, full());
            EngineUi.SegBar gb = new EngineUi.SegBar(this);
            float gp = (float) on / Math.max(1, n);
            gb.set(new float[]{gp, 1 - gp}, new int[]{color, CARD2});
            LinearLayout.LayoutParams gbp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 6));
            gbp.topMargin = dp(this, 7);
            names.addView(gb, gbp);
            head.addView(names, weight1());
            android.widget.ImageView chev = icon(this, shown ? R.drawable.ms_expand_less : R.drawable.ms_expand_more, MUTED, 22);
            ((LinearLayout.LayoutParams) chev.getLayoutParams()).setMarginStart(dp(this, 8));
            head.addView(chev);
            head.setContentDescription(label + ", " + getString(R.string.tools_group_on, on, n));
            head.setOnClickListener(v -> {
                if (!open.remove(g[0])) open.add(g[0]);
                build();
            });
            box.addView(folds(head, shown), full());
            if (shown) {
                if ("browser".equals(g[0]) && !Browser.available(this)) {
                    TextView note = text(this, getString(R.string.tools_browser_off), 12, MUTED);
                    note.setPaddingRelative(dp(this, 16), dp(this, 4), dp(this, 16), dp(this, 8));
                    box.addView(note, full());
                }
                for (int i = 1; i < g.length; i++) addToGroup(this, box, toolRow(g[i]), 16);
                // codes in SMS: hidden unless the user wants them (issue #39). Only the full Buddy reads SMS
                if (Edition.FULL && "info".equals(g[0]) && chat == null) {
                    addToGroup(this, box, switchRow(this, getString(R.string.tools_sms_codes),
                            getString(R.string.tools_sms_codes_info), Prefs.smsCodes(this), on2 -> Prefs.setSmsCodes(this, on2)), 16);
                }
            }
            LinearLayout.LayoutParams bp = full();
            bp.topMargin = dp(this, 10);
            body.addView(box, bp);
        }
    }

    private View toolRow(String tool) {
        boolean locked = ToolSwitch.LOCKED.contains(tool);
        // (one that another app lends brings its own words)
        String said = ToolSwitch.said(lent, tool, "label");
        String name = said.isEmpty() ? str("tool_" + tool, tool) : said;
        String does = str("tool_" + tool + "_info", ToolSwitch.said(lent, tool, "info"));
        LinearLayout r;
        if (locked) { // the approval cards are always there: no switch, and a tap says why
            r = linkRow(this, name, does, getString(R.string.tools_locked), null);
            r.setBackgroundResource(ripple(this, false));
            r.setOnClickListener(v -> Toast.makeText(this, R.string.tools_always_on, Toast.LENGTH_SHORT).show());
        } else {
            r = switchRow(this, name, does, ToolSwitch.on(this, tool, chat), on -> save(tool, on));
        }
        r.setPaddingRelative(dp(this, 16), dp(this, 10), dp(this, 14), dp(this, 10));
        // the name agents call it by, for whoever reads their steps, beside its title; and in a chat, under what it does,
        // whether the choice is its own
        boolean own = chat != null && chat.tools.containsKey(tool);
        LinearLayout texts = (LinearLayout) r.getChildAt(0);
        TextView title = (TextView) texts.getChildAt(0);
        String id = "  " + tool;
        android.text.SpannableString t = new android.text.SpannableString(name + id);
        t.setSpan(new android.text.style.TypefaceSpan("monospace"), name.length(), t.length(), 0);
        t.setSpan(new android.text.style.RelativeSizeSpan(0.72f), name.length(), t.length(), 0);
        t.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.NORMAL), name.length(), t.length(), 0);
        t.setSpan(new android.text.style.ForegroundColorSpan(MUTED), name.length(), t.length(), 0);
        title.setText(t);
        if (own) {
            TextView mine = text(this, getString(R.string.tools_chat_own), 12, ACCENT_TEXT);
            mine.setPaddingRelative(0, dp(this, 2), dp(this, 12), 0);
            texts.addView(mine);
        }
        return r;
    }

    private void save(String tool, boolean on) {
        if (chat == null) {
            ToolSwitch.set(this, tool, on);
            build(); // (the counts and bars)
            return;
        }
        // the chat's own choice; one that matches Settings again isn't kept as one
        ChatHub.get(this).setTool(chat, tool, on == ToolSwitch.on(this, tool) ? null : on);
        build();
    }

    /** tools_group_screen, tool_tap, tool_tap_info: named after the tool (no build step shrinks resources away). */
    private String str(String name, String fallback) {
        int id = getResources().getIdentifier(name, "string", getPackageName());
        return id == 0 ? fallback : getString(id);
    }
}
