package app.buddy.assistant;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import static app.buddy.assistant.Ui.*;

/** One chat, full screen. */
public class ChatActivity extends Screen implements ChatHub.Listener, Browser.Listener {
    private ChatHub hub;
    private Sessions.Session ses;
    private static final Kept KEPT = new Kept();

    /**
     * Each chat's box as it was left: in memory, and on disk so it outlives the app being closed (#133). An incognito
     * chat's stays in memory only (it leaves nothing behind). The disk is written a second after the last change, and
     * at once when a chat screen pauses (not at every key or every dictated word).
     */
    static final class Kept {
        private final java.util.HashMap<String, String> map = new java.util.HashMap<>();
        private final java.util.HashSet<String> dirty = new java.util.HashSet<>();
        private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        private final Runnable write = this::flush;
        private boolean loaded;

        private android.content.SharedPreferences sp() {
            android.content.SharedPreferences p = Prefs.drafts(BuddyApp.context());
            if (!loaded) {
                loaded = true;
                for (java.util.Map.Entry<String, ?> e : p.getAll().entrySet()) {
                    if (e.getValue() instanceof String && !map.containsKey(e.getKey())) map.put(e.getKey(), (String) e.getValue());
                }
            }
            return p;
        }

        String get(String id) {
            sp();
            return map.get(id);
        }

        void put(String id, String text) {
            sp();
            if (text.equals(map.put(id, text))) return;
            dirty.add(id);
            main.removeCallbacks(write);
            main.postDelayed(write, 1000);
        }

        void remove(String id) {
            android.content.SharedPreferences p = sp();
            map.remove(id);
            dirty.remove(id);
            if (p.contains(id)) p.edit().remove(id).apply();
        }

        /** The changed drafts to disk (an incognito chat's never: it is taken off instead). */
        void flush() {
            main.removeCallbacks(write);
            if (dirty.isEmpty()) return;
            android.content.SharedPreferences.Editor e = sp().edit();
            ChatHub hub = ChatHub.get(BuddyApp.context());
            for (String id : dirty) {
                Sessions.Session s = hub.sessions.find(id);
                String t = map.get(id);
                if (t == null || s == null || s.incognito) e.remove(id);
                else e.putString(id, t);
            }
            dirty.clear();
            e.apply();
        }

        /** A chat deleted (or an incognito one gone at start-up): its draft too, from memory and disk. */
        static void drop(String id) {
            KEPT.remove(id);
        }

        java.util.Set<String> keySet() {
            sp();
            return map.keySet();
        }
    }
    /** Each chat's mic, so a paused recording outlives its screen. */
    private static final java.util.HashMap<String, ManualMic> MICS = new java.util.HashMap<>();
    private LinearLayout messages, strip, approval;
    /** The strip's one line; and what stands in its place while a model on this phone loads, reads or writes. */
    private LinearLayout stripRow;
    private EngineUi.ChatCard engineCard;
    private ScrollView scroll;
    private TextView title, chipText, stripText;
    private Button skipBtn;
    private UsageGauge usage;
    /** Whose numbers were last asked for here, and whether the chat was working at the last look (see refresh). */
    private String usageAsked;
    private boolean usageRan;
    /** The Linux tools chip beside the model chip. */
    private LinearLayout linux;
    private LinearLayout agentChip;
    /** The empty-chat hint, while the chat has no messages. */
    private TextView hint;
    private Button mic;
    private LinearLayout pill;
    private VoiceBar voiceBar;
    /** In place of the composer while this chat has a live voice call (see CodexLive). */
    private VoiceBar liveBar;
    /** Starts live voice (Codex chats); the one-time hint about it above the composer. */
    private ImageButton live;
    private TextView liveHint;
    private ImageButton speaker, send;
    /** Chat options: long-task mode, the schedule and "Allowed without asking"; accent while any is on. */
    private ImageButton options;
    /** The messages the agent scheduled for itself in this chat (schedule_message), each with Cancel. */
    private LinearLayout laterList;
    /** The skills offered while the message starts with "/". */
    private LinearLayout slashList;
    /** "Android closed Buddy while this chat was working": Continue or Dismiss. */
    private LinearLayout interruptedBox, autoBox;
    private EditText input;
    private int maxBubble;
    private ToolLog log; // the tool-call group being appended to, if the last message was a step
    /** Thinking still going in a tool-call group left behind (a team member's answer came after it): kept drawn. */
    private final java.util.List<ThoughtRow> liveThoughts = new java.util.ArrayList<>();
    private final java.util.List<String> pending = new java.util.ArrayList<>(); // attachments for the next message
    /** Each chat's screen now: a file still being copied when the phone turned goes to the new one (issue #148). */
    private static final java.util.Map<String, ChatActivity> SCREENS = new java.util.HashMap<>();
    /** Files sent to the chat's Linux tools, for the next message: their paths there (shown as chips, like attachments). */
    private java.util.List<String> pendingLinux = new java.util.ArrayList<>();
    /** Those chips per chat, kept while Buddy runs: leaving the chat or turning the phone doesn't lose them. */
    private static final java.util.Map<String, java.util.List<String>> LINUX_CHIPS = new java.util.HashMap<>();
    private android.widget.HorizontalScrollView trayScroll;
    private LinearLayout tray;
    private static final int REQ_CAMERA = 21, REQ_PHOTOS = 22, REQ_FILES = 23, REQ_BROWSE = 24;
    /** A file being sent to Linux tools (LinuxFiles): how far, with Cancel. */
    private LinearLayout sending;
    private TextView sendingText;
    private ProgressBar sendingBar;
    private final Runnable sendingTick = this::paintSending;
    /** The line's own refresh while the agent works: it says when the agent is waiting for its model's answer. */
    private final Runnable stripTick = this::tickStrip;
    private static final long STRIP_TICK_MS = 5000, LIVE_TICK_MS = 250, QUIET_MS = 30_000, SKIP_MS = 60_000;
    /** The background browser's live card, while this chat has a tab there. */
    private BrowserPanel browser;
    private BackgroundPanel backgroundPanel;
    private Button recheck;
    private boolean resumed;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        hub = ChatHub.get(this);
        ses = hub.sessions.find(getIntent().getStringExtra("id"));
        if (ses == null) {
            finish();
            return;
        }
        pendingLinux = LINUX_CHIPS.computeIfAbsent(ses.id, k -> new java.util.ArrayList<>());
        SCREENS.put(ses.id, this);
        maxBubble = (int) (getResources().getDisplayMetrics().widthPixels * 0.82f);

        LinearLayout root = column(this);
        root.setBackgroundColor(BG);

        // app bar
        LinearLayout top = row(this);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 4), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.chat_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        LinearLayout titles = column(this);
        titles.setPaddingRelative(dp(this, 4), 0, dp(this, 4), 0);
        title = single(title(this, ses.label(), 16));
        titles.addView(title);
        // the model chip, then Linux tools: in a row only as wide as its chips, the weight just lets the model chip
        // shrink (its text cut short) when a narrow screen has no room for both
        LinearLayout chips = row(this);
        // this chat's agent, by name: a tap hands the chat to another signed-in one (only the user does; issue #32)
        agentChip = protect(chip(this, ses.brainName()));
        agentChip.setPaddingRelative(dp(this, 7), dp(this, 3), dp(this, 3), dp(this, 3));
        // a name, not a model id: in the title's own font, which is also narrower ("Claude Code" then fits whole)
        ((TextView) agentChip.getChildAt(0)).setTypeface(sans(this, 500));
        agentChip.setOnClickListener(v -> chooseAgent());
        // short of room (a long name, large text, the usage gauge), the name is what gets cut: the weight makes this
        // chip the one that shrinks, so the two icon chips after it stay whole
        LinearLayout.LayoutParams acp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        acp.setMarginEnd(dp(this, 5));
        chips.addView(agentChip, acp);
        linux = protect(linuxChip(this)); // agents never switch it, even when they may tap Buddy's screens
        linux.setOnClickListener(v -> switchLinuxTools());
        chips.addView(linux, wrap()); // (the model chip sits in the message box, by the buttons)
        // background mode at a glance: a dot says whether its helper is connected; a tap connects or sets it up from here
        bgChip = protect(row(this)); // only the user connects, pairs or switches it
        bgChip.setGravity(Gravity.CENTER_VERTICAL);
        bgChip.setPaddingRelative(dp(this, 7), dp(this, 4), dp(this, 7), dp(this, 4));
        bgChip.addView(dot(this, MUTED, 7));
        ImageView bgIcon = icon(this, R.drawable.ms_layers, MUTED, 14);
        LinearLayout.LayoutParams bip = new LinearLayout.LayoutParams(dp(this, 14), dp(this, 14));
        bip.setMarginStart(dp(this, 4));
        bgChip.addView(bgIcon, bip);
        bgChip.setOnClickListener(v -> backgroundSheet());
        bgChip.setVisibility(Linux.installed(this) ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams bcp = wrap();
        bcp.setMarginStart(dp(this, 5));
        chips.addView(bgChip, bcp);
        LinearLayout.LayoutParams cp = wrap();
        cp.topMargin = dp(this, 3);
        titles.addView(chips, cp);
        top.addView(titles, weight1());
        // how much is used, for whichever agent the chat is on (where it says: ChatUsage): a ring; a tap, the sheet
        usage = new UsageGauge(this);
        usage.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 40), dp(this, 44)));
        usage.setBackgroundResource(ripple(this, true));
        usage.setOnClickListener(v -> ChatUsage.sheet(this, ses));
        top.addView(usage);
        // agents never change these, even when they may tap Buddy's screens
        options = protect(iconButton(this, R.drawable.ms_tune, getString(R.string.chat_options), MUTED));
        options.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        options.setOnClickListener(v -> chatOptions());
        top.addView(options);
        speaker = iconButton(this, R.drawable.ms_volume_off, getString(R.string.chat_read_aloud), MUTED);
        speaker.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        speaker.setOnClickListener(v -> {
            Prefs.setSpeakReplies(this, !Prefs.speakReplies(this));
            if (!Prefs.speakReplies(this)) Voice.stopSpeaking();
            Toast.makeText(this, Prefs.speakReplies(this) ? R.string.chat_read_aloud_on : R.string.chat_read_aloud_off,
                    Toast.LENGTH_SHORT).show();
            refresh();
        });
        // which voice reads replies, without leaving the chat: the phone's (Marmalade, Google…) or a cloud one
        speaker.setOnLongClickListener(v -> {
            voiceOutputSheet();
            return true;
        });
        top.addView(speaker);
        root.addView(top, full());
        root.addView(divider(), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 1)));
        // how this chat asks before the agent's actions, always in sight; only the user changes it (not for a
        // sub-agent, which only looks things up, nor a notification rule's chat, which has its own stricter rules)
        approvals = protect(approvalsLine(this));
        approvals.setOnClickListener(v -> approvalsSheet());
        root.addView(approvals, full());

        // running strip
        // (a column: its one line, or in its place the card of a model on this phone at work, see paintEngineCard)
        strip = column(this);
        strip.setBackground(rounded(this, CARD, 12));
        stripRow = row(this);
        stripRow.setPaddingRelative(dp(this, 12), dp(this, 6), dp(this, 6), dp(this, 6));
        ProgressBar sp = spinner(this, 16);
        stripRow.addView(sp);
        stripText = single(monoText(this, "", 12, ACCENT_TEXT));
        stripText.setPaddingRelative(dp(this, 10), 0, dp(this, 8), 0);
        stripRow.addView(stripText, weight1());
        // (says the line opens something: a tap on it shows what runs now, which nothing else on it gave away)
        ImageView more = icon(this, R.drawable.ms_expand_more, MUTED, 22);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(dp(this, 22), dp(this, 22));
        mp.setMarginEnd(dp(this, 8));
        stripRow.addView(more, mp);
        Button stop = button(this, getString(R.string.chat_stop), false);
        stop.setTextColor(ERR);
        stop.setBackground(rounded(this, ERR_SOFT, 10));
        stop.setMinHeight(dp(this, 34));
        stop.setMinimumHeight(dp(this, 34));
        stop.setPaddingRelative(dp(this, 14), 0, dp(this, 14), 0);
        stop.setOnClickListener(v -> hub.stop(ses));
        // Auto: an agent waiting long for its model's answer can be skipped, the next one carries on (see stripLine)
        skipBtn = button(this, getString(R.string.auto_skip), false);
        skipBtn.setTextColor(ACCENT_TEXT);
        skipBtn.setBackground(rounded(this, ACCENT_SOFT, 10));
        skipBtn.setMinHeight(dp(this, 34));
        skipBtn.setMinimumHeight(dp(this, 34));
        skipBtn.setPaddingRelative(dp(this, 14), 0, dp(this, 14), 0);
        skipBtn.setContentDescription(getString(R.string.auto_skip_desc));
        skipBtn.setVisibility(View.GONE);
        skipBtn.setOnClickListener(v -> {
            skipBtn.setVisibility(View.GONE);
            hub.skip(ses);
        });
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 34));
        kp.setMarginEnd(dp(this, 6));
        stripRow.addView(skipBtn, kp);
        stripRow.addView(stop, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 34)));
        strip.addView(stripRow, full());
        engineCard = new EngineUi.ChatCard(this, () -> hub.stop(ses));
        engineCard.view.setVisibility(View.GONE);
        strip.addView(engineCard.view, full());
        // a tap on the line itself: what the agent is doing now, the command it runs and its processes (issue #81)
        strip.setForeground(getDrawable(ripple(this, false)));
        strip.setOnClickListener(v -> commandSheet());
        strip.setContentDescription(getString(R.string.cmd_sheet_title));
        LinearLayout.LayoutParams stp = full();
        stp.leftMargin = stp.rightMargin = dp(this, 12);
        stp.topMargin = dp(this, 8);
        root.addView(strip, stp);
        // the chat's team (see Team): its members side by side, each with its state; a tap opens a member's own chat
        // one bar: the shape, then each one's mark and state in a word; a tap opens the team panel (TeamUi.view)
        teamChips = row(this);
        teamChips.setGravity(Gravity.CENTER_VERTICAL);
        teamChips.setMinimumHeight(dp(this, 44));
        teamChips.setForeground(getDrawable(ripple(this, false)));
        teamChips.setPaddingRelative(dp(this, 6), 0, dp(this, 6), 0);
        teamChips.setOnClickListener(v -> openTeamPanel());
        teamStrip = TeamUi.across(this, teamChips);
        teamStrip.setFillViewport(true);
        // the bar: the members scroll, and a round button at its end always opens the team panel (with many members
        // the arrow at the end of the row scrolled out of sight, and how to open the panel wasn't clear)
        teamBar = row(this);
        teamBar.setGravity(Gravity.CENTER_VERTICAL);
        teamBar.setBackground(outlined(this, CARD, 22, LINE, 1));
        teamBar.setPaddingRelative(0, 0, dp(this, 4), 0);
        teamBar.addView(teamStrip, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        FrameLayout openPanel = new FrameLayout(this);
        openPanel.setBackground(rounded(this, CARD2, 18));
        openPanel.setForeground(getDrawable(ripple(this, true)));
        openPanel.addView(icon(this, R.drawable.ms_expand_more, TEXT, 20), new FrameLayout.LayoutParams(dp(this, 20), dp(this, 20), Gravity.CENTER));
        openPanel.setContentDescription(getString(R.string.team_open_panel));
        openPanel.setOnClickListener(v -> openTeamPanel());
        LinearLayout.LayoutParams opp = new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36));
        opp.setMarginStart(dp(this, 4));
        teamBar.addView(openPanel, opp);
        teamBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams tsp = full();
        tsp.leftMargin = tsp.rightMargin = dp(this, 12);
        tsp.topMargin = dp(this, 8);
        root.addView(teamBar, tsp);
        // the chat's helpers (see Helpers), each a row that opens its own chat; in a helper's chat, the way back
        helpersBox = column(this);
        helpersBox.setBackground(rounded(this, CARD, 12));
        helpersBox.setPaddingRelative(dp(this, 12), dp(this, 6), dp(this, 12), dp(this, 6));
        helpersBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams hbp = full();
        hbp.leftMargin = hbp.rightMargin = dp(this, 12);
        hbp.topMargin = dp(this, 8);
        root.addView(helpersBox, hbp);
        root.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            boolean up;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsets in = root.getRootWindowInsets();
                up = in != null && in.isVisible(android.view.WindowInsets.Type.ime());
            } else {
                android.graphics.Rect r = new android.graphics.Rect();
                root.getWindowVisibleDisplayFrame(r);
                int rootH = root.getRootView().getHeight();
                up = rootH > 0 && (rootH - r.bottom) > rootH * 0.15;
            }
            if (up == keyboardUp) return;
            keyboardUp = up;
            foldHelpers();
        });

        browser = new BrowserPanel(this, ses.id, false);
        browser.setVisibility(View.GONE);
        LinearLayout.LayoutParams bwp = full();
        bwp.leftMargin = bwp.rightMargin = dp(this, 12);
        bwp.topMargin = dp(this, 8);
        root.addView(browser, bwp);

        backgroundPanel = new BackgroundPanel(this, ses);
        LinearLayout.LayoutParams bgp = full();
        bgp.leftMargin = bgp.rightMargin = dp(this, 12);
        bgp.topMargin = dp(this, 8);
        root.addView(backgroundPanel, bgp);

        scroll = new ScrollView(this);
        messages = column(this);
        messages.setPaddingRelative(dp(this, 16), dp(this, 8), dp(this, 16), dp(this, 12));
        scroll.addView(messages);
        watchEnd();
        root.addView(withJumpToEnd(this, scroll, this::scrollToEnd), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        // a notification rule's chat: "Check again" has the agent look at the conversation now (see Triggers.recheck)
        recheck = button(this, getString(R.string.rules_recheck), false);
        recheck.setMinHeight(dp(this, 40));
        recheck.setMinimumHeight(dp(this, 40));
        recheck.setVisibility(View.GONE);
        recheck.setOnClickListener(v -> {
            String err = Triggers.recheck(this, ses);
            if (err != null) android.widget.Toast.makeText(this, err, android.widget.Toast.LENGTH_LONG).show();
        });
        LinearLayout.LayoutParams rcp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 40));
        rcp.gravity = Gravity.CENTER_HORIZONTAL;
        rcp.bottomMargin = dp(this, 8);
        root.addView(recheck, rcp);

        // inline approval card (when an agent asks for an OK)
        approval = protect(column(this)); // the inline approval card: only the user answers it
        LinearLayout.LayoutParams ap = full();
        ap.leftMargin = ap.rightMargin = dp(this, 12);
        ap.bottomMargin = dp(this, 8);
        root.addView(approval, ap);

        interruptedBox = column(this);
        LinearLayout.LayoutParams ibp = full();
        ibp.leftMargin = ibp.rightMargin = dp(this, 12);
        ibp.bottomMargin = dp(this, 8);
        root.addView(interruptedBox, ibp);

        autoBox = column(this); // Auto waiting for a free agent (issue #32)
        LinearLayout.LayoutParams abp = full();
        abp.leftMargin = abp.rightMargin = dp(this, 12);
        abp.bottomMargin = dp(this, 8);
        root.addView(autoBox, abp);

        laterList = column(this);
        LinearLayout.LayoutParams llp = full();
        llp.leftMargin = llp.rightMargin = dp(this, 12);
        root.addView(laterList, llp);

        // "/": the skills (and Claude Code's /compact), to pick from as the message starts
        slashList = column(this);
        slashList.setBackground(outlined(this, CARD, 16, OUTLINE, 1));
        slashList.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 4), dp(this, 4));
        slashList.setVisibility(View.GONE);
        LinearLayout.LayoutParams slp = full();
        slp.leftMargin = slp.rightMargin = dp(this, 12);
        slp.bottomMargin = dp(this, 6);
        root.addView(slashList, slp);

        // a file on its way to Linux tools: how far, and Cancel
        sending = row(this);
        sending.setGravity(Gravity.CENTER_VERTICAL);
        sending.setPaddingRelative(dp(this, 12), dp(this, 6), dp(this, 4), dp(this, 6));
        sending.setBackground(rounded(this, CARD, 14));
        LinearLayout sc = column(this);
        sendingText = single(text(this, "", 13, TEXT));
        sc.addView(sendingText);
        sendingBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        sendingBar.setMax(1000);
        sendingBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        sendingBar.setProgressBackgroundTintList(ColorStateList.valueOf(CARD2));
        sendingBar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 4));
        sbp.topMargin = dp(this, 6);
        sc.addView(sendingBar, sbp);
        sending.addView(sc, weight1());
        TextView cancelSend = text(this, getString(android.R.string.cancel), 14, ACCENT_TEXT);
        cancelSend.setTypeface(sans(this, 600));
        cancelSend.setPaddingRelative(dp(this, 12), dp(this, 8), dp(this, 12), dp(this, 8));
        cancelSend.setBackgroundResource(ripple(this, false));
        cancelSend.setOnClickListener(v -> {
            LinuxFiles.cancel(ses.id);
            paintSending();
        });
        sending.addView(cancelSend);
        sending.setVisibility(View.GONE);
        LinearLayout.LayoutParams sdp = full();
        sdp.leftMargin = sdp.rightMargin = dp(this, 12);
        sdp.bottomMargin = dp(this, 6);
        root.addView(sending, sdp);

        // composer
        trayScroll = new android.widget.HorizontalScrollView(this);
        trayScroll.setHorizontalScrollBarEnabled(false);
        tray = row(this);
        tray.setPaddingRelative(dp(this, 12), 0, dp(this, 12), dp(this, 6));
        trayScroll.addView(tray);
        trayScroll.setVisibility(View.GONE);
        root.addView(trayScroll, full());

        // the message box: the text on top, and under it a bar with attach, the model chip, live voice, the mic and send
        pill = column(this);
        LinearLayout bar = row(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 4), dp(this, 4));
        ImageButton attach = iconButton(this, R.drawable.ms_attach_file, getString(R.string.chat_attach_description), MUTED);
        attach.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
        attach.setOnClickListener(v -> attachSheet());
        // a chat with a team: who the message goes to (the leader alone unless more are ticked), a tap to pick
        toChip = row(this);
        toChip.setGravity(Gravity.CENTER_VERTICAL);
        toChip.setBackground(rounded(this, CARD2, 18));
        toChip.setForeground(getDrawable(ripple(this, false)));
        toChip.setPaddingRelative(dp(this, 6), 0, dp(this, 8), 0);
        toChip.setVisibility(View.GONE);
        toChip.setOnClickListener(v -> {
            Sessions.Session owner = ses.parent.isEmpty() ? ses : null;
            if (owner == null || owner.team == null) return;
            TeamUi.sendToSheet(this, hub, owner, sendTo, () -> {
                sendToShown = "";
                renderTeam();
            });
        });
        LinearLayout.LayoutParams tcp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 36));
        tcp.setMarginStart(dp(this, 2));
        bar.addView(toChip, tcp);
        // agent · model · effort: tap to change (it shortens its text when the bar has little room)
        LinearLayout chip = chip(this, "");
        chipText = (TextView) chip.getChildAt(0);
        chip.setOnClickListener(v -> { // (a chat on Auto: its agents and where each stands)
            if (Auto.applies(this, ses)) autoSheet();
            else chooseModel();
        });
        FrameLayout chipBox = new FrameLayout(this);
        chipBox.addView(chip, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL | Gravity.START));
        LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        cbp.setMarginStart(dp(this, 2));
        cbp.setMarginEnd(dp(this, 6));
        // While the mic is held, "‹ Slide to cancel" shows here, by the thumb
        heldBox = chipBox;
        modelChipView = chip;
        bar.addView(chipBox, cbp);
        bar.addView(attach); // Right of the model chip
        attachButton = attach;
        ManualMic.animateRow(bar); // (Send comes and goes smoothly)
        pill.setBackground(outlined(this, CARD, 28, LINE, 1));
        RichEditText field = new RichEditText(this);
        Ui.caret(field);
        field.onImages(this::addFiles); // pasted, or from the keyboard's clipboard (issue #6)
        input = field;
        input.setHint(getString(R.string.chat_input_hint, hintName()));
        input.setHintTextColor(MUTED);
        input.setTextColor(TEXT);
        input.setTextSize(15);
        input.setTypeface(sans(this, 400));
        input.setMaxLines(6);
        input.setBackground(null);
        input.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 4));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        // a quoted message waits above the text, in a box of its own, until sent or taken away
        quoteBox = row(this);
        quoteBox.setGravity(Gravity.CENTER_VERTICAL);
        quoteBox.setVisibility(View.GONE);
        quoteText = quoteLine(quoteBox, "", CARD2);
        ImageButton unquote = iconButton(this, R.drawable.ms_close, getString(R.string.chat_quote_remove), MUTED);
        unquote.setOnClickListener(x -> setQuote(null));
        quoteBox.addView(unquote, new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36)));
        LinearLayout.LayoutParams qbp = full();
        qbp.setMargins(dp(this, 8), dp(this, 6), dp(this, 6), 0);
        pill.addView(quoteBox, qbp);
        pill.addView(input, full());
        live = iconButton(this, R.drawable.ms_graphic_eq, getString(R.string.live_option), MUTED);
        live.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
        live.setOnClickListener(v -> startLive());
        live.setVisibility(CodexLive.available(this, ses) ? View.VISIBLE : View.GONE);
        bar.addView(live);
        // The language the mic listens for, beside it (a tap: the language sheet), with two or more;
        // holding the mic records now (ManualMic)
        langChip = monoText(this, "", 10, MUTED);
        langChip.setGravity(Gravity.CENTER);
        langChip.setPaddingRelative(dp(this, 4), 0, dp(this, 2), 0);
        langChip.setMinWidth(dp(this, 40)); // (as wide as the row's other buttons, for the finger)
        langChip.setBackgroundResource(ripple(this, true));
        langChip.setOnClickListener(v -> languageSheet());
        LinearLayout.LayoutParams lcp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 40));
        bar.addView(langChip, lcp);
        mic = button(this, "", false);
        mic.setContentDescription(getString(R.string.chat_talk));
        mic.setOnClickListener(v -> manualMic.tap());
        // Chats deleted meanwhile: their mics, parked when their screens went, and their kept boxes go
        java.util.HashSet<String> ids = new java.util.HashSet<>(MICS.keySet());
        // (only once every chat's file was read: one that failed to load keeps its draft)
        if (hub.sessions.complete) ids.addAll(KEPT.keySet());
        for (String id : ids) if (hub.sessions.find(id) == null) forget(id);
        // This chat's recording, paused when its screen was left (back), goes on here
        ManualMic was = MICS.get(ses.id);
        if (was != null && was != manualMic && was.active()) {
            was.rehost(manualMic.host());
            manualMic = was;
        }
        MICS.put(ses.id, manualMic);
        micHost = manualMic.host(); // (this screen's, now)
        manualMic.attach(mic);
        LinearLayout.LayoutParams mcp = new LinearLayout.LayoutParams(dp(this, 46), dp(this, 46)); // a bit bigger than Send
        mcp.setMarginEnd(dp(this, 4));
        bar.addView(mic, mcp);
        micIdle();
        send = new ImageButton(this);
        send.setImageResource(R.drawable.ms_arrow_upward);
        send.setContentDescription(getString(R.string.chat_send));
        send.setScaleType(ImageView.ScaleType.CENTER);
        send.setOnClickListener(v -> send());
        LinearLayout.LayoutParams snp = new LinearLayout.LayoutParams(dp(this, 46), dp(this, 46)); // (in the mic's place)
        snp.setMarginEnd(dp(this, 4));
        bar.addView(send, snp);
        pill.addView(bar, full());
        composerRow = bar;
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                paintSend();
                renderSlash();
            }
        });
        paintSend();
        LinearLayout.LayoutParams pp = full();
        pp.leftMargin = pp.rightMargin = dp(this, 12);
        pp.bottomMargin = dp(this, 10);
        pp.topMargin = dp(this, 4);
        liveHint = text(this, getString(R.string.live_hint, ses.brainName()), 13, ACCENT_TEXT);
        liveHint.setBackground(rounded(this, ACCENT_SOFT, 12));
        liveHint.setPaddingRelative(dp(this, 12), dp(this, 6), dp(this, 12), dp(this, 6));
        liveHint.setOnClickListener(v -> liveHint.setVisibility(View.GONE));
        liveHint.setVisibility(View.GONE);
        LinearLayout.LayoutParams hp = wrap();
        hp.gravity = Gravity.END;
        hp.setMarginEnd(dp(this, 16));
        root.addView(liveHint, hp);
        root.addView(pill, pp);
        voiceBar = new VoiceBar(this, new VoiceBar.Actions() {
            @Override
            public void cancel() {
                if (manualMic.active()) manualMic.trash();
                else Voice.stopListening();
            }

            @Override
            public void send() {
                if (manualMic.active()) manualMic.send();
                else Voice.finishListening();
            }

            @Override
            public void stop() {
                if (manualMic.active()) manualMic.stop();
                else Voice.interruptListening(); // (its listener keeps the words as a draft)
            }
        });
        voiceBar.setVisibility(View.GONE);
        voiceBar.useHintIn(heldBox);
        voiceBar.useComposer(pill);
        root.addView(voiceBar, root.indexOfChild(pill), pp); // Above, the held mic's lock over it
        liveBar = new VoiceBar(this, new VoiceBar.Actions() {
            @Override
            public void cancel() {
                CodexLive.end(null);
            }

            @Override
            public void send() {
            }

            @Override
            public void stop() {
            }
        }, true);
        liveBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams lbp = full();
        lbp.leftMargin = lbp.rightMargin = dp(this, 12);
        lbp.bottomMargin = dp(this, 10);
        lbp.topMargin = dp(this, 4);
        root.addView(liveBar, lbp);

        // the outer frame takes the system-bar insets
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(frame);

        // from Search: the message that has the words, shown and marked for a moment
        int find = state == null ? getIntent().getIntExtra("find", -1) : -1;
        if (find >= 0 && find < ses.messages.size()) {
            found = ses.messages.get(find);
            shownBack = Math.max(shownBack, ses.messages.size() - find + 3);
        }
        showAll();
        String draft = getIntent().getStringExtra("draft");
        if (draft != null && state == null) {
            input.setText(draft);
            input.setSelection(draft.length());
        } else if (state == null) { // The box as it was when this chat was left (back)
            String kept = KEPT.get(ses.id);
            if (kept != null) {
                kept = kept.replace(" " + ManualMic.DOTS, "").replace(ManualMic.DOTS, "");
                input.setText(kept);
                input.setSelection(kept.length());
            }
        }
        if (manualMic.active()) input.post(() -> manualMic.reshow());
        final String keptId = ses.id;
        input.addTextChangedListener(new android.text.TextWatcher() { // (and the words still coming after it was left)
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                if (s.length() == 0) KEPT.remove(keptId);
                else KEPT.put(keptId, s.toString());
            }
        });
        // made again by Android (a foldable opened or closed, the phone turned, a new text size): what was being
        // typed is put back, as the box is built in code and Android doesn't keep its text by itself (issue #130)
        String typed = state == null ? null : state.getString("typed");
        if (typed != null && !typed.isEmpty()) {
            typed = typed.replace(" " + ManualMic.DOTS, "").replace(ManualMic.DOTS, "");
            input.setText(typed);
            input.setSelection(Math.max(0, Math.min(state.getInt("typed_at", typed.length()), typed.length())));
        }
        // and the files attached to it: a photo just taken was lost when the phone turned (issue #148)
        java.util.ArrayList<String> attached = state == null ? null : state.getStringArrayList("attached");
        if (attached != null && !attached.isEmpty()) {
            pending.addAll(attached);
            renderTray();
        }
        // from the bubble's attach button, or images pasted there (already copied into Buddy's storage)
        if (state == null && getIntent().getBooleanExtra("attach", false)) input.post(this::attachSheet);
        if (state == null && getIntent().getBooleanExtra("approvals", false)) input.post(this::approvalsSheet);
        if (state == null && getIntent().getBooleanExtra("background", false)) {
            bgConnectOnOpen = true; // from the bubble's dot: connect right away when it isn't
            input.postDelayed(this::backgroundSheet, 250);
        }
        java.util.ArrayList<String> files = getIntent().getStringArrayListExtra("files");
        if (state == null && files != null) {
            pending.addAll(files);
            renderTray();
        }
        // from the Files screen, when it was opened by an upload's notification rather than from this chat
        if (state == null) mention(getIntent().getStringArrayListExtra(FilesActivity.EXTRA_MENTION));
    }

    /** The chat's messages from scratch. */
    private void showAll() {
        messages.removeAllViews();
        log = null;
        liveThoughts.clear();
        round = null;
        hint = null;
        if (ses.messages.isEmpty()) {
            hint = text(this, hintText(), 14, MUTED);
            hint.setGravity(Gravity.CENTER);
            hint.setPaddingRelative(dp(this, 24), dp(this, 40), dp(this, 24), 0);
            messages.addView(hint, full());
        }
        // the latest ones; a long chat's earlier ones come a page at a time (drawing thousands at once is slow)
        int from = Math.max(0, ses.messages.size() - shownBack);
        if (from > 0) {
            TextView earlier = text(this, getString(R.string.chat_earlier), 14, ACCENT_TEXT);
            earlier.setTypeface(sans(this, 600));
            earlier.setGravity(Gravity.CENTER);
            earlier.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 12));
            earlier.setBackgroundResource(ripple(this, false));
            earlier.setOnClickListener(v -> {
                final int height = messages.getHeight(), y = scroll.getScrollY();
                shownBack += Sessions.PAGE;
                showAll();
                // stay on the message that was at the top: the earlier ones grow above it
                messages.post(() -> scroll.scrollTo(0, y + messages.getHeight() - height));
            });
            messages.addView(earlier, full());
        }
        if (from == 0 && ses.cut && !ChatHub.canRestore(ses)) {
            // its start is gone (a chat keeps its latest messages) and this agent keeps no record to bring it back from
            TextView gone = text(this, getString(R.string.chat_earlier_gone, Sessions.MAX_MESSAGES), 13, MUTED);
            gone.setGravity(Gravity.CENTER);
            gone.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 12));
            messages.addView(gone, full());
        }
        if (from == 0 && ChatHub.canRestore(ses)) {
            // its start was dropped by the old limit on a chat's length: the agent's own record still has it
            final TextView load = text(this, getString(R.string.chat_earlier_load), 14, ACCENT_TEXT);
            load.setTypeface(sans(this, 600));
            load.setGravity(Gravity.CENTER);
            load.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 12));
            load.setBackgroundResource(ripple(this, false));
            load.setOnClickListener(v -> {
                load.setEnabled(false);
                load.setTextColor(MUTED);
                hub.restoreEarlier(ses, n -> {
                    if (isFinishing()) return;
                    if (n == 0) android.widget.Toast.makeText(this, R.string.chat_earlier_none, android.widget.Toast.LENGTH_SHORT).show();
                    shownBack = Math.max(shownBack, Sessions.PAGE); // the newest page stays; the rest comes with "Show earlier"
                    showAll();
                    scrollToEnd();
                });
            });
            messages.addView(load, full());
        }
        foundView = null;
        for (Sessions.Msg m : new java.util.ArrayList<>(ses.messages.subList(from, ses.messages.size()))) {
            show(m);
            if (m == found && messages.getChildCount() > 0) foundView = messages.getChildAt(messages.getChildCount() - 1);
        }
        if (log != null && !ses.running) log.finish();
        lastShown = lastMsg();
    }

    /** The message a search led here for, and its view: scrolled to and marked once, when the screen first shows. */
    private Sessions.Msg found;
    private View foundView;

    /** Brings the found message into view (a little below the top) and tints it for a moment. */
    private void showFound() {
        final View v = foundView;
        found = null;
        foundView = null;
        if (v == null) return;
        scroll.post(() -> {
            scroll.scrollTo(0, Math.max(0, v.getTop() - dp(this, 72)));
            final android.graphics.drawable.ColorDrawable mark = new android.graphics.drawable.ColorDrawable(ACCENT);
            mark.setAlpha(0);
            v.setForeground(mark);
            android.animation.ValueAnimator a = android.animation.ValueAnimator.ofInt(0, 90, 90, 0);
            a.setDuration(2200);
            a.addUpdateListener(x -> mark.setAlpha((Integer) x.getAnimatedValue()));
            a.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(android.animation.Animator animation) {
                    v.setForeground(null);
                }
            });
            a.start();
        });
    }

    /** How far back the chat is shown: this many of its latest messages (more with each "Show earlier messages"). */
    private int shownBack = Sessions.PAGE;

    /** The empty-chat hint mentions Linux tools when the chat has them. */
    private String hintText() {
        return getString(ses.dev ? R.string.chat_empty_hint_dev : R.string.chat_empty_hint, ses.brainName());
    }

    /** The last message shown here: if the chat moved on while this screen was hidden, it's redrawn on return. */
    private Sessions.Msg lastShown;

    private Sessions.Msg lastMsg() {
        return ses.messages.isEmpty() ? null : ses.messages.get(ses.messages.size() - 1);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ses == null || isFinishing()) return;
        hub.addListener(this);
        resumed = true;
        usageAsked = null; // (the usage numbers are read again when a chat opens)
        Providers.refresh(this); // fresh model lists before the picker opens (a local server's every time)
        Browser.addListener(this);
        Waiting.listener = waitingChanged;
        hub.setViewing(ses, true);
        hub.setOnScreen(ses, hasWindowFocus());
        hub.select(ses);
        Voice.prepare(this); // so the mic is quick
        CodexLive.addUi(liveUi);
        boolean canLive = CodexLive.available(this, ses);
        live.setVisibility(canLive && !manualMic.active() ? View.VISIBLE : View.GONE); // (not while the mic records)
        if (canLive && !Prefs.liveHintShown(this)) { // once: the first chat opened with live voice
            Prefs.setLiveHintShown(this);
            liveHint.setVisibility(View.VISIBLE);
            liveHint.postDelayed(() -> liveHint.setVisibility(View.GONE), 10_000);
        }
        if (lastMsg() != lastShown) { // messages came in while this screen was hidden
            // scrolled up: the same first message stays on top, so what the user was reading keeps its place
            int at = following || lastShown == null ? -1 : ses.messages.indexOf(lastShown);
            if (at >= 0) shownBack += ses.messages.size() - 1 - at;
            showAll();
        }
        refresh();
        paintSending();
        if (!pendingLinux.isEmpty()) renderTray(); // (chips kept from before the chat was left)
        if (found != null && foundView != null) showFound(); // opened from Search: at the message, not the end
        // back from another screen or app while reading further up: it stays there (issue #146)
        else if (following) scrollToEnd();
    }

    @Override
    protected void onDestroy() {
        // This screen's mic: with its bar up (paused, its words maybe still coming) it waits for this chat's next
        // screen without this one's views; otherwise it goes. (Not if a newer screen of the chat has it already.)
        if (ses != null && micHost != null && manualMic.host() == micHost && MICS.get(ses.id) == manualMic) {
            final String id = ses.id;
            final ManualMic m = manualMic;
            if (hub.sessions.find(id) == null) forget(id); // the chat was deleted: nothing waits for it
            else if (m.sending()) { // Send waits for its words: this screen sends them (as before), then the mic goes
                m.whenDone(() -> {
                    if (MICS.get(id) == m && !m.active()) MICS.remove(id);
                });
            } else if (m.active()) m.park(parkedHost(getApplicationContext(), id));
            else MICS.remove(id);
        }
        if (ses != null && SCREENS.get(ses.id) == this) SCREENS.remove(ses.id);
        super.onDestroy();
    }

    /** A chat that's gone: its mic (and its listening, its bar) ends, and its kept box goes. */
    private static void forget(String id) {
        ManualMic m = MICS.remove(id);
        if (m != null) m.close();
        KEPT.remove(id);
    }

    /** A chat's mic with no screen: its box's text is the chat's kept one (KEPT), shown by its next screen. */
    private static ManualMic.Host parkedHost(final android.content.Context app, final String id) {
        final VoiceBar bar = new VoiceBar(app, new VoiceBar.Actions() { // (never shown: the time and waves it's asked for)
            @Override
            public void cancel() {
            }

            @Override
            public void send() {
            }

            @Override
            public void stop() {
            }
        });
        return new ManualMic.Host() {
            @Override
            public android.content.Context context() {
                return app;
            }

            @Override
            public String draft() {
                String t = KEPT.get(id);
                return t == null ? "" : t;
            }

            @Override
            public void setDraft(String text) {
                if (text == null || text.isEmpty()) KEPT.remove(id);
                else KEPT.put(id, text);
            }

            @Override
            public void send() { // (no screen to send from: the words stay, for the chat's next screen)
            }

            @Override
            public void showRecording(boolean on, boolean held) {
            }

            @Override
            public VoiceBar bar() {
                return bar;
            }

            @Override
            public void toast(String s) {
                Toast.makeText(app, s, Toast.LENGTH_SHORT).show();
            }

            @Override
            public boolean micReady() {
                return false;
            }
        };
    }

    /** The host this screen gave its mic (see onDestroy). */
    private ManualMic.Host micHost;

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putStringArrayList("attached", new java.util.ArrayList<>(pending));
        if (input == null) return;
        out.putString("typed", input.getText().toString());
        out.putInt("typed_at", input.getSelectionEnd());
    }

    /**
     * Left by the user for Home, Recents or another app (not for one of Buddy's own screens): Buddy's icon brings this
     * chat back (#133), where Android would show the chat list (the main screen is the task's root and gets the
     * icon's tap). The main screen forgets it when it shows.
     */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (ses != null) Prefs.setLeftChat(this, ses.id);
    }

    @Override
    protected void onPause() {
        KEPT.flush(); // (the box's text on disk now: the app may be closed from here)
        if (helpersBox != null) helpersBox.removeCallbacks(helperTick);
        if (strip != null) strip.removeCallbacks(stripTick);
        if (sending != null) sending.removeCallbacks(sendingTick);
        for (HelperCard c : helperCards.values()) if (c.watching != null) {
            Browser.unwatch(c.watching, c);
            c.watching = null;
        }
        // The mic's bar pauses (Resume when back); other listening keeps the words as a draft
        // (paused with every word in, the listening on now is someone else's, a card's say: that too)
        boolean bar = manualMic.interrupt();
        if ((!bar || !manualMic.listensNow()) && Voice.listening()) Voice.interruptListening();
        if (commandSheet != null) { // it asks Linux every 2 s: not while nobody looks
            commandSheet.dismiss();
            commandSheet = null;
        }
        // a live call goes on (the agent works in other apps): it ends with End, the screen off or a pause
        CodexLive.removeUi(liveUi);
        if (ses != null) {
            hub.setViewing(ses, false);
            hub.setOnScreen(ses, false);
            hub.removeListener(this);
            // (a card waiting in this chat stays where it is when the chat is left: the user has seen it here, and the
            // bubble's panel opening with it again on the way out was a loop. The bubble's label and the Chats list's
            // "Waiting for you" say it still waits; a tap on either shows it)
        }
        resumed = false;
        Browser.removeListener(this);
        if (browser != null) browser.setShown(false);
        if (backgroundPanel != null) backgroundPanel.setShown(false);
        if (Waiting.listener == waitingChanged) Waiting.listener = null;
        super.onPause();
    }

    /** How many lines of a long step the chat shows until it's tapped. */
    private static final int STEP_LINES = 4;

    /** The open "what is it doing" sheet (see CommandSheet), or null. */
    private Dialog commandSheet;

    private void commandSheet() {
        if (commandSheet != null && commandSheet.isShowing()) return;
        commandSheet = CommandSheet.show(this, ses);
    }

    /** The chat's step line for that command, as ChatHub adds it. */
    private static String commandStep(String cmd) {
        try {
            return ChatHub.describeTool("Bash", new org.json.JSONObject().put("command", cmd), true);
        } catch (org.json.JSONException e) {
            return null;
        }
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        return v;
    }

    private void paintSend() {
        boolean has = (input.getText().toString().trim().length() > 0 || !pending.isEmpty() || !pendingLinux.isEmpty())
                && !manualMic.active(); // Recording, no Send by the mic (it would move under the thumb)
        send.setBackground(oval(has ? ACCENT : CARD2));
        send.setImageTintList(ColorStateList.valueOf(has ? ManualMic.symbol() : MUTED));
        // With nothing to send, only the mic; with something (typed, attached), Send beside it, and the mic stays (a
        // dictation goes after the text, with the attachments). Recording, Send keeps its place unseen: nothing moves
        send.setVisibility(has ? View.VISIBLE : manualMic.active() && send.getVisibility() != View.GONE ? View.INVISIBLE : View.GONE);
        if (!manualMic.active()) {
            mic.setVisibility(View.VISIBLE);
            langChip.setVisibility(Prefs.voiceLangs(this).split(",").length > 1 ? View.VISIBLE : View.GONE);
        }
    }

    /** While the message is "/" and a name's start: the skills that match, and /compact for Claude Code. */
    private void renderSlash() {
        slashList.removeAllViews();
        String t = input.getText().toString();
        if (!t.matches("/[a-z0-9-]*") || !Linux.installed(this)) {
            slashList.setVisibility(View.GONE);
            return;
        }
        String q = t.substring(1);
        java.util.List<String[]> items = new java.util.ArrayList<>();
        if ("claude".equals(ses.backend)) items.add(new String[]{"compact", getString(R.string.chat_context_compact)});
        for (Skills.Skill s : Skills.all(this)) items.add(new String[]{s.name, s.description});
        int n = 0;
        for (String[] it : items) {
            if (!it[0].startsWith(q) || n >= 6) continue;
            n++;
            LinearLayout r = column(this);
            r.setPaddingRelative(dp(this, 10), dp(this, 8), dp(this, 10), dp(this, 8));
            r.setBackgroundResource(ripple(this, false));
            r.addView(single(monoText(this, "/" + it[0], 14, TEXT)));
            if (!it[1].isEmpty()) r.addView(single(text(this, it[1], 12, MUTED)));
            r.setOnClickListener(v -> {
                input.setText("/" + it[0] + " ");
                input.setSelection(input.getText().length());
            });
            slashList.addView(r, full());
        }
        if (n == 0) {
            TextView none = text(this, getString(R.string.skills_slash_none), 13, MUTED);
            none.setPaddingRelative(dp(this, 10), dp(this, 8), dp(this, 10), dp(this, 8));
            none.setOnClickListener(v -> startActivity(new android.content.Intent(this, SkillsActivity.class)));
            slashList.addView(none, full());
        }
        slashList.setVisibility(View.VISIBLE);
    }

    private void send() {
        String text = input.getText().toString().trim();
        if (text.isEmpty() && pending.isEmpty() && pendingLinux.isEmpty()) return;
        if (quoted != null) { // as Markdown, so the agent can tell what's quoted from what's asked
            StringBuilder b = new StringBuilder();
            for (String line : quoted.split("\n")) b.append("> ").append(line).append('\n');
            text = b.append('\n').append(text).toString();
        }
        sentAt = android.os.SystemClock.uptimeMillis(); // (its message shows, wherever the user was reading)
        // (files in Linux tools stay chips on the message; the agent gets their paths with it)
        String err;
        Sessions.Session lead = ses.member.isEmpty() ? null : hub.sessions.find(ses.parent);
        Team.Member me = lead == null || lead.team == null ? null : lead.team.byId(ses.member);
        if (me != null) { // a member's own chat: as a message ticked for it in the team's chat
            // (files in Linux tools: chips on the message, their paths to its agent, as sendTeam gives them)
            err = Team.tell(hub, lead, me, null, text, new java.util.ArrayList<>(pending), new java.util.ArrayList<>(pendingLinux));
        } else if (ses.team != null && ses.parent.isEmpty()) {
            err = hub.sendTeam(ses, text, pending, new java.util.ArrayList<>(pendingLinux), new java.util.ArrayList<>(sendTo));
        } else {
            err = hub.send(ses, text, pending, new java.util.ArrayList<>(pendingLinux));
        }
        if (err != null) {
            Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            return;
        }
        input.setText("");
        setQuote(null);
        pending.clear();
        pendingLinux.clear();
        renderTray();
    }

    @Override
    public void onChatsChanged() {
        if (hub.sessions.find(ses.id) == null) {
            finish();
            return;
        }
        refresh();
    }

    @Override
    public void onMessage(Sessions.Session s, Sessions.Msg msg) {
        if (s == ses) {
            if (ses.messages.size() == 1) { // drop the empty-chat hint
                messages.removeAllViews();
                hint = null;
            }
            boolean follow = following || (msg.kind == Bubble.Kind.USER && justSent());
            show(msg);
            lastShown = msg;
            // only when the user is at the end: reading earlier messages, a running chat pulled them down (issue #73)
            if (follow) scrollToEnd();
        }
    }

    /** At (about) the end of the chat, where new messages show: set as the user scrolls (issue #73). */
    private boolean following = true;

    /** Is the chat scrolled to (about) its end? */
    private boolean atEnd() {
        View content = scroll.getChildCount() > 0 ? scroll.getChildAt(0) : null;
        if (content == null) return true;
        return scroll.getScrollY() + scroll.getHeight() >= content.getHeight() - dp(this, 160);
    }

    /** When the user last sent a message from this screen: that one shows, wherever they were reading. */
    private long sentAt;

    private boolean justSent() {
        return android.os.SystemClock.uptimeMillis() - sentAt < 3000;
    }

    /** What the end of the chat looked like at the last layout: {children, the last one's height}. */
    private final int[] endSeen = new int[2];

    /**
     * Following the end: the user's scrolling decides it, and the chat stays at the end as it grows there (a new
     * message, a reply getting longer), once laid out. A log the user opens further up doesn't move it.
     */
    private void watchEnd() {
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> following = atEnd());
        View content = scroll.getChildAt(0);
        if (content instanceof ViewGroup) content.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            ViewGroup g = (ViewGroup) v;
            int n = g.getChildCount(), last = n > 0 ? g.getChildAt(n - 1).getHeight() : 0;
            boolean grewAtEnd = n != endSeen[0] || last != endSeen[1];
            endSeen[0] = n;
            endSeen[1] = last;
            if (following && grewAtEnd && b - t != ob - ot) scroll.scrollTo(0, b - t);
        });
    }

    /** The agents this chat could run on: its own and every other signed-in one. */
    private java.util.List<String[]> agents() {
        java.util.List<String[]> agents = new java.util.ArrayList<>();
        for (Account a : Account.ALL) {
            if (a.agent.equals(ses.backend) || SetupState.signedIn(this, a.agent)) agents.add(new String[]{a.agent, a.name()});
        }
        return agents;
    }

    /**
     * Hand this chat to another signed-in agent (see ChatHub.switchAgent). While it or its team works the pick waits
     * until that work is done (see ChatHub.switchLater): a run isn't cut short for it.
     */
    private void chooseAgent() {
        // (not a member's or sub-agent's chat: a member's agent is the team's to say, see Team)
        if (!ses.parent.isEmpty()) return;
        final boolean busy = Team.working(hub, ses);
        final String picked = busy && !ses.nextAgent.isEmpty() ? ses.nextAgent : ses.backend;
        final Dialog[] d = new Dialog[1];
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.rules_agent), 18));
        TextView ah = text(this, getString(busy ? R.string.chat_agent_help_busy : R.string.chat_agent_help), 13, MUTED);
        ah.setPaddingRelative(0, dp(this, 2), 0, dp(this, 10));
        c.addView(ah);
        for (final String[] a : agents()) {
            LinearLayout r = row(this);
            r.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 12));
            r.setBackgroundResource(ripple(this, false));
            r.addView(radio(a[0].equals(picked)));
            TextView t = title(this, a[1], 15);
            t.setPaddingRelative(dp(this, 14), 0, 0, 0);
            r.addView(t, weight1());
            r.setOnClickListener(v -> {
                d[0].dismiss();
                // (it may have started or ended while the sheet was open: what holds now decides)
                if (Team.working(hub, ses)) hub.switchLater(ses, a[0], null);
                else {
                    hub.switchLater(ses, ses.backend, null); // (a pick that still waited is replaced by this one)
                    hub.switchAgent(ses, a[0]);
                }
                showAll(); // a switch straight back takes its notice line away again
                refresh();
            });
            c.addView(r, full());
        }
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    /** Pick this chat's model; the conversation continues with the new one. */
    private void chooseModel() {
        final Dialog[] d = new Dialog[1];
        Models.refresh(this, () -> { // a service's list changed meanwhile (a model just pulled in Ollama): show it
            if (d[0] == null || !d[0].isShowing() || isFinishing()) return;
            d[0].dismiss();
            chooseModel();
        });
        LinearLayout c = column(this);
        TextView h = title(this, getString(R.string.chat_model_title, ses.brainName()), 18);
        c.addView(h);
        TextView sub = text(this, getString(R.string.chat_model_subtitle), 13, MUTED);
        sub.setPaddingRelative(0, dp(this, 2), 0, dp(this, 10));
        c.addView(sub);
        final boolean auto = Auto.applies(this, ses);
        if (Auto.eligible(this, ses)) { // Auto (issue #32): free agents, one after the other
            c.addView(autoRow(d), full());
            if (auto) c.addView(autoRoutes(), full());
            c.addView(new View(this), new LinearLayout.LayoutParams(1, dp(this, 12)));
        }
        int ctx = Models.contextPercent(ses);
        if (ctx >= 0) { // how full the conversation is; Claude Code can also compact it on request
            c.addView(sectionLabel(this, getString(R.string.chat_context)));
            TextView cu = text(this, getString(R.string.chat_context_used, Models.tokens(ses.ctxUsed),
                    Models.tokens(ses.ctxWindow), ctx), 14, TEXT);
            cu.setPaddingRelative(0, dp(this, 2), 0, 0);
            c.addView(cu);
            TextView ch = text(this, getString(R.string.chat_context_help, ses.brainName()), 13, MUTED);
            ch.setPaddingRelative(0, dp(this, 2), 0, dp(this, 8));
            c.addView(ch);
            if ("claude".equals(ses.backend) && !ses.running) {
                Button compact = button(this, getString(R.string.chat_context_compact), false);
                compact.setOnClickListener(v -> {
                    d[0].dismiss();
                    String err = hub.send(ses, "/compact");
                    if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                });
                c.addView(compact, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44)));
            }
            c.addView(new View(this), new LinearLayout.LayoutParams(1, dp(this, 12)));
        }
        String[][] efforts = Models.efforts(ses);
        if (efforts != null) {
            c.addView(sectionLabel(this, getString(R.string.chat_effort)));
            TextView es = text(this, getString(R.string.chat_effort_help), 13, MUTED);
            es.setPaddingRelative(0, dp(this, 2), 0, dp(this, 8));
            c.addView(es);
            c.addView(segmented(this, efforts, ses.effort, false, v -> {
                d[0].dismiss();
                hub.setEffort(ses, v);
            }), full());
            TextView ml = sectionLabel(this, getString(R.string.chat_model));
            ml.setPaddingRelative(0, dp(this, 16), 0, dp(this, 4));
            c.addView(ml);
        }
        boolean known = false;
        java.util.List<String[]> options = Models.options(ses.backend, true);
        Rows rows = new Rows(this, c, options.size(), 0);
        for (final String[] o : options) {
            if (o[0] == null) { // a service's models
                TextView sl = sectionLabel(this, o[1]);
                sl.setPaddingRelative(0, dp(this, 14), 0, dp(this, 2));
                rows.head(sl);
                continue;
            }
            boolean on = !auto && o[0].equals(ses.model);
            known |= on;
            rows.add(modelKey(o), on, () -> {
            LinearLayout r = row(this);
            r.setPaddingRelative(dp(this, 4), dp(this, 10), dp(this, 4), dp(this, 10));
            r.setBackgroundResource(ripple(this, false));
            r.addView(radio(on));
            LinearLayout t = column(this);
            t.setPaddingRelative(dp(this, 14), 0, 0, 0);
            t.addView(title(this, o[1], 15));
            t.addView(single(monoText(this, Models.detail(ses.backend, o[0], Models.defaultHint(ses)), 12, MUTED)));
            r.addView(t, weight1());
            r.setOnClickListener(v -> {
                d[0].dismiss();
                if (auto || !o[0].equals(ses.model)) hub.setModel(ses, o[0]); // (picked by hand: Auto is off)
            });
            return r;
            });
        }
        rows.done();
        LinearLayout other = row(this);
        other.setPaddingRelative(0, dp(this, 10), 0, 0);
        final EditText et = new EditText(this);
        Ui.caret(et);
        et.setHint(getString(R.string.chat_model_other_hint, Models.example(ses.backend)));
        et.setHintTextColor(MUTED);
        et.setTextColor(TEXT);
        et.setTextSize(14);
        et.setTypeface(mono(this, 400));
        et.setSingleLine(true);
        if (!known && !auto) et.setText(ses.model);
        et.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        et.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        other.addView(et, weight1());
        Button use = button(this, getString(R.string.chat_model_use), true);
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44));
        up.setMarginStart(dp(this, 8));
        other.addView(use, up);
        use.setOnClickListener(v -> {
            d[0].dismiss();
            hub.setModel(ses, et.getText().toString().trim());
        });
        c.addView(other, full());
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    /** The Auto row at the top of the model sheet: picked, it shows its agents to tick. */
    private View autoRow(final Dialog[] d) {
        boolean on = Auto.applies(this, ses);
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 4), dp(this, 10), dp(this, 4), dp(this, 10));
        r.setBackgroundResource(ripple(this, false));
        r.addView(radio(on));
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 14), 0, 0, 0);
        LinearLayout tr = row(this);
        tr.setGravity(Gravity.CENTER_VERTICAL);
        tr.addView(title(this, getString(R.string.auto_name), 15));
        LinearLayout.LayoutParams tp = wrap();
        tp.setMarginStart(dp(this, 8));
        tr.addView(freeTag(this), tp);
        t.addView(tr);
        t.addView(text(this, getString(R.string.auto_row_help), 13, MUTED));
        r.addView(t, weight1());
        r.setOnClickListener(v -> {
            if (Auto.applies(this, ses)) return;
            if (!Auto.anyReady(this)) {
                Toast.makeText(this, R.string.auto_none_set_up, Toast.LENGTH_LONG).show();
                return;
            }
            hub.setAuto(ses, true);
            d[0].dismiss();
            chooseModel(); // (again, with its agents to tick)
        });
        return r;
    }

    /** Auto's agents in their order, each with a tick for this chat and where it stands (ready, at its limit…). */
    private View autoRoutes() {
        LinearLayout c = column(this);
        TextView h = text(this, getString(R.string.auto_routes_heading), 13, MUTED);
        h.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 4), dp(this, 4));
        c.addView(h);
        java.util.List<AutoPlan.Route> routes = Auto.routes(this, ses);
        java.util.Map<String, AutoPlan.Mark> marks = Auto.marks(this);
        final TextView note = text(this, "", 13, ACCENT_TEXT);
        note.setPaddingRelative(dp(this, 4), dp(this, 8), dp(this, 4), dp(this, 4));
        note.setVisibility(View.GONE);
        final LinearLayout list = column(this);
        c.addView(list, full());
        final java.util.Map<String, LinearLayout> gauges = new java.util.HashMap<>();
        FreeUsage.refresh(this, false, () -> { // (read again at most every 3 minutes: the bars fill in when it's back)
            if (isFinishing() || isDestroyed()) return;
            for (java.util.Map.Entry<String, LinearLayout> e : gauges.entrySet()) fillGauges(e.getValue(), e.getKey());
        });
        Runnable moved = () -> {
            java.util.List<String> order = new java.util.ArrayList<>();
            for (int i = 0; i < list.getChildCount(); i++) order.add((String) list.getChildAt(i).getTag());
            hub.setAutoOrder(order);
            untickNote(note, null);
        };
        for (final String g : Auto.order(this)) {
            boolean ready = false;
            for (AutoPlan.Route r : routes) ready |= r.group.equals(g) && r.ready;
            LinearLayout r = row(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(dp(this, 44));
            r.setPaddingRelative(0, dp(this, 2), dp(this, 4), dp(this, 2));
            final android.widget.CheckBox cb = new android.widget.CheckBox(this);
            cb.setButtonTintList(ColorStateList.valueOf(ACCENT));
            cb.setChecked(ready && !ses.autoOff.contains(g));
            cb.setEnabled(ready);
            cb.setClickable(false);
            r.addView(cb);
            LinearLayout mid = column(this);
            mid.addView(text(this, Auto.groupName(this, g, routes), 15, TEXT));
            LinearLayout bars = column(this);
            mid.addView(bars, full());
            gauges.put(g, bars);
            fillGauges(bars, g);
            r.addView(mid, weight1());
            String st = Auto.state(this, g, routes, marks);
            r.addView(text(this, st, 13, st.equals(getString(R.string.auto_state_ready)) ? OK : MUTED));
            if (ready) {
                r.setBackgroundResource(ripple(this, false));
                r.setOnClickListener(v -> {
                    cb.setChecked(!cb.isChecked());
                    hub.setAutoRoute(ses, g, cb.isChecked());
                    untickNote(note, g);
                });
            } else {
                r.setAlpha(0.55f);
            }
            // the handle: drag the row up or down (one order for every chat), a row not set up too
            String gname = Auto.groupName(this, g, routes);
            ImageView handle = icon(this, R.drawable.drag_handle, MUTED, 24);
            handle.setScaleType(ImageView.ScaleType.CENTER);
            handle.setContentDescription(getString(R.string.auto_move_handle, gname));
            handle.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
            r.addView(handle);
            r.setTag(g);
            list.addView(r, full());
            Ui.reorderable(list, r, handle, getString(R.string.auto_move_up), getString(R.string.auto_move_down), moved);
        }
        c.addView(note, full());
        untickNote(note, null);
        return c;
    }

    /** A row's usage bars under its name: what is left and when it resets, where the agent says (else nothing). */
    private void fillGauges(LinearLayout bars, String group) {
        bars.removeAllViews();
        for (FreeUsage.Gauge u : FreeUsage.gauges(this, group)) {
            int used = Math.max(0, Math.min(100, u.used));
            LinearLayout track = row(this);
            track.setBackground(rounded(this, CARD2, 3));
            View fill = new View(this);
            fill.setBackground(rounded(this, UsageGauge.color(used), 3));
            track.addView(fill, new LinearLayout.LayoutParams(0, dp(this, 5), used));
            track.addView(new View(this), new LinearLayout.LayoutParams(0, dp(this, 5), 100 - used));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 5));
            tp.topMargin = dp(this, 6);
            tp.setMarginEnd(dp(this, 8));
            bars.addView(track, tp);
            String said = u.reset > 0 ? u.text + " · " + FreeUsage.resets(this, u.reset) : u.text;
            TextView t = text(this, said, 12, MUTED);
            t.setPaddingRelative(0, dp(this, 3), 0, 0);
            bars.addView(t);
            track.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
    }

    /**
     * Under Auto's ticks while the chat works: the agent at work was unticked, so it finishes what it's doing and the
     * next message goes to the next ticked one (said, as the untick otherwise looked ignored). Gone otherwise.
     */
    private void untickNote(TextView note, String changed) {
        java.util.List<AutoPlan.Route> routes = Auto.routes(this, ses);
        AutoPlan.Route cur = ses.running ? Auto.find(routes, ses.autoRoute) : null;
        if (cur == null || cur.on) {
            note.setVisibility(View.GONE);
            return;
        }
        AutoPlan.Route next = AutoPlan.next(routes, Auto.marks(this), new java.util.HashSet<>(), System.currentTimeMillis());
        String who = Auto.groupName(this, cur.group, routes);
        note.setText(next == null ? getString(R.string.auto_untick_running_none, who)
                : getString(R.string.auto_untick_running, who, Auto.groupName(this, next.group, routes)));
        note.setVisibility(View.VISIBLE);
    }

    /** The chip of a chat on Auto: its agents, where each stands, and the way to pick a model instead. */
    private void autoSheet() {
        final Dialog[] d = new Dialog[1];
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.auto_sheet_title), 18));
        c.addView(new View(this), new LinearLayout.LayoutParams(1, dp(this, 8)));
        c.addView(autoRoutes(), full());
        TextView f = text(this, getString(R.string.auto_sheet_footer), 13, MUTED);
        f.setPaddingRelative(dp(this, 4), dp(this, 10), dp(this, 4), dp(this, 12));
        c.addView(f);
        Button other = button(this, getString(R.string.auto_pick_model), false);
        other.setOnClickListener(v -> {
            d[0].dismiss();
            chooseModel();
        });
        c.addView(other, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44)));
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    /** A chat on Auto waiting for a free agent: when Auto last tried, and Stop waiting. */
    private void renderAutoWait() {
        autoBox.removeAllViews();
        if (ses.autoWaitAt == 0 || ses.running || !Auto.applies(this, ses)) return;
        LinearLayout card = column(this);
        card.setBackground(rounded(this, CARD, 14));
        card.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 10));
        String said = getString(R.string.auto_waiting_card);
        if (ses.autoTriedAt > 0) said += " " + getString(R.string.auto_last_tried,
                android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(ses.autoTriedAt)));
        card.addView(text(this, said, 14, TEXT));
        Button stop = button(this, getString(R.string.auto_stop_waiting), false);
        stop.setOnClickListener(v -> hub.stopWaiting(ses));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44));
        sp.topMargin = dp(this, 10);
        card.addView(stop, sp);
        autoBox.addView(card, full());
    }

    // ------------------------------------------------------ the chat's team

    private android.widget.HorizontalScrollView teamStrip;
    /** The team bar: the strip of members, and the round button that opens the team panel. */
    private LinearLayout teamBar;
    private LinearLayout teamChips, toChip;
    private String teamShown = "", sendToShown = "";
    /** The team the Send to boxes were set for (its identity, and its members' ids then). */
    private int teamFor;
    private String teamIds = "";

    private static String idsOf(Team t) {
        StringBuilder b = new StringBuilder();
        for (Team.Member m : t.members) b.append(m.id).append(m.name).append('|');
        return b.toString();
    }

    /** The team drawn in its shape (a tap on the strip's first button), while it is open. */
    private TeamUi.Shown teamSheet;
    /** Who the next message goes to in a chat with a team: Team.LEADER and members' ids. */
    private final java.util.Set<String> sendTo = new java.util.LinkedHashSet<>(java.util.Collections.singleton(Team.LEADER));

    /** The first of the team's members that works now, or null. */
    private Sessions.Session workingMember() {
        for (Sessions.Session h : Team.all(hub, ses.id)) if (h.running) return h;
        return null;
    }

    /** Chat options → Team, turned on: Buddy asks how the team works, then the chat's agent asks the rest. */
    private void teamSetup() {
        if (ses.teamDraft != null) { // the one the user asked for in the chat, still waiting (closed here once)
            teamSetup(ses.teamDraft);
            return;
        }
        teamSetup(ses.lastTeam, true); // (turned on again: the team it had last, to start from)
    }

    /**
     * A team the user asked for in the chat: the setup asks only what they left open, then the leader goes on with the
     * task by itself (Team.KICKOFF, once it is done with its turn: it was told to end it).
     */
    private void teamSetup(final Team.Draft draft) {
        TeamUi.setup(this, ses, draft.team, draft.known(), draft.members, false, (team, agent, model) -> {
            if (ses.team != null) return;
            sendTo.clear();
            sendTo.add(Team.LEADER);
            // (when the leader's turn is over, which it was told to end: done by the hub, so leaving this screen doesn't lose it)
            hub.startTeamWhenFree(ses, team, Team.KICKOFF, agent, model); // (the leader proposed it: it goes on with the task)
        });
    }

    /**
     * The team setup, from a team (or none). ask: then the chat's agent asks the user the rest; not for a team the
     * leader proposed, which it set up with the user already.
     */
    private void teamSetup(Team from, final boolean ask) {
        TeamUi.setup(this, ses, from, (team, agent, model) -> {
            if (ses.team != null) return; // (turned on meanwhile, by the leader)
            boolean busy = Team.working(hub, ses);
            if (!busy && !agent.equals(ses.backend)) hub.switchAgent(ses, agent); // the leader is this chat's agent
            if (!busy && !model.equals(ses.model == null ? "" : ses.model)) hub.setModel(ses, model);
            if (busy) hub.switchLater(ses, agent, model);
            sendTo.clear();
            sendTo.add(Team.LEADER);
            if (busy) { // (once its turn is over, with the leader picked here and its questions, as from the chat)
                hub.startTeamWhenFree(ses, team, ask ? Team.interview(team) : null, agent, model);
                return;
            }
            if (!ask) { // (the leader hears of it with its next turn: its brief says who is in it)
                hub.setTeam(ses, team, null);
                return;
            }
            sentAt = android.os.SystemClock.uptimeMillis();
            String err = hub.startTeam(ses, team);
            if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
        });
    }

    /**
     * The chat's team changed by the user, on the setup sheet with the team as it is: another structure keeps its
     * members, a member taken out is stopped and goes, the others keep their chats. The leader hears of it with its
     * next turn (its brief describes the team as it is then); one that works now gets it with its next phone step.
     */
    private void teamChange() {
        if (ses.team == null) return;
        final Team was = ses.team.copy(); // (as it was when the sheet opened: what the user changed is measured from it)
        TeamUi.setup(this, ses, was, new boolean[3], true, false, true, (team, agent, model) -> {
            if (ses.team == null) return; // (turned off meanwhile)
            // the leader may have changed the team while the sheet was open (added, removed, renamed): what the user
            // changed goes onto the team as it is now, not the sheet's copy over it
            Team out = ses.team.copy();
            java.util.List<String> gone = new java.util.ArrayList<>();
            if (!team.structure.equals(was.structure)) out.structure = team.structure;
            if (!team.workspace.equals(was.workspace)) out.workspace = team.workspace;
            if (!team.apps.equals(was.apps)) out.apps = team.apps;
            if (!team.handoff.equals(was.handoff)) out.handoff = team.handoff;
            if (!team.rules.equals(was.rules)) out.rules = team.rules;
            for (Team.Member m : was.members) { // taken out by the user
                Team.Member cur = team.byId(m.id) == null ? out.byId(m.id) : null;
                if (cur != null) {
                    out.members.remove(cur);
                    gone.add(cur.id);
                }
            }
            for (Team.Member m : team.members) {
                Team.Member old = was.byId(m.id), cur = out.byId(m.id);
                if (old == null) { // added by the user: an id after the team's own (the leader may have used the sheet's)
                    out.add(m.name, m.agent, m.model, m.goal);
                    continue;
                }
                if (cur == null) continue; // the leader removed it meanwhile
                if (!m.name.equals(old.name)) cur.name = m.name;
                if (!m.agent.equals(old.agent)) cur.agent = m.agent;
                if (!m.model.equals(old.model)) cur.model = m.model;
                if (!m.goal.equals(old.goal)) cur.goal = m.goal;
            }
            final Team team2 = out;
            boolean busy = Team.working(hub, ses);
            if (!busy && !agent.equals(ses.backend)) hub.switchAgent(ses, agent);
            if (!busy && !model.equals(ses.model == null ? "" : ses.model)) hub.setModel(ses, model);
            if (busy) hub.switchLater(ses, agent, model); // (the leader's agent and model: once the work is done)
            hub.setTeam(ses, team2, gone);
            hub.add(ses, Bubble.Kind.NOTE, getString(R.string.team_note_changed, getString(Team.structureName(team2.structure)), team2.names()));
            if (ses.running) synchronized (ses.notes) { // (the leader at work: told at its next phone step)
                ses.notes.add("[The user changed the team just now. " + Team.brief(team2, ses).trim() + "]");
            }
            hub.changed();
        });
    }

    /** One of the bar's marks, as tall as the bar (a finger's height to tap). */
    private LinearLayout.LayoutParams barItemParams() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT);
    }

    /** A tap on this mark of the bar opens that chat of the team (see openInTeam). */
    private void barOpens(View item, final Sessions.Session owner, final Sessions.Session to, String says) {
        item.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        item.setContentDescription(says);
        item.setBackgroundResource(ripple(this, true));
        item.setOnClickListener(v -> openInTeam(this, owner, ses, to));
    }

    /**
     * From one chat of a team to another (the bar's marks, the panel's cards), without a pile of screens: a member's
     * chat opens over the team's chat; from one member's to another's, the first closes; and back to the team's chat
     * is closing the member's, where the team's chat is under it (it is when the member's was opened from it).
     */
    static void openInTeam(android.app.Activity a, Sessions.Session owner, Sessions.Session here, Sessions.Session to) {
        if (to == here) return;
        boolean member = here != owner;
        // the team's chat is right under this member's: it was opened from there (kept in its intent, which outlives
        // the app being put away), or it is the screen under this one now
        boolean under = member && (owner.id.equals(a.getIntent().getStringExtra("over_chat")) || isUnder(a, owner.id));
        if (to == owner) {
            if (!under) a.startActivity(new android.content.Intent(a, ChatActivity.class).putExtra("id", owner.id));
            a.finish();
            return;
        }
        a.startActivity(new android.content.Intent(a, ChatActivity.class).putExtra("id", to.id)
                .putExtra("over_chat", !member || under ? owner.id : null));
        if (member) a.finish();
    }

    private static boolean isUnder(android.app.Activity a, String chat) {
        Screen u = a instanceof Screen ? ((Screen) a).under() : null;
        return u instanceof ChatActivity && ((ChatActivity) u).ses != null && chat.equals(((ChatActivity) u).ses.id);
    }

    /** The team panel: the team in its shape, live; from a member's own chat too (its team's). */
    private void openTeamPanel() {
        Sessions.Session owner = ses.parent.isEmpty() ? ses : ses.member.isEmpty() ? null : hub.sessions.find(ses.parent);
        if (owner == null || owner.team == null) return;
        teamSheet = TeamUi.view(this, hub, owner, ses, owner == ses ? this::teamOff : null, owner == ses ? this::teamChange : null);
    }

    private void teamOff() {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.team_off_title), 18));
        TextView info = text(this, getString(R.string.team_off_info), 14, TEXT2);
        info.setPaddingRelative(0, dp(this, 8), 0, dp(this, 16));
        c.addView(info);
        Button yes = button(this, getString(R.string.team_off_yes), true);
        c.addView(yes, full());
        final Dialog d = bottomSheet(this, protect(c));
        yes.setOnClickListener(v -> {
            d.dismiss();
            if (!Team.working(hub, ses)) hub.setTeam(ses, null, null);
        });
        d.show();
    }

    /** The team's strip over the chat and the boxes over the message box, as the team is now. */
    private void renderTeam() {
        if (teamStrip == null) return;
        // (a member's own chat shows its team's strip too, itself marked; a message there goes to it alone)
        final Sessions.Session owner = ses.parent.isEmpty() ? ses : ses.member.isEmpty() ? null : hub.sessions.find(ses.parent);
        final Team t = owner == null ? null : owner.team;
        final boolean memberChat = owner != null && owner != ses;
        teamBar.setVisibility(t == null ? View.GONE : View.VISIBLE);
        toChip.setVisibility(t == null || memberChat ? View.GONE : View.VISIBLE);
        if (t == null) {
            teamShown = sendToShown = "";
            if (teamSheet != null && teamSheet.showing()) teamSheet.refresh.run(); // (it closes: no team to show)
            return;
        }
        boolean waits = Team.waits(hub, owner);
        StringBuilder sig = new StringBuilder(t.structure).append(owner.running).append(waits).append(Theme.isDark(this));
        java.util.List<Sessions.Session> of = new java.util.ArrayList<>();
        for (Team.Member m : t.members) {
            Sessions.Session h = Team.session(hub, owner.id, m.id);
            of.add(h);
            // (what the bar shows: its word, not each step; the panel's own tick keeps its screens live)
            sig.append('|').append(m.id).append(m.name).append(m.color).append(h == null ? "" : TeamUi.state(this, h) + h.lastReply.length());
        }
        if (!sig.toString().equals(teamShown)) {
            teamShown = sig.toString();
            if (teamSheet != null && teamSheet.showing()) teamSheet.refresh.run(); // (the panel, while it is open)
            teamChips.removeAllViews();
            teamChips.addView(TeamUi.shape(this, t.structure, 30, 24));
            View gap = new View(this);
            teamChips.addView(gap, new LinearLayout.LayoutParams(dp(this, 6), 1));
            StringBuilder said = new StringBuilder();
            String word = getString(owner.running ? (waits ? R.string.team_waiting : R.string.helper_working) : R.string.team_ready);
            // a tap on one opens its own chat (the leader's: back to the team's chat); the shape and the arrow, and the
            // one whose chat this is, open the team panel
            View leadItem = TeamUi.barItem(this, Team.LEADER, getString(R.string.team_leader), Team.leaderColor(this), word, owner.running, owner == ses);
            if (memberChat) barOpens(leadItem, owner, owner, getString(R.string.team_back_to_team) + ", " + word);
            teamChips.addView(leadItem, barItemParams());
            said.append(getString(R.string.team_leader)).append(' ').append(word);
            for (int i = 0; i < t.members.size(); i++) {
                Team.Member m = t.members.get(i);
                Sessions.Session h = of.get(i);
                String st = TeamUi.state(this, h);
                // (its state in a word: a command is too long for the bar; the line under the header has it whole)
                View item = TeamUi.barItem(this, m.id, m.name, Team.color(this, m.color), st, h != null && h.running, h == ses);
                if (h != null && h != ses) barOpens(item, owner, h, getString(R.string.team_open_chat_of, m.name) + ", " + st);
                teamChips.addView(item, barItemParams());
                if (h == ses) // (a member's own chat: the bar scrolls to it, centred where it can be)
                    teamStrip.post(() -> teamStrip.scrollTo(Math.max(0, item.getLeft() - (teamStrip.getWidth() - item.getWidth()) / 2), 0));
                said.append(", ").append(m.name).append(' ').append(st);
            }
            // (a plain view sized to wrap takes all the height it is offered: the bar filled the chat; 1 px tall)
            teamChips.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            teamChips.setContentDescription(getString(R.string.team_bar_desc, getString(Team.structureName(t.structure)), said));
        }
        java.util.Set<String> ids = new java.util.HashSet<>();
        ids.add(Team.LEADER);
        for (Team.Member m : t.members) ids.add(m.id);
        // another team (or other members): the boxes start over at the leader alone, so an old tick can't land on a
        // new member with the same id
        if (System.identityHashCode(owner.team) != teamFor) {
            if (!t.members.isEmpty() && !idsOf(t).equals(teamIds)) {
                sendTo.clear();
                sendTo.add(Team.LEADER);
            }
            teamFor = System.identityHashCode(owner.team);
            teamIds = idsOf(t);
        }
        sendTo.retainAll(ids);
        if (sendTo.isEmpty()) sendTo.add(Team.LEADER);
        StringBuilder sig2 = new StringBuilder(sendTo.toString()).append(Theme.isDark(this));
        for (Team.Member m : t.members) sig2.append('|').append(m.id).append(m.name).append(m.color);
        if (sig2.toString().equals(sendToShown)) return;
        sendToShown = sig2.toString();
        TeamUi.paintTo(this, toChip, t, sendTo);
    }

    // ------------------------------------------------------ helpers

    private LinearLayout helpersBox;
    private String helpersShown = "";
    /** A helper's card in the Helpers box: the live picture of its screen (or its browser tab), its name and state. */
    private final class HelperCard implements Browser.Frames {
        final String chat;
        LinearLayout view;
        ImageView picture;
        View dot;
        TextView name, state;
        View empty;
        /** This chat's own card: the app on its screen, shown as its second line when it isn't working. */
        final String[] app = {""};
        String watching; // its tab in the background browser, while this card gets its frames
        boolean loading;
        /** Its hidden screen has no app on it: nothing to show from there. */
        boolean emptyScreen, screenSeen;
        int ticks;

        HelperCard(String chat) {
            this.chat = chat;
        }

        @Override
        public void onFrame(final android.graphics.Bitmap b, float w, float h) {
            runOnUiThread(() -> helperPicture(HelperCard.this, b));
        }
    }

    /**
     * A picture that fills its card from the top: a page's or a screen's start is where things are (a short page's
     * few lines sat in the part a centred crop cut off, and its card was white).
     */
    private static final class TopCrop extends ImageView {
        TopCrop(android.content.Context c) {
            super(c);
            setScaleType(ScaleType.MATRIX);
        }

        private void fit() {
            android.graphics.drawable.Drawable d = getDrawable();
            if (d == null || getWidth() == 0 || d.getIntrinsicWidth() <= 0 || d.getIntrinsicHeight() <= 0) return;
            float scale = Math.max(getWidth() / (float) d.getIntrinsicWidth(), getHeight() / (float) d.getIntrinsicHeight());
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setScale(scale, scale);
            m.postTranslate((getWidth() - d.getIntrinsicWidth() * scale) / 2f, 0);
            setImageMatrix(m);
        }

        @Override
        public void setImageBitmap(android.graphics.Bitmap b) {
            super.setImageBitmap(b);
            fit();
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            fit();
        }
    }

    private final java.util.Map<String, HelperCard> helperCards = new java.util.LinkedHashMap<>();
    private final Runnable helperTick = this::loadHelperPictures;

    // (the chat's own background screen sits in the row as the first card, "This chat"; a tap opens a sheet with its
    // bigger picture and Show on my screen, so the row stays as it is)

    /** Sub-agents that have shown a picture (a screen or a browser page), and their latest: those are cards. */
    private final java.util.Map<String, android.graphics.Bitmap> helperPictures = new java.util.HashMap<>();

    /** The sub-agents' cards, folded away by a tap on their title (helpersFolded) or while the keyboard is up. */
    private View helpersCards;
    private ImageView helpersChevron;
    private boolean helpersFolded, keyboardUp;

    private void foldHelpers() {
        if (helpersCards == null || helpersChevron == null) return;
        boolean folded = helpersFolded || keyboardUp;
        helpersCards.setVisibility(folded ? View.GONE : View.VISIBLE);
        helpersChevron.setImageResource(folded ? R.drawable.ms_expand_more : R.drawable.ms_expand_less);
    }

    private void renderHelpers() {
        if (helpersBox == null) return;
        // (a team's members and their screens are in the team bar's panel; a member's chat has the bar back to its team)
        java.util.List<Sessions.Session> l = ses.parent.isEmpty() ? Helpers.of(hub, ses.id) : new java.util.ArrayList<>();
        final Sessions.Session parent = ses.parent.isEmpty() || !ses.member.isEmpty() ? null : hub.sessions.find(ses.parent);
        boolean ownScreen = !l.isEmpty() && ses.background && Background.displayOf(ses.id) != android.view.Display.DEFAULT_DISPLAY;
        if (!ownScreen) ownApp = null;
        // this chat's own card only once an app is on its screen: a screen it opened and left empty is a black picture
        boolean own = ownScreen && ownApp != null;
        StringBuilder ids = new StringBuilder(parent == null ? "" : "p" + parent.label()).append(own ? "own|" : "");
        for (Sessions.Session h : l) ids.append(h.id).append('|');
        if (!ids.toString().equals(helpersShown)) { // other sub-agents: the box from scratch
            helpersShown = ids.toString();
            dropHelperCards();
            helpersBox.removeAllViews();
            helpersCards = null;
            helpersChevron = null;
            helpersBox.setVisibility(l.isEmpty() && parent == null ? View.GONE : View.VISIBLE);
            if (parent != null) {
                helpersBox.addView(helperRow(MUTED, getString(ses.member.isEmpty() ? R.string.helper_of : R.string.team_member_of, parent.label()), "", parent.id), full());
                return;
            }
            if (l.isEmpty()) return;
            helperPictures.keySet().retainAll(idsOf(l, own));
            // the title folds the cards away and back (issue #49); the keyboard folds them while it is up, so the
            // message box always has its room
            LinearLayout head = row(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(sectionLabel(this, getString(R.string.helpers_title)), weight1());
            helpersChevron = icon(this, R.drawable.ms_expand_less, MUTED, 18);
            head.addView(helpersChevron);
            head.setOnClickListener(v -> {
                helpersFolded = !helpersFolded;
                foldHelpers();
            });
            helpersBox.addView(head, full());
            // a card each from the start, side by side, three across, more scroll sideways: a sub-agent with nothing
            // to show yet has a placeholder, and its picture comes into the same card (nothing moves when it does)
            LinearLayout cards = row(this);
            int cardW = (getResources().getDisplayMetrics().widthPixels - dp(this, 48)) / 3;
            int picH = Math.round((cardW - dp(this, 8)) * 1.75f); // about a phone screen's shape
            if (own) cards.addView(helperCard(ses.id, getString(R.string.helper_this_chat), null, picH, true).view,
                    new LinearLayout.LayoutParams(cardW, LinearLayout.LayoutParams.WRAP_CONTENT));
            for (Sessions.Session h : l)
                cards.addView(helperCard(h.id, h.title, h, picH, false).view,
                        new LinearLayout.LayoutParams(cardW, LinearLayout.LayoutParams.WRAP_CONTENT));
            android.widget.HorizontalScrollView across = new android.widget.HorizontalScrollView(this);
            across.setHorizontalScrollBarEnabled(false);
            across.setOverScrollMode(View.OVER_SCROLL_NEVER);
            across.addView(cards);
            helpersBox.addView(across, full());
            helpersCards = across;
            foldHelpers();
        }
        for (Sessions.Session h : l) { // states change all the time: in place
            HelperCard c = helperCards.get(h.id);
            if (c == null) continue;
            boolean failed = "failed".equals(h.outcome), stopped = "stopped".equals(h.outcome);
            c.dot.setBackground(oval(h.running ? ACCENT : failed ? ERR : stopped ? MUTED : OK));
            // (a word, as the strip has: a command is too long for a card)
            c.state.setText(h.running ? getString(R.string.helper_working)
                    : getString(failed ? R.string.helper_failed : stopped ? R.string.helper_stopped : R.string.helper_done));
        }
        HelperCard mine = helperCards.get(ses.id);
        if (mine != null) {
            mine.dot.setBackground(oval(ses.running ? ACCENT : OK));
            mine.state.setText(ses.running && !ses.status.isEmpty() ? ses.status : mine.app[0]);
        }
        // one row for every screen: this chat's own panel is in its card's sheet
        if (backgroundPanel != null && mine != null) backgroundPanel.setVisibility(View.GONE);
        helpersBox.removeCallbacks(helperTick);
        if (resumed && !helperCards.isEmpty()) helpersBox.post(helperTick);
    }

    private java.util.Set<String> idsOf(java.util.List<Sessions.Session> l, boolean own) {
        java.util.Set<String> s = new java.util.HashSet<>();
        for (Sessions.Session h : l) s.add(h.id);
        if (own) s.add(ses.id);
        return s;
    }

    /** h: the sub-agent (its agent and model go under its name), or null for this chat's own card. */
    private HelperCard helperCard(final String chat, String title, Sessions.Session h, int picH, final boolean own) {
        HelperCard c = new HelperCard(chat);
        c.view = column(this);
        c.view.setBackgroundResource(ripple(this, false));
        c.view.setPaddingRelative(dp(this, 4), dp(this, 6), dp(this, 4), dp(this, 6));
        c.picture = new TopCrop(this);
        c.picture.setBackground(rounded(this, CARD2, 10));
        c.picture.setClipToOutline(true);
        // until its first picture: a quiet placeholder of the same size
        // (one with no phone screen that works with Linux tools: a terminal, its browser tab's picture if it opens one)
        c.empty = icon(this, h != null && !h.background && h.dev ? R.drawable.ms_terminal : R.drawable.ms_auto_awesome, OUTLINE, 28);
        FrameLayout frame = new FrameLayout(this);
        frame.addView(c.picture, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        frame.addView(c.empty, new FrameLayout.LayoutParams(dp(this, 28), dp(this, 28), Gravity.CENTER));
        if (helperPictures.get(chat) != null) {
            c.picture.setImageBitmap(helperPictures.get(chat));
            c.empty.setVisibility(View.GONE);
        }
        c.view.addView(frame, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, picH));
        LinearLayout nm = row(this);
        nm.setGravity(Gravity.CENTER_VERTICAL);
        nm.setPaddingRelative(0, dp(this, 6), 0, 0);
        c.dot = dot(this, MUTED, 8);
        nm.addView(c.dot);
        c.name = single(text(this, title, 13, TEXT));
        c.name.setPaddingRelative(dp(this, 6), 0, 0, 0);
        nm.addView(c.name, weight1());
        c.view.addView(nm, full());
        if (h != null) { // which agent it runs on (#75): the chat's own or another
            String model = h.model == null || h.model.isEmpty() ? "" : Models.label(h.backend, h.model);
            String who = Account.of(h.backend).name() + (model.isEmpty() ? "" : " · " + model);
            c.view.addView(single(text(this, who, 11, TEXT2)), full());
        }
        c.state = single(text(this, "", 11, MUTED));
        c.view.addView(c.state, full());
        c.view.setOnClickListener(v -> {
            if (!own) {
                startActivity(new android.content.Intent(this, ChatActivity.class).putExtra("id", chat).putExtra("over_chat", ses.id));
                return;
            }
            // this chat's own screen: a sheet with the bigger picture and Show on my screen
            LinearLayout box = column(this);
            box.addView(title(this, getString(R.string.helper_this_chat), 18));
            final BackgroundPanel big = new BackgroundPanel(this, ses);
            big.always();
            LinearLayout.LayoutParams bp = full();
            bp.topMargin = dp(this, 10);
            box.addView(big, bp);
            Dialog d = bottomSheet(this, box);
            d.setOnDismissListener(x -> big.setShown(false));
            big.setShown(true);
            d.show();
        });
        helperCards.put(chat, c);
        return c;
    }

    /** A sub-agent's picture arrived: into its card, in place of the placeholder. */
    private void helperPicture(HelperCard c, android.graphics.Bitmap b) {
        if (b == null || helperCards.get(c.chat) != c) return;
        helperPictures.put(c.chat, b);
        c.picture.setImageBitmap(b);
        c.empty.setVisibility(View.GONE);
    }

    /** The app on this chat's own hidden screen (its card shows only then), or null; ownAsked: being looked up. */
    private String ownApp;
    private boolean ownAsked;

    /** Each sub-agent's screen as it is now: its hidden screen's picture every second, or its browser tab's frames. */
    private void loadHelperPictures() {
        helpersBox.removeCallbacks(helperTick);
        if (!resumed || helperCards.isEmpty()) return;
        boolean any = false;
        if (ownApp == null && !ownAsked && ses.background && Background.displayOf(ses.id) != android.view.Display.DEFAULT_DISPLAY) {
            ownAsked = true;
            any = true;
            new Thread(() -> {
                BuddyService svc = BuddyService.get();
                final String pkg = svc == null ? null : Background.appOn(svc, ses.id);
                runOnUiThread(() -> {
                    ownAsked = false;
                    if (pkg != null && ownApp == null) {
                        ownApp = pkg;
                        renderHelpers(); // now with this chat's card
                    }
                });
            }).start();
        }
        for (final HelperCard c : new java.util.ArrayList<>(helperCards.values())) {
            Sessions.Session h = hub.sessions.find(c.chat);
            // its hidden screen, when an app is on it; a screen it opened and left empty (seen so last time) is looked
            // at again only now and then, and its page in the background browser shows meanwhile
            boolean screen = Background.displayOf(c.chat) != android.view.Display.DEFAULT_DISPLAY
                    && !(c.emptyScreen && c.ticks++ % 5 != 0);
            String tab = Browser.key(c.chat);
            // (until its screen has been looked at once, its page shows too: no second's wait for that answer)
            boolean browsing = (!screen || c.emptyScreen || !c.screenSeen) && Browser.running() && Browser.hasTab(tab);
            if (browsing && c.watching == null) {
                c.watching = tab;
                Browser.watch(this, tab, c);
            } else if (!browsing && c.watching != null) {
                Browser.unwatch(c.watching, c);
                c.watching = null;
            }
            any |= screen || browsing || (h != null && h.running);
            if (!screen || c.loading) continue;
            c.loading = true;
            final int width = dp(this, 110) * 2;
            new Thread(() -> {
                BuddyService svc = BuddyService.get();
                // which app is there is asked through the accessibility service the agents read screens with: only
                // until the card has a picture, and for this chat's own card (it names the app), not every second
                final boolean ask = c.chat.equals(ses.id) || !helperPictures.containsKey(c.chat);
                final String pkg = !ask ? "" : svc == null ? null : Background.appOn(svc, c.chat);
                byte[] jpg = pkg == null ? null : Background.frame(getApplicationContext(), c.chat, width, 60);
                final android.graphics.Bitmap b = jpg == null ? null : android.graphics.BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
                String app = null; // this chat's own card says the app on its screen
                try {
                    if (pkg != null && !pkg.isEmpty() && c.chat.equals(ses.id)) app = String.valueOf(getPackageManager().getApplicationLabel(
                            getPackageManager().getApplicationInfo(pkg, 0)));
                } catch (Exception ignored) {
                }
                final String label = app;
                runOnUiThread(() -> {
                    c.loading = false;
                    c.emptyScreen = pkg == null;
                    c.screenSeen = true;
                    if (label != null) c.app[0] = label;
                    helperPicture(c, b);
                });
            }).start();
        }
        // all done and their screens gone: the last pictures stay. While a working sub-agent's card still shows its
        // placeholder, look more often, so its first picture comes as soon as there is one
        boolean waiting = false;
        for (HelperCard c : helperCards.values()) {
            Sessions.Session h = hub.sessions.find(c.chat);
            waiting |= h != null && h.running && !helperPictures.containsKey(c.chat);
        }
        if (any) helpersBox.postDelayed(helperTick, waiting ? 300 : 1000);
    }

    private void dropHelperCards() {
        if (helpersBox != null) helpersBox.removeCallbacks(helperTick);
        for (HelperCard c : helperCards.values()) if (c.watching != null) Browser.unwatch(c.watching, c);
        helperCards.clear();
    }

    private LinearLayout helperRow(int color, String name, String state, final String chat) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 2), dp(this, 9), dp(this, 2), dp(this, 9));
        r.setBackgroundResource(ripple(this, false));
        r.addView(dot(this, color, 9));
        TextView n = single(text(this, name, 14, TEXT));
        n.setPaddingRelative(dp(this, 10), 0, dp(this, 8), 0);
        r.addView(n, weight1());
        if (!state.isEmpty()) {
            TextView s = single(text(this, state, 12, MUTED));
            s.setMaxWidth(dp(this, 170));
            r.addView(s);
        }
        r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 18));
        r.setOnClickListener(v -> startActivity(new android.content.Intent(this, ChatActivity.class).putExtra("id", chat)));
        return r;
    }

    // ------------------------------------------------------ background mode, from the chat

    private LinearLayout bgChip;
    private LinearLayout approvals;

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // with a sheet or dialog over the chat, a card drawn in it would sit unseen: one that comes now shows in the
        // bubble's panel. A card already waiting stays put: the user has seen it, and finds it when the sheet closes
        if (ses == null) return;
        hub.setOnScreen(ses, hasFocus && resumed);
    }

    /**
     * The three ways this chat can ask before its agent's actions (see Session.approvals): three cards side by side,
     * and under them what the picked one lets go ahead and what still asks, as tags (the three paragraphs that stood
     * here were long and alike). Picking a card sets it at once; the sheet stays to show what changed.
     */
    private void approvalsSheet() {
        if (!hub.approvalsEditable(ses)) return;
        LinearLayout c = protect(column(this));
        c.addView(title(this, getString(R.string.chat_approvals), 20));
        TextView info = text(this, getString(R.string.chat_approvals_short), 13, MUTED);
        info.setPaddingRelative(0, dp(this, 4), 0, dp(this, 14));
        c.addView(info);
        final LinearLayout cards = row(this);
        final LinearLayout details = column(this);
        details.setBackground(rounded(this, CARD2, 18));
        details.setPaddingRelative(dp(this, 14), dp(this, 14), dp(this, 14), dp(this, 14));
        final Runnable[] paintModes = new Runnable[1];
        paintModes[0] = () -> {
            cards.removeAllViews();
            String[][] modes = {{"", null}, {"routine", null}, {"strict", null}};
            int[] icons = {R.drawable.ms_shield_person, R.drawable.bd_bolt, R.drawable.ms_lock};
            for (int i = 0; i < 3; i++) {
                final String id = modes[i][0];
                boolean on = id.equals(ses.approvals);
                LinearLayout card = column(this);
                card.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
                card.setMinimumHeight(dp(this, 92));
                card.setBackground(on ? outlined(this, ACCENT_SOFT, 16, ACCENT, 2) : outlined(this, CARD2, 16, LINE, 1));
                card.setForeground(getDrawable(ripple(this, false)));
                FrameLayout dot = new FrameLayout(this);
                dot.setBackground(oval(on ? ACCENT : Theme.blend(TEXT, CARD2, 0.12f)));
                dot.addView(icon(this, icons[i], on ? 0xFFFFFFFF : TEXT2, 19),
                        new FrameLayout.LayoutParams(dp(this, 19), dp(this, 19), Gravity.CENTER));
                card.addView(dot, new LinearLayout.LayoutParams(dp(this, 34), dp(this, 34)));
                TextView name = text(this, approvalsName(this, id), 13, TEXT);
                name.setTypeface(sans(this, 600));
                name.setPaddingRelative(0, dp(this, 10), 0, 0);
                card.addView(name);
                card.setSelected(on);
                card.setContentDescription(approvalsName(this, id));
                card.setOnClickListener(v -> {
                    if (id.equals(ses.approvals)) return;
                    hub.setApprovals(ses, id);
                    refresh();
                    paintModes[0].run();
                });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
                if (i > 0) cp.setMarginStart(dp(this, 8));
                cards.addView(card, cp);
            }
            details.removeAllViews();
            String perms = getString(R.string.perms_title), trust = getString(R.string.perms_mode_trust);
            String sum;
            String[] goes, asks;
            if ("routine".equals(ses.approvals)) {
                sum = getString(R.string.chat_approvals_routine_sum);
                goes = getResources().getStringArray(R.array.chat_approvals_routine_goes);
                asks = getResources().getStringArray(R.array.chat_approvals_routine_asks);
            } else if ("strict".equals(ses.approvals)) {
                sum = getString(R.string.chat_approvals_strict_sum, trust);
                goes = new String[]{getString(R.string.chat_approvals_strict_goes)};
                asks = getResources().getStringArray(R.array.chat_approvals_strict_asks);
            } else {
                sum = getString(R.string.chat_approvals_ask_sum, perms);
                goes = new String[]{getString(R.string.chat_approvals_ask_trust, trust)};
                asks = new String[]{getString(R.string.chat_approvals_ask_hard, getString(R.string.perms_mode_hard)),
                        getString(R.string.chat_approvals_ask_smart, getString(R.string.perms_mode_smart))};
            }
            details.addView(text(this, sum, 14, TEXT));
            details.addView(tagGroup(R.drawable.ms_check, OK, getString(R.string.chat_approvals_goes), goes));
            details.addView(tagGroup(R.drawable.ms_error, EngineUi.AMBER, getString(R.string.chat_approvals_asks), asks));
        };
        paintModes[0].run();
        c.addView(cards, full());
        LinearLayout.LayoutParams dp0 = full();
        dp0.topMargin = dp(this, 12);
        c.addView(details, dp0);
        final Dialog[] d = new Dialog[1];
        // the apps this chat's agent has acted in, each with its setting in App permissions, changed right here
        java.util.List<String> used;
        synchronized (ses.apps) {
            used = new java.util.ArrayList<>(ses.apps);
        }
        if (!used.isEmpty()) {
            LinearLayout ah = row(this);
            ah.setGravity(Gravity.CENTER_VERTICAL);
            ah.setPaddingRelative(0, dp(this, 18), 0, dp(this, 8));
            TextView al = title(this, getString(R.string.chat_approvals_apps), 15);
            ah.addView(al, weight1());
            ah.addView(single(text(this, getString(R.string.chat_approvals_apps_short), 12, MUTED)));
            c.addView(ah, full());
            android.content.pm.PackageManager pm = getPackageManager();
            for (String pkg : used) {
                String name;
                android.graphics.drawable.Drawable pic = null;
                try {
                    android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                    name = String.valueOf(pm.getApplicationLabel(ai));
                    pic = pm.getApplicationIcon(ai);
                } catch (android.content.pm.PackageManager.NameNotFoundException gone) {
                    continue; // uninstalled since
                }
                LinearLayout r = row(this);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setBackground(rounded(this, CARD2, 16));
                r.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 10), dp(this, 10));
                ImageView iv = new ImageView(this);
                iv.setImageDrawable(pic);
                r.addView(iv, new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36)));
                TextView n = single(title(this, name, 15));
                n.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
                r.addView(n, weight1());
                // the app's mode is set right here (it's the app's setting in App permissions, for every chat)
                final FrameLayout holder = new FrameLayout(this);
                final Runnable[] paint = new Runnable[1];
                final String label = name;
                paint[0] = () -> {
                    holder.removeAllViews();
                    holder.addView(compact(this, AppPermissionsActivity.modes(this), Guard.mode(this, pkg, label), m -> {
                        Prefs.setAppSafety(this, pkg, m);
                        paint[0].run();
                    }));
                };
                paint[0].run();
                r.addView(holder);
                LinearLayout.LayoutParams rp = full();
                rp.bottomMargin = dp(this, 8);
                c.addView(r, rp);
            }
        }
        d[0] = bottomSheet(this, c);
        d[0].show();
    }
    /** An icon and a heading in one colour, then tags in a soft tint of it (the Approvals sheet's two groups). */
    private LinearLayout tagGroup(int iconRes, int color, String heading, String[] tags) {
        LinearLayout g = column(this);
        g.setPaddingRelative(0, dp(this, 12), 0, 0);
        LinearLayout h = row(this);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.addView(icon(this, iconRes, color, 15));
        TextView ht = text(this, heading, 12, color);
        ht.setTypeface(sans(this, 600));
        ht.setPaddingRelative(dp(this, 6), 0, 0, 0);
        h.addView(ht);
        g.addView(h, full());
        Flow f = new Flow(this, 6);
        f.setPaddingRelative(0, dp(this, 7), 0, 0);
        for (String t : tags) {
            TextView tv = text(this, t, 13, Theme.blend(color, TEXT, 0.45f));
            tv.setTextSize(12.5f);
            tv.setBackground(rounded(this, Theme.withAlpha(color, 0x2E), 10));
            tv.setPaddingRelative(dp(this, 10), dp(this, 4), dp(this, 10), dp(this, 4));
            f.addView(tv);
        }
        g.addView(f, full());
        return g;
    }

    /** -1 not asked yet, 0 not set up, 1 paired but its helper isn't running, 2 connected. */
    private volatile int bgState = -1;
    private long bgCheckedAt;
    private Runnable bgSheetUpdate;
    private boolean bgConnectOnOpen;

    /** Asks the helper (off the main thread) and repaints the chip; at most every 4 s unless now. */
    private void checkBackground(boolean now) {
        long t = android.os.SystemClock.elapsedRealtime();
        if (!now && t - bgCheckedAt < 4000) return;
        bgCheckedAt = t;
        new Thread(() -> {
            int st = !Background.setUp(this) ? 0 : Background.alive(this) ? 2 : 1;
            runOnUiThread(() -> {
                bgState = st;
                paintBackgroundChip();
                if (bgSheetUpdate != null) bgSheetUpdate.run();
            });
        }).start();
    }

    private int backgroundColor() {
        return bgState == 2 ? OK : bgState == 1 ? ERR : MUTED;
    }

    private String backgroundStatus() {
        return getString(bgState == 2 ? R.string.chat_bg_connected : bgState == 1 ? R.string.chat_bg_disconnected
                : bgState == 0 ? R.string.chat_bg_not_set_up : R.string.chat_bg_checking);
    }

    private void paintBackgroundChip() {
        if (bgChip == null) return;
        boolean on = ses.background && bgState != 0;
        bgChip.getChildAt(0).setBackground(oval(backgroundColor()));
        ((ImageView) bgChip.getChildAt(1)).setImageTintList(ColorStateList.valueOf(on ? ACCENT_TEXT : MUTED));
        bgChip.setBackground(rounded(this, on ? ACCENT_SOFT : CARD, 14));
        bgChip.setContentDescription(getString(R.string.background_title) + ": " + backgroundStatus());
    }

    /** Background mode from the chat: its state, this chat's switch, and Connect / Set up / Pair again. */
    private void backgroundSheet() {
        LinearLayout c = protect(column(this));
        c.addView(title(this, getString(R.string.background_title), 18));
        LinearLayout st = row(this);
        st.setGravity(Gravity.CENTER_VERTICAL);
        st.setPaddingRelative(0, dp(this, 12), 0, 0);
        final View d = dot(this, MUTED, 10);
        st.addView(d);
        final TextView status = text(this, "", 15, TEXT);
        status.setPaddingRelative(dp(this, 10), 0, 0, 0);
        st.addView(status, weight1());
        c.addView(st, full());
        final TextView info = text(this, "", 13, MUTED);
        info.setPaddingRelative(0, dp(this, 6), 0, 0);
        c.addView(info, full());
        final LinearLayout sw = switchRow(this, getString(R.string.chat_background), getString(R.string.chat_background_info),
                ses.background, on -> hub.setBackground(ses, on));
        sw.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 4));
        c.addView(sw, full());
        final Button act = button(this, "", true);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 48));
        ap.topMargin = dp(this, 14);
        c.addView(act, ap);
        final Button pair = button(this, getString(R.string.chat_bg_pair_again), false);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 48));
        pp.topMargin = dp(this, 8);
        pair.setVisibility(View.GONE);
        c.addView(pair, pp);
        final Button more = button(this, getString(R.string.chat_bg_more), false);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 48));
        mp.topMargin = dp(this, 8);
        c.addView(more, mp);
        final Dialog sheet = bottomSheet(this, c);
        final boolean[] busy = {false};
        final String[] failed = {null};
        bgSheetUpdate = () -> {
            d.setBackground(oval(backgroundColor()));
            Background.Step step = Background.step();
            status.setText(!busy[0] ? backgroundStatus() : getString(step == Background.Step.INSTALLING ? R.string.background_installing
                    : step == Background.Step.WAITING ? R.string.background_waiting
                    : step == Background.Step.PAIRING ? R.string.background_pairing : R.string.background_starting));
            if (failed[0] != null && bgState != 2) {
                info.setText(getString(R.string.background_failed, failed[0]));
                info.setTextColor(ERR);
            } else {
                info.setText(bgState == 2 ? getString(R.string.chat_bg_connected_info)
                        : bgState == 1 ? getString(R.string.background_asleep)
                        : bgState == 0 ? getString(R.string.chat_bg_setup_info) : "");
                info.setTextColor(MUTED);
            }
            sw.setVisibility(bgState > 0 ? View.VISIBLE : View.GONE);
            act.setText(bgState == 0 ? R.string.background_setup : R.string.background_start_now);
            act.setVisibility(bgState == 0 || bgState == 1 ? View.VISIBLE : View.GONE);
            if (busy[0]) pair.setVisibility(View.GONE);
            act.setEnabled(!busy[0]);
            if (bgConnectOnOpen && bgState >= 0 && !busy[0]) { // opened from the bubble's dot: one tap connects
                bgConnectOnOpen = false;
                if (bgState == 1) act.performClick();
            }
        };
        final Runnable toChat = () -> { // Buddy walked Settings for it: back to this chat, not to a settings screen
            BuddyService svc = BuddyService.get();
            if (svc != null && !hasWindowFocus()) svc.runOnMain(() -> svc.startActivity(
                    new android.content.Intent(svc, ChatActivity.class).putExtra("id", ses.id)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                    | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                    | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)));
        };
        Runnable setUp = () -> { // set up or pair again from here: the sheet says the step, and the chat comes back at the end
            BuddyService svc = BuddyService.get();
            if (svc == null) {
                Toast.makeText(this, R.string.background_needs_service, Toast.LENGTH_LONG).show();
                return;
            }
            busy[0] = true;
            failed[0] = null;
            pair.setVisibility(View.GONE);
            Background.listen(() -> runOnUiThread(() -> {
                Background.Step s = Background.step();
                if (isDestroyed()) { // the chat was closed meanwhile: the set-up goes on by itself
                    Background.listen(null);
                    return;
                }
                if (s == Background.Step.READY || s == Background.Step.FAILED || s == Background.Step.IDLE) {
                    Background.listen(null);
                    busy[0] = false;
                    failed[0] = s == Background.Step.FAILED ? Background.detail() : null;
                    if (s == Background.Step.FAILED) pair.setVisibility(View.VISIBLE);
                    toChat.run();
                    checkBackground(true);
                }
                if (bgSheetUpdate != null) bgSheetUpdate.run();
            }));
            Background.beginSetup(svc);
            if (bgSheetUpdate != null) bgSheetUpdate.run();
        };
        act.setOnClickListener(v -> {
            if (bgState == 0) {
                setUp.run();
                return;
            }
            busy[0] = true;
            failed[0] = null;
            pair.setVisibility(View.GONE);
            if (bgSheetUpdate != null) bgSheetUpdate.run();
            new Thread(() -> {
                final String why = Background.start(this, true);
                toChat.run();
                runOnUiThread(() -> {
                    busy[0] = false;
                    failed[0] = why;
                    // the pairing is gone (Wireless debugging forgot Buddy): pairing again is one tap from here
                    pair.setVisibility(why != null && why.contains("paired") ? View.VISIBLE : View.GONE);
                    if (bgSheetUpdate != null) bgSheetUpdate.run(); // the sheet may be gone (swiped down, chat reopened)
                    checkBackground(true);
                });
            }).start();
        });
        pair.setOnClickListener(v -> setUp.run());
        more.setOnClickListener(v -> {
            sheet.dismiss();
            startActivity(new android.content.Intent(this, BackgroundActivity.class));
        });
        sheet.setOnDismissListener(x -> bgSheetUpdate = null);
        if (bgSheetUpdate != null) bgSheetUpdate.run();
        sheet.show();
        checkBackground(true);
    }

    /**
     * The Linux tools chip: turning them on first says what the agent can then do and what could go wrong; turning
     * them off is immediate. Either way the chat's next message gets the change (a running one goes on as it began).
     */
    private void switchLinuxTools() {
        if (ses.dev) {
            hub.setDev(ses, false);
            return;
        }
        LinearLayout c = protect(column(this)); // only the user turns them on, as with the chip
        c.addView(title(this, getString(R.string.chat_linux_tools_title), 18));
        TextView what = text(this, getString(R.string.chat_linux_tools_what), 14, MUTED);
        what.setPaddingRelative(0, dp(this, 8), 0, 0);
        c.addView(what);
        TextView when = text(this, getString(R.string.chat_linux_tools_when), 14, MUTED);
        when.setPaddingRelative(0, dp(this, 8), 0, dp(this, 14));
        c.addView(when);
        c.addView(warning(this, getString(R.string.chat_linux_tools_risk)), full());
        LinearLayout btns = row(this);
        btns.setPaddingRelative(0, dp(this, 18), 0, 0);
        Button no = button(this, getString(android.R.string.cancel), false);
        Button yes = button(this, getString(R.string.chat_linux_tools_turn_on), true);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(this, 48), 1);
        btns.addView(no, bp);
        LinearLayout.LayoutParams yp = new LinearLayout.LayoutParams(0, dp(this, 48), 1);
        yp.setMarginStart(dp(this, 10));
        btns.addView(yes, yp);
        c.addView(btns, full());
        Dialog d = bottomSheet(this, c);
        no.setOnClickListener(v -> d.dismiss());
        yes.setOnClickListener(v -> {
            d.dismiss();
            hub.setDev(ses, true);
        });
        d.show();
    }

    /**
     * Which voice reads replies aloud: the phone's (Android's TTS engine: Marmalade, Google, Samsung…), ChatGPT's or
     * ElevenLabs'. A tap on the speaker still turns reading on and off; this is its long-press.
     */
    private void voiceOutputSheet() {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.setup_voice_output), 18));
        final Dialog[] sheet = new Dialog[1];
        java.util.Set<String> noVoice = new java.util.HashSet<>();
        if (!SetupState.planSignedIn(this, "codex")) noVoice.add("chatgpt");
        if (!ElevenLabs.signedIn(this)) noVoice.add("elevenlabs");
        String speech = Prefs.speechEngine(this);
        LinearLayout pick = segmented(this, new String[][]{{"phone", getString(R.string.setup_voice_phone)},
                        {"chatgpt", "ChatGPT"}, {"elevenlabs", "ElevenLabs"}},
                speech, false, v -> {
                    Prefs.setSpeechEngine(this, v);
                    Voice.stopSpeaking();
                    if (sheet[0] != null) sheet[0].dismiss();
                    if ("phone".equals(v)) Voice.speak(this, getString(R.string.setup_voice_sample));
                    refresh();
                }, noVoice, v -> { // a cloud voice not signed in: its setup is where it is signed in
                    if (sheet[0] != null) sheet[0].dismiss();
                    startActivity(new android.content.Intent(this, SetupActivity.class)
                            .putExtra("page", "chatgpt".equals(v) ? "agents" : "voice"));
                });
        LinearLayout.LayoutParams pickParams = full();
        pickParams.topMargin = dp(this, 8);
        c.addView(pick, pickParams);
        LinearLayout.LayoutParams noteParams = full();
        noteParams.topMargin = dp(this, 8);
        c.addView(text(this, getString("chatgpt".equals(speech) ? R.string.setup_voice_output_chatgpt
                : "elevenlabs".equals(speech) ? R.string.setup_voice_output_elevenlabs
                : R.string.setup_voice_output_phone), 13, MUTED), noteParams);
        if ("phone".equals(speech)) { // which installed engine, and where to change it
            String pkg = Voice.wantedEngine(this); // (drops a pin whose engine is gone)
            String pinned = Prefs.ttsEngine(this);
            String name = pkg == null || pkg.isEmpty() ? getString(R.string.setup_tts_system_default)
                    : (pinned.isEmpty() ? getString(R.string.setup_tts_system_default) + " · " + Voice.engineLabel(this, pkg)
                    : Voice.engineLabel(this, pkg));
            TextView engine = text(this, getString(R.string.setup_tts_engine) + ": " + name, 13, MUTED);
            engine.setPaddingRelative(dp(this, 4), dp(this, 10), dp(this, 4), dp(this, 10));
            engine.setBackgroundResource(ripple(this, false));
            engine.setOnClickListener(v -> {
                if (sheet[0] != null) sheet[0].dismiss();
                startActivity(new android.content.Intent(this, SetupActivity.class).putExtra("page", "voice"));
            });
            LinearLayout.LayoutParams engineParams = full();
            engineParams.topMargin = dp(this, 8);
            c.addView(engine, engineParams);
        }
        sheet[0] = bottomSheet(this, c);
        sheet[0].show();
    }

    /**
     * Chat options: long-task mode (the screen stays on while the chat works, and a notification says how it ended) and
     * "Allowed without asking", apps whose routine approvals go ahead on their own until the chat's run ends.
     */
    private void chatOptions() {
        LinearLayout c = protect(column(this)); // only the user changes these, as with the Linux tools chip
        LinearLayout head = row(this);
        head.addView(title(this, getString(R.string.chat_options), 18), weight1());
        head.addView(text(this, getString(R.string.chat_only_this), 12, MUTED));
        c.addView(head, full());
        final Dialog[] sheet = new Dialog[1];
        // grouped by what they are about, each row with an icon and one line (they were a wall of paragraphs)
        final int work = ACCENT_TEXT, may = OK, model = EngineUi.AMBER, chat = DARK ? 0xFFB9A8F0 : 0xFF6A52C8;
        LinearLayout gWork = sheetGroup(this, c, getString(R.string.chat_group_working));
        LinearLayout gMay = sheetGroup(this, c, getString(R.string.chat_group_may));
        TextView allowedLabel = text(this, getString(R.string.chat_allowed), 12, MUTED);
        allowedLabel.setTypeface(sans(this, 600));
        allowedLabel.setPaddingRelative(dp(this, 4), dp(this, 16), dp(this, 4), dp(this, 8));
        c.addView(allowedLabel, full());
        LinearLayout allowedBox = column(this);
        allowedBox.setBackground(rounded(this, BG, 18));
        allowedBox.setPaddingRelative(dp(this, 14), dp(this, 14), dp(this, 14), dp(this, 14));
        c.addView(allowedBox, full());
        LinearLayout gModel = sheetGroup(this, c, getString(R.string.chat_group_model));
        LinearLayout gChat = sheetGroup(this, c, getString(R.string.chat_group_chat));

        // (a background chat on a phone whose hidden screen sleeps with its own: there the screen is held locked too)
        addToGroup(this, gWork, iconSwitchRow(this, R.drawable.ms_smartphone, work, getString(R.string.chat_keep_awake),
                getString(ses.background && Prefs.backgroundSharedPower(this) ? R.string.chat_keep_awake_bg_info : R.string.chat_keep_awake_short),
                ses.awake, on -> hub.setAwake(ses, on)), 62);
        {
            boolean ready = Background.setUp(this);
            addToGroup(this, gWork, iconSwitchRow(this, R.drawable.ms_layers, work, getString(R.string.chat_background),
                    getString(R.string.chat_background_short), ready && ses.background, on -> {
                        if (ready) {
                            hub.setBackground(ses, on);
                            return;
                        }
                        if (sheet[0] != null) sheet[0].dismiss(); // not set up yet: its sheet, with Set up
                        backgroundSheet();
                    }), 62);
        }
        // Linux tools here too, by name (beside the agent's name its chip is an icon only)
        if (ses.parent.isEmpty()) {
            addToGroup(this, gMay, iconSwitchRow(this, R.drawable.ms_terminal, may, getString(R.string.chat_linux_tools),
                    getString(R.string.chat_linux_tools_info), ses.dev, on -> {
                        if (on == ses.dev) return;
                        if (!on) {
                            hub.setDev(ses, false);
                            return;
                        }
                        if (sheet[0] != null) sheet[0].dismiss(); // turning them on first says what that allows
                        switchLinuxTools();
                    }), 62);
        }
        // phone commands: whether this chat's ask first (issue #101), where it can run them at all
        if (ses.parent.isEmpty() && ses.dev && Prefs.phoneShell(this) && Background.setUp(this)) {
            boolean ask = "ask".equals(ses.shellAsk) || (!"never".equals(ses.shellAsk) && Prefs.phoneShellAsk(this));
            addToGroup(this, gMay, iconSwitchRow(this, R.drawable.ms_shield_person, may, getString(R.string.background_shell_ask),
                    getString(R.string.chat_shell_ask_short), ask, on -> hub.setShellAsk(ses, on)), 62);
        }
        // which phone tools this chat's agent gets (ToolsActivity); the rest follow Settings. A sub-agent goes by its
        // chat's, so it has no row of its own
        if (ses.parent.isEmpty()) {
            int toolsOn = 0, tools = 0;
            for (String[] g : ToolSwitch.GROUPS) {
                for (int i = 1; i < g.length; i++) {
                    tools++;
                    if (ToolSwitch.on(this, g[i], ses)) toolsOn++;
                }
            }
            LinearLayout tr = row(this);
            tr.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 12));
            tr.setBackgroundResource(ripple(this, false));
            tr.addView(tintTile(this, R.drawable.ms_build_circle, may));
            LinearLayout tt = column(this);
            LinearLayout th = row(this);
            th.addView(title(this, getString(R.string.tools_title), 15), weight1());
            th.addView(text(this, getString(R.string.tools_row, toolsOn, tools)
                    + (ses.tools.isEmpty() ? "" : " · " + getString(R.string.tools_chat_own)), 12, MUTED));
            tt.addView(th, full());
            EngineUi.SegBar tb = new EngineUi.SegBar(this); // how many of them are on
            float part = tools == 0 ? 0 : (float) toolsOn / tools;
            tb.set(new float[]{part, 1 - part}, new int[]{may, CARD2});
            LinearLayout.LayoutParams tbp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 6));
            tbp.topMargin = dp(this, 7);
            tbp.setMarginEnd(dp(this, 10));
            tt.addView(tb, tbp);
            tr.addView(tt, weight1());
            tr.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            tr.setOnClickListener(v -> {
                if (sheet[0] != null) sheet[0].dismiss();
                startActivity(new android.content.Intent(this, ToolsActivity.class).putExtra(ToolsActivity.EXTRA_CHAT, ses.id));
            });
            addToGroup(this, gMay, tr, 62);
        }
        if ("opencode".equals(ses.backend)) { // lite mode, for small models (on by itself for a model on this phone)
            LinearLayout lt = iconSwitchRow(this, R.drawable.ms_speed, model, getString(R.string.chat_lite),
                    getString(Lite.fixed(ses) ? R.string.chat_lite_short_fixed : R.string.chat_lite_short) + (ses.lite == null && onPhoneChat() ? " " + getString(R.string.chat_lite_auto) : ""),
                    Lite.on(ses), on -> hub.setLite(ses, on));
            addToGroup(this, gModel, lt, 62);
        }
        if (ses.parent.isEmpty()) { // a team: this chat's agent leads other agents (see Team); turning it on asks how
            final Team team = ses.team;
            String about = team == null ? getString(R.string.chat_team_info) : getString(Team.structureName(team.structure)) + " · "
                    + getResources().getQuantityString(R.plurals.team_members, team.members.size() + 1, team.members.size() + 1);
            addToGroup(this, gChat, iconSwitchRow(this, R.drawable.ms_forum, chat, getString(R.string.chat_team), about, team != null, on -> {
                if (on == (ses.team != null)) return;
                if (sheet[0] != null) sheet[0].dismiss();
                if (Team.working(hub, ses)) {
                    Toast.makeText(this, R.string.team_busy, Toast.LENGTH_LONG).show();
                    return;
                }
                if (on) teamSetup();
                else teamOff();
            }), 62);
            if (team != null) { // the team as it is, on the setup sheet, to change it
                LinearLayout chg = row(this);
                chg.setGravity(Gravity.CENTER_VERTICAL);
                chg.setPaddingRelative(dp(this, 62), dp(this, 10), dp(this, 14), dp(this, 10));
                chg.setBackgroundResource(ripple(this, false));
                TextView cl = text(this, getString(R.string.team_change_options), 15, TEXT);
                chg.addView(cl, weight1());
                chg.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 20));
                chg.setOnClickListener(v -> {
                    if (sheet[0] != null) sheet[0].dismiss();
                    teamChange();
                });
                addToGroup(this, gChat, chg, 62);
            }
        }
        addToGroup(this, gChat, iconSwitchRow(this, R.drawable.bd_incognito, chat, getString(R.string.chat_incognito),
                getString(R.string.chat_incognito_info), ses.incognito, on -> hub.setIncognito(ses, on)), 62);
        if (ses.parent.isEmpty() && Linux.installed(this) && (linuxFiles() || LinuxFiles.dir(this, ses.id).isDirectory())) {
            LinearLayout files = column(this); // (its rows keep their own look, set in from the group's sides)
            files.setPaddingRelative(dp(this, 10), 0, dp(this, 10), 0);
            linuxFilesRows(files, sheet);
            addToGroup(this, gChat, files, 62);
        }
        // the schedule: what's set and when it next runs, or a row to set one
        String schedTitle = ses.schedule == null ? getString(R.string.schedule_set) : ses.schedule.summary(this);
        String schedSub = ses.schedule == null ? getString(R.string.schedule_set_info)
                : ses.schedule.timed ? getString(R.string.schedule_next, Schedules.when(this, ses.schedule.next(System.currentTimeMillis())))
                : getString(R.string.schedule_events_today, Events.runsToday(this, ses.id), ses.schedule.cap);
        LinearLayout sr = iconLinkRow(this, R.drawable.ms_schedule, ses.schedule != null ? ACCENT_TEXT : chat, schedTitle, schedSub);
        sr.setOnClickListener(v -> {
            sheet[0].dismiss();
            scheduleSheet();
        });
        addToGroup(this, gChat, sr, 62);

        // allowed without asking: what it means in two lines, the apps as chips, and Add
        allowedBox.addView(text(this, getString(R.string.chat_allowed_short), 12, MUTED), full());
        if (ses.schedule != null) { // kept between runs (see ChatHub.runEnded)
            TextView kept = text(this, getString(R.string.chat_allowed_kept), 12, ACCENT_TEXT);
            kept.setPaddingRelative(0, dp(this, 6), 0, 0);
            allowedBox.addView(kept);
        }
        LinearLayout list = column(this);
        LinearLayout.LayoutParams listP = full();
        listP.topMargin = dp(this, 8);
        allowedBox.addView(list, listP);
        final Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            list.removeAllViews();
            android.content.pm.PackageManager pm = getPackageManager();
            for (String pkg : new java.util.ArrayList<>(ses.allowed)) {
                LinearLayout r = row(this);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPaddingRelative(0, dp(this, 4), 0, dp(this, 4));
                ImageView ic = new ImageView(this);
                String name = pkg;
                try {
                    android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                    ic.setImageDrawable(pm.getApplicationIcon(ai));
                    name = String.valueOf(pm.getApplicationLabel(ai));
                } catch (Exception ignored) {
                }
                r.addView(ic, new LinearLayout.LayoutParams(dp(this, 28), dp(this, 28)));
                TextView l = single(text(this, name, 15, TEXT));
                l.setPaddingRelative(dp(this, 12), 0, 0, 0);
                r.addView(l, weight1());
                ImageButton x = iconButton(this, R.drawable.ms_close, getString(R.string.chat_allowed_remove, name), MUTED);
                x.setOnClickListener(v -> {
                    hub.setAllowed(ses, pkg, false);
                    fill[0].run();
                });
                r.addView(x, new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
                list.addView(r, full());
            }
            LinearLayout foot = row(this);
            if (ses.allowed.isEmpty()) {
                TextView none = text(this, getString(R.string.chat_allowed_none), 13, MUTED);
                none.setBackground(outlined(this, 0x00000000, 20, OUTLINE, 1));
                none.setPaddingRelative(dp(this, 14), dp(this, 9), dp(this, 14), dp(this, 9));
                LinearLayout.LayoutParams np = wrap();
                np.setMarginEnd(dp(this, 8));
                foot.addView(none, np);
            }
            LinearLayout add = row(this);
            add.setBackground(rounded(this, ACCENT_SOFT, 20));
            add.setPaddingRelative(dp(this, 12), dp(this, 9), dp(this, 16), dp(this, 9));
            add.addView(icon(this, R.drawable.ms_add, ACCENT_TEXT, 18));
            TextView at = text(this, getString(R.string.chat_allowed_add), 14, ACCENT_TEXT);
            at.setTypeface(sans(this, 600));
            at.setPaddingRelative(dp(this, 6), 0, 0, 0);
            add.addView(at);
            add.setOnClickListener(v -> pickAllowedApp(fill[0]));
            foot.addView(add, wrap());
            LinearLayout.LayoutParams fp = full();
            fp.topMargin = dp(this, 4);
            list.addView(foot, fp);
        };
        fill[0].run();
        // a group with nothing in it for this chat (a sub-agent's, another agent's): not shown
        for (LinearLayout g : new LinearLayout[]{gWork, gMay, gModel, gChat}) {
            if (g.getChildCount() > 0) continue;
            int at = c.indexOfChild(g);
            c.removeViewAt(at);
            c.removeViewAt(at - 1);
        }
        sheet[0] = bottomSheet(this, c);
        sheet[0].show();
    }

    /**
     * Chat options: Files (the browser of Buddy's Linux, opened at this chat's place; the row says how much was sent to
     * this chat's Linux tools, which can be a lot), and whether those files stay when the chat is deleted.
     */
    private void linuxFilesRows(LinearLayout c, Dialog[] sheet) {
        LinearLayout pr = row(this);
        pr.setGravity(Gravity.CENTER_VERTICAL);
        pr.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 12));
        pr.setBackgroundResource(ripple(this, false));
        LinearLayout pt = column(this);
        pt.addView(title(this, getString(R.string.chat_project), 15));
        TextView where = text(this, ownFolder() ? getString(R.string.chat_own_folder)
                : ses.folder.isEmpty() ? getString(R.string.chat_project_none) : ses.folder, 13, MUTED);
        where.setPaddingRelative(0, dp(this, 2), 0, 0);
        pt.addView(where);
        pr.addView(pt, weight1());
        pr.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
        pr.setOnClickListener(v -> {
            if (sheet[0] != null) sheet[0].dismiss();
            projectSheet();
        });
        c.addView(pr, full());
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 12));
        r.setBackgroundResource(ripple(this, false));
        LinearLayout t = column(this);
        t.addView(title(this, getString(R.string.files_title), 15));
        TextView size = text(this, getString(R.string.chat_files_row), 13, MUTED);
        size.setPaddingRelative(0, dp(this, 2), 0, 0);
        t.addView(size);
        r.addView(t, weight1());
        r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
        r.setOnClickListener(v -> {
            if (sheet[0] != null) sheet[0].dismiss();
            openFiles(null);
        });
        c.addView(r, full());
        new Thread(() -> { // (walking a folder the agent unpacked into can take a moment)
            long n = LinuxFiles.kept(this, ses.id);
            if (n > 0) runOnUiThread(() -> size.setText(getString(R.string.chat_files_row_size,
                    android.text.format.Formatter.formatShortFileSize(this, n))));
        }, "linux-files-size").start();
        LinearLayout keep = switchRow(this, getString(R.string.chat_linux_files_keep), getString(R.string.chat_linux_files_keep_info),
                ses.keepFiles, on -> hub.setKeepFiles(ses, on));
        keep.setPaddingRelative(dp(this, 4), dp(this, 8), dp(this, 4), dp(this, 12));
        c.addView(keep, full());
    }

    /**
     * The chat's project folder: the workspace itself (shared by the chats without one), one of the workspace's
     * folders, or a new one. Folders deeper down are chosen on the Files screen ("Make this the chat's project").
     */
    private void projectSheet() {
        final LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.chat_project), 18));
        TextView info = text(this, getString(R.string.chat_project_info), 13, MUTED);
        info.setPaddingRelative(0, dp(this, 4), 0, dp(this, 10));
        c.addView(info);
        final LinearLayout rows = column(this);
        c.addView(rows, full());
        ScrollView sv = new ScrollView(this);
        sv.addView(c);
        final Dialog d = bottomSheet(this, sv);
        final java.util.function.Consumer<String> pick = rel -> {
            final Runnable set = () -> {
                String err = hub.setFolder(ses, rel);
                if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                d.dismiss();
            };
            if (rel.equals(ses.folder) && !ownFolder()) d.dismiss();
            else if (ses.messages.isEmpty()) set.run();
            else confirmSheet(this, rel.isEmpty() ? getString(R.string.files_project_none_title) : getString(R.string.files_project_title, rel),
                    getString(R.string.files_project_text), getString(R.string.files_project_yes), false, set);
        };
        new Thread(() -> {
            final java.util.List<String> names = new java.util.ArrayList<>();
            try {
                String[] kids = FilePlaces.folder(this, null, FilePlaces.work(this)).list();
                if (kids != null) for (String k : kids) {
                    FilePlaces.Entry e = FilePlaces.stat(new java.io.File(FilePlaces.work(this), k));
                    if (e != null && e.dir && !e.hidden() && FilePlaces.offeredProject(k)) names.add(k);
                }
            } catch (Exception ignored) {
            }
            java.util.Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
            // (a project deeper down, chosen on the Files screen: listed too, as what the chat has)
            if (!ses.folder.isEmpty() && !ses.ownFolder && !names.contains(ses.folder)) names.add(0, ses.folder);
            runOnUiThread(() -> {
                // a folder of the chat's own (what new chats get), the whole workspace, or a project
                rows.addView(projectRow(getString(R.string.chat_own_folder), getString(R.string.chat_own_folder_info), ownFolder(), () -> {
                    final Runnable set = () -> {
                        String err = hub.setOwnFolder(ses);
                        if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                        d.dismiss();
                    };
                    if (ownFolder()) d.dismiss();
                    else if (ses.messages.isEmpty()) set.run();
                    else confirmSheet(this, getString(R.string.files_project_title, getString(R.string.chat_own_folder)),
                            getString(R.string.files_project_text), getString(R.string.files_project_yes), false, set);
                }), full());
                rows.addView(projectRow(getString(R.string.chat_project_none), getString(R.string.chat_project_none_info),
                        ses.folder.isEmpty() && !ownFolder(), () -> pick.accept("")), full());
                for (String n : names) rows.addView(projectRow(n, null, n.equals(ses.folder), () -> pick.accept(n)), full());
                LinearLayout add = row(this);
                add.setGravity(Gravity.CENTER_VERTICAL);
                add.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 12));
                add.setBackgroundResource(ripple(this, false));
                add.addView(icon(this, R.drawable.ms_create_new_folder, ACCENT_TEXT, 22));
                TextView at = text(this, getString(R.string.files_new_folder), 15, ACCENT_TEXT);
                at.setPaddingRelative(dp(this, 14), 0, 0, 0);
                add.addView(at, weight1());
                add.setOnClickListener(v -> newProject(pick));
                rows.addView(add, full());
            });
        }, "chat-projects").start();
        d.show();
    }

    /** The chat works in a folder of its own, or will from its first message. */
    private boolean ownFolder() {
        return ses.ownFolder || (ses.wantsOwn && ses.folder.isEmpty());
    }

    private View projectRow(String name, String sub, boolean on, Runnable tap) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 4), dp(this, 10), dp(this, 4), dp(this, 10));
        r.setBackgroundResource(ripple(this, false));
        r.addView(icon(this, R.drawable.ms_folder, on ? ACCENT_TEXT : MUTED, 22));
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 14), 0, dp(this, 8), 0);
        TextView nm = single(text(this, name, 15, TEXT));
        nm.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        t.addView(nm);
        if (sub != null) t.addView(text(this, sub, 13, MUTED));
        r.addView(t, weight1());
        if (on) r.addView(icon(this, R.drawable.ms_check, ACCENT_TEXT, 22));
        r.setOnClickListener(v -> tap.run());
        return r;
    }

    /** A new folder in the workspace, as the chat's project. */
    private void newProject(final java.util.function.Consumer<String> pick) {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.files_new_folder), 18));
        final EditText field = new EditText(this);
        Ui.caret(field);
        field.setHint(R.string.files_name_hint);
        field.setHintTextColor(MUTED);
        field.setTextColor(TEXT);
        field.setTextSize(15);
        field.setSingleLine(true);
        field.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        field.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        LinearLayout.LayoutParams fp = full();
        fp.topMargin = dp(this, 12);
        c.addView(field, fp);
        Button ok = button(this, getString(R.string.files_create), true);
        LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 48));
        op.topMargin = dp(this, 14);
        c.addView(ok, op);
        final Dialog d = bottomSheet(this, c);
        ok.setOnClickListener(v -> {
            String n = field.getText().toString().trim();
            if (!FilePlaces.validProject(n) || n.startsWith(".")) {
                Toast.makeText(this, R.string.files_bad_name, Toast.LENGTH_LONG).show();
                return;
            }
            try {
                java.io.File w = FilePlaces.folder(this, null, FilePlaces.work(this));
                java.io.File f = new java.io.File(w, n);
                FilePlaces.Entry e = FilePlaces.stat(f);
                if (e == null) android.system.Os.mkdir(f.getPath(), 0700);
                else if (!e.dir) throw new java.io.IOException(android.system.Os.strerror(android.system.OsConstants.EEXIST));
            } catch (Exception x) {
                Toast.makeText(this, getString(R.string.files_folder_failed, n, FilePlaces.why(x)), Toast.LENGTH_LONG).show();
                return;
            }
            d.dismiss();
            pick.accept(n);
        });
        d.show();
    }

    /**
     * Files, for this chat: at its own place, or at the folder given (as the agent sees it). "Mention in chat" there
     * comes back as a result (see onActivityResult).
     */
    private void openFiles(String path) {
        android.content.Intent i = new android.content.Intent(this, FilesActivity.class).putExtra(FilesActivity.EXTRA_CHAT, ses.id);
        if (path != null) i.putExtra(FilesActivity.EXTRA_PATH, path);
        startActivityForResult(i, REQ_BROWSE);
    }

    /** Files named on the Files screen ("Mention in chat"): a chip each above the message box, once. */
    private void mention(java.util.List<String> paths) {
        if (paths == null) return;
        for (String p : paths) if (!pendingLinux.contains(p)) pendingLinux.add(p);
        renderTray();
    }

    /**
     * The chat's schedule: a time of day, the days (every day, weekdays or picked ones), the message Buddy sends then as
     * if the user typed it (at first the chat's first message), and whether to wake the phone for it. Nothing changes
     * until Save.
     */
    private void scheduleSheet() {
        final Schedules.Plan p = ses.schedule != null ? ses.schedule.copy() : new Schedules.Plan();
        if (ses.schedule == null) p.text = Schedules.firstMessage(ses);
        LinearLayout c = protect(column(this)); // only the user sets what runs on its own
        c.addView(title(this, getString(R.string.schedule_title), 18));
        TextView info = text(this, getString(R.string.schedule_info), 13, MUTED);
        info.setPaddingRelative(0, dp(this, 4), 0, dp(this, 8));
        c.addView(info);

        // at set times (the times and days below), on events (further down), or both
        LinearLayout timedBox = column(this);
        LinearLayout timed = switchRow(this, getString(R.string.schedule_at_times), null, p.timed, on -> {
            p.timed = on;
            timedBox.setVisibility(on ? View.VISIBLE : View.GONE);
        });
        timed.setPaddingRelative(dp(this, 4), dp(this, 8), dp(this, 4), dp(this, 4));
        c.addView(timed, full());
        timedBox.setVisibility(p.timed ? View.VISIBLE : View.GONE);
        c.addView(timedBox, full());
        TextView tl = sectionLabel(this, getString(R.string.schedule_time));
        tl.setPaddingRelative(0, dp(this, 8), 0, dp(this, 4));
        timedBox.addView(tl);
        // one box per time: a tap changes it, its ✕ takes it away, + adds another. One time alone shows large;
        // several share each line's width evenly, three to a line (two with a 12-hour clock, whose times are longer)
        LinearLayout times = column(this);
        timedBox.addView(times, full());
        final boolean h24 = android.text.format.DateFormat.is24HourFormat(this);
        final Runnable[] paintTimes = new Runnable[1];
        paintTimes[0] = () -> {
            times.removeAllViews();
            final boolean one = p.minutes.length == 1;
            final int per = one ? 2 : h24 ? 3 : 2;
            LinearLayout line = null;
            for (int i = 0; i <= p.minutes.length; i++) {
                if (i % per == 0) {
                    line = row(this);
                    LinearLayout.LayoutParams lp = full();
                    if (i > 0) lp.topMargin = dp(this, 8);
                    times.addView(line, lp);
                }
                LinearLayout box = row(this);
                box.setGravity(Gravity.CENTER_VERTICAL);
                box.setBackground(outlined(this, BG, 12, OUTLINE, 1));
                final int at = i;
                if (i == p.minutes.length) { // the + box
                    box.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
                    box.addView(icon(this, R.drawable.ms_add, ACCENT_TEXT, 20));
                    box.setContentDescription(getString(R.string.schedule_add_time));
                    box.setOnClickListener(v -> {
                        int from = p.minutes[p.minutes.length - 1] + 120; // two hours after the last, to start from
                        if (from >= 24 * 60) from = p.minutes[p.minutes.length - 1];
                        new android.app.TimePickerDialog(this, (tp, h, m) -> {
                            int[] more = java.util.Arrays.copyOf(p.minutes, p.minutes.length + 1);
                            more[more.length - 1] = h * 60 + m;
                            p.minutes = Schedules.Plan.tidy(more);
                            paintTimes[0].run();
                        }, from / 60, from % 60, android.text.format.DateFormat.is24HourFormat(this)).show();
                    });
                } else {
                    String label = Schedules.Plan.time(this, p.minutes[i]);
                    TextView t = title(this, label, one ? 28 : 18);
                    t.setTypeface(mono(this, 500));
                    t.setMaxLines(1);
                    t.setPaddingRelative(dp(this, 12), dp(this, 6), dp(this, one ? 12 : 4), dp(this, 6));
                    if (one) {
                        box.addView(t);
                    } else { // the time takes what the ✕ leaves, and shrinks before it would be cut off
                        t.setAutoSizeTextTypeUniformWithConfiguration(11, 18, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
                        box.addView(t, new LinearLayout.LayoutParams(0, dp(this, 36), 1));
                    }
                    t.setOnClickListener(v -> new android.app.TimePickerDialog(this, (tp, h, m) -> {
                        int[] changed = p.minutes.clone();
                        changed[at] = h * 60 + m;
                        p.minutes = Schedules.Plan.tidy(changed);
                        paintTimes[0].run();
                    }, p.minutes[at] / 60, p.minutes[at] % 60, android.text.format.DateFormat.is24HourFormat(this)).show());
                    if (p.minutes.length > 1) {
                        ImageView x = icon(this, R.drawable.ms_close, MUTED, 18);
                        x.setContentDescription(getString(R.string.schedule_remove_time, label));
                        FrameLayout tapArea = new FrameLayout(this);
                        tapArea.setPaddingRelative(dp(this, 4), dp(this, 8), dp(this, 10), dp(this, 8));
                        tapArea.addView(x);
                        tapArea.setOnClickListener(v -> {
                            int[] fewer = new int[p.minutes.length - 1];
                            for (int k = 0, n = 0; k < p.minutes.length; k++) if (k != at) fewer[n++] = p.minutes[k];
                            p.minutes = fewer;
                            paintTimes[0].run();
                        });
                        box.addView(tapArea);
                    }
                }
                LinearLayout.LayoutParams bp = one || i == p.minutes.length ? wrap()
                        : new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
                bp.setMarginEnd(dp(this, 8));
                line.addView(box, bp);
            }
            // a last line that isn't full: empty places, so its boxes are as wide as those above
            int last = (p.minutes.length + 1) % per;
            if (!one && last != 0 && p.minutes.length % per != 0) {
                for (int k = last; k < per; k++) {
                    LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, 1, 1);
                    sp.setMarginEnd(dp(this, 8));
                    line.addView(new View(this), sp);
                }
            }
        };
        paintTimes[0].run();

        TextView dl = sectionLabel(this, getString(R.string.schedule_days));
        dl.setPaddingRelative(0, dp(this, 14), 0, dp(this, 4));
        timedBox.addView(dl);
        FrameLayout modes = new FrameLayout(this);
        timedBox.addView(modes, full());
        LinearLayout picks = row(this);
        LinearLayout.LayoutParams pp = full();
        pp.topMargin = dp(this, 8);
        timedBox.addView(picks, pp);
        String[] names = new java.text.DateFormatSymbols(Ui.locale(this)).getShortWeekdays();
        final Runnable[] paint = new Runnable[1];
        final String[] mode = {p.days == Schedules.Plan.EVERY_DAY ? "daily" : p.days == Schedules.Plan.WEEKDAYS ? "weekdays" : "pick"};
        paint[0] = () -> {
            modes.removeAllViews();
            modes.addView(segmented(this, new String[][]{{"daily", getString(R.string.schedule_daily)},
                    {"weekdays", getString(R.string.schedule_weekdays)}, {"pick", getString(R.string.schedule_pick_days)}},
                    mode[0], false, v -> {
                        mode[0] = v;
                        if ("daily".equals(v)) p.days = Schedules.Plan.EVERY_DAY;
                        else if ("weekdays".equals(v)) p.days = Schedules.Plan.WEEKDAYS;
                        paint[0].run();
                    }));
            picks.removeAllViews();
            picks.setVisibility("pick".equals(mode[0]) ? View.VISIBLE : View.GONE);
            for (int d : Schedules.week()) {
                boolean on = p.on(d);
                TextView t = text(this, names[d], 13, on ? ON_ACCENT : MUTED);
                t.setGravity(Gravity.CENTER);
                t.setMaxLines(1);
                t.setPaddingRelative(0, dp(this, 8), 0, dp(this, 8));
                t.setBackground(on ? rounded(this, ACCENT, 10) : outlined(this, BG, 10, OUTLINE, 1));
                t.setOnClickListener(v -> {
                    p.days ^= 1 << (d - 1);
                    paint[0].run();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
                lp.setMarginEnd(dp(this, 4));
                picks.addView(t, lp);
            }
        };
        paint[0].run();

        TextView el = sectionLabel(this, getString(R.string.schedule_events));
        el.setPaddingRelative(0, dp(this, 18), 0, 0);
        c.addView(el);
        TextView ei = text(this, getString(R.string.schedule_events_info), 13, MUTED);
        ei.setPaddingRelative(0, dp(this, 2), 0, dp(this, 4));
        c.addView(ei);
        LinearLayout eventsBox = column(this);
        c.addView(eventsBox, full());
        final Runnable[] paintEvents = new Runnable[1];
        paintEvents[0] = () -> {
            eventsBox.removeAllViews();
            for (String k : Events.ALL) {
                boolean on = p.events.contains(k);
                LinearLayout r = switchRow(this, Events.label(this, p, k), null, on, v -> {
                    if (v) p.events.add(k);
                    else p.events.remove(k);
                    // Android 12+ tells Buddy about Bluetooth devices only with Nearby devices allowed
                    if (v && Events.BT_ON.equals(k) && !Events.bluetoothAllowed(this)) askEventPermission(true);
                    eventsBox.post(paintEvents[0]);
                });
                r.setPaddingRelative(dp(this, 4), dp(this, 6), dp(this, 4), dp(this, 6));
                eventsBox.addView(r, full());
                if (on && Events.WIFI_ON.equals(k)) eventsBox.addView(wifiChoice(p, paintEvents[0]), full());
                if (on && Events.BT_ON.equals(k)) eventsBox.addView(bluetoothChoice(p, paintEvents[0]), full());
            }
            if (!p.events.isEmpty()) eventsBox.addView(capRow(p), full());
        };
        eventsPaint = paintEvents[0];
        paintEvents[0].run();

        TextView ml = sectionLabel(this, getString(R.string.schedule_message));
        ml.setPaddingRelative(0, dp(this, 14), 0, dp(this, 4));
        c.addView(ml);
        EditText msg = new EditText(this);
        Ui.caret(msg);
        msg.setText(p.text);
        msg.setHint(getString(R.string.schedule_message_hint));
        msg.setHintTextColor(MUTED);
        msg.setTextColor(TEXT);
        msg.setTextSize(15);
        msg.setTypeface(sans(this, 400));
        msg.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        msg.setMinLines(2);
        msg.setMaxLines(6);
        msg.setGravity(Gravity.TOP | Gravity.START);
        msg.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        msg.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        c.addView(msg, full());

        LinearLayout wake = switchRow(this, getString(R.string.schedule_wake), getString(R.string.schedule_wake_info),
                p.wake, on -> p.wake = on);
        wake.setPaddingRelative(dp(this, 4), dp(this, 14), dp(this, 4), dp(this, 6));
        c.addView(wake, full());
        LinearLayout quiet = switchRow(this, getString(R.string.schedule_quiet), getString(R.string.schedule_quiet_info),
                p.quiet, on -> p.quiet = on);
        quiet.setPaddingRelative(dp(this, 4), dp(this, 6), dp(this, 4), dp(this, 6));
        c.addView(quiet, full());

        if (!Schedules.exact(this)) { // Android 14+ asks the user for exact alarms
            LinearLayout.LayoutParams wp = full();
            wp.topMargin = dp(this, 8);
            c.addView(warning(this, getString(R.string.schedule_inexact)), wp);
            Button allow = outlinedButton(this, getString(R.string.schedule_allow_exact), ACCENT_TEXT);
            allow.setOnClickListener(v -> {
                try {
                    startActivity(new android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            android.net.Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    Toast.makeText(this, R.string.chat_no_app_for_action, Toast.LENGTH_SHORT).show();
                }
            });
            LinearLayout.LayoutParams ap = wrap();
            ap.topMargin = dp(this, 8);
            c.addView(allow, ap);
        }

        LinearLayout btns = row(this);
        btns.setPaddingRelative(0, dp(this, 18), 0, 0);
        final Dialog[] d = new Dialog[1];
        if (ses.schedule != null) {
            Button remove = button(this, getString(R.string.schedule_remove), false);
            remove.setTextColor(ERR);
            remove.setBackground(rounded(this, ERR_SOFT, 12));
            remove.setOnClickListener(v -> {
                d[0].dismiss();
                hub.setSchedule(ses, null);
            });
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, dp(this, 48), 1);
            rp.setMarginEnd(dp(this, 10));
            btns.addView(remove, rp);
        }
        Button save = button(this, getString(R.string.schedule_save), true);
        btns.addView(save, new LinearLayout.LayoutParams(0, dp(this, 48), 1));
        c.addView(btns, full());
        save.setOnClickListener(v -> {
            p.text = msg.getText().toString().trim();
            if (!p.timed && p.events.isEmpty()) {
                Toast.makeText(this, R.string.schedule_need_start, Toast.LENGTH_SHORT).show();
                return;
            }
            if (p.timed && (p.days & Schedules.Plan.EVERY_DAY) == 0) {
                Toast.makeText(this, R.string.schedule_no_days, Toast.LENGTH_SHORT).show();
                return;
            }
            if (p.text.isEmpty()) {
                msg.requestFocus();
                Toast.makeText(this, R.string.schedule_no_message, Toast.LENGTH_SHORT).show();
                return;
            }
            d[0].dismiss();
            hub.setSchedule(ses, p);
            Toast.makeText(this, p.timed ? getString(R.string.schedule_next, Schedules.when(this, p.next(System.currentTimeMillis())))
                    : getString(R.string.schedule_on_events, Events.summary(this, p)), Toast.LENGTH_SHORT).show();
        });
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    /** The open schedule sheet's events, painted again when a permission they need comes back. */
    private Runnable eventsPaint;
    private static final int ASK_EVENTS = 5;

    private void askEventPermission(boolean bluetooth) {
        if (bluetooth) {
            if (android.os.Build.VERSION.SDK_INT >= 31) requestPermissions(new String[]{android.Manifest.permission.BLUETOOTH_CONNECT}, ASK_EVENTS);
        } else {
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION}, ASK_EVENTS);
        }
    }

    /** One choice of a list under an event: a radio and its words. */
    private LinearLayout choice(String label, boolean on, Runnable pick) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 20), dp(this, 6), dp(this, 4), dp(this, 6));
        r.setBackgroundResource(ripple(this, false));
        r.addView(Ui.radio(this, on));
        TextView t = text(this, label, 14, TEXT);
        t.setPaddingRelative(dp(this, 10), 0, 0, 0);
        r.addView(t, weight1());
        r.setOnClickListener(v -> pick.run());
        return r;
    }

    private TextView eventNote(String s, Runnable tap) {
        TextView t = text(this, s, 13, tap != null ? ACCENT_TEXT : MUTED);
        t.setPaddingRelative(dp(this, 20), dp(this, 4), dp(this, 4), dp(this, 6));
        if (tap != null) t.setOnClickListener(v -> tap.run());
        return t;
    }

    /** Wi-Fi connected: any network, or one by its name (the one the phone is on now, or the one picked before). */
    private LinearLayout wifiChoice(Schedules.Plan p, Runnable repaint) {
        LinearLayout box = column(this);
        box.addView(choice(getString(R.string.schedule_wifi_any), p.wifi.isEmpty(), () -> {
            p.wifi = "";
            repaint.run();
        }), full());
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        if (!p.wifi.isEmpty()) names.add(p.wifi);
        String now = Events.locationAllowed(this) ? Events.currentWifi(this) : null;
        if (now != null) names.add(now);
        for (String n : names) {
            box.addView(choice(n, n.equals(p.wifi), () -> {
                p.wifi = n;
                repaint.run();
            }), full());
        }
        // Android tells apps a network's name only with location allowed
        if (!Events.locationAllowed(this)) {
            box.addView(eventNote(getString(R.string.schedule_wifi_location), () -> askEventPermission(false)), full());
        } else if (!p.wifi.isEmpty()) {
            box.addView(eventNote(getString(R.string.schedule_wifi_named_note), null), full());
        }
        return box;
    }

    /** Bluetooth device connected: any, or one of the phone's paired devices. */
    @android.annotation.SuppressLint("MissingPermission")
    private LinearLayout bluetoothChoice(Schedules.Plan p, Runnable repaint) {
        LinearLayout box = column(this);
        if (!Events.bluetoothAllowed(this)) {
            box.addView(eventNote(getString(R.string.schedule_bt_allow), () -> askEventPermission(true)), full());
            return box;
        }
        box.addView(choice(getString(R.string.schedule_bt_any), p.bt.isEmpty(), () -> {
            p.bt = "";
            p.btName = "";
            repaint.run();
        }), full());
        java.util.LinkedHashMap<String, String> devices = new java.util.LinkedHashMap<>();
        if (!p.bt.isEmpty()) devices.put(p.bt, p.btName);
        try {
            android.bluetooth.BluetoothManager bm = getSystemService(android.bluetooth.BluetoothManager.class);
            android.bluetooth.BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
            if (ad != null) for (android.bluetooth.BluetoothDevice d : ad.getBondedDevices()) {
                String n = d.getName();
                devices.put(d.getAddress(), n == null || n.isEmpty() ? d.getAddress() : n);
            }
        } catch (Exception ignored) { // Bluetooth off or not allowed: the choices so far
        }
        for (java.util.Map.Entry<String, String> e : devices.entrySet()) {
            box.addView(choice(e.getValue(), e.getKey().equalsIgnoreCase(p.bt), () -> {
                p.bt = e.getKey();
                p.btName = e.getValue();
                repaint.run();
            }), full());
        }
        if (devices.isEmpty()) box.addView(eventNote(getString(R.string.schedule_bt_none), null), full());
        return box;
    }

    /** Runs from events a day: − n + (1 to 20). */
    private LinearLayout capRow(Schedules.Plan p) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 4), dp(this, 10), dp(this, 4), dp(this, 4));
        LinearLayout t = column(this);
        t.addView(title(this, getString(R.string.schedule_cap), 15));
        t.addView(text(this, getString(R.string.schedule_cap_info), 13, MUTED));
        r.addView(t, weight1());
        TextView n = monoText(this, String.valueOf(p.cap), 16, TEXT);
        n.setGravity(Gravity.CENTER);
        ImageButton less = iconButton(this, R.drawable.ms_remove, getString(R.string.schedule_cap_less), ACCENT_TEXT);
        ImageButton more = iconButton(this, R.drawable.ms_add, getString(R.string.schedule_cap_more), ACCENT_TEXT);
        less.setOnClickListener(v -> {
            p.cap = Math.max(Events.CAP_MIN, p.cap - 1);
            n.setText(String.valueOf(p.cap));
        });
        more.setOnClickListener(v -> {
            p.cap = Math.min(Events.CAP_MAX, p.cap + 1);
            n.setText(String.valueOf(p.cap));
        });
        r.addView(less, new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
        r.addView(n, new LinearLayout.LayoutParams(dp(this, 32), LinearLayout.LayoutParams.WRAP_CONTENT));
        r.addView(more, new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
        return r;
    }

    /** Pick an app for "Allowed without asking": launchable apps, without those it never covers (Guard.allowable). */
    private void pickAllowedApp(Runnable done) {
        LinearLayout c = protect(column(this));
        c.addView(title(this, getString(R.string.rules_pick_app), 18));
        EditText search = new EditText(this);
        Ui.caret(search);
        search.setHint(R.string.rules_search_apps);
        search.setHintTextColor(MUTED);
        search.setTextColor(TEXT);
        search.setTextSize(15);
        search.setSingleLine(true);
        search.setBackground(outlined(this, CARD, 12, OUTLINE, 1));
        search.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        LinearLayout.LayoutParams sp = full();
        sp.topMargin = dp(this, 12);
        c.addView(search, sp);
        LinearLayout list = column(this);
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(this, 8);
        list.addView(spinner(this, 28));
        c.addView(list, lp);
        Dialog d = bottomSheet(this, c);
        final java.util.List<String[]> apps = new java.util.ArrayList<>(); // {pkg, label}
        final java.util.Map<String, android.graphics.drawable.Drawable> icons = new java.util.HashMap<>();
        final Runnable fill = () -> {
            list.removeAllViews();
            String q = search.getText().toString().trim().toLowerCase(Ui.locale(this));
            for (String[] a : apps) {
                if (ses.allowed.contains(a[0]) || (!q.isEmpty() && !a[1].toLowerCase(Ui.locale(this)).contains(q))) continue;
                LinearLayout r = row(this);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPaddingRelative(dp(this, 4), dp(this, 8), dp(this, 4), dp(this, 8));
                r.setBackgroundResource(ripple(this, false));
                ImageView ic = new ImageView(this);
                ic.setImageDrawable(icons.get(a[0]));
                r.addView(ic, new LinearLayout.LayoutParams(dp(this, 32), dp(this, 32)));
                TextView l = single(text(this, a[1], 15, TEXT));
                l.setPaddingRelative(dp(this, 12), 0, 0, 0);
                r.addView(l, weight1());
                r.setOnClickListener(v -> {
                    d.dismiss();
                    hub.setAllowed(ses, a[0], true);
                    done.run();
                });
                list.addView(r, full());
            }
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int n) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int n) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                if (!apps.isEmpty()) fill.run();
            }
        });
        d.show();
        new Thread(() -> {
            android.content.pm.PackageManager pm = getPackageManager();
            java.util.List<String[]> out = new java.util.ArrayList<>();
            java.util.Map<String, android.graphics.drawable.Drawable> ics = new java.util.HashMap<>();
            for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(new android.content.Intent(
                    android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0)) {
                String pkg = ri.activityInfo.packageName;
                if (ics.containsKey(pkg) || !Guard.allowable(this, pkg)) continue;
                out.add(new String[]{pkg, String.valueOf(ri.loadLabel(pm))});
                ics.put(pkg, ri.loadIcon(pm));
            }
            out.sort((x, y) -> x[1].compareToIgnoreCase(y[1]));
            runOnUiThread(() -> {
                if (isFinishing() || !d.isShowing()) return;
                apps.addAll(out);
                icons.putAll(ics);
                fill.run();
            });
        }, "allowed-apps").start();
    }

    private View radio(boolean on) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(outlined(this, 0x00000000, 11, on ? ACCENT : MUTED, 2));
        if (on) {
            View in = new View(this);
            in.setBackground(oval(ACCENT));
            f.addView(in, new FrameLayout.LayoutParams(dp(this, 10), dp(this, 10), Gravity.CENTER));
        }
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 22), dp(this, 22)));
        return f;
    }

    // ------------------------------------------------- Uthe mic by hand (was Talk: tap to
    // start, speak, it sent when you stopped)

    private TextView langChip;
    /** The model chip's box: while the mic is held, the red mic, the time and the slide hint show in it. */
    private FrameLayout heldBox;
    /** The composer's row of buttons, under its text. */
    private View composerRow;
    private View attachButton, modelChipView;

    private ManualMic manualMic = new ManualMic(new ManualMic.Host() {
        @Override
        public android.content.Context context() {
            return ChatActivity.this;
        }

        @Override
        public String draft() {
            return input.getText().toString();
        }

        @Override
        public void setDraft(String text) {
            input.setText(text);
            input.setSelection(input.length());
        }

        @Override
        public android.widget.EditText box() {
            return input;
        }

        @Override
        public void send() {
            ChatActivity.this.send();
        }

        @Override
        public void showRecording(boolean on, boolean held) {
            if (on && voiceBar.getVisibility() != View.VISIBLE) voiceBar.begin(null);
            if (on && !held) { // held, the keyboard stays: it goes only once locked (or on a tap)
                ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(input.getWindowToken(), 0);
            }
            ManualMic.composerHeld(on && held, modelChipView, toChip, attachButton, langChip);
            // Codex's live button: gone at once while the mic records (no fading, no row moving), back once sent or deleted
            if (live != null) ManualMic.hideAtOnce(live, on, CodexLive.available(ChatActivity.this, ses));
            ManualMic.squash(input, on && held);
            voiceBar.hold(on && held);
            ManualMic.place(voiceBar, pill, composerRow, on, held);
            if (on) paintSend(); // (Send beside the mic out of sight while it records)
            else {
                micIdle();
                paintSend();
            }
        }

        @Override
        public VoiceBar bar() {
            return voiceBar;
        }

        @Override
        public void toast(String s) {
            Toast.makeText(ChatActivity.this, s, Toast.LENGTH_SHORT).show();
        }

        @Override
        public boolean attachments() {
            return !pending.isEmpty() || !pendingLinux.isEmpty();
        }

        @Override
        public boolean micReady() {
            if (Voice.micAllowed(ChatActivity.this)) return true;
            Voice.askMic(ChatActivity.this, 3);
            return false;
        }
    });

    /** While talking the composer becomes the recording bar (cancel, waveform, send). */
    private void showVoiceBar(boolean on) {
        if (on) {
            voiceBar.begin(null);
            ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(input.getWindowToken(), 0);
        }
        voiceBar.setVisibility(on ? View.VISIBLE : View.GONE);
        pill.setVisibility(on ? View.GONE : View.VISIBLE);
    }

    /** The live bar's waveform and line, while this chat has the call. */
    private final CodexLive.Ui liveUi = new CodexLive.Ui() {
        @Override
        public void onLevel(float level) {
            if (CodexLive.on(ses)) liveBar.level(level);
        }

        @Override
        public void onLine(String text) {
            if (CodexLive.on(ses)) liveBar.setHeard(text);
        }

        @Override
        public void onStatus(String status) {
            if (CodexLive.on(ses)) liveBar.setLiveStatus(status);
            else paintLive(); // ended: the composer comes back at once
        }
    };

    /** The live bar in place of the composer while this chat has the call. */
    private void paintLive() {
        boolean live = CodexLive.on(ses);
        boolean shown = liveBar.getVisibility() == View.VISIBLE;
        if (live) {
            if (!shown) {
                if (voiceBar.getVisibility() == View.VISIBLE) Voice.stopListening();
                liveBar.begin(null);
                ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(input.getWindowToken(), 0);
            }
            liveBar.setLiveStatus(CodexLive.statusText());
            liveBar.since(System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - CodexLive.started()));
            liveBar.setVisibility(View.VISIBLE);
            voiceBar.setVisibility(View.GONE);
            pill.setVisibility(View.GONE);
            liveHint.setVisibility(View.GONE);
        } else if (shown) {
            liveBar.setVisibility(View.GONE);
            pill.setVisibility(View.VISIBLE);
        }
    }

    /** Go live: talk with Codex out loud in this chat (long-press the mic). */
    private void startLive() {
        liveHint.setVisibility(View.GONE);
        if (!Voice.micAllowed(this)) {
            Voice.askMic(this, 4);
            return;
        }
        String err = CodexLive.start(this, ses);
        if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
        refresh();
    }

    /** Long-press the mic: which of your languages to listen for (and live voice). */
    private void languageSheet() {
        LinearLayout c = column(this);
        final Dialog[] d = new Dialog[1];
        if (CodexLive.available(this, ses)) {
            LinearLayout r = row(this);
            r.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 4), dp(this, 14));
            r.setBackgroundResource(ripple(this, false));
            FrameLayout ic = new FrameLayout(this);
            ic.setBackground(rounded(this, ACCENT_SOFT, 12));
            ic.addView(icon(this, R.drawable.ms_mic, ACCENT_TEXT, 22),
                    new FrameLayout.LayoutParams(dp(this, 22), dp(this, 22), Gravity.CENTER));
            r.addView(ic, new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
            LinearLayout t = column(this);
            t.setPaddingRelative(dp(this, 14), 0, 0, 0);
            t.addView(title(this, getString(R.string.live_option), 15));
            t.addView(text(this, getString(R.string.live_option_sub, ses.brainName()), 13, MUTED));
            r.addView(t, weight1());
            r.setOnClickListener(v -> {
                d[0].dismiss();
                startLive();
            });
            c.addView(r, full());
        }
        c.addView(title(this, getString(R.string.chat_speak_in), 18));
        TextView sub = text(this, getString(R.string.chat_speak_in_help), 13, MUTED);
        sub.setPaddingRelative(0, dp(this, 2), 0, dp(this, 8));
        c.addView(sub);
        String cur = Prefs.voiceLang(this);
        for (String tag : Prefs.voiceLangs(this).split(",")) {
            LinearLayout r = row(this);
            r.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 12));
            r.setBackgroundResource(ripple(this, false));
            r.addView(radio(tag.equals(cur)));
            TextView t = title(this, Voice.languageName(tag), 15);
            t.setPaddingRelative(dp(this, 14), 0, 0, 0);
            r.addView(t, weight1());
            if (Voice.phoneFor(this, tag)) {
                r.addView(monoText(this, getString(R.string.chat_phone_voice), 11, MUTED));
            }
            r.setOnClickListener(v -> {
                Prefs.setVoiceLang(this, tag);
                d[0].dismiss();
                micIdle();
            });
            c.addView(r, full());
        }
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    private void micIdle() {
        if (voiceBar != null) showVoiceBar(false);
        // The language shows on its own chip beside the mic, which is only the icon now
        String[] langs = Prefs.voiceLangs(this).split(",");
        String cur = Prefs.voiceLang(this);
        langChip.setText(cur.split("-")[0].toUpperCase(java.util.Locale.ROOT));
        langChip.setContentDescription(getString(R.string.voice_bar_language, Voice.languageName(cur)));
        langChip.setVisibility(langs.length > 1 ? View.VISIBLE : View.GONE);
        if (send != null) paintSend(); // (with something to send, Send stands there instead)
        mic.setText("");
        mic.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ms_mic_fill, 0, 0, 0); // (filled, as on WhatsApp)
        mic.setCompoundDrawableTintList(ColorStateList.valueOf(ManualMic.symbol()));
        mic.setCompoundDrawablePadding(0);
        mic.setPaddingRelative(dp(this, 11), 0, dp(this, 11), 0); // (the icon centred in 46 dp)
        mic.setBackground(ManualMic.idleCircle()); // A circle as big as Send's, the theme's colour
        mic.setForeground(getDrawable(ripple(this, true)));
        input.setHint(getString(R.string.chat_input_hint, hintName()));
    }

    /**
     * Who the message box says gets the next message: the chat's agent, or in a chat on Auto the agent Auto would send
     * it to now (as its chip says). It said "Ask Antigravity…" under "Auto · GitHub Copilot" once Antigravity was unticked.
     */
    /**
     * What the line above the chat says. A team member at work; or, when the agent has sent nothing for a while and
     * runs no shell command, no phone step and no card for the user is waiting, that it waits for its model's answer
     * and for how long (its last step, still shown otherwise, was over long ago: seen with Grok's servers being slow).
     */
    private String stripLine(Sessions.Session busy) {
        if (busy != null) return getString(R.string.team_member_working, busy.title, busy.status.isEmpty() ? getString(R.string.chat_working) : busy.status);
        // a model on this phone: what its engine is doing (loading, reading the request, writing), not just a wait
        String engine = onPhoneChat() && ses.cmd == null && !ses.phoneStep ? OnPhone.workLine(this) : null;
        if (engine != null) return engine;
        long quiet = waitingModel();
        if (quiet >= QUIET_MS)
            return getString(R.string.chat_waiting_model, ses.brainName(), Rules.Rule.duration(this, (int) (quiet / 1000)));
        return ses.status.isEmpty() ? getString(R.string.chat_working) : ses.status;
    }

    /** Thinking rows left in a finished group still grow, then fold (see liveThoughts). */
    private void syncLiveThoughts() {
        for (java.util.Iterator<ThoughtRow> it = liveThoughts.iterator(); it.hasNext(); ) {
            ThoughtRow th = it.next();
            th.sync();
            if (!th.msg.thinking) it.remove();
        }
    }

    /** This chat's model runs on this phone. */
    private boolean onPhoneChat() {
        Providers.P p = Providers.of(Models.effective(ses));
        return p != null && OnPhone.ID.equals(p.id);
    }

    /** How long the chat's agent has been waiting for its model's answer (ms), or 0 when it isn't. */
    private long waitingModel() {
        if (!ses.running || ses.streamAt <= 0 || ses.cmd != null || ses.phoneStep) return 0;
        BuddyService svc = BuddyService.get();
        if (svc != null && svc.bubble() != null && svc.bubble().pendingChat() == ses) return 0; // (a card waits for the user)
        return Math.max(0, android.os.SystemClock.elapsedRealtime() - ses.streamAt);
    }

    /** Next shows in a chat set to Auto once its agent has waited a minute for its model (not a team's leader). */
    private void paintSkip(Sessions.Session busy) {
        boolean show = busy == null && ses.autoRun && !ses.autoSkip && ses.team == null && waitingModel() >= SKIP_MS;
        skipBtn.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    /**
     * A model on this phone at work for this chat (loading, reading the request, writing): its card in place of the
     * strip's line, with the same Stop. The line stays for everything else, and while Next shows (see paintSkip).
     */
    /** The engine card showed this run's progress: it stays through the run's tool steps (see paintEngineCard). */
    private boolean engineShown;

    private void paintEngineCard(Sessions.Session busy) {
        boolean mine = busy == null && ses.running && onPhoneChat();
        OnPhone.Progress p = mine ? OnPhone.progress(this) : null;
        // (its own request's progress: while another chat's is answered, this one waits and keeps its line)
        // (by what the engine itself says it does, not by the chat's last step: after a phone step the engine reads
        // the step's result, a screen of 800 tokens on a warm phone took over two minutes, and the card stood dimmed
        // on its old numbers as if nothing ran)
        boolean live = p != null && OnPhone.busy()
                && !"idle".equals(p.phase) && !"preparing".equals(p.phase)
                && ("loading".equals(p.phase) || OnPhone.serving(ses.id)) && skipBtn.getVisibility() != View.VISIBLE;
        // Between the model's turns (a tool runs, a card waits) the card stays with its last numbers, dimmed, under the
        // step's own line: it went away at every tool call and came back at the next answer, a card that flickered
        // through a task of ten steps.
        // (not while a card waits for the user: the dimmed card, the background picture and the question together were
        // taller than the screen, and the question's buttons were below its edge until the picture was closed)
        boolean asking = approval.getVisibility() == View.VISIBLE && approval.getChildCount() > 0;
        // (Buddy's engine only: another one tells nothing after it has loaded, and its card would stand there all run)
        boolean kept = !live && engineShown && p != null && !asking && OnPhone.ownRuns();
        if (live) engineCard.update(p);
        engineCard.waiting(kept);
        engineShown = live || kept || (asking && engineShown);
        engineCard.view.setVisibility(live || kept ? View.VISIBLE : View.GONE);
        stripRow.setVisibility(live ? View.GONE : View.VISIBLE);
    }

    private void tickStrip() {
        if (!resumed || !ses.running) return;
        String line = stripLine(null);
        if (!line.contentEquals(stripText.getText())) stripText.setText(line);
        paintSkip(null);
        paintEngineCard(null);
        // a model on this phone at work: its live progress and speed, a few times a second
        strip.postDelayed(stripTick, onPhoneChat() && OnPhone.busy() ? LIVE_TICK_MS : STRIP_TICK_MS);
    }

    private String hintName() {
        if (!ses.running && Auto.applies(this, ses)) {
            AutoPlan.Route r = AutoPlan.next(Auto.routes(this, ses), Auto.marks(this), new java.util.HashSet<>(), System.currentTimeMillis());
            if (r != null) return r.name;
        }
        return ses.brainName();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == 3 && Voice.micAllowed(this)) manualMic.tap(); // (the mic's tap asked for it)
        if (code == 4 && Voice.micAllowed(this)) startLive();
        if (code == ASK_EVENTS && eventsPaint != null) eventsPaint.run(); // the network's name, the paired devices
    }

    /** One line per scheduled message: when, what, and Cancel. */
    private void renderInterrupted() {
        interruptedBox.removeAllViews();
        if (!ses.interrupted || ses.running) return;
        LinearLayout card = column(this);
        card.setBackground(rounded(this, CARD, 14));
        card.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 10));
        card.addView(text(this, getString(R.string.chat_interrupted, ses.brainName()), 14, TEXT));
        LinearLayout btns = row(this);
        btns.setPaddingRelative(0, dp(this, 10), 0, 0);
        Button dismiss = button(this, getString(R.string.chat_interrupted_dismiss), false);
        dismiss.setOnClickListener(v -> hub.dismissInterrupted(ses));
        Button go = button(this, getString(R.string.chat_interrupted_continue), true);
        go.setOnClickListener(v -> {
            String err = hub.resume(ses);
            if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(this, 44), 1);
        btns.addView(dismiss, bp);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(0, dp(this, 44), 1);
        gp.setMarginStart(dp(this, 8));
        btns.addView(go, gp);
        card.addView(btns, full());
        interruptedBox.addView(card, full());
    }

    private void renderLater() {
        laterList.removeAllViews();
        for (Schedules.Later l : ses.later) {
            LinearLayout r = row(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setBackground(rounded(this, CARD, 14));
            r.setPaddingRelative(dp(this, 12), 0, dp(this, 2), 0);
            r.addView(icon(this, R.drawable.ms_schedule, ACCENT_TEXT, 18));
            TextView t = text(this, getString(R.string.later_item, Schedules.when(this, l.at), l.text.replace('\n', ' ')), 13, TEXT);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setPaddingRelative(dp(this, 8), 0, dp(this, 4), 0);
            t.setOnClickListener(v -> messageSheet(this, getString(R.string.later_title, Schedules.when(this, l.at)), l.text,
                    getString(R.string.later_cancel), true, () -> Schedules.cancelLater(this, ses, l.id)));
            r.addView(t, weight1());
            ImageButton x = iconButton(this, R.drawable.ms_close, getString(R.string.later_cancel), MUTED);
            x.setOnClickListener(v -> Schedules.cancelLater(this, ses, l.id));
            r.addView(x, new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
            LinearLayout.LayoutParams rp = full();
            rp.bottomMargin = dp(this, 6);
            laterList.addView(r, rp);
        }
    }

    private void refresh() {
        if (backgroundPanel != null) backgroundPanel.setShown(resumed);
        if (recheck != null) recheck.setVisibility(Triggers.canRecheck(this, ses) ? View.VISIBLE : View.GONE);
        boolean speak = Prefs.speakReplies(this);
        speaker.setImageResource(speak ? R.drawable.ms_volume_up : R.drawable.ms_volume_off);
        speaker.setImageTintList(ColorStateList.valueOf(speak ? ACCENT : MUTED));
        title.setText(ses.label());
        chipText.setText(Models.chip(ses));
        if (agentChip != null) { // only where there is a choice: another signed-in agent, and not a sub-agent's chat
            ((TextView) agentChip.getChildAt(0)).setText(ses.brainName());
            agentChip.setVisibility(ses.parent.isEmpty() && agents().size() > 1 ? View.VISIBLE : View.GONE);
            agentChip.setAlpha(1f); // (a tap while it works: the pick waits for the run's end, see chooseAgent)
            // beside the agent's name there is no room for "Linux tools" in words (less still with the usage gauge):
            // the chip is then its icon alone, shaped like the background chip next to it
            boolean named = agentChip.getVisibility() != View.VISIBLE;
            if (linux != null) {
                linux.getChildAt(1).setVisibility(named ? View.VISIBLE : View.GONE);
                if (named) linux.setPaddingRelative(dp(this, 6), dp(this, 3), dp(this, 8), dp(this, 3));
                else linux.setPaddingRelative(dp(this, 7), dp(this, 4), dp(this, 7), dp(this, 4));
                linux.setContentDescription(getString(R.string.chat_linux_tools));
            }
        }
        String usageKey = ChatUsage.key(ses);
        int used = ChatUsage.peak(this, usageKey);
        usage.set(used);
        usage.setContentDescription(used < 0 ? null : ChatUsage.summary(this, usageKey));
        usage.setVisibility(used < 0 ? View.GONE : View.VISIBLE);
        // asked-for numbers (Copilot, Antigravity, OpenRouter): read again when the chat opens and after each run
        if (ChatUsage.asked(usageKey) && (usageAsked == null || !usageKey.equals(usageAsked) || (usageRan && !ses.running))) {
            usageAsked = usageKey;
            FreeUsage.refresh(this, 60_000L, () -> {
                if (!isFinishing() && !isDestroyed()) refresh();
            });
        }
        usageRan = ses.running;
        if (linux != null) paintLinuxChip(this, linux, ses.dev);
        if (approvals != null) {
            approvals.setVisibility(hub.approvalsEditable(ses) ? View.VISIBLE : View.GONE);
            paintApprovals(this, approvals, ses.approvals);
        }
        paintBackgroundChip();
        checkBackground(false);
        renderHelpers();
        renderTeam();
        if (resumed && ses.teamDraft != null && !ses.teamDraft.shown) { // a team the user asked for in the chat: the setup, with what they said
            Team.Draft draft = ses.teamDraft;
            draft.shown = true; // (once here; the page shows it until it is started there or here, or dismissed)
            if (ses.team == null) teamSetup(draft);
        }
        options.setImageTintList(ColorStateList.valueOf(ses.awake || ses.schedule != null || !ses.allowed.isEmpty() ? ACCENT : MUTED));
        if (hint != null) hint.setText(hintText());
        // (a team's members can work while the chat's own agent doesn't: the line and its Stop are theirs then)
        Sessions.Session busy = ses.running || ses.team == null || !ses.parent.isEmpty() ? null : workingMember();
        strip.setVisibility(ses.running || busy != null ? View.VISIBLE : View.GONE);
        input.setHint(ses.running ? getString(R.string.chat_input_hint_running) : getString(R.string.chat_input_hint, hintName()));
        stripText.setText(stripLine(busy));
        paintSkip(busy);
        paintEngineCard(busy);
        strip.removeCallbacks(stripTick);
        if (resumed && ses.running && busy == null) strip.postDelayed(stripTick, onPhoneChat() && OnPhone.busy() ? LIVE_TICK_MS : STRIP_TICK_MS);
        if (log != null) {
            log.sync();
            if (ses.running) log.setLive(true);
            else log.finish();
        }
        syncLiveThoughts();
        renderApproval();
        renderLater();
        renderInterrupted();
        renderAutoWait();
        onBrowserChanged();
        paintLive();
        if (resumed) restoreUnsent(ses);
    }

    /** Notes the user added before pressing Stop go back into the message box, to send or delete. */
    private void restoreUnsent(Sessions.Session ses) {
        if (ses.running) return;
        String text = hub.takeUnsent(ses);
        if (text == null) return;
        String now = input.getText().toString();
        input.setText(now.trim().isEmpty() ? text : now + "\n" + text);
        input.setSelection(input.length());
    }

    /** The live card shows while the background browser runs and this chat has a tab in it. */
    @Override
    public void onBrowserChanged() {
        if (browser == null) return;
        boolean on = Browser.available(this) && Browser.running() && Browser.hasTab(ses.id);
        browser.setVisibility(on ? View.VISIBLE : View.GONE);
        browser.setShown(on && resumed);
        if (on) browser.refresh();
    }

    private String shownApproval;
    private final Runnable waitingChanged = this::renderApproval;

    /** This chat's reply waiting in the user's list (a notification rule's run), or null. */
    private Waiting.Item waiting() {
        for (Waiting.Item it : Waiting.all(this)) if (it.chat.equals(ses.id)) return it;
        return null;
    }

    private void renderApproval() {
        BuddyService svc = BuddyService.get();
        String ask = svc != null && svc.bubble() != null && svc.bubble().pendingChat() == ses ? svc.bubble().pendingConfirmText() : null;
        java.util.List<String> options = ask == null ? null : svc.bubble().pendingOptions();
        long[] countdown = ask == null ? new long[]{0, 0} : svc.bubble().countdown();
        Waiting.Item waiting = ask == null ? waiting() : null; // no card now: its reply may wait in the list
        String key = ask != null ? ask + (options == null ? "" : "\u0000" + options) + (countdown[0] > 0 ? "\u0001" : "")
                : waiting != null ? "\u0002" + waiting.at + Waiting.state(waiting) : null;
        if (key == null ? shownApproval == null : key.equals(shownApproval)) return;
        shownApproval = key;
        approval.removeAllViews();
        if (waiting != null) approval.addView(WaitingActivity.card(this, waiting, true), full());
        if (ask == null) return;
        LinearLayout card = column(this);
        card.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        card.setBackground(outlined(this, CARD, 20, Theme.withAlpha(ACCENT, 0x73), 1));
        LinearLayout hr = row(this);
        hr.addView(icon(this, R.drawable.ms_shield_person, ACCENT_TEXT, 18));
        TextView lab = text(this, getString(options != null ? R.string.chat_card_question : R.string.chat_card_needs_ok), 12, ACCENT_TEXT);
        lab.setTypeface(sans(this, 600));
        lab.setLetterSpacing(0.06f);
        lab.setPaddingRelative(dp(this, 8), 0, 0, 0);
        hr.addView(lab);
        card.addView(hr);
        TextView well = text(this, ask, 14, TEXT);
        well.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        // long texts scroll inside the card, so its buttons always stay on screen
        final int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.3f);
        ScrollView ws = new ScrollView(this) {
            @Override
            protected void onMeasure(int w, int h) {
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
            }
        };
        ws.setBackground(rounded(this, BG, 12));
        ws.addView(well);
        LinearLayout.LayoutParams wp = full();
        wp.topMargin = dp(this, 10);
        wp.bottomMargin = dp(this, 12);
        card.addView(ws, wp);
        if (options != null) {
            renderQuestion(card, options);
            approval.addView(card, full());
            return;
        }
        if (countdown[0] > 0) card.addView(countdownView(countdown), full());
        LinearLayout btns = new FitRow(this, dp(this, 8)); // (stacked when the buttons don't fit: issue #69)
        btns.setGravity(Gravity.CENTER_VERTICAL);
        Button deny = button(this, getString(R.string.chat_deny), false);
        deny.setTextColor(ERR);
        deny.setBackground(rounded(this, ERR_SOFT, 12));
        Button change = button(this, getString(R.string.chat_change), false);
        Button ok = button(this, getString(R.string.chat_approve), true);
        btns.addView(deny, new LinearLayout.LayoutParams(0, dp(this, 44), 1));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(this, 44), 1);
        cp.setMarginStart(dp(this, 10));
        btns.addView(change, cp);
        LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(0, dp(this, 44), 1);
        op.setMarginStart(dp(this, 10));
        btns.addView(ok, op);
        card.addView(btns, full());
        deny.setOnClickListener(v -> answer(false));
        ok.setOnClickListener(v -> answer(true));
        change.setOnClickListener(v -> askChange(card, btns));
        approval.addView(card, full());
    }

    /** A question from the ask tool: a button per answer, then Skip and "Type my own answer". */
    private void renderQuestion(LinearLayout card, java.util.List<String> options) {
        LinearLayout opts = column(this);
        for (String o : options) {
            Button b = button(this, o, false);
            b.setSingleLine(false);
            b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            b.setBackground(outlined(this, CARD2, 12, Theme.withAlpha(ACCENT, 0x40), 1));
            b.setOnClickListener(v -> {
                BuddyService svc = BuddyService.get();
                if (svc != null && svc.bubble() != null) svc.bubble().pickFromApp(o);
                renderApproval();
            });
            LinearLayout.LayoutParams bp = full();
            bp.bottomMargin = dp(this, 8);
            opts.addView(b, bp);
        }
        card.addView(opts, full());
        LinearLayout btns = new FitRow(this, dp(this, 8)); // (stacked when the buttons don't fit: issue #69)
        btns.setGravity(Gravity.CENTER_VERTICAL);
        Button skip = button(this, getString(R.string.chat_skip), false);
        Button own = button(this, getString(R.string.chat_type_own_answer), false);
        btns.addView(skip, new LinearLayout.LayoutParams(0, dp(this, 44), 1));
        LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(0, dp(this, 44), 2);
        op.setMarginStart(dp(this, 10));
        btns.addView(own, op);
        LinearLayout.LayoutParams rp = full();
        rp.topMargin = dp(this, 4);
        card.addView(btns, rp);
        skip.setOnClickListener(v -> answer(false));
        own.setOnClickListener(v -> {
            opts.setVisibility(View.GONE);
            askChange(card, btns, true);
        });
    }

    /** Change: the user writes what to adjust, and the agent gets it back instead of a yes/no. */
    private void askChange(LinearLayout card, LinearLayout btns) {
        askChange(card, btns, false);
    }

    /** answering: the same box types an answer to a question instead. */
    private void askChange(LinearLayout card, LinearLayout btns, boolean answering) {
        BuddyService bs = BuddyService.get();
        if (bs != null && bs.bubble() != null) bs.bubble().stopCountdown(); // no approving itself while the user writes
        btns.setVisibility(View.GONE);
        EditText what = new EditText(this);
        Ui.caret(what);
        what.setHint(answering ? R.string.chat_answer_hint : R.string.chat_change_hint);
        what.setHintTextColor(MUTED);
        what.setTextColor(TEXT);
        what.setTextSize(15);
        what.setMinLines(2);
        what.setMaxLines(6);
        what.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        what.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        what.setBackground(rounded(this, BG, 12));
        card.addView(what, full());
        LinearLayout row = new FitRow(this, dp(this, 8)); // (stacked when they don't fit: issue #69)
        row.setGravity(Gravity.CENTER_VERTICAL);
        Button back = button(this, getString(R.string.chat_back), false);
        Button send = button(this, getString(answering ? R.string.chat_send_answer : R.string.chat_send_change), true);
        row.addView(back, new LinearLayout.LayoutParams(0, dp(this, 44), 1));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(this, 44), 1);
        sp.setMarginStart(dp(this, 10));
        row.addView(send, sp);
        LinearLayout.LayoutParams rp = full();
        rp.topMargin = dp(this, 10);
        card.addView(row, rp);
        back.setOnClickListener(v -> {
            card.removeView(what);
            card.removeView(row);
            btns.setVisibility(View.VISIBLE);
            if (answering) { // redraw the answer buttons
                shownApproval = null;
                renderApproval();
            }
        });
        send.setOnClickListener(v -> {
            String text = what.getText().toString().trim();
            if (text.isEmpty()) {
                what.requestFocus();
                return;
            }
            BuddyService svc = BuddyService.get();
            if (svc != null && svc.bubble() != null) svc.bubble().changeFromApp(text);
            renderApproval();
        });
        what.requestFocus();
        what.postDelayed(() -> getSystemService(android.view.inputmethod.InputMethodManager.class)
                .showSoftInput(what, 0), 150);
    }

    /** A notification rule's countdown on the card, as in the bubble: it approves itself at the end; a tap stops it. */
    private View countdownView(long[] cd) {
        LinearLayout box = column(this);
        box.setPaddingRelative(0, 0, 0, dp(this, 12));
        android.widget.ProgressBar bar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(CARD2));
        box.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 6)));
        TextView t = text(this, "", 13, MUTED);
        t.setPaddingRelative(0, dp(this, 6), 0, 0);
        box.addView(t);
        box.setOnClickListener(v -> {
            BuddyService svc = BuddyService.get();
            if (svc != null && svc.bubble() != null) svc.bubble().stopCountdown();
        });
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                BuddyService svc = BuddyService.get();
                long[] now = svc == null || svc.bubble() == null ? new long[]{0, 0} : svc.bubble().countdown();
                long left = now[0] - android.os.SystemClock.elapsedRealtime();
                if (now[0] == 0 || left <= 0) {
                    box.setVisibility(View.GONE);
                    return;
                }
                bar.setProgress((int) (1000 * left / now[1]));
                t.setText(getString(R.string.card_countdown, (int) ((left + 999) / 1000)));
                if (box.isAttachedToWindow()) box.postDelayed(this, 50);
            }
        };
        tick.run(); // draws it now; the loop starts once it's on screen
        box.post(tick);
        return box;
    }

    private void answer(boolean approved) {
        BuddyService svc = BuddyService.get();
        if (svc != null && svc.bubble() != null) svc.bubble().answerFromApp(approved);
        renderApproval();
    }

    /**
     * A message; in a chat with a team, the user's with who it went to over it, and what the leader or a member said
     * in a frame of its colour, under its name, with the message it answers.
     */
    private void show(Sessions.Msg m) {
        boolean framed = !m.fromName.isEmpty() && (m.kind == Bubble.Kind.BUDDY || m.kind == Bubble.Kind.ERROR);
        // a member's plain answer may join a round (see fold); anything else ends the round
        boolean foldable = framed && m.kind == Bubble.Kind.BUDDY && !m.from.isEmpty() && !m.direct && m.files.isEmpty()
                && m.linux.isEmpty() && ses.member.isEmpty();
        if (!foldable) round = null;
        if ((framed || (m.kind == Bubble.Kind.USER && !m.to.isEmpty())) && log != null) {
            log.finish();
            log = null;
        }
        if (m.kind == Bubble.Kind.USER && !m.to.isEmpty()) {
            TextView to = monoText(this, "→ " + m.to, 11, MUTED);
            LinearLayout.LayoutParams tp = wrap();
            tp.gravity = Gravity.END;
            tp.topMargin = dp(this, 12);
            tp.bottomMargin = -dp(this, 8); // close to its message
            messages.addView(to, tp);
        }
        int before = messages.getChildCount();
        showPlain(m);
        if (!framed || messages.getChildCount() <= before) return;
        java.util.List<View> made = new java.util.ArrayList<>();
        for (int i = before; i < messages.getChildCount(); i++) made.add(messages.getChildAt(i));
        int color = m.from.isEmpty() ? Team.leaderColor(this) : Team.color(this, m.color);
        LinearLayout f = TeamUi.frame(this, m.fromName, m.fromOn, color,
                m.quoteFrom.isEmpty() ? getString(R.string.team_you) : m.quoteFrom, m.quote);
        for (View v : made) {
            messages.removeView(v);
            LinearLayout.LayoutParams p = full();
            p.topMargin = dp(this, 6);
            f.addView(v, p);
        }
        LinearLayout.LayoutParams fp = full();
        fp.topMargin = dp(this, 12);
        messages.addView(f, fp);
        if (foldable) fold(m, f);
    }

    /** Member answers that came one after another: folded into one card until Show all (see TeamUi.round). */
    private static final class Round {
        final java.util.List<Sessions.Msg> msgs = new java.util.ArrayList<>();
        final java.util.List<View> frames = new java.util.ArrayList<>();
        View card;
    }

    private Round round;
    /** Rounds the user unfolded (by their first answer): they stay open when the chat is drawn again. */
    private final java.util.Set<Sessions.Msg> roundsOpen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    private void fold(Sessions.Msg m, View frame) {
        if (round == null) round = new Round();
        final Round rd = round;
        rd.msgs.add(m);
        rd.frames.add(frame);
        if (rd.msgs.size() < 2 || roundsOpen.contains(rd.msgs.get(0))) return;
        int at = rd.card != null ? messages.indexOfChild(rd.card) : messages.indexOfChild(rd.frames.get(0));
        if (rd.card != null) messages.removeView(rd.card);
        java.util.List<Object[]> who = new java.util.ArrayList<>();
        for (Sessions.Msg x : rd.msgs) who.add(new Object[]{x.fromName, Team.color(this, x.color), Ui.linkText(x.text).replace('\n', ' ').trim(), x.from});
        rd.card = TeamUi.round(this, who, () -> { // Show all: the answers as they came
            roundsOpen.add(rd.msgs.get(0));
            messages.removeView(rd.card);
            rd.card = null;
            for (View v : rd.frames) v.setVisibility(View.VISIBLE);
        });
        for (View v : rd.frames) v.setVisibility(View.GONE);
        LinearLayout.LayoutParams cp = full();
        cp.topMargin = dp(this, 12);
        messages.addView(rd.card, Math.max(0, at), cp);
    }

    private void showPlain(Sessions.Msg m) {
        if (m.scheduled) { // sent by Buddy at the chat's scheduled time: a small "Scheduled" over it
            if (log != null) {
                log.finish();
                log = null;
            }
            LinearLayout tag = row(this);
            tag.setGravity(Gravity.CENTER_VERTICAL);
            tag.addView(icon(this, R.drawable.ms_schedule, MUTED, 14));
            TextView tt = monoText(this, getString(R.string.schedule_marker), 11, MUTED);
            tt.setPaddingRelative(dp(this, 4), 0, 0, 0);
            tag.addView(tt);
            LinearLayout.LayoutParams tp = wrap();
            tp.gravity = Gravity.END;
            tp.topMargin = dp(this, 12);
            tp.bottomMargin = -dp(this, 8); // close to its message
            messages.addView(tag, tp);
        }
        if (m.kind == Bubble.Kind.USER && (!m.files.isEmpty() || !m.linux.isEmpty())) {
            if (log != null) {
                log.finish();
                log = null;
            }
            LinearLayout col = column(this);
            col.setGravity(Gravity.END);
            for (String id : m.files) {
                LinearLayout.LayoutParams fp = wrap();
                fp.gravity = Gravity.END;
                fp.bottomMargin = dp(this, 4);
                View av = attachmentView(id, true);
                if (m.text.isEmpty()) messageMenuOnLongPress(av, m); // only files: copy, quote, edit, fork from them
                col.addView(av, fp);
            }
            for (String path : m.linux) { // a file in the chat's Linux tools: a chip that opens Files where it is
                LinearLayout.LayoutParams fp = wrap();
                fp.gravity = Gravity.END;
                fp.bottomMargin = dp(this, 4);
                View lv = linuxFileChip(path);
                if (m.text.isEmpty() && m.files.isEmpty()) messageMenuOnLongPress(lv, m);
                col.addView(lv, fp);
            }
            if (!m.text.isEmpty()) {
                View tv = userBubble(m.text);
                swipeToQuote(tv, m.text);
                messageMenuOnLongPress(tv, m);
                LinearLayout.LayoutParams tp = wrap();
                tp.gravity = Gravity.END;
                col.addView(tv, tp);
            }
            if (m.edited) { // marked under it, as one without files
                LinearLayout.LayoutParams ep = wrap();
                ep.gravity = Gravity.END;
                col.addView(editedMark(), ep);
            }
            LinearLayout.LayoutParams p = full();
            p.topMargin = dp(this, 12);
            messages.addView(col, p);
            return;
        }
        if (!m.text.isEmpty() || m.files.isEmpty()) show(m.kind, m.text, m);
        if (m.kind == Bubble.Kind.BUDDY) { // pictures the reply names (see ChatHub.pictures), under it
            for (String id : m.files) {
                LinearLayout.LayoutParams fp = wrap();
                fp.setMarginStart(dp(this, 4));
                fp.topMargin = dp(this, 6);
                messages.addView(attachmentView(id, true), fp);
            }
        }
    }

    /** A sent message's file in Linux tools: its name and where it is, as an attachment's chip looks. */
    private View linuxFileChip(final String path) {
        LinearLayout chip = row(this);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPaddingRelative(dp(this, 10), dp(this, 8), dp(this, 12), dp(this, 8));
        chip.setBackground(corners(this, USER, 16, 16, 6, 16));
        chip.addView(icon(this, R.drawable.ms_terminal, TEXT, 20));
        LinearLayout tx = column(this);
        tx.setPaddingRelative(dp(this, 8), 0, 0, 0);
        TextView name = single(text(this, path.substring(path.lastIndexOf('/') + 1), 14, TEXT));
        name.setMaxWidth(dp(this, 220));
        tx.addView(name);
        tx.addView(single(text(this, getString(R.string.chat_attach_in_linux), 12, TEXT2)));
        chip.addView(tx);
        chip.setOnClickListener(v -> openFiles(path.substring(0, Math.max(1, path.lastIndexOf('/'))))); // its folder
        return chip;
    }

    // --------------------------------------------------------- attachments

    private void attachSheet() {
        LinearLayout c = column(this);
        TextView h = title(this, getString(R.string.chat_attach), 18);
        h.setPaddingRelative(0, 0, 0, dp(this, 8));
        c.addView(h);
        final Dialog[] d = new Dialog[1];
        Object[][] opts = {
                {R.drawable.ms_photo_camera, getString(R.string.chat_attach_camera), getString(R.string.chat_attach_camera_sub)},
                {R.drawable.ms_image, getString(R.string.chat_attach_photos), getString(R.string.chat_attach_photos_sub)},
                // with Linux tools on, a file too big to attach goes straight to the chat's Linux folder (issue #76):
                // one way to add a file, whatever its size
                {R.drawable.ms_description, getString(R.string.chat_attach_files), getString(linuxFiles()
                        ? R.string.chat_attach_files_linux_sub : R.string.chat_attach_files_sub)},
        };
        for (int i = 0; i < opts.length; i++) {
            final int which = i;
            LinearLayout r = row(this);
            r.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 12));
            r.setBackgroundResource(ripple(this, false));
            FrameLayout ic = new FrameLayout(this);
            ic.setBackground(rounded(this, ACCENT_SOFT, 12));
            ic.addView(icon(this, (Integer) opts[i][0], ACCENT_TEXT, 22),
                    new FrameLayout.LayoutParams(dp(this, 22), dp(this, 22), Gravity.CENTER));
            r.addView(ic, new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
            LinearLayout t = column(this);
            t.setPaddingRelative(dp(this, 14), 0, 0, 0);
            t.addView(title(this, (String) opts[i][1], 15));
            t.addView(text(this, (String) opts[i][2], 13, MUTED));
            r.addView(t, weight1());
            r.setOnClickListener(v -> {
                d[0].dismiss();
                pick(which);
            });
            c.addView(r, full());
        }
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    private void pick(int which) {
        try {
            if (which == 0) {
                android.content.Intent i = new android.content.Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
                android.net.Uri out = FilesProvider.captureUri();
                FilesProvider.captureFile(this).delete();
                i.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, out);
                i.setClipData(ClipData.newRawUri("photo", out));
                i.addFlags(android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION | android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(i, REQ_CAMERA);
            } else if (which == 1) {
                android.content.Intent i;
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    i = new android.content.Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
                            .putExtra(android.provider.MediaStore.EXTRA_PICK_IMAGES_MAX, 10);
                } else {
                    i = new android.content.Intent(android.content.Intent.ACTION_GET_CONTENT).setType("image/*")
                            .putExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                startActivityForResult(i, REQ_PHOTOS);
            } else {
                android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("*/*")
                        .putExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE, true);
                startActivityForResult(i, REQ_FILES);
            }
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, R.string.chat_no_app_for_action, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int code, int result, android.content.Intent data) {
        super.onActivityResult(code, result, data);
        if (code == REQ_BROWSE) { // back from Files
            // (a file deleted there can't stay named in the next message)
            for (String p : new java.util.ArrayList<>(pendingLinux)) {
                try {
                    if (FilePlaces.stat(FilePlaces.fromLinux(this, p)) == null) pendingLinux.remove(p);
                } catch (java.io.IOException ignored) {
                }
            }
            renderTray();
            if (result == RESULT_OK && data != null) mention(data.getStringArrayListExtra(FilesActivity.EXTRA_MENTION));
            return;
        }
        if (result != RESULT_OK) return;
        final java.util.List<android.net.Uri> uris = new java.util.ArrayList<>();
        if (code == REQ_CAMERA) {
            if (FilesProvider.captureFile(this).length() > 0) uris.add(FilesProvider.captureUri());
        } else if (data != null) {
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
        }
        if (uris.isEmpty()) return;
        addFiles(uris, null);
    }

    /** Whether this chat can take files for Linux tools: its own chat (not a sub-agent's) with them on, not lite. */
    private boolean linuxFiles() {
        return ses.dev && !Lite.on(ses) && ses.parent.isEmpty() && Linux.installed(this);
    }

    /**
     * The row of a file on its way to Linux tools, every half second while there is one; when one is done, its path
     * goes into the message box ("unpack it" is then all there is to type).
     */
    private void paintSending() {
        sending.removeCallbacks(sendingTick);
        // (the job first: a file's path is ready before its job ends, so none is missed between the two)
        LinuxFiles.Job j = LinuxFiles.current(ses.id);
        java.util.List<String> paths = LinuxFiles.takeReady(ses.id);
        if (!paths.isEmpty()) { // a chip each, like an attachment; the path goes to the agent with the message
            pendingLinux.addAll(paths);
            renderTray();
        }
        sending.setVisibility(j == null ? View.GONE : View.VISIBLE);
        if (j == null) return;
        int more = LinuxFiles.count(ses.id) - 1;
        String line = getString(R.string.linux_file_sending, j.name) + " · " + LinuxFiles.progress(this, j);
        if (more > 0) line += " · " + getResources().getQuantityString(R.plurals.linux_file_more, more, more);
        sendingText.setText(line);
        sendingBar.setIndeterminate(j.size <= 0);
        if (j.size > 0) sendingBar.setProgress((int) Math.min(1000, j.done * 1000 / j.size));
        if (resumed) sending.postDelayed(sendingTick, 500);
    }

    /** Copies picked or pasted files into Buddy's storage and adds them to the next message; then done, if any. */
    private void addFiles(java.util.List<android.net.Uri> uris, Runnable done) {
        Toast.makeText(this, uris.size() == 1 ? getString(R.string.chat_adding)
                : getResources().getQuantityString(R.plurals.chat_adding_files, uris.size(), uris.size()), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            java.util.List<String> ids = new java.util.ArrayList<>();
            final java.util.List<android.net.Uri> big = new java.util.ArrayList<>();
            String err = null;
            for (android.net.Uri u : uris) {
                try {
                    ids.add(Attachments.importUri(this, u));
                } catch (Attachments.TooLarge e) {
                    if (linuxFiles()) big.add(u); // too big for the model to read: for the chat's Linux tools instead
                    else err = e.getMessage();
                } catch (Exception e) {
                    err = e.getMessage();
                }
            }
            // (opened at once, while the picker's grant holds; the copy itself goes on when this screen is left)
            if (!big.isEmpty()) {
                String e2 = LinuxFiles.send(this, ses.id, big);
                if (e2 != null) err = e2;
            }
            final String error = err;
            runOnUiThread(() -> {
                if (done != null) done.run();
                // made again meanwhile (the phone turned, issue #148): the files go to the chat's new screen
                ChatActivity to = isDestroyed() && !isFinishing() ? SCREENS.get(ses.id) : this;
                if (to == null || to.isFinishing()) return;
                to.pending.addAll(ids);
                to.renderTray();
                if (!big.isEmpty()) {
                    Toast.makeText(to, R.string.chat_attach_big_to_linux, Toast.LENGTH_LONG).show();
                    to.paintSending();
                }
                if (error != null) Toast.makeText(to, error, Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private void renderTray() {
        tray.removeAllViews();
        trayScroll.setVisibility(pending.isEmpty() && pendingLinux.isEmpty() ? View.GONE : View.VISIBLE);
        for (final String path : new java.util.ArrayList<>(pendingLinux)) {
            FrameLayout f = new FrameLayout(this);
            LinearLayout chip = row(this);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPaddingRelative(dp(this, 10), dp(this, 8), dp(this, 12), dp(this, 8));
            chip.setBackground(outlined(this, CARD, 14, OUTLINE, 1));
            chip.addView(icon(this, R.drawable.ms_terminal, ACCENT_TEXT, 20));
            LinearLayout tx = column(this);
            tx.setPaddingRelative(dp(this, 8), 0, dp(this, 18), 0);
            TextView name = single(text(this, path.substring(path.lastIndexOf('/') + 1), 14, TEXT));
            name.setMaxWidth(dp(this, 200));
            tx.addView(name);
            tx.addView(single(text(this, getString(R.string.chat_attach_in_linux), 12, MUTED)));
            chip.addView(tx);
            chip.setMinimumHeight(dp(this, 64));
            // a tap shows it where it is, on the Files screen
            chip.setOnClickListener(v -> openFiles(path.substring(0, Math.max(1, path.lastIndexOf('/')))));
            f.addView(chip);
            ImageButton x = new ImageButton(this);
            x.setImageResource(R.drawable.ms_close);
            x.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
            x.setScaleType(ImageView.ScaleType.FIT_CENTER);
            x.setPaddingRelative(dp(this, 3), dp(this, 3), dp(this, 3), dp(this, 3));
            x.setBackground(oval(0xB3000000));
            x.setContentDescription(getString(R.string.chat_attachment_remove));
            x.setOnClickListener(v -> { // (the file stays in the chat's Linux folder; only this message leaves it out)
                pendingLinux.remove(path);
                renderTray();
            });
            FrameLayout.LayoutParams xp = new FrameLayout.LayoutParams(dp(this, 22), dp(this, 22), Gravity.TOP | Gravity.END);
            xp.setMargins(0, dp(this, 4), dp(this, 4), 0);
            f.addView(x, xp);
            LinearLayout.LayoutParams p = wrap();
            p.setMarginEnd(dp(this, 8));
            tray.addView(f, p);
        }
        for (final String id : new java.util.ArrayList<>(pending)) {
            FrameLayout f = new FrameLayout(this);
            f.addView(attachmentView(id, false));
            ImageButton x = new ImageButton(this);
            x.setImageResource(R.drawable.ms_close);
            x.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
            x.setScaleType(ImageView.ScaleType.FIT_CENTER);
            x.setPaddingRelative(dp(this, 3), dp(this, 3), dp(this, 3), dp(this, 3));
            x.setBackground(oval(0xB3000000));
            x.setContentDescription(getString(R.string.chat_attachment_remove));
            x.setOnClickListener(v -> {
                pending.remove(id);
                renderTray();
            });
            FrameLayout.LayoutParams xp = new FrameLayout.LayoutParams(dp(this, 22), dp(this, 22), Gravity.TOP | Gravity.END);
            xp.setMargins(0, dp(this, 4), dp(this, 4), 0);
            f.addView(x, xp);
            LinearLayout.LayoutParams p = wrap();
            p.setMarginEnd(dp(this, 8));
            tray.addView(f, p);
        }
        paintSend();
    }

    /** A photo thumbnail (rounded) or a file chip; tapping opens it in another app. */
    private View attachmentView(final String id, boolean inThread) {
        View v;
        if (Attachments.isImage(id)) {
            ImageView iv = new ImageView(this);
            int side = dp(this, inThread ? 180 : 64);
            android.graphics.Bitmap b = Attachments.thumb(this, id, side);
            if (b != null) iv.setImageBitmap(b);
            else iv.setBackground(rounded(this, CARD2, 14));
            if (inThread) Attachments.playGif(this, id, iv, b);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setClipToOutline(true);
            iv.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View view, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(ChatActivity.this, inThread ? 18 : 14));
                }
            });
            int h = side;
            if (inThread && b != null && b.getWidth() > 0) h = Math.min(dp(this, 240), side * b.getHeight() / b.getWidth());
            iv.setLayoutParams(new LinearLayout.LayoutParams(side, h));
            v = iv;
        } else {
            LinearLayout chip = row(this);
            chip.setPaddingRelative(dp(this, 10), dp(this, 8), dp(this, 12), dp(this, 8));
            chip.setBackground(inThread ? corners(this, USER, 16, 16, 6, 16) : outlined(this, CARD, 14, OUTLINE, 1));
            chip.addView(icon(this, R.drawable.ms_description, inThread ? TEXT : ACCENT_TEXT, 20));
            TextView t = single(text(this, Attachments.name(id), 14, TEXT));
            t.setMaxWidth(dp(this, 200));
            t.setPaddingRelative(dp(this, 8), 0, inThread ? 0 : dp(this, 18), 0);
            chip.addView(t);
            chip.setMinimumHeight(dp(this, inThread ? 0 : 64));
            v = chip;
        }
        v.setOnClickListener(x -> openAttachment(id));
        return v;
    }

    private void openAttachment(String id) {
        android.net.Uri u = FilesProvider.attachmentUri(id);
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW)
                .setDataAndType(u, getContentResolver().getType(u))
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.chat_no_app_for_file, Attachments.name(id)), Toast.LENGTH_SHORT).show();
        }
    }

    /** m: the message drawn, for its long press and marks (null: none, e.g. a line added live). */
    private void show(Bubble.Kind kind, final String text, final Sessions.Msg m) {
        if (kind == Bubble.Kind.STEP) {
            if (log == null) {
                log = new ToolLog();
                LinearLayout.LayoutParams lp = full();
                lp.topMargin = dp(this, 12);
                messages.addView(log.view, lp);
            }
            log.add(text, m);
            log.setLive(ses.running);
            return;
        }
        if (log != null) {
            log.finish();
            log = null;
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(this, 12);
        View v;
        switch (kind) {
            case USER: {
                View tv = userBubble(text);
                swipeToQuote(tv, text);
                if (m != null) {
                    messageMenuOnLongPress(tv, m); // copy, quote, edit, fork (issue #44)
                } else {
                    copyOnLongPress(tv, text);
                }
                p.gravity = Gravity.END;
                if (m != null && m.edited) { // marked under it
                    LinearLayout col = column(this);
                    col.setGravity(Gravity.END);
                    col.addView(tv, wrap());
                    col.addView(editedMark(), wrap());
                    v = col;
                    break;
                }
                v = tv;
                break;
            }
            case BUDDY: { // Buddy 3: replies read as plain text on the page, no bubble
                java.util.List<String[]> parts = Ui.tableParts(text);
                if (parts.size() == 1 && "text".equals(parts.get(0)[0])) {
                    v = replyText(text);
                } else { // a reply with tables: its text and its tables, one under the other
                    LinearLayout col = column(this);
                    for (String[] part : parts) {
                        // a long press on a table copies it whole (as the agent wrote it); its text isn't selectable
                        // cell by cell, which would only ever copy one cell
                        View pv = "table".equals(part[0]) ? Ui.tableView(this, part[1], null, cell -> {
                            CharSequence shown = cell.getText();
                            if (shown.toString().matches("(?s).*(://|www\\.|@).*")) links(cell);
                            if (shown instanceof android.text.Spanned && ((android.text.Spanned) shown)
                                    .getSpans(0, shown.length(), Ui.LinkSpan.class).length > 0) {
                                cell.setLinkTextColor(ACCENT_TEXT);
                                cell.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
                            }
                            copyOnLongPress(cell, part[1]);
                        }) : "quote".equals(part[0]) ? Ui.quoteBox(this, replyText(part[1]), part[1],
                                () -> Toast.makeText(this, R.string.chat_copied, Toast.LENGTH_SHORT).show())
                                // a formula on lines of its own: a long press copies it as written, like a table
                                : "math".equals(part[0]) ? Ui.mathBlock(this, part[1], part[2], f -> copyOnLongPress(f, part[1]))
                                : replyText(part[1]);
                        LinearLayout.LayoutParams pp = "table".equals(part[0]) ? wrap() : full();
                        if (col.getChildCount() > 0) pp.topMargin = dp(this, 10);
                        if ("table".equals(part[0]) || "math".equals(part[0])) pp.setMarginStart(dp(this, 4));
                        col.addView(pv, pp);
                    }
                    v = col;
                }
                // a small icon under the reply copies all of it, as the agent wrote it: a selection can't reach
                // past a table, and nothing else copies a whole reply here
                LinearLayout whole = column(this);
                whole.addView(v, full());
                android.widget.ImageButton copy = new android.widget.ImageButton(this);
                copy.setImageResource(R.drawable.ms_content_copy);
                copy.setImageTintList(android.content.res.ColorStateList.valueOf(MUTED));
                copy.setContentDescription(getString(R.string.chat_copy_whole_reply));
                copy.setScaleType(ImageView.ScaleType.FIT_CENTER);
                copy.setPadding(dp(this, 9), dp(this, 9), dp(this, 9), dp(this, 9)); // a 16dp icon in a 34dp target
                copy.setBackgroundResource(Ui.ripple(this, true));
                copy.setOnClickListener(x -> {
                    getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Buddy", text));
                    Toast.makeText(this, R.string.chat_copied, Toast.LENGTH_SHORT).show();
                });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(this, 34), dp(this, 34));
                cp.setMarginStart(-dp(this, 5)); // the icon itself in line with the text
                LinearLayout acts = row(this);
                acts.addView(copy, cp);
                // and quote it into the message box, or fork the chat from here (issue #44); the reply's own text
                // is selectable, so these are buttons rather than a long press
                final Sessions.Msg reply = m;
                swipeToQuote(v, text);
                acts.addView(replyAction(R.drawable.ms_format_quote, R.string.chat_quote, x -> quote(text)),
                        new LinearLayout.LayoutParams(dp(this, 34), dp(this, 34)));
                if (reply != null && ses.parent.isEmpty()) {
                    acts.addView(replyAction(R.drawable.ms_call_split, R.string.chat_fork, x -> fork(reply)),
                            new LinearLayout.LayoutParams(dp(this, 34), dp(this, 34)));
                }
                whole.addView(acts, wrap());
                v = whole;
                p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                p.topMargin = dp(this, 14);
                break;
            }
            case NOTE: { // something that changed in the chat itself (its agent), not a step of a run
                TextView tv = text(this, text, 12, MUTED);
                tv.setGravity(Gravity.CENTER);
                p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                v = tv;
                break;
            }
            default: { // ERROR
                LinearLayout r = row(this);
                r.setGravity(Gravity.TOP);
                r.addView(icon(this, R.drawable.ms_error, ERR, 18));
                TextView tv = text(this, text, 13, ERR);
                tv.setPaddingRelative(dp(this, 8), 0, 0, 0);
                r.addView(tv, weight1());
                copyOnLongPress(r, text);
                p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                v = r;
            }
        }
        messages.addView(v, p);
    }

    /** A reply's text (or the text between its tables): Markdown, selectable, links tappable. */
    /** The user's message in its bubble; one that starts with a quote shows it in a box at the top. */
    private View userBubble(String text) {
        String[] q = splitQuote(text);
        TextView tv = text(this, q != null ? q[1] : text, 15, TEXT);
        tv.setText(Ui.markdown(q != null ? q[1] : text, null)); // Markdown shows as such too (issue #21)
        links(tv);
        MathRender.track(tv); // and formulas (issue #110)
        if (q == null) {
            tv.setMaxWidth(maxBubble);
            tv.setBackground(corners(this, USER, 20, 20, 6, 20));
            tv.setPaddingRelative(dp(this, 14), dp(this, 10), dp(this, 14), dp(this, 10));
            return tv;
        }
        LinearLayout b = column(this);
        b.setBackground(corners(this, USER, 20, 20, 6, 20));
        b.setPaddingRelative(dp(this, 8), dp(this, 8), dp(this, 8), dp(this, 10));
        TextView qt = quoteLine(b, q[0], 0x33000000);
        qt.setMaxWidth(maxBubble - dp(this, 40));
        tv.setMaxWidth(maxBubble - dp(this, 16));
        tv.setPaddingRelative(dp(this, 6), dp(this, 8), dp(this, 6), 0);
        if (!q[1].isEmpty()) b.addView(tv, wrap());
        b.setLongClickable(true); // (so it gets the touches its long press and swipe need)
        return b;
    }

    private TextView replyText(String text) {
        TextView tv = text(this, text, 15, TEXT);
        tv.setTextIsSelectable(true);
        tv.setText(Ui.markdown(text, null)); // **bold**, lists, `code`, [text](url) as a link…
        links(tv);
        MathRender.track(tv); // formulas, drawn as the engine has them (issue #110)
        Ui.copyWithLinks(tv);
        tv.setLineSpacing(0, 1.25f);
        tv.setPaddingRelative(dp(this, 4), dp(this, 2), dp(this, 4), dp(this, 2));
        return tv;
    }

    /** Web links and email addresses become tappable (selectable text stays selectable). */
    private static void links(TextView tv) {
        tv.setAutoLinkMask(android.text.util.Linkify.WEB_URLS | android.text.util.Linkify.EMAIL_ADDRESSES);
        tv.setLinkTextColor(ACCENT_TEXT);
        tv.setText(tv.getText()); // the mask applies on setText
        // (a file's name isn't a web address, though its ending may be a country's: answers.md)
        if (tv.getText() instanceof android.text.Spannable) Ui.dropFileLinks((android.text.Spannable) tv.getText());
    }

    private android.widget.ImageButton replyAction(int icon, int label, View.OnClickListener onClick) {
        android.widget.ImageButton b = new android.widget.ImageButton(this);
        b.setImageResource(icon);
        b.setImageTintList(android.content.res.ColorStateList.valueOf(MUTED));
        b.setContentDescription(getString(label));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPadding(dp(this, 9), dp(this, 9), dp(this, 9), dp(this, 9));
        b.setBackgroundResource(Ui.ripple(this, true));
        b.setOnClickListener(onClick);
        return b;
    }

    /** A long press on the user's own message: Copy, Quote, Edit, Fork from here (issue #44). */
    private void messageMenuOnLongPress(View v, final Sessions.Msg m) {
        v.setOnLongClickListener(x -> {
            LinearLayout c = column(this);
            final Dialog[] d = new Dialog[1];
            java.util.List<Object[]> items = new java.util.ArrayList<>();
            if (!m.text.isEmpty()) { // (files only: nothing to copy or quote)
                items.add(new Object[]{R.drawable.ms_content_copy, R.string.chat_copy, (Runnable) () -> {
                    getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Buddy", m.text));
                    Toast.makeText(this, R.string.chat_copied, Toast.LENGTH_SHORT).show();
                }});
                items.add(new Object[]{R.drawable.ms_format_quote, R.string.chat_quote, (Runnable) () -> quote(m.text)});
            }
            boolean own = ses.parent.isEmpty() && ses.messages.contains(m);
            if (own && !Team.working(hub, ses) && m.editable()) items.add(new Object[]{R.drawable.ms_edit, R.string.chat_edit, (Runnable) () -> editMessage(m, v)});
            if (own) items.add(new Object[]{R.drawable.ms_call_split, R.string.chat_fork, (Runnable) () -> fork(m)});
            for (Object[] it : items) {
                LinearLayout r = row(this);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 12));
                r.setBackgroundResource(ripple(this, false));
                r.addView(icon(this, (Integer) it[0], TEXT, 22));
                TextView t = text(this, getString((Integer) it[1]), 16, TEXT);
                t.setPaddingRelative(dp(this, 16), 0, 0, 0);
                r.addView(t, weight1());
                r.setOnClickListener(y -> {
                    d[0].dismiss();
                    ((Runnable) it[2]).run();
                });
                c.addView(r, full());
            }
            d[0] = bottomSheet(this, c);
            d[0].show();
            return true;
        });
    }

    /** Quote: the text goes into the message box as a Markdown quote, before what's typed there. */
    private void quote(String text) {
        String[] own = splitQuote(text); // a message that quoted another: what it said itself
        String q = (own != null ? own[1] : text).trim();
        if (q.isEmpty()) return;
        if (q.length() > 800) q = q.substring(0, 800).trim() + "…";
        setQuote(q);
        input.requestFocus();
        input.setSelection(input.getText().length());
        getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(input, 0);
    }

    private String quoted;
    private LinearLayout quoteBox;
    private TextView quoteText;

    /** The message quoted into the box (null: none). */
    private void setQuote(String q) {
        quoted = q;
        if (quoteBox == null) return;
        quoteText.setText(q == null ? "" : q);
        quoteBox.setVisibility(q == null ? View.GONE : View.VISIBLE);
    }

    /** A quote's look: an accent bar and the quoted text, muted, in a rounded box of color bg; added to parent. */
    private TextView quoteLine(LinearLayout parent, String q, int bg) {
        LinearLayout box = row(this);
        box.setBackground(rounded(this, bg, 10));
        View bar = new View(this);
        bar.setBackground(rounded(this, ACCENT, 2));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(this, 3), LinearLayout.LayoutParams.MATCH_PARENT);
        bp.setMargins(dp(this, 6), dp(this, 6), 0, dp(this, 6));
        box.addView(bar, bp);
        TextView t = text(this, q, 13, MUTED);
        t.setMaxLines(4);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPaddingRelative(dp(this, 8), dp(this, 6), dp(this, 10), dp(this, 6));
        // in the composer's row it takes the room beside the X; in a bubble, which is as wide as what it holds, its
        // text's own width (a share of "the rest" would be nothing there)
        boolean inRow = parent.getOrientation() == LinearLayout.HORIZONTAL;
        box.addView(t, inRow ? weight1() : wrap());
        parent.addView(box, inRow ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1) : wrap());
        return t;
    }

    /** A message that starts with a quote ("> " lines, then a blank line): {the quote, the rest}; else null. */
    static String[] splitQuote(String text) {
        if (text == null || !text.startsWith(">")) return null;
        String[] lines = text.split("\n", -1);
        StringBuilder q = new StringBuilder();
        int i = 0;
        for (; i < lines.length && lines[i].startsWith(">"); i++) {
            String l = lines[i].substring(1);
            q.append(l.startsWith(" ") ? l.substring(1) : l).append('\n');
        }
        StringBuilder rest = new StringBuilder();
        for (int j = i; j < lines.length; j++) rest.append(lines[j]).append(j < lines.length - 1 ? "\n" : "");
        return new String[]{q.toString().trim(), rest.toString().trim()};
    }

    /** A sideways swipe on a message quotes it, as in messengers: it follows the finger a little, then springs back. */
    private void swipeToQuote(final View v, final String text) {
        final int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        final float[] start = new float[2];
        final boolean[] swiping = {false};
        v.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    start[0] = e.getRawX();
                    start[1] = e.getRawY();
                    swiping[0] = false;
                    return false;
                case android.view.MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - start[0], dy = e.getRawY() - start[1];
                    if (!swiping[0] && Math.abs(dx) > slop * 2 && Math.abs(dx) > Math.abs(dy) * 2) {
                        swiping[0] = true;
                        v.cancelLongPress();
                        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                        android.view.MotionEvent c = android.view.MotionEvent.obtain(e);
                        c.setAction(android.view.MotionEvent.ACTION_CANCEL); // no press, selection or link from it
                        v.onTouchEvent(c);
                        c.recycle();
                    }
                    if (!swiping[0]) return false;
                    float max = dp(this, 72);
                    v.setTranslationX(Math.max(-max, Math.min(max, dx * 0.5f)));
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL: {
                    if (!swiping[0]) return false;
                    swiping[0] = false;
                    boolean go = e.getActionMasked() == android.view.MotionEvent.ACTION_UP
                            && Math.abs(v.getTranslationX()) >= dp(this, 44);
                    v.animate().translationX(0).setDuration(160).start();
                    if (go) {
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK);
                        quote(text);
                    }
                    return true;
                }
                default:
                    return false;
            }
        });
    }

    /** Fork from here: a new chat with this one up to m, opened. */
    private void fork(Sessions.Msg m) {
        Sessions.Session f = hub.fork(ses, ses.messages.indexOf(m));
        if (f == null) return;
        Toast.makeText(this, R.string.chat_forked, Toast.LENGTH_SHORT).show();
        startActivity(new android.content.Intent(this, ChatActivity.class).putExtra("id", f.id));
        finish();
    }

    /** "edited", small under a message the user edited (issue #44). */
    private TextView editedMark() {
        TextView ed = monoText(this, getString(R.string.chat_edited), 11, MUTED);
        ed.setPaddingRelative(0, dp(this, 3), dp(this, 6), 0);
        return ed;
    }

    /** Edit: the user changes their message, and the agent answers again from there. */
    /**
     * Edit your own message where it is (issue #44): its bubble becomes the text field, with Cancel and Ask again under
     * it, as chat apps do. Asked again from there; the chat as it was is kept, archived.
     */
    private void editMessage(final Sessions.Msg m, final View bubble) {
        // the message as a whole, as the chat lists it: a message edited before, or with files, is its bubble in a
        // column only as wide as the bubble, and the editor put in there was squeezed to a word a line, its buttons
        // off the screen (issue #102). The editor takes the whole width in its place; the message is hidden meanwhile
        View whole = bubble;
        while (whole.getParent() instanceof View && whole.getParent() != messages) whole = (View) whole.getParent();
        if (whole.getParent() != messages) return;
        final View row = whole;
        final ViewGroup parent = messages;
        final int at = parent.indexOfChild(row) + 1;
        final ViewGroup.LayoutParams was = row.getLayoutParams();
        LinearLayout box = protect(column(this));
        box.setGravity(Gravity.END);
        final EditText et = new EditText(this);
        Ui.caret(et);
        et.setText(m.text);
        et.setTextColor(TEXT);
        et.setTextSize(15);
        et.setMaxLines(10);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        et.setPaddingRelative(dp(this, 14), dp(this, 10), dp(this, 14), dp(this, 10));
        et.setBackground(outlined(this, USER, 18, ACCENT, 2)); // (your bubble, marked as being edited)
        et.setContentDescription(getString(R.string.chat_edit_title));
        box.addView(et, full());
        TextView info = text(this, getString(R.string.chat_edit_info), 12, MUTED);
        info.setGravity(Gravity.END);
        info.setPaddingRelative(dp(this, 8), dp(this, 6), dp(this, 4), 0);
        box.addView(info, full());
        LinearLayout btns = row(this);
        btns.setPaddingRelative(0, dp(this, 8), 0, 0);
        Button no = button(this, getString(android.R.string.cancel), false);
        Button yes = button(this, getString(R.string.chat_edit_send), true);
        btns.addView(no, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44)));
        LinearLayout.LayoutParams yp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44));
        yp.setMarginStart(dp(this, 8));
        btns.addView(yes, yp);
        box.addView(btns, wrap());
        row.setVisibility(View.GONE);
        LinearLayout.LayoutParams bp = full();
        if (was instanceof ViewGroup.MarginLayoutParams) bp.topMargin = ((ViewGroup.MarginLayoutParams) was).topMargin;
        parent.addView(box, at, bp);
        final android.view.inputmethod.InputMethodManager ime = getSystemService(android.view.inputmethod.InputMethodManager.class);
        final Runnable back = () -> { // as it was
            ime.hideSoftInputFromWindow(et.getWindowToken(), 0);
            parent.removeView(box);
            row.setVisibility(View.VISIBLE);
        };
        no.setOnClickListener(v -> back.run());
        yes.setOnClickListener(v -> {
            String t = et.getText().toString().trim();
            if (t.isEmpty()) return;
            if (ses.running) { // (it started working meanwhile: a message can't be asked again now)
                Toast.makeText(this, R.string.chat_edit_running, Toast.LENGTH_LONG).show();
                return;
            }
            String err = hub.edit(ses, ses.messages.indexOf(m), t);
            if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            if (err != null && !ses.running) { // it didn't go and the chat is as it was: the edited text stays here
                refresh();
                return;
            }
            ime.hideSoftInputFromWindow(et.getWindowToken(), 0);
            showAll(); // the messages after it are gone
            refresh();
            scrollToEnd();
        });
        et.requestFocus();
        et.setSelection(et.getText().length());
        et.postDelayed(() -> ime.showSoftInput(et, 0), 150);
        // its place in view, above the keyboard
        box.postDelayed(() -> scroll.smoothScrollTo(0, Math.max(0, box.getTop() + ((View) box.getParent()).getTop() - dp(this, 80))), 400);
    }

    private void copyOnLongPress(View v, String text) {
        v.setOnLongClickListener(x -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Buddy", text));
            Toast.makeText(this, R.string.chat_copied, Toast.LENGTH_SHORT).show();
            return true;
        });
    }

    private void scrollToEnd() {
        following = true; // (the layout listener keeps it there as what was just added gets its height)
        // a jump: during fullScroll's animation a new message read the chat as scrolled up and didn't follow
        scroll.post(() -> scroll.scrollTo(0, scroll.getChildCount() > 0 ? scroll.getChildAt(0).getHeight() : 0));
    }

    /** Consecutive tool steps, grouped into one collapsible log. */
    private final class ToolLog {
        final LinearLayout view = column(ChatActivity.this);
        final LinearLayout rows = column(ChatActivity.this);
        final TextView count;
        final ImageView chevron;
        int n;
        boolean open, live, userToggled;
        View lastMark;
        /** Each row's message, mark and text, for a step found not done after it was drawn (see sync). */
        final java.util.List<Object[]> drawn = new java.util.ArrayList<>();
        /** The agent's thinking among the steps (not counted as tool calls). */
        final java.util.List<ThoughtRow> thoughts = new java.util.ArrayList<>();
        /** The header's mark: a spinner while the run works, a check once it's done (as each step's). */
        final FrameLayout headMark = new FrameLayout(ChatActivity.this);

        ToolLog() {
            view.setBackground(rounded(ChatActivity.this, CARD, 16));
            view.setClipToOutline(true);
            LinearLayout head = row(ChatActivity.this);
            head.setBackgroundResource(ripple(ChatActivity.this, false));
            head.setPaddingRelative(dp(ChatActivity.this, 14), dp(ChatActivity.this, 10), dp(ChatActivity.this, 10), dp(ChatActivity.this, 10));
            head.addView(headMark, new LinearLayout.LayoutParams(dp(ChatActivity.this, 16), dp(ChatActivity.this, 16)));
            paintHead();
            count = text(ChatActivity.this, "", 13, MUTED);
            count.setPaddingRelative(dp(ChatActivity.this, 8), 0, 0, 0);
            head.addView(count, weight1());
            // "View steps": what each action did, with a picture of the screen after it (see StepLog)
            TextView steps = text(ChatActivity.this, getString(R.string.steps_view), 13, ACCENT_TEXT);
            steps.setTypeface(sans(ChatActivity.this, 600));
            steps.setPaddingRelative(dp(ChatActivity.this, 8), dp(ChatActivity.this, 2), dp(ChatActivity.this, 8), dp(ChatActivity.this, 2));
            steps.setOnClickListener(v -> startActivity(new android.content.Intent(ChatActivity.this, StepsActivity.class)
                    .putExtra("id", ses.id)));
            if (!ses.incognito) head.addView(steps);
            chevron = icon(ChatActivity.this, R.drawable.ms_expand_more, MUTED, 18);
            head.addView(chevron);
            head.setOnClickListener(v -> {
                userToggled = true;
                setOpen(!open);
                // thinking alone: the tap that opens the log opens its thinking too (its header already said it)
                if (n == 0) for (ThoughtRow th : thoughts) th.setOpen(open);
            });
            view.addView(head, full());
            rows.setPaddingRelative(dp(ChatActivity.this, 14), 0, dp(ChatActivity.this, 14), dp(ChatActivity.this, 12));
            view.addView(rows, full());
            setOpen(false);
        }

        void add(String raw, Sessions.Msg msg) {
            if (msg != null && msg.thought != null) { // the agent's thinking: its own row, not a tool call
                if (lastMark != null) swapToCheck(lastMark); // (the step before it is done)
                lastMark = null;
                ThoughtRow th = new ThoughtRow(ChatActivity.this, msg,
                        () -> Toast.makeText(ChatActivity.this, R.string.chat_copied, Toast.LENGTH_SHORT).show());
                thoughts.add(th);
                rows.addView(th.view, full());
                paintCount();
                return;
            }
            n++;
            paintCount();
            if (lastMark != null) swapToCheck(lastMark);
            // a step Buddy refused (ChatHub.REFUSED): a muted cross, never a check mark or a spinner
            final boolean refused = msg != null && msg.notDone;
            final String step = raw;
            String s = step.trim();
            if (s.startsWith("✓ ")) s = s.substring(2); // the row gets its own check mark
            int cut = -1;
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                if (ch == ' ' || ch == ':' || ch == '(') {
                    cut = i;
                    break;
                }
            }
            String name = cut > 0 ? s.substring(0, cut) : s, arg = cut > 0 ? s.substring(cut) : "";
            LinearLayout r = row(ChatActivity.this);
            r.setGravity(Gravity.TOP);
            r.setPaddingRelative(0, dp(ChatActivity.this, 4), 0, dp(ChatActivity.this, 4));
            FrameLayout mark = new FrameLayout(ChatActivity.this);
            r.addView(mark, new LinearLayout.LayoutParams(dp(ChatActivity.this, 16), dp(ChatActivity.this, 16)));
            TextView t = monoText(ChatActivity.this, "", 12, MUTED);
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(name);
            sb.setSpan(new android.text.style.ForegroundColorSpan(TEXT), 0, name.length(), 0);
            sb.append(arg);
            t.setText(sb); // whole: what was typed, sent or run is read here
            t.setPaddingRelative(dp(ChatActivity.this, 8), 0, 0, 0);
            // a long one (a script, a file written in a command) would fill the screen: its first lines, and all of
            // it on a tap (a long press copies it whole either way)
            final boolean longStep = step.length() > 280 || step.split("\n", STEP_LINES + 2).length > STEP_LINES;
            if (longStep) {
                t.setMaxLines(STEP_LINES);
                t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            }
            r.addView(t, weight1());
            copyOnLongPress(r, step);
            // the command the agent is running now: a tap shows what it's doing (issue #81)
            final String cmd = ses.running ? ses.cmd : null;
            final boolean isCommand = cmd != null && step.equals(commandStep(cmd));
            if (isCommand || longStep) {
                r.setBackgroundResource(ripple(ChatActivity.this, false));
                r.setOnClickListener(v -> {
                    if (isCommand && ses.running && cmd.equals(ses.cmd)) commandSheet();
                    else if (longStep) t.setMaxLines(t.getMaxLines() == STEP_LINES ? Integer.MAX_VALUE : STEP_LINES);
                    else Toast.makeText(ChatActivity.this, R.string.cmd_sheet_done, Toast.LENGTH_SHORT).show();
                });
            }
            rows.addView(r, full());
            if (msg != null) drawn.add(new Object[]{msg, mark, t, r, step});
            if (refused) {
                markNotDone(mark, t, r, step);
                return;
            }
            lastMark = mark;
            paintLast();
        }

        /** A step that wasn't done (refused by Buddy, or failed): a muted cross, never a check mark or a spinner. */
        private void markNotDone(FrameLayout mark, TextView t, View r, String step) {
            mark.removeAllViews();
            mark.setTag("notDone");
            mark.addView(icon(ChatActivity.this, R.drawable.ms_close, MUTED, 16),
                    new FrameLayout.LayoutParams(dp(ChatActivity.this, 16), dp(ChatActivity.this, 16)));
            t.setAlpha(0.6f);
            r.setContentDescription(getString(R.string.chat_step_refused, step));
            if (lastMark == mark) lastMark = null;
        }

        /**
         * Steps found not done since they were drawn (an agent that reports a call before it runs), and its thinking
         * as it grows and folds.
         */
        void sync() {
            for (Object[] d : drawn) {
                Sessions.Msg msg = (Sessions.Msg) d[0];
                FrameLayout mark = (FrameLayout) d[1];
                if (msg.notDone && !"notDone".equals(mark.getTag())) markNotDone(mark, (TextView) d[2], (View) d[3], (String) d[4]);
            }
            for (ThoughtRow th : thoughts) th.sync();
            paintCount();
        }

        /** "3 tool calls"; a log of thinking alone says what its thinking says ("Thought for 12 s"). */
        private void paintCount() {
            count.setText(n == 0 && !thoughts.isEmpty() ? ThoughtRow.label(ChatActivity.this, thoughts.get(thoughts.size() - 1).msg)
                    : getResources().getQuantityString(R.plurals.chat_tool_calls, n, n));
        }

        private void swapToCheck(View mark) {
            if ("notDone".equals(mark.getTag())) return;
            FrameLayout f = (FrameLayout) mark;
            f.removeAllViews();
            ImageView ok = icon(ChatActivity.this, R.drawable.ms_check, OK, 16);
            f.addView(ok, new FrameLayout.LayoutParams(dp(ChatActivity.this, 16), dp(ChatActivity.this, 16)));
        }

        private void paintLast() {
            if (lastMark == null) return;
            FrameLayout f = (FrameLayout) lastMark;
            f.removeAllViews();
            if (live) {
                ProgressBar p = spinner(ChatActivity.this, 14);
                f.addView(p, new FrameLayout.LayoutParams(dp(ChatActivity.this, 14), dp(ChatActivity.this, 14), Gravity.CENTER));
            } else {
                swapToCheck(lastMark);
            }
        }

        private void paintHead() {
            headMark.removeAllViews();
            View v = live ? spinner(ChatActivity.this, 14) : icon(ChatActivity.this, R.drawable.ms_check, OK, 16);
            int sz = dp(ChatActivity.this, live ? 14 : 16);
            headMark.addView(v, new FrameLayout.LayoutParams(sz, sz, Gravity.CENTER));
        }

        void setLive(boolean on) {
            if (live == on) return;
            live = on;
            paintLast();
            paintHead();
            if (!userToggled) setOpen(on);
        }

        void finish() {
            setLive(false);
            if (!userToggled) setOpen(false);
            sync(); // (its thinking folded as the answer came: drawn so before the log is left behind)
            for (ThoughtRow th : thoughts) if (th.msg.thinking && !liveThoughts.contains(th)) liveThoughts.add(th);
        }

        void setOpen(boolean o) {
            open = o;
            rows.setVisibility(o ? View.VISIBLE : View.GONE);
            chevron.setImageResource(o ? R.drawable.ms_expand_less : R.drawable.ms_expand_more);
        }
    }
}
