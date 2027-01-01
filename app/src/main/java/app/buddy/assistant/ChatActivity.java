package app.buddy.assistant;

import android.content.Intent;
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

        /**
         * A chat went incognito or back: a draft saved before comes off the disk now (in memory it stays), and one
         * kept in memory only is saved again. Its team's members and helpers changed with it: every draft is looked at.
         */
        void resave() {
            android.content.SharedPreferences p = sp();
            ChatHub hub = ChatHub.get(BuddyApp.context());
            for (String id : map.keySet()) {
                Sessions.Session s = hub.sessions.find(id);
                if (s != null && s.incognito == p.contains(id)) dirty.add(id);
            }
            flush();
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
    private ChatPage page;
    /** What stands in place of the strip's line while a model on this phone loads, reads or writes. */
    private EngineUi.ChatCard engineCard;
    private ScrollView scroll;
    /** The messages' place, and what opens over them: all a turn searched and read on the web, or null (see openWeb). */
    private FrameLayout chatArea;
    private WebPanel webPanel;
    /** The line over the message box while the agent works (WorkLine). */
    private WorkLine window;
    /**
     * What the running step writes or runs, live, in its panel under its row; or the step on the whole screen, with its
     * live picture too (see liveTick). The running card has a pane of its own (WorkLine.look).
     */
    private WorkPane livePane;
    /** The step on the whole screen (WorkUi.Full), or null: what is live is its own meanwhile. */
    private WorkUi.Full stepFull;
    private TextView title, chipText;
    private Button skipBtn;
    private UsageGauge usage;
    /** Whose numbers were last asked for here, and whether the chat was working at the last look (see refresh). */
    private String usageAsked;
    private boolean usageRan;
    /** The header's Linux tools pill. */
    private LinearLayout linux;
    private LinearLayout agentPill;
    /** The agent pill's parts: its name, its ▾, and the ring it shows while its agent updates (see paintAgentChip). */
    private TextView agentName;
    private View agentMore;
    private UpdateSheet.Ring agentRing;
    /** Each second while the chat's agent updates: the chip's time and ring. */
    private final Runnable updateTick = () -> {
        if (isFinishing()) return;
        paintUpdateLine(); // (once the chip has shown the version a while, the line takes over)
        paintAgentChip();
    };
    /** Under the top bar while the chat's agent is updated from it, then how it went (see AgentUpdates). */
    private LinearLayout updateLine;
    private String updateDrawn = "", lineFor = "";
    /** The agents changed (one was updated, a newer version found): the chip's dot and the update's line again. */
    private final Account.Listener agentsChanged = () -> {
        if (isFinishing()) return;
        AgentUpdates.check(this);
        paintUpdateLine();
        refresh();
    };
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
    private final java.util.Map<TextView, Integer> bubbleInsets = new java.util.IdentityHashMap<>();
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
    /** The background browser's live card, while this chat has a tab there. */
    private BrowserPanel browser;
    /** Background mode in this chat: its chip and sheet, the chat's hidden screen, its options (null without it). */
    private FullFeatures.ChatExtras extras;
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

        ChatPage root = page = new ChatPage(this);
        root.setBackgroundColor(BG);

        // app bar
        LinearLayout top = row(this);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 4), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.chat_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        title = single(title(this, headTitle(), 16));
        title.setPaddingRelative(dp(this, 4), 0, dp(this, 4), 0);
        title.setAccessibilityHeading(true);
        top.addView(title, weight1());
        // on a wide window (a tablet, a phone on its side) the pills share this bar, and the chat gets their line
        int wide = AdaptivePane.detailDp(this);
        boolean oneBar = wide >= 720;
        PillRow pills = new PillRow(this, oneBar ? 55 : 0);
        if (oneBar) top.addView(pills, wrap());
        // how much is left, for whichever agent the chat is on (where it says: ChatUsage): a ring; a tap, the sheet
        usage = new UsageGauge(this);
        usage.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        usage.setBackgroundResource(ripple(this, true));
        usage.setOnClickListener(v -> ChatUsage.sheet(this, ses));
        top.addView(usage);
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
        // agents never change these, even when they may tap Buddy's screens
        options = protect(iconButton(this, R.drawable.ms_tune, getString(R.string.chat_options), MUTED));
        options.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        options.setOnClickListener(v -> chatOptions());
        top.addView(options);
        root.addView(top, full());
        // under the title: whose chat it is and what it may do, each a pill that opens its choice. All are always in
        // sight: when a narrow screen, a translation or large text leaves no room, some are their icon only (PillRow)
        pills.setPaddingRelative(dp(this, oneBar ? 8 : 16), 0, dp(this, 3), dp(this, oneBar ? 0 : 2));
        // this chat's agent, by name: a tap hands the chat to another signed-in one (only the user does; issue #32)
        agentPill = protect(headPill(this, 0, true));
        agentName = pillText(agentPill);
        agentMore = agentPill.getChildAt(1);
        agentRing = new UpdateSheet.Ring(this);
        agentRing.setVisibility(View.GONE);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(dp(this, 14), dp(this, 14));
        rp.setMarginEnd(dp(this, 6));
        agentPill.addView(agentRing, 0, rp);
        agentPill.setOnClickListener(v -> {
            // while its agent updates, the pill is the update's: its progress, and Cancel
            if (ses.parent.isEmpty() && UpdateSheet.underWay(Account.of(ses.backend))) UpdateSheet.show(this, ses.backend);
            else chooseAgent();
        });
        pills.add(agentPill, PillFit.NAME_ONLY + 1);
        // how this chat asks before the agent's actions, always in sight; only the user changes it (not for a
        // sub-agent, which only looks things up, nor a notification rule's chat, which has its own stricter rules)
        approvals = protect(headPill(this, R.drawable.ms_shield_person, true));
        approvals.setOnClickListener(v -> approvalsSheet());
        pills.add(approvals, PillFit.NAME_ONLY);
        linux = protect(headPill(this, R.drawable.ms_terminal, false)); // agents never switch it, even when they may tap Buddy's screens
        pillText(linux).setText(R.string.chat_linux_pill);
        linux.setContentDescription(getString(R.string.chat_linux_tools));
        linux.setOnClickListener(v -> switchLinuxTools());
        pills.add(linux, PillFit.SWITCHES);
        FullFeatures full = Edition.full();
        extras = full == null ? null : full.chatExtras(this, hub, ses);
        if (extras != null) extras.chip(pills);
        if (!oneBar) {
            root.addView(pills, full());
            page.pills = pills;
        }
        root.addView(divider(), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 1)));
        final int underHead = root.getChildCount();
        updateLine = row(this);
        updateLine.setGravity(Gravity.CENTER_VERTICAL);
        updateLine.setMinimumHeight(dp(this, 48));
        updateLine.setPaddingRelative(dp(this, 16), dp(this, 4), dp(this, 6), dp(this, 4));
        updateLine.setVisibility(View.GONE);
        root.addView(updateLine, full());
        // the line over the message box while the agent works (WorkLine): what goes on, for how long, Stop; what it does
        // is in the chat, each step under its own row (added further down, over the message box)
        window = new WorkLine(this, hub, ses, new WorkLine.Host() {
            @Override
            public void command() {
                commandSheet();
            }

            @Override
            public void member(Sessions.Session h) {
                openInTeam(ChatActivity.this, ses, ses, h);
            }

            @Override
            public void tick() {
                liveTick();
            }

            @Override
            public void picture(Sessions.Msg m) {
                rowHost.livePicture(m);
            }

            @Override
            public void web() {
                if (webPanel != null && webPanel.run) closeWeb(true);
                else openWeb(WebUi.first(ses), true);
            }
        });
        livePane = new WorkPane(hub, ses.id, new WorkView(this, false), null);
        strip = window.view;
        skipBtn = window.skip;
        skipBtn.setOnClickListener(v -> {
            skipBtn.setVisibility(View.GONE);
            hub.skip(ses);
        });
        engineCard = window.engine;
        // the chat's team (see Team): its members side by side, each with its state; a tap opens a member's own chat
        // one bar: each one's dot and name over what it does in a word, the one whose chat this is on a tile of its own
        // (a tap on that one opens the team panel, TeamUi.view); all the same width where they fit, else they scroll
        teamChips = row(this);
        teamChips.setGravity(Gravity.CENTER_VERTICAL);
        teamChips.setMinimumHeight(dp(this, 44));
        teamChips.setForeground(getDrawable(ripple(this, false)));
        teamChips.setOnClickListener(v -> openTeamPanel());
        teamStrip = TeamUi.across(this, teamChips);
        teamStrip.setFillViewport(true);
        // the bar: the members scroll, and the arrow at its end always opens the team panel (with many members
        // the arrow at the end of the row scrolled out of sight, and how to open the panel wasn't clear)
        teamBar = row(this);
        teamBar.setGravity(Gravity.CENTER_VERTICAL);
        teamBar.setBackground(rounded(this, CARD, 18));
        teamBar.setPaddingRelative(dp(this, 4), dp(this, 4), 0, dp(this, 4));
        teamBar.addView(teamStrip, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        FrameLayout openPanel = new FrameLayout(this);
        openPanel.setForeground(getDrawable(ripple(this, true)));
        openPanel.addView(icon(this, R.drawable.ms_expand_more, TEXT2, 20), new FrameLayout.LayoutParams(dp(this, 20), dp(this, 20), Gravity.CENTER));
        openPanel.setContentDescription(getString(R.string.team_open_panel));
        openPanel.setOnClickListener(v -> openTeamPanel());
        LinearLayout.LayoutParams opp = new LinearLayout.LayoutParams(dp(this, 36), LinearLayout.LayoutParams.MATCH_PARENT);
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
            android.view.WindowInsets in = root.getRootWindowInsets();
            boolean up = in != null && in.isVisible(android.view.WindowInsets.Type.ime());
            if (up == keyboardUp) return;
            keyboardUp = up;
            foldHelpers();
            paintWindow();
        });

        browser = new BrowserPanel(this, ses.id, false);
        browser.setVisibility(View.GONE);
        LinearLayout.LayoutParams bwp = full();
        bwp.leftMargin = bwp.rightMargin = dp(this, 12);
        bwp.topMargin = dp(this, 8);
        root.addView(browser, bwp);

        if (extras != null) extras.panel(root);

        scroll = new ScrollView(this);
        messages = column(this);
        messages.setPaddingRelative(dp(this, 16), dp(this, 8), dp(this, 16), dp(this, 12));
        scroll.addView(messages);
        watchEnd();
        chatArea = withJumpToEnd(this, scroll, this::scrollToEnd);
        root.addView(chatArea, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        // a notification rule's chat: "Check again" has the agent look at the conversation now (see Triggers.recheck)
        recheck = ChatCards.recheck(this, ses);
        recheck.setVisibility(View.GONE);
        root.addView(recheck, ChatCards.recheckParams(this));

        // inline approval card (when an agent asks for an OK)
        approval = protect(column(this)); // the inline approval card: only the user answers it
        LinearLayout.LayoutParams ap = full();
        ap.leftMargin = ap.rightMargin = dp(this, 12);
        ap.bottomMargin = dp(this, 8);
        page.card = new ScrollView(this); // (it scrolls only where nothing else can give it room, see ChatPage)
        page.card.addView(approval);
        root.addView(page.card, ap);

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

        LinearLayout.LayoutParams stp = full();
        stp.leftMargin = stp.rightMargin = dp(this, 12);
        stp.bottomMargin = dp(this, 4);
        root.addView(strip, stp);
        page.line = strip;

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
        attach.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        attach.setOnClickListener(v -> attachSheet());
        // a chat with a team: who the message goes to (the leader alone unless more are ticked), a tap to pick
        toChip = row(this);
        toChip.setGravity(Gravity.CENTER_VERTICAL);
        toChip.setBackground(new android.graphics.drawable.InsetDrawable(rounded(this, CARD2, 18), 0, dp(this, 4), 0, dp(this, 4)));
        toChip.setForeground(getDrawable(ripple(this, true)));
        toChip.setPaddingRelative(dp(this, 6), 0, dp(this, 8), 0);
        toChip.setVisibility(View.GONE);
        toChip.setOnClickListener(v -> {
            Sessions.Session owner = ses.parent.isEmpty() ? ses : null;
            if (owner == null || owner.team == null) return;
            TeamUi.sendToSheet(this, hub, owner, sendTo, () -> {
                sendToShown = "";
                renderTeam();
                input.setHint(hint());
            });
        });
        LinearLayout.LayoutParams tcp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44));
        tcp.setMarginStart(dp(this, 2));
        bar.addView(toChip, tcp);
        // agent · model · effort: tap to change (it shortens its text when the bar has little room)
        LinearLayout chip = chip(this, "");
        chipText = (TextView) chip.getChildAt(0);
        chipText.setTypeface(sans(this, 500)); // (quiet words, not a chip of its own: the box holds one thing to do)
        chipText.setTextSize(13);
        chip.setBackgroundResource(ripple(this, false));
        chip.setMinimumHeight(dp(this, 44));
        chip.setOnClickListener(v -> { // (a chat on Auto: its agents and where each stands)
            if (Auto.next(this, ses)) autoSheet();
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
        pill.setBackground(outlined(this, CARD, 28, OUTLINE, 1));
        RichEditText field = new RichEditText(this);
        Ui.caret(field);
        field.onImages(this::addFiles); // pasted, or from the keyboard's clipboard (issue #6)
        input = field;
        input.setHint(hint());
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
        quoting = new Ui.Quoting(this);
        LinearLayout.LayoutParams qbp = full();
        qbp.setMargins(dp(this, 8), dp(this, 6), dp(this, 6), 0);
        pill.addView(quoting.view, qbp);
        pill.addView(input, full());
        live = iconButton(this, R.drawable.ms_graphic_eq, getString(R.string.live_option), MUTED);
        live.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        live.setOnClickListener(v -> startLive());
        live.setVisibility(liveShows() ? View.VISIBLE : View.GONE);
        bar.addView(live);
        // The language the mic listens for, beside it (a tap: the language sheet), with two or more;
        // holding the mic records now (ManualMic)
        langChip = text(this, "", 12, MUTED);
        langChip.setTypeface(sans(this, 600));
        langChip.setGravity(Gravity.CENTER);
        langChip.setPaddingRelative(dp(this, 4), 0, dp(this, 2), 0);
        langChip.setMinWidth(dp(this, 44)); // (as wide as the row's other buttons, for the finger)
        langChip.setBackgroundResource(ripple(this, true));
        langChip.setOnClickListener(v -> languageSheet());
        LinearLayout.LayoutParams lcp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44));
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
        field.onEnter(() -> { // (as Send: nothing with an empty box or while the mic records)
            if (send.getVisibility() == View.VISIBLE) send();
        });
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
                else {
                    Voice.takeInterrupted(); // (deleted by the user, also after it was cut off: talk() keeps no words of it)
                    Voice.stopListening();
                }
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

        // The detail can change width without a new activity. Reflow the same rows, not a new transcript.
        FrameLayout frame = new FrameLayout(this) {
            private int side;

            @Override
            protected void onMeasure(int w, int h) {
                int width = MeasureSpec.getSize(w);
                int margin = Math.max(0, (width - dp(ChatActivity.this, CHAT_DP)) / 2);
                if (margin != side) narrow(root, underHead, margin - side);
                side = margin;
                int available = width == getResources().getDisplayMetrics().widthPixels ? width : width - 2 * side;
                if (available > 0) resizeBubbles((int) (available * 0.82f));
                super.onMeasure(w, h);
            }

            @Override
            protected void onLayout(boolean changed, int l, int t, int r, int b) {
                boolean resized = root.getWidth() > 0 && root.getWidth() != r - l;
                Bundle position = resized && !following ? new Bundle() : null;
                if (position != null) saveReadingPosition(position);
                super.onLayout(changed, l, t, r, b);
                if (position != null) scrollToReadingRow(position);
                else if (resized && following) scroll.scrollTo(0, messages.getHeight());
            }
        };
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(AdaptivePane.wrap(this, frame, pane -> {
            sidebar = pane;
            updateSidebar();
        }));
        if (state != null) restoreReadingPosition(state);

        // from Search: the message that has the words, shown and marked for a moment
        int find = state == null ? getIntent().getIntExtra("find", -1) : -1;
        if (find >= 0 && find < ses.messages.size()) {
            found = ses.messages.get(find);
            shownBack = Math.max(shownBack, ses.messages.size() - find + 3);
        }
        showAll();
        int web = state == null ? -1 : state.getInt("web", -1); // (made again: what was open over the messages, too)
        if (web >= 0 && web < ses.messages.size()) {
            openWeb(ses.messages.get(web), state.getBoolean("web_run"));
            if (webPanel != null) webPanel.restore(state.getStringArrayList("web_open"), state.getInt("web_at"));
        }
        String draft = getIntent().getStringExtra("draft");
        if (draft == null && state == null) { // The box as it was when this chat was left (back)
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
        // The bubble clears its box on handoff. Keep its words even if the user goes back without editing (#153).
        // What was left unsent in this chat stays too, before them (words shared from another app replaced it).
        if (draft != null && state == null) {
            String kept = KEPT.get(ses.id);
            if (kept != null) kept = kept.replace(" " + ManualMic.DOTS, "").replace(ManualMic.DOTS, "").trim();
            // (the same hand-off again is what was kept, begun with it or with it after a break; words that only
            // happen to be inside the older ones are new: "send it" after "don't send it" was dropped)
            if (kept != null && !kept.isEmpty() && !draft.contains(kept))
                draft = kept.startsWith(draft.trim()) || kept.contains("\n\n" + draft.trim()) ? kept : kept + "\n\n" + draft;
            input.setText(draft);
            input.setSelection(draft.length());
        }
        // made again by Android (a foldable opened or closed, the phone turned, a new text size): what was being
        // typed is put back, as the box is built in code and Android doesn't keep its text by itself (issue #130)
        String typed = state == null ? null : state.getString("typed");
        if (state != null) { // (words added to its draft meanwhile, a refused dictated note (keepUnsent): kept too)
            String kept = KEPT.get(ses.id);
            kept = kept == null ? "" : kept.replace(" " + ManualMic.DOTS, "").replace(ManualMic.DOTS, "");
            String box = typed == null ? "" : typed.replace(" " + ManualMic.DOTS, "").replace(ManualMic.DOTS, "");
            if (!kept.trim().isEmpty() && !box.contains(kept)) {
                typed = kept.contains(box) ? kept : box.trim().isEmpty() ? kept : box + "\n" + kept;
            }
        }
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
        // from the bubble's Full screen on a step: that step on the whole screen, wherever it is in the chat
        int step = state == null ? getIntent().getIntExtra("step", -1) : -1;
        if (step >= 0 && step < ses.messages.size()) {
            final Sessions.Msg stepMsg = ses.messages.get(step);
            input.post(() -> {
                if (!isFinishing() && !isDestroyed()) rowHost.full(stepMsg);
            });
        }
        if (state == null && getIntent().getBooleanExtra("approvals", false)) input.post(this::approvalsSheet);
        // from the bubble's line of a message scheduled for later: all of it, and Cancel
        final String later = state == null ? getIntent().getStringExtra("later") : null;
        if (later != null) input.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            for (Schedules.Later l : ses.later) if (l.id.equals(later)) {
                ChatCards.laterSheet(this, ses, l, false);
                return;
            }
        });
        // from the bubble's Linux tools chip: turning them on is this sheet (off is done there at once)
        if (state == null && getIntent().getBooleanExtra("linux", false)) input.post(() -> {
            if (!ses.dev) switchLinuxTools();
        });
        // from the bubble's dot: background mode's sheet, which connects right away when it isn't
        if (state == null && getIntent().getBooleanExtra("background", false) && extras != null) extras.connect(input);
        java.util.ArrayList<String> files = getIntent().getStringArrayListExtra("files");
        if (state == null && files != null) {
            pending.addAll(files);
            renderTray();
        }
        // from the Files screen, when it was opened by an upload's notification rather than from this chat
        if (state == null) mention(getIntent().getStringArrayListExtra(FilesActivity.EXTRA_MENTION));
        // opened to listen: once, when it shows first (onResume). Not when Android makes the screen again (the phone
        // turned), nor from Recents, which sends the same intent again after a restart of the phone
        if (state == null && (getIntent().getFlags() & android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0)
            listenNext = getIntent().getStringExtra(LISTEN);
    }

    private AdaptivePane sidebar;
    private java.util.List<String> sidebarState;

    private void updateSidebar() {
        if (sidebar == null || !sidebar.isVisible()) return;
        MainActivity.ChatLists lists = new MainActivity.ChatLists(hub.sessions, BuddyCore.get().cards());
        java.util.List<Sessions.Session> chats = new java.util.ArrayList<>(lists.working);
        chats.addAll(lists.pinned);
        chats.addAll(lists.recent);
        // Keep the active chat visible even when it is new, archived or a helper.
        if (!chats.contains(ses)) chats.add(0, ses);

        // Streaming messages need no new rows unless the order or labels changed.
        java.util.List<String> state = new java.util.ArrayList<>();
        for (Sessions.Session chat : chats) {
            state.add(chat.id);
            state.add(chat.label());
        }
        if (state.equals(sidebarState)) return;
        sidebarState = state;
        sidebar.clear();
        for (Sessions.Session chat : chats) sidebar.item(chat.label(), chat == ses, () -> {
            if (isFinishing() || hub.sessions.find(chat.id) == null) return;
            if (!isUnder(this, chat.id))
                startActivity(new Intent(this, ChatActivity.class).putExtra("id", chat.id)
                        .putExtra("sidebar_y", sidebar.scrollY()).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION));
            finish(); // Back leaves the detail instead of retracing every selection.
            overridePendingTransition(0, 0); // Keep the list stationary while switching chats.
        });
    }

    /** The chat's messages from scratch. */
    private void showAll() {
        removalsShown = ses.removals;
        thinkingShown = Prefs.thinkingOpen(this);
        bubbleInsets.clear();
        messages.removeAllViews();
        waitRows.clear();
        turns.clear();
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
        firstRendered = from;
        earlierRows(this, hub, ses, from, messages, () -> {
            final int height = messages.getHeight(), y = scroll.getScrollY();
            shownBack += Sessions.PAGE;
            showAll();
            // stay on the message that was at the top: the earlier ones grow above it
            messages.post(() -> scroll.scrollTo(0, y + messages.getHeight() - height));
        }, n -> {
            if (isFinishing()) return;
            if (n == 0) android.widget.Toast.makeText(this, R.string.chat_earlier_none, android.widget.Toast.LENGTH_SHORT).show();
            shownBack = Math.max(shownBack, Sessions.PAGE); // the newest page stays; the rest comes with "Show earlier"
            showAll();
            scrollToEnd();
        });
        foundView = null;
        for (Sessions.Msg m : new java.util.ArrayList<>(ses.messages.subList(from, ses.messages.size()))) {
            show(m);
            if (m == found) { // (what stands last and shows: a row under it may be hidden)
                int at = messages.getChildCount() - 1;
                while (at > 0 && messages.getChildAt(at).getVisibility() == View.GONE) at--;
                foundView = messages.getChildAt(at);
            }
        }
        if (!ses.running) turns.endStreams();
        waitRows.sync();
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
    private int firstRendered; // unlike size - shownBack, unchanged when a new row is appended

    private String hintText() {
        return emptyHint(this, ses);
    }

    /** The empty-chat hint mentions Linux tools when the chat has them. */
    static String emptyHint(android.content.Context c, Sessions.Session ses) {
        return c.getString(ses.dev ? R.string.chat_empty_hint_dev : R.string.chat_empty_hint, ses.brainName());
    }

    /**
     * The rows over a chat's messages shown from its from-th: "Show earlier messages" while there are more (more: the
     * page before drawn over them); at its start, that the rest is gone, or "Load earlier messages" while its agent's
     * record still has it (loaded: how many came back, see ChatHub.restoreEarlier). Returns the first row, or null.
     */
    static TextView earlierRows(android.content.Context c, ChatHub hub, Sessions.Session ses, int from, LinearLayout into,
                                Runnable more, java.util.function.IntConsumer loaded) {
        if (from > 0) {
            TextView earlier = earlierRow(c, R.string.chat_earlier);
            earlier.setOnClickListener(v -> more.run());
            into.addView(earlier, full());
            return earlier;
        }
        if (ses.cut && !ChatHub.canRestore(ses)) {
            // its start is gone (a chat keeps its latest messages) and this agent keeps no record to bring it back from
            TextView gone = text(c, c.getString(R.string.chat_earlier_gone, Sessions.MAX_MESSAGES), 13, MUTED);
            gone.setGravity(Gravity.CENTER);
            gone.setPaddingRelative(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
            into.addView(gone, full());
            return gone;
        }
        if (ChatHub.canRestore(ses)) {
            // its start was dropped by the old limit on a chat's length: the agent's own record still has it
            final TextView load = earlierRow(c, R.string.chat_earlier_load);
            load.setOnClickListener(v -> {
                load.setEnabled(false);
                load.setTextColor(MUTED);
                hub.restoreEarlier(ses, loaded);
            });
            into.addView(load, full());
            return load;
        }
        return null;
    }

    /** "Show earlier messages" (or load them): a row in the accent over a chat's messages. */
    static TextView earlierRow(android.content.Context c, int words) {
        TextView t = text(c, c.getString(words), 14, ACCENT_TEXT);
        t.setTypeface(sans(c, 600));
        t.setGravity(Gravity.CENTER);
        t.setPaddingRelative(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
        t.setBackgroundResource(ripple(c, false));
        return t;
    }

    /** The last message shown here: if the chat moved on while this screen was hidden, it's redrawn on return. */
    private Sessions.Msg lastShown;
    /** The chat's removals when it was last drawn (see Session.removals). */
    private int removalsShown;
    /** "Show thinking in full" as the chat was last drawn: switched in Settings since, it is drawn again on return. */
    private boolean thinkingShown;

    private Sessions.Msg lastMsg() {
        return ses.messages.isEmpty() ? null : ses.messages.get(ses.messages.size() - 1);
    }

    @Override
    protected void onResume() {
        if (stepFull != null) stepFull.resume();
        super.onResume();
        if (ses == null || isFinishing()) return;
        hub.addListener(this);
        updateSidebar();
        Account.addListener(agentsChanged);
        Account.of(ses.backend).refreshIfStale(this); // (its version, for the dot: cheap when it was looked at lately)
        AgentUpdates.check(this);
        paintUpdateLine();
        resumed = true;
        usageAsked = null; // (the usage numbers are read again when a chat opens)
        Providers.refresh(this); // fresh model lists before the picker opens (a local server's every time)
        Browser.addListener(this);
        Waiting.listener = waitingChanged;
        hub.setViewing(ses, true);
        hub.setOnScreen(ses, hasWindowFocus());
        hub.select(ses);
        Voice.prepare(this); // so the mic is quick
        Account.HERMES.warm(this, ses.backend); // (it takes a while to start)
        CodexLive.addUi(liveUi);
        if (liveShows() && !Prefs.liveHintShown(this)) { // once: the first chat opened with its button there
            Prefs.setLiveHintShown(this);
            liveHint.setVisibility(View.VISIBLE);
            liveHint.postDelayed(() -> liveHint.setVisibility(View.GONE), 10_000);
        }
        // messages came in while this screen was hidden, or the thinking shows the other way now
        if (lastMsg() != lastShown || thinkingShown != Prefs.thinkingOpen(this)) {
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
        listenNow();
    }

    @Override
    protected void onDestroy() {
        if (stepFull != null) stepFull.close();
        if (livePane != null) livePane.detach();
        closeWeb(false);
        if (window != null) window.close();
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
        if (webPanel != null) {
            out.putInt("web", ses.messages.indexOf(webPanel.first));
            out.putBoolean("web_run", webPanel.run);
            out.putStringArrayList("web_open", webPanel.open());
            out.putInt("web_at", webPanel.at());
        }
        out.putStringArrayList("attached", new java.util.ArrayList<>(pending));
        if (input == null) return;
        out.putString("typed", input.getText().toString());
        out.putInt("typed_at", input.getSelectionEnd());
        saveReadingPosition(out);
    }

    // Rows reflow on a fold: remember the row and the fraction read, not the old pixel distance from the top.
    private void saveReadingPosition(Bundle out) {
        if (following) return;
        int y = scroll.getScrollY();
        for (int i = 0; i < messages.getChildCount(); i++) {
            View row = messages.getChildAt(i);
            if (row.getHeight() == 0 || row.getBottom() <= y) continue;
            out.putInt("reading_row", i);
            out.putFloat("reading_fraction", Math.max(0, y - row.getTop()) / (float) row.getHeight());
            out.putInt("reading_from", firstRendered);
            break;
        }
    }

    private void restoreReadingPosition(Bundle state) {
        int index = state.getInt("reading_row", -1);
        if (index < 0) return;
        following = false; // before showAll and onResume can jump to the end
        shownBack = Math.max(shownBack, ses.messages.size() - state.getInt("reading_from"));
        scroll.post(() -> scrollToReadingRow(state));
    }

    private void scrollToReadingRow(Bundle state) {
        int index = state.getInt("reading_row", -1);
        if (index < 0) return;
        View row = messages.getChildAt(index);
        if (row != null) scroll.scrollTo(0, row.getTop() + Math.round(state.getFloat("reading_fraction") * row.getHeight()));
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
        Account.removeListener(agentsChanged);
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
        if (extras != null) extras.showPanel(false);
        if (window != null) window.setShown(false);
        if (stepFull != null) stepFull.pause();
        if (extras != null) extras.closeScreen(); // (its picture is fetched each second while it shows)
        if (livePane != null) livePane.close(); // (it keeps what it shows: nothing jumps when the chat is back)
        if (Waiting.listener == waitingChanged) Waiting.listener = null;
        super.onPause();
    }

    /** The open "what is it doing" sheet (see CommandSheet), or null. */
    private Dialog commandSheet;

    private void commandSheet() {
        if (commandSheet != null && commandSheet.isShowing()) return;
        commandSheet = CommandSheet.show(this, ses);
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        return v;
    }

    /** What the send button was last drawn as (null: not yet), so a keystroke that changes nothing redraws nothing. */
    private Boolean sendHas;

    private void paintSend() {
        boolean has = hasDraft() && !manualMic.active(); // Recording, no Send by the mic (it would move under the thumb)
        if (sendHas == null || sendHas != has) {
            sendHas = has;
            send.setBackground(oval(has ? ACCENT : CARD2));
            send.setImageTintList(ColorStateList.valueOf(has ? ManualMic.symbol() : MUTED));
        }
        // With nothing to send, only the mic; with something (typed, attached), Send beside it, and the mic stays (a
        // dictation goes after the text, with the attachments). Recording, Send keeps its place unseen: nothing moves
        send.setVisibility(has ? View.VISIBLE : manualMic.active() && send.getVisibility() != View.GONE ? View.INVISIBLE : View.GONE);
        if (!manualMic.active()) {
            mic.setVisibility(View.VISIBLE);
            langChip.setVisibility(roomy() && Prefs.voiceLangs(this).split(",").length > 1 ? View.VISIBLE : View.GONE);
            live.setVisibility(liveShows() ? View.VISIBLE : View.GONE);
        }
        paintMic();
    }

    /** The mic in the theme's colour while it is the thing to press; quiet beside Send, once there is something to send. */
    private void paintMic() {
        boolean quiet = send != null && send.getVisibility() == View.VISIBLE && !manualMic.active();
        if (micQuiet != null && micQuiet == quiet) return;
        micQuiet = quiet;
        mic.setBackground(quiet ? oval(CARD2) : ManualMic.idleCircle());
        mic.setCompoundDrawableTintList(ColorStateList.valueOf(quiet ? TEXT2 : ManualMic.symbol()));
    }

    private Boolean micQuiet;

    /** Something typed or attached: what Send beside the mic is there for. */
    private boolean hasDraft() {
        return input.getText().toString().trim().length() > 0 || !pending.isEmpty() || !pendingLinux.isEmpty();
    }

    /** The live button, where live voice works; in a chat with a team it gives its place to Send while there is a draft. */
    private boolean liveShows() {
        return CodexLive.available(this, ses) && (roomy() || !hasDraft());
    }

    /**
     * The mic's language has room beside the mic. Not in a chat with a team, where who the message goes to stands first
     * in the row: there it is in the attach sheet, and so is live voice (its button makes way for Send, see liveShows).
     */
    private boolean roomy() {
        return ses.team == null || !ses.parent.isEmpty();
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
        for (Skills.Skill s : Skills.enabled(this)) items.add(new String[]{s.name, s.description});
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
        text = quoting.around(text); // (under the quote, if there is one)
        sentAt = android.os.SystemClock.uptimeMillis(); // (its message shows, wherever the user was reading)
        // (files in Linux tools stay chips on the message; the agent gets their paths with it)
        // (a member's own chat: as a message ticked for it in the team's chat; a team's chat: to the ones ticked)
        String err = hub.sendFromUser(ses, text, pending, new java.util.ArrayList<>(pendingLinux), new java.util.ArrayList<>(sendTo));
        if (err != null) {
            Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            return;
        }
        input.setText("");
        closeWeb(false); // (what was sent, and its answer, are behind it)
        quoting.set(null);
        pending.clear();
        pendingLinux.clear();
        renderTray();
        // (sent: the room is for the answer now; a tap on the box brings the keyboard back)
        getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
    }

    @Override
    public void onChatsChanged() {
        if (hub.sessions.find(ses.id) == null) {
            finish();
            return;
        }
        updateSidebar();
        if (!ses.backend.equals(lineFor)) { // (its agent changed: a switch that waited, Auto, another screen)
            lineFor = ses.backend;
            paintUpdateLine();
        }
        if (ses.removals != removalsShown) { // messages left the chat (a note taken back, a step that never came)
            removalsShown = ses.removals;
            showAll();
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
            boolean follow = following || (msg.kind == Kind.USER && justSent());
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
        // (the line over the message box, a card or the keyboard takes room from it: the last words stay in sight)
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (following && b - t < ob - ot) scroll.scrollTo(0, scroll.getChildAt(0).getHeight());
        });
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

    /**
     * The chat's agent pill, only where there is a choice (another signed-in agent) and not in a sub-agent's chat; in a
     * chat with a team, the team, always. A dot when a newer version of the agent is out (its menu has the update); the
     * pill is then there with no other agent to pick too. While the agent updates, the pill is the update's: a ring
     * filling as it goes, "<agent> 43%" (or that it is updating, where no share is known), and a tap shows its progress
     * (UpdateSheet); once done, the version it came to for a few seconds, then the line under the top bar says what came
     * with it (paintUpdateLine).
     */
    private void paintAgentChip() {
        if (agentPill == null) return;
        getWindow().getDecorView().removeCallbacks(updateTick);
        Account acc = Account.of(ses.backend);
        boolean own = ses.parent.isEmpty();
        boolean busy = own && UpdateSheet.underWay(acc);
        boolean done = own && !busy && AgentUpdates.justDone(ses.backend);
        boolean newer = own && !busy && !done && AgentUpdates.newer(this, ses.backend) && !AgentUpdates.showing(ses.backend);
        boolean team = own && ses.team != null;
        agentPill.setVisibility(own && (team || agents().size() > 1 || newer || busy || done) ? View.VISIBLE : View.GONE);
        paintPill(this, agentPill, busy ? ACCENT_SOFT : done ? Theme.withAlpha(OK, 0x24) : CARD, busy ? ACCENT_TEXT : TEXT2);
        agentRing.setVisibility(busy ? View.VISIBLE : View.GONE);
        agentMore.setVisibility(busy || done ? View.GONE : View.VISIBLE);
        if (busy) {
            UpdateProgress.Look l = UpdateSheet.look(this, acc);
            String share = UpdateSheet.percent(l);
            agentRing.set(l);
            agentName.setText(share.isEmpty() ? getString(R.string.agent_updating_chip, acc.name())
                    : getString(R.string.agent_updated, acc.name(), share));
            agentPill.setContentDescription(getString(R.string.agent_updating_progress, acc.name()));
            if (resumed) getWindow().getDecorView().postDelayed(updateTick, 1000);
        } else if (done) {
            agentName.setText(getString(R.string.agent_updated, acc.name(), AgentUpdates.version));
            agentPill.setContentDescription(null);
            getWindow().getDecorView().postDelayed(updateTick, AgentUpdates.doneLeft() + 50); // (then the line)
        } else {
            agentName.setText(team ? getString(R.string.chat_team) + " · " + (ses.team.members.size() + 1) : ses.brainName());
            agentPill.setContentDescription(newer ? getString(R.string.agent_update_dot, ses.brainName())
                    : team ? agentName.getText() + ", " + ses.brainName() : null);
        }
        agentPill.setForeground(newer ? updateDot() : null);
    }

    /** On a wide window the chat is a column this wide in its middle: longer lines are hard to read. */
    private static final int CHAT_DP = 640;

    /** What is under the header, from the child at from on, gets side px more room at both sides. */
    private static void narrow(LinearLayout root, int from, int side) {
        java.util.Set<Object> done = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (int i = from; i < root.getChildCount(); i++) {
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) root.getChildAt(i).getLayoutParams();
            if (!done.add(p)) continue; // (the message box and the voice bar share theirs)
            p.setMarginStart(p.getMarginStart() + side);
            p.setMarginEnd(p.getMarginEnd() + side);
        }
    }

    /** The chat's name; a new one is just that, as its agent is named right under it and in the message box. */
    private String headTitle() {
        return ses.title.isEmpty() ? getString(R.string.main_new_chat) : ses.label();
    }

    private android.graphics.drawable.Drawable updateDot() {
        return cornerDot(this, ACCENT);
    }

    /** A small dot at a header pill's top end. */
    static android.graphics.drawable.Drawable cornerDot(android.content.Context c, int color) {
        android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setColor(color);
        dot.setStroke(dp(c, 2), BG);
        dot.setSize(dp(c, 10), dp(c, 10));
        android.graphics.drawable.LayerDrawable l = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{dot});
        l.setLayerGravity(0, Gravity.TOP | Gravity.END);
        l.setLayerSize(0, dp(c, 10), dp(c, 10));
        l.setLayerInsetTop(0, dp(c, PILL_INSET - 2));
        return l;
    }

    /** A header pill looks 32 dp high and takes a finger's 44: this much of it is empty over and under what is drawn. */
    private static final int PILL_INSET = 6;

    /** One of the header's pills: an icon (0: none), its words, and a ▾ when it opens a choice. See paintPill. */
    static LinearLayout headPill(android.content.Context c, int icon, boolean more) {
        LinearLayout l = row(c);
        l.setMinimumHeight(dp(c, 44));
        if (icon != 0) {
            ImageView i = icon(c, icon, TEXT2, 15); // (PillRow's ICON_DP)
            ((LinearLayout.LayoutParams) i.getLayoutParams()).setMarginEnd(dp(c, 5));
            l.addView(i);
        }
        TextView t = single(text(c, "", 12, TEXT2));
        t.setTypeface(sans(c, 500));
        l.addView(t);
        if (more) l.addView(icon(c, R.drawable.ms_expand_more, TEXT2, 16));
        l.setPaddingRelative(dp(c, 11), dp(c, PILL_INSET), dp(c, more ? 7 : 11), dp(c, PILL_INSET));
        return l;
    }

    static LinearLayout.LayoutParams pillParams(android.content.Context c) {
        LinearLayout.LayoutParams p = wrap();
        p.setMarginEnd(dp(c, 5));
        return p;
    }

    /** A header pill's words. */
    static TextView pillText(LinearLayout pill) {
        for (int i = 0; ; i++) if (pill.getChildAt(i) instanceof TextView) return (TextView) pill.getChildAt(i);
    }

    /** on: in the accent, and TalkBack says selected. */
    static void paintPill(android.content.Context c, LinearLayout pill, boolean on) {
        paintPill(c, pill, on ? ACCENT_SOFT : CARD, on ? ACCENT_TEXT : TEXT2);
        pill.setSelected(on);
    }

    private static void paintPill(android.content.Context c, LinearLayout pill, int fill, int ink) {
        int start = pill.getPaddingStart(), end = pill.getPaddingEnd(), in = dp(c, PILL_INSET);
        pill.setBackground(new android.graphics.drawable.InsetDrawable(rounded(c, fill, 16), 0, in, 0, in));
        pill.setPaddingRelative(start, in, end, in); // (the inset drawable brings paddings of its own)
        for (int i = 0; i < pill.getChildCount(); i++) {
            View v = pill.getChildAt(i);
            if (v instanceof TextView) ((TextView) v).setTextColor(ink);
            else if (v instanceof ImageView) ((ImageView) v).setImageTintList(ColorStateList.valueOf(ink));
        }
    }

    private boolean agentAtWork(String agent) {
        return AgentUpdates.atWork(this, agent);
    }

    /**
     * The line under the top bar once this agent's update is over (while it runs, the agent chip shows it): the
     * version it came to, with the models its list gained (after the chip showed the version a few seconds); or why
     * it failed; or that it was stopped, and the version that stayed. With a × that closes it.
     */
    private void paintUpdateLine() {
        if (updateLine == null) return;
        String a = ses.backend;
        if (!AgentUpdates.showing(a) || !AgentUpdates.over || AgentUpdates.justDone(a) || !ses.parent.isEmpty()) {
            updateLine.setVisibility(View.GONE);
            updateDrawn = "";
            return;
        }
        String name = Account.nameOf(a);
        java.util.List<String> fresh = !AgentUpdates.failed && !AgentUpdates.stopped ? AgentUpdates.newModels() : new java.util.ArrayList<>();
        String key = AgentUpdates.failed + "|" + AgentUpdates.stopped + "|" + AgentUpdates.version + "|" + fresh;
        if (key.equals(updateDrawn) && updateLine.getVisibility() == View.VISIBLE) return;
        updateDrawn = key;
        updateLine.removeAllViews();
        updateLine.setOnClickListener(null);
        updateLine.setClickable(false);
        updateLine.setVisibility(View.VISIBLE);
        int ink;
        String text;
        if (AgentUpdates.stopped) {
            updateLine.setBackgroundColor(CARD2); // (no icon: nothing changed)
            text = AgentUpdates.why;
            ink = TEXT;
        } else if (AgentUpdates.failed) {
            updateLine.setBackgroundColor(ERR_SOFT);
            updateLine.addView(icon(this, R.drawable.ms_error, ERR, 18));
            text = AgentUpdates.why;
            ink = TEXT;
            // (a plain sentence here; a tap shows what the update itself printed last)
            final String said = Account.of(a).updateOutput;
            if (!said.isEmpty()) updateLine.setOnClickListener(v -> messageSheet(this,
                    getString(R.string.agent_update_output, name), said, null, false, null));
        } else {
            updateLine.setBackgroundColor(Theme.withAlpha(OK, 0x24));
            updateLine.addView(icon(this, R.drawable.ms_check, OK, 18));
            text = fresh.isEmpty() ? getString(R.string.agent_updated, name, AgentUpdates.version)
                    : getString(R.string.agent_updated_new, name, AgentUpdates.version, android.text.TextUtils.join(", ", fresh));
            ink = TEXT;
        }
        TextView t = text(this, text, 14, ink);
        t.setMaxLines(3);
        t.setPaddingRelative(dp(this, 10), 0, dp(this, 4), 0);
        updateLine.addView(t, weight1());
        {
            ImageButton x = iconButton(this, R.drawable.ms_close, getString(R.string.common_close), MUTED);
            x.setOnClickListener(v -> {
                AgentUpdates.close();
                paintUpdateLine();
                refresh();
            });
            updateLine.addView(x, new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
            // (a model list may only come with the agent's next look: the line takes it in when it does)
            if (!AgentUpdates.failed && !AgentUpdates.stopped && fresh.isEmpty() && !AgentUpdates.modelsAsked) {
                AgentUpdates.modelsAsked = true;
                Models.refresh(this, this::paintUpdateLine);
            }
        }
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
        final String picked = Models.next(ses).agent;
        final Dialog[] d = new Dialog[1];
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.rules_agent), 18));
        TextView ah = text(this, getString(busy ? R.string.chat_agent_help_busy : R.string.chat_agent_help), 13, MUTED);
        ah.setPaddingRelative(0, dp(this, 2), 0, dp(this, 10));
        c.addView(ah);
        if (ses.team != null) { // the pill is the team's: the team first, then who leads it
            LinearLayout g = rowGroup(this, BG, 50);
            g.addView(lead(linkRow(this, getString(Team.structureName(ses.team.structure)),
                    getResources().getQuantityString(R.plurals.team_members, ses.team.members.size() + 1, ses.team.members.size() + 1), null, v -> {
                        d[0].dismiss();
                        openTeamPanel();
                    }), icon(this, R.drawable.ms_forum, MUTED, 22)), full());
            LinearLayout.LayoutParams gp = full();
            gp.bottomMargin = dp(this, 10);
            c.addView(g, gp);
        }
        for (final String[] a : agents()) {
            LinearLayout r = row(this);
            r.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 12));
            r.setBackgroundResource(ripple(this, false));
            r.addView(radio(a[0].equals(picked)));
            TextView t = title(this, a[1], 15);
            t.setPaddingRelative(dp(this, 14), 0, 0, 0);
            r.addView(t, weight1());
            boolean own = a[0].equals(ses.backend);
            String have = own ? Account.of(a[0]).version : "";
            if (!have.isEmpty()) r.addView(text(this, have, 12, MUTED)); // (the chat's agent: its version)
            r.setOnClickListener(v -> {
                d[0].dismiss();
                hub.pickAgent(ses, a[0]);
                showAll(); // a switch straight back takes its notice line away again
                paintUpdateLine(); // (the update line is the chat's agent's)
                refresh();
            });
            c.addView(r, full());
            // under the chat's own agent: its update, when a newer version is out (not while it works on something)
            if (own && AgentUpdates.newer(this, a[0]) && !AgentUpdates.showing(a[0]) && !agentAtWork(a[0])) {
                LinearLayout u = row(this);
                u.setGravity(Gravity.CENTER_VERTICAL);
                u.setMinimumHeight(dp(this, 48));
                u.setPaddingRelative(dp(this, 12), 0, dp(this, 12), 0);
                u.setBackground(rounded(this, ACCENT_SOFT, 12));
                u.setForeground(getDrawable(ripple(this, false)));
                u.addView(icon(this, R.drawable.ms_arrow_upward, ACCENT_TEXT, 18));
                TextView ut = text(this, getString(R.string.agent_update_to, AgentUpdates.latest(this, a[0])), 14, ACCENT_TEXT);
                ut.setPaddingRelative(dp(this, 10), 0, 0, 0);
                u.addView(ut, weight1());
                u.setOnClickListener(v -> {
                    d[0].dismiss();
                    // (as things are at the tap: a run begun since the sheet opened, another update under way)
                    if (agentAtWork(a[0]) || !AgentUpdates.start(this, a[0])) {
                        Toast.makeText(this, getString(R.string.agent_update_later, Account.nameOf(a[0])), Toast.LENGTH_LONG).show();
                        return;
                    }
                    paintUpdateLine();
                    refresh();
                });
                LinearLayout.LayoutParams up = full();
                up.bottomMargin = dp(this, 6);
                c.addView(u, up);
            }
        }
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    /**
     * Pick the model of this chat's next message; the conversation continues with the new one. With an agent picked while
     * the chat works, that is the agent the list is for.
     */
    private void chooseModel() {
        final Dialog[] d = new Dialog[1];
        Models.refresh(this, () -> { // a service's list changed meanwhile (a model just pulled in Ollama): show it
            if (d[0] == null || !d[0].isShowing() || isFinishing()) return;
            d[0].dismiss();
            chooseModel();
        });
        final NextAgent next = Models.next(ses);
        LinearLayout c = column(this);
        sheetTitle(c, getString(R.string.chat_model_title, Account.nameOf(next.agent)), getString(R.string.chat_model_subtitle));
        final boolean auto = Auto.next(this, ses);
        if (Auto.eligible(this, ses)) { // Auto (issue #32): free agents, one after the other
            LinearLayout g = sheetGroup(this, c, null, 50);
            g.addView(autoRow(d), full());
            if (auto) g.addView(autoRoutes(), full());
        }
        String[][] efforts = Models.efforts(next);
        if (efforts != null) {
            c.addView(groupHead(getString(R.string.chat_effort)), full());
            c.addView(segmented(this, efforts, next.effort, false, v -> {
                d[0].dismiss();
                hub.pickEffort(ses, v);
            }), full());
            TextView es = text(this, getString(R.string.chat_effort_help), 13, MUTED);
            es.setPaddingRelative(dp(this, 4), dp(this, 8), dp(this, 4), 0);
            c.addView(es);
        }
        boolean known = false;
        java.util.List<String[]> options = Models.options(next.agent, true, next.model);
        c.addView(groupHead(getString(R.string.chat_model)), full());
        java.util.Set<String> names = new java.util.HashSet<>(), twice = new java.util.HashSet<>();
        for (String[] o : options) if (o[0] != null && !names.add(o[1])) twice.add(o[1]);
        Rows rows = new Rows(this, c, options.size(), 0).grouped();
        for (final String[] o : options) {
            if (o[0] == null) { // a service's models
                rows.head(groupHead(o[1]));
                continue;
            }
            boolean on = !auto && o[0].equals(next.model);
            known |= on;
            rows.add(modelKey(o), on, () -> {
                // (the agent's own models go by their names; a service's by their ids, which say whose they are)
                boolean plain = !o[0].isEmpty() && Providers.of(o[0]) == null && !twice.contains(o[1]);
                long window = plain ? Models.window(o[0]) : 0;
                String under = !plain ? Models.detail(next.agent, o[0], Models.defaultHint(next))
                        : window > 0 ? getString(R.string.models_context, Models.tokens(window)) : "";
                LinearLayout r = pickRow(on, o[1], under, !plain && !o[0].isEmpty());
                r.setOnClickListener(v -> {
                    d[0].dismiss();
                    if (auto || !o[0].equals(next.model)) hub.pickModel(ses, o[0]); // (picked by hand: Auto is off)
                });
                return r;
            });
        }
        rows.done();
        // a model the list doesn't have, by its name
        final boolean typed = !known && !auto;
        LinearLayout g = sheetGroup(this, c, null, 50);
        LinearLayout other = row(this);
        other.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        final EditText et = new EditText(this);
        Ui.caret(et);
        et.setHint(getString(R.string.chat_model_other_hint, Models.example(next.agent)));
        et.setHintTextColor(MUTED);
        et.setTextColor(TEXT);
        et.setTextSize(14);
        et.setTypeface(mono(this, 400));
        et.setSingleLine(true);
        if (typed) et.setText(next.model);
        et.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        et.setBackground(outlined(this, CARD, 12, OUTLINE, 1));
        other.addView(et, weight1());
        Button use = button(this, getString(R.string.chat_model_use), false);
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44));
        up.setMarginStart(dp(this, 8));
        other.addView(use, up);
        use.setOnClickListener(v -> {
            d[0].dismiss();
            hub.pickModel(ses, et.getText().toString().trim());
        });
        other.setVisibility(typed ? View.VISIBLE : View.GONE);
        LinearLayout more = pickRow(typed, getString(R.string.chat_model_other), getString(R.string.chat_model_other_sub), false);
        more.setOnClickListener(v -> {
            other.setVisibility(View.VISIBLE);
            et.requestFocus();
            getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(et, 0);
        });
        g.addView(more, full());
        g.addView(other, full());
        // (the agent at work's conversation: another one starts its own)
        int ctx = next.agent.equals(ses.backend) ? Models.contextPercent(ses) : -1;
        if (ctx >= 0) c.addView(contextCard(d, ctx), full()); // how full the conversation is
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    /** How full the conversation is; Claude Code can also compact it on request. */
    private View contextCard(final Dialog[] d, int percent) {
        LinearLayout all = column(this);
        LinearLayout g = sheetGroup(this, all, getString(R.string.chat_group_chat), 16);
        LinearLayout c = column(this);
        c.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        LinearLayout top = row(this);
        LinearLayout t = column(this);
        t.addView(title(this, getString(R.string.chat_context_full, percent), 15));
        t.addView(text(this, getString(R.string.chat_context_tokens, Models.tokens(ses.ctxUsed), Models.tokens(ses.ctxWindow)), 13, MUTED));
        top.addView(t, weight1());
        if ("claude".equals(ses.backend) && !ses.running) {
            Button compact = button(this, getString(R.string.chat_context_compact), false);
            compact.setOnClickListener(v -> {
                d[0].dismiss();
                String err = hub.send(ses, "/compact");
                if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            });
            top.addView(compact, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(this, 44)));
        }
        c.addView(top, full());
        EngineUi.SegBar bar = new EngineUi.SegBar(this); // (this one fills up: it says how full, not what is left)
        float part = Math.min(100, percent) / 100f;
        bar.set(new float[]{part, 1 - part}, new int[]{ACCENT, CARD2});
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 6));
        bp.topMargin = dp(this, 10);
        c.addView(bar, bp);
        TextView help = text(this, getString(R.string.chat_context_help, ses.brainName()), 13, MUTED);
        help.setPaddingRelative(0, dp(this, 8), 0, 0);
        c.addView(help);
        g.addView(c, full());
        return all;
    }

    /** A sheet group's label, for one that isn't made with sheetGroup. */
    private TextView groupHead(String label) {
        TextView t = text(this, label, 12, MUTED);
        t.setTypeface(sans(this, 600));
        t.setPaddingRelative(dp(this, 4), dp(this, 16), dp(this, 4), dp(this, 8));
        t.setAccessibilityHeading(true);
        return t;
    }

    /** A row of a group to pick: a radio, a name, and a line under it ("": none), in mono for an id. */
    private LinearLayout pickRow(boolean on, String name, String under, boolean id) {
        LinearLayout r = row(this);
        r.setMinimumHeight(dp(this, 52));
        r.setPaddingRelative(dp(this, 16), dp(this, 10), dp(this, 16), dp(this, 10));
        r.setBackgroundResource(ripple(this, false));
        LinearLayout t = column(this);
        t.addView(title(this, name, 15));
        if (!under.isEmpty()) t.addView(id ? single(monoText(this, under, 12, MUTED)) : text(this, under, 13, MUTED));
        r.addView(t, weight1());
        r.setSelected(on);
        return lead(r, radio(on));
    }

    /** The Auto row at the top of the model sheet: picked, it shows its agents to tick. */
    private View autoRow(final Dialog[] d) {
        boolean on = Auto.next(this, ses);
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 12));
        r.setBackgroundResource(ripple(this, false));
        r.addView(radio(on));
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 12), 0, 0, 0);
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
            if (Auto.next(this, ses)) return;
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
        c.setPaddingRelative(dp(this, 12), dp(this, 8), dp(this, 8), dp(this, 8));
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
            View track = leftBar(this, u.used, 5);
            LinearLayout.LayoutParams tp = (LinearLayout.LayoutParams) track.getLayoutParams();
            tp.topMargin = dp(this, 6);
            tp.setMarginEnd(dp(this, 8));
            bars.addView(track);
            String said = u.reset > 0 ? u.text + " · " + FreeUsage.resets(this, u.reset) : u.text;
            TextView t = text(this, said, 12, MUTED);
            t.setPaddingRelative(0, dp(this, 3), 0, 0);
            bars.addView(t);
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
        View card = ChatCards.autoWait(this, hub, ses);
        if (card != null) autoBox.addView(card, full());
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
            hub.pickLeader(ses, agent, model); // the leader is this chat's agent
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
                    out.add(m.name, m.agent, m.model, m.goal).effort = m.effort;
                    continue;
                }
                if (cur == null) continue; // the leader removed it meanwhile
                if (!m.name.equals(old.name)) cur.name = m.name;
                boolean agentToo = !m.agent.equals(old.agent), modelToo = !m.model.equals(old.model);
                if (agentToo) cur.agent = m.agent;
                if (modelToo) cur.model = m.model;
                if (agentToo || !java.util.Objects.equals(m.effort, old.effort)) {
                    cur.effort = m.effort;
                    modelToo = true;
                }
                if (modelToo) cur.modelChanged(); // (the model the leader gave it meanwhile may lack the level)
                if (!m.goal.equals(old.goal)) cur.goal = m.goal;
            }
            final Team team2 = out;
            hub.pickLeader(ses, agent, model); // (while it works: once that is done)
            hub.setTeam(ses, team2, gone);
            hub.add(ses, Kind.NOTE, getString(R.string.team_note_changed, getString(Team.structureName(team2.structure)), team2.names()));
            if (ses.running) synchronized (ses.notes) { // (the leader at work: told at its next phone step)
                ses.notes.add("[The user changed the team just now. " + Team.brief(team2, ses).trim() + "]");
                ses.noteMsgs.add(null);
            }
            hub.changed();
        });
    }

    /** One in the bar: as wide as its words, and its share of what is left of the bar; as tall as the bar. */
    private LinearLayout.LayoutParams barItemParams(boolean first) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT, 1);
        if (!first) p.setMarginStart(dp(this, 2));
        return p;
    }

    /** A tap on this one of the bar opens that chat of the team (see openInTeam). */
    private void barOpens(View item, final Sessions.Session owner, final Sessions.Session to, String says) {
        item.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        item.setContentDescription(says);
        item.setForeground(getDrawable(ripple(this, false)));
        item.setOnClickListener(v -> openInTeam(this, owner, ses, to));
    }

    /**
     * From one chat of a team to another (the bar's items, the panel's cards), without a pile of screens: a member's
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
        confirmSheet(this, getString(R.string.team_off_title), getString(R.string.team_off_info), getString(R.string.team_off_yes),
                true, true, () -> {
                    if (Team.working(hub, ses)) Toast.makeText(this, R.string.team_busy, Toast.LENGTH_LONG).show();
                    else hub.setTeam(ses, null, null);
                });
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
            StringBuilder said = new StringBuilder();
            String word = TeamUi.leaderWord(this, owner, waits);
            // a tap on one opens its own chat (the leader's: back to the team's chat); the arrow, and the
            // one whose chat this is, open the team panel
            View leadItem = TeamUi.barItem(this, getString(R.string.team_leader), Team.leaderColor(this), word, owner.running, owner == ses);
            if (memberChat) barOpens(leadItem, owner, owner, getString(R.string.team_back_to_team) + ", " + word);
            teamChips.addView(leadItem, barItemParams(true));
            said.append(getString(R.string.team_leader)).append(' ').append(word);
            for (int i = 0; i < t.members.size(); i++) {
                Team.Member m = t.members.get(i);
                Sessions.Session h = of.get(i);
                String st = TeamUi.state(this, h);
                // (its state in a word: a command is too long for the bar; the line under the header has it whole)
                View item = TeamUi.barItem(this, m.name, Team.color(this, m.color), st, h != null && h.running, h == ses);
                if (h != null && h != ses) barOpens(item, owner, h, getString(R.string.team_open_chat_of, m.name) + ", " + st);
                teamChips.addView(item, barItemParams(false));
                if (h == ses) // (a member's own chat: the bar scrolls to it, centred where it can be)
                    teamStrip.post(() -> teamStrip.scrollTo(Math.max(0, item.getLeft() - (teamStrip.getWidth() - item.getWidth()) / 2), 0));
                said.append(", ").append(m.name).append(' ').append(st);
            }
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
        helpersChevron.setImageResource(folded ? R.drawable.ms_expand_less : R.drawable.ms_expand_more);
    }

    private void renderHelpers() {
        if (helpersBox == null) return;
        // (a team's members and their screens are in the team bar's panel; a member's chat has the bar back to its team)
        java.util.List<Sessions.Session> l = ses.parent.isEmpty() ? Helpers.of(hub, ses.id) : new java.util.ArrayList<>();
        final Sessions.Session parent = ses.parent.isEmpty() || !ses.member.isEmpty() ? null : hub.sessions.find(ses.parent);
        boolean own = extras != null && extras.ownCard(!l.isEmpty());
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
            helpersChevron = icon(this, R.drawable.ms_expand_more, MUTED, 18); // (the box is at the bottom: it opens upwards)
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
            c.state.setText(TeamUi.helperWord(this, h));
        }
        HelperCard mine = helperCards.get(ses.id);
        if (mine != null) {
            mine.dot.setBackground(oval(ses.running ? ACCENT : OK));
            mine.state.setText(ses.running && !ses.status.isEmpty() ? ses.status : mine.app[0]);
        }
        // one row for every screen: this chat's own panel is in its card's sheet
        if (extras != null && mine != null) extras.hidePanel();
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
            if (extras != null) extras.openScreen(false); // this chat's own screen, bigger, with Show on my screen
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

    /** Each sub-agent's screen as it is now: its hidden screen's picture every second, or its browser tab's frames. */
    private void loadHelperPictures() {
        helpersBox.removeCallbacks(helperTick);
        if (!resumed || helperCards.isEmpty()) return;
        // (once an app is on this chat's own hidden screen, the row is drawn again with its card)
        boolean any = extras != null && extras.lookForApp(this::renderHelpers);
        for (final HelperCard c : new java.util.ArrayList<>(helperCards.values())) {
            Sessions.Session h = hub.sessions.find(c.chat);
            // its hidden screen, when an app is on it; a screen it opened and left empty (seen so last time) is looked
            // at again only now and then, and its page in the background browser shows meanwhile
            boolean screen = extras != null && extras.hasScreen(c.chat)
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
            extras.picture(c.chat, !helperPictures.containsKey(c.chat), dp(this, 110) * 2, (open, b, app) -> {
                c.loading = false;
                c.emptyScreen = !open;
                c.screenSeen = true;
                if (app != null) c.app[0] = app;
                helperPicture(c, b);
            });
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
        final ScreenLayer screen = BuddyCore.get().screen();
        final String from = screen == null ? null : screen.provider();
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
                // a third of the sheet each: a long word (Russian "приложениям") gets smaller instead of being split
                int room = (getResources().getDisplayMetrics().widthPixels - dp(this, 40 + 16)) / 3 - dp(this, 24);
                float widest = 0;
                for (String word : name.getText().toString().split("\\s+")) widest = Math.max(widest, name.getPaint().measureText(word));
                if (widest > room) name.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, name.getTextSize() * Math.max(0.7f, room / widest * 0.98f));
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
            // (each app's setting is in the app that lends the screen, where there is one)
            String perms = from != null ? from : getString(R.string.perms_title), trust = getString(R.string.perms_mode_trust);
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
                asks = new String[]{getString(R.string.chat_approvals_first, getString(R.string.perms_mode_hard)),
                        getString(R.string.chat_approvals_smart, getString(R.string.perms_mode_smart))};
            }
            details.addView(text(this, sum, 14, TEXT));
            details.addView(tagGroup(R.drawable.ms_check, OK, getString(R.string.chat_approvals_goes), goes));
            details.addView(tagGroup(R.drawable.ms_error, WARN, getString(R.string.chat_approvals_asks), asks));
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
                LinearLayout r = column(this);
                r.setBackground(rounded(this, CARD2, 16));
                r.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
                LinearLayout head = row(this);
                head.setGravity(Gravity.CENTER_VERTICAL);
                ImageView iv = new ImageView(this);
                iv.setImageDrawable(pic);
                head.addView(iv, new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36)));
                TextView n = single(title(this, name, 15));
                n.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
                head.addView(n, weight1());
                r.addView(head, full());
                LinearLayout.LayoutParams rp = full();
                rp.bottomMargin = dp(this, 8);
                c.addView(r, rp);
                if (from != null) { // it is set in the other app, which last said how it stands
                    head.addView(single(text(this, modeName(screen.modeOf(pkg)), 13, MUTED)));
                    continue;
                }
                // the app's mode is set right here (it's the app's setting in App permissions, for every chat)
                final FrameLayout holder = new FrameLayout(this);
                final Runnable[] paint = new Runnable[1];
                final String label = name;
                paint[0] = () -> {
                    holder.removeAllViews();
                    holder.addView(AppPermissionsActivity.modeBar(this, label, Guard.mode(this, pkg, label), m -> {
                        Prefs.setAppSafety(this, pkg, m);
                        paint[0].run();
                    }));
                };
                paint[0].run();
                LinearLayout.LayoutParams hp = full();
                hp.topMargin = dp(this, 10);
                r.addView(holder, hp);
            }
            android.content.Intent there = from == null ? null : screen.opens(this);
            if (there != null) {
                LinearLayout o = row(this);
                o.setGravity(Gravity.CENTER_VERTICAL);
                o.setBackgroundResource(ripple(this, false));
                o.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 10), dp(this, 12));
                o.addView(text(this, screen.modesHint(this), 14, ACCENT_TEXT), weight1());
                o.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 20));
                o.setOnClickListener(v -> {
                    try {
                        startActivity(there);
                    } catch (RuntimeException gone) { // (uninstalled just now)
                        Toast.makeText(this, R.string.chat_no_app_for_action, Toast.LENGTH_LONG).show();
                    }
                });
                c.addView(o, full());
            }
        }
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    /** The name of an app's mode; "" for one that isn't known. */
    private String modeName(String mode) {
        for (String[] m : AppPermissionsActivity.modes(this)) if (m[0].equals(mode)) return m[1];
        return "";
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
     * Which voice reads replies aloud: the phone's (Android's TTS engine: Marmalade, Google, Samsung…), ChatGPT's,
     * ElevenLabs' or the user's own speech server. A tap on the speaker still turns reading on and off; this is its
     * long-press.
     */
    private void voiceOutputSheet() {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.setup_voice_output), 18));
        final Dialog[] sheet = new Dialog[1];
        java.util.Set<String> noVoice = new java.util.HashSet<>();
        if (!SetupState.planSignedIn(this, "codex")) noVoice.add("chatgpt");
        if (!ElevenLabs.signedIn(this)) noVoice.add("elevenlabs");
        if (!SpeechServer.ready(this)) noVoice.add("server");
        String speech = Prefs.speechEngine(this);
        LinearLayout pick = segmented(this, new String[][]{{"phone", getString(R.string.setup_voice_phone)},
                        {"chatgpt", "ChatGPT"}, {"elevenlabs", "ElevenLabs"}, {"server", getString(R.string.setup_voice_server)}},
                speech, false, v -> {
                    Prefs.setSpeechEngine(this, v);
                    Voice.stopSpeaking();
                    if (sheet[0] != null) sheet[0].dismiss();
                    if ("phone".equals(v)) Voice.speak(this, getString(R.string.setup_voice_sample));
                    refresh();
                }, noVoice, v -> { // a voice not set up yet: its setup is where that is done
                    if (sheet[0] != null) sheet[0].dismiss();
                    startActivity(new android.content.Intent(this, SetupActivity.class)
                            .putExtra("page", "chatgpt".equals(v) ? "agents" : "voice"));
                });
        LinearLayout.LayoutParams pickParams = full();
        pickParams.topMargin = dp(this, 8);
        c.addView(snug(pick), pickParams);
        LinearLayout.LayoutParams noteParams = full();
        noteParams.topMargin = dp(this, 8);
        c.addView(text(this, getString("chatgpt".equals(speech) ? R.string.setup_voice_output_chatgpt
                : "elevenlabs".equals(speech) ? R.string.setup_voice_output_elevenlabs
                : "server".equals(speech) ? R.string.setup_voice_output_server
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
     * Chat options, grouped by what they are about, each row with an icon and one short line; where that line is not all
     * there is to know, an (i) has the rest. What has more to set opens a sheet or a screen of its own.
     */
    private void chatOptions() {
        LinearLayout c = protect(column(this)); // only the user changes these, as with the Linux tools pill
        sheetTitle(c, getString(R.string.chat_options), getString(R.string.chat_only_this));
        final Dialog[] sheet = new Dialog[1];
        LinearLayout gWork = sheetGroup(this, c, getString(R.string.chat_group_working), 50);
        LinearLayout gMay = sheetGroup(this, c, getString(R.string.chat_group_may), 50);
        LinearLayout gModel = sheetGroup(this, c, getString(R.string.chat_group_model), 50);
        LinearLayout gChat = sheetGroup(this, c, getString(R.string.chat_group_chat), 50);

        if (extras != null) extras.backgroundRow(gWork, sheet);
        // (a background chat on a phone whose hidden screen sleeps with its own: there the screen is held locked too)
        gWork.addView(lead(infoSwitchRow(this, getString(R.string.chat_keep_awake), getString(R.string.chat_keep_awake_line),
                getString(ses.background && Prefs.backgroundSharedPower(this) ? R.string.chat_keep_awake_bg_info : R.string.chat_keep_awake_short),
                ses.awake, on -> hub.setAwake(ses, on)), icon(this, R.drawable.ms_smartphone, MUTED, 22)), full());
        // Linux tools here too, by name (the header's pill is short)
        if (ses.parent.isEmpty()) {
            gMay.addView(lead(switchRow(this, getString(R.string.chat_linux_tools), getString(R.string.chat_linux_tools_info), ses.dev, on -> {
                if (on == ses.dev) return;
                if (!on) {
                    hub.setDev(ses, false);
                    return;
                }
                if (sheet[0] != null) sheet[0].dismiss(); // turning them on first says what that allows
                switchLinuxTools();
            }), icon(this, R.drawable.ms_terminal, MUTED, 22)), full());
        }
        if (extras != null) extras.commandsRow(gMay);
        // which phone tools this chat's agent gets (ToolsActivity); the rest follow Settings. A sub-agent goes by its
        // chat's, so it has no row of its own
        if (ses.parent.isEmpty()) {
            int toolsOn = 0, tools = 0;
            for (String[] g : ToolSwitch.groups(Tools.lent())) {
                for (int i = 1; i < g.length; i++) {
                    tools++;
                    if (ToolSwitch.on(this, g[i], ses)) toolsOn++;
                }
            }
            gMay.addView(lead(linkRow(this, getString(R.string.tools_title), ses.tools.isEmpty() ? null : getString(R.string.tools_chat_own),
                    getString(R.string.tools_row, toolsOn, tools), v -> {
                        if (sheet[0] != null) sheet[0].dismiss();
                        startActivity(new android.content.Intent(this, ToolsActivity.class).putExtra(ToolsActivity.EXTRA_CHAT, ses.id));
                    }), icon(this, R.drawable.ms_build_circle, MUTED, 22)), full());
        }
        if (Edition.FULL || Edition.screenReady()) { // (other apps' screens, as the approvals pill)
            final ListRow[] allowed = new ListRow[1];
            final Runnable say = () -> {
                allowed[0].sub(allowedNames());
                allowed[0].value(ses.allowed.isEmpty() ? getString(R.string.chat_allowed_none) : null);
            };
            allowed[0] = lead(linkRow(this, getString(R.string.chat_allowed), null, null, v -> allowedSheet(say)),
                    icon(this, R.drawable.ms_check, MUTED, 22));
            say.run();
            gMay.addView(allowed[0], full());
        }
        if ("opencode".equals(ses.backend)) { // lite mode, for small models (on by itself for a model on this phone)
            gModel.addView(lead(switchRow(this, getString(R.string.chat_lite),
                    getString(Lite.fixed(ses) ? R.string.chat_lite_short_fixed : R.string.chat_lite_short) + (ses.lite == null && onPhoneChat() ? " " + getString(R.string.chat_lite_auto) : ""),
                    Lite.on(ses), on -> hub.setLite(ses, on)), icon(this, R.drawable.ms_speed, MUTED, 22)), full());
        }
        if (ses.parent.isEmpty() && Linux.installed(this) && (linuxFiles() || LinuxFiles.dir(this, ses.id).isDirectory())) {
            ListRow files = linkRow(this, getString(R.string.chat_project_files), folderName(), null, v -> {
                if (sheet[0] != null) sheet[0].dismiss();
                filesSheet();
            });
            sentSize(size -> files.value(size));
            gChat.addView(lead(files, icon(this, R.drawable.ms_folder, MUTED, 22)), full());
        }
        if (ses.parent.isEmpty()) { // a team: this chat's agent leads other agents (see Team); turning it on asks how
            final Team team = ses.team;
            String about = team == null ? getString(R.string.chat_team_info) : getString(Team.structureName(team.structure)) + " · "
                    + getResources().getQuantityString(R.plurals.team_members, team.members.size() + 1, team.members.size() + 1);
            gChat.addView(lead(linkRow(this, getString(R.string.chat_team), about, team == null ? getString(R.string.chat_value_off) : null, v -> {
                if (sheet[0] != null) sheet[0].dismiss();
                if (ses.team != null) openTeamPanel(); // (Change and Turn off are there)
                else if (Team.working(hub, ses)) Toast.makeText(this, R.string.team_busy, Toast.LENGTH_LONG).show();
                else teamSetup();
            }), icon(this, R.drawable.ms_forum, MUTED, 22)), full());
        }
        // the schedule: what's set and when it next runs, or that there is none
        String runs = ses.schedule == null ? getString(R.string.schedule_set_info) : ses.schedule.summary(this) + "\n"
                + (ses.schedule.timed ? getString(R.string.schedule_next, Schedules.when(this, ses.schedule.next(System.currentTimeMillis())))
                : getString(R.string.schedule_events_today, Events.runsToday(this, ses.id), ses.schedule.cap));
        gChat.addView(lead(linkRow(this, getString(R.string.schedule_title), runs, ses.schedule == null ? getString(R.string.chat_value_off) : null, v -> {
            sheet[0].dismiss();
            scheduleSheet();
        }), icon(this, R.drawable.ms_schedule, MUTED, 22)), full());
        if (ses.parent.isEmpty()) { // (a member's or sub-agent's is its chat's)
            final SwitchRow[] incognito = new SwitchRow[1];
            incognito[0] = (SwitchRow) switchRow(this, getString(R.string.chat_incognito), getString(R.string.chat_incognito_info), ses.incognito, on -> {
                if (!hub.setIncognito(ses, on)) {
                    incognito[0].set(!on);
                    Toast.makeText(this, R.string.chat_incognito_restoring, Toast.LENGTH_LONG).show();
                    return;
                }
                KEPT.resave(); // (a draft already on disk goes with the switch, not at its next change)
            });
            gChat.addView(lead(incognito[0], icon(this, R.drawable.bd_incognito, MUTED, 22)), full());
        }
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

    /** The apps allowed without asking, by name; null when there are none. */
    private String allowedNames() {
        StringBuilder b = new StringBuilder();
        android.content.pm.PackageManager pm = getPackageManager();
        for (String pkg : new java.util.ArrayList<>(ses.allowed)) {
            String name = pkg;
            try {
                name = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
            } catch (android.content.pm.PackageManager.NameNotFoundException gone) { // (uninstalled since: its id)
            }
            b.append(b.length() == 0 ? "" : ", ").append(name);
        }
        return b.length() == 0 ? null : b.toString();
    }

    /**
     * Chat options: "Allowed without asking", apps whose routine approvals go ahead on their own until the chat's run
     * ends: what it means, the apps, each with its ✕, and Add. changed: after each change.
     */
    private void allowedSheet(Runnable changed) {
        LinearLayout c = protect(column(this)); // only the user allows an app
        sheetTitle(c, getString(R.string.chat_allowed), getString(R.string.chat_allowed_short));
        if (ses.schedule != null) { // kept between runs (see ChatHub.runEnded)
            TextView kept = text(this, getString(R.string.chat_allowed_kept), 13, ACCENT_TEXT);
            kept.setPaddingRelative(0, dp(this, 8), 0, 0);
            c.addView(kept);
        }
        LinearLayout list = sheetGroup(this, c, null, 60);
        final Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            changed.run();
            list.removeAllViews();
            android.content.pm.PackageManager pm = getPackageManager();
            for (String pkg : new java.util.ArrayList<>(ses.allowed)) {
                LinearLayout r = row(this);
                r.setMinimumHeight(dp(this, 52));
                r.setPaddingRelative(dp(this, 16), dp(this, 4), dp(this, 4), dp(this, 4));
                ImageView ic = new ImageView(this);
                String name = pkg;
                try {
                    android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                    ic.setImageDrawable(pm.getApplicationIcon(ai));
                    name = String.valueOf(pm.getApplicationLabel(ai));
                } catch (Exception ignored) {
                }
                r.addView(ic, new LinearLayout.LayoutParams(dp(this, 32), dp(this, 32)));
                TextView l = single(text(this, name, 15, TEXT));
                l.setPaddingRelative(dp(this, 12), 0, 0, 0);
                r.addView(l, weight1());
                ImageButton x = iconButton(this, R.drawable.ms_close, getString(R.string.chat_allowed_remove, name), MUTED);
                x.setOnClickListener(v -> {
                    hub.setAllowed(ses, pkg, false);
                    fill[0].run();
                });
                r.addView(x, new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
                list.addView(r, full());
            }
            LinearLayout add = row(this);
            add.setMinimumHeight(dp(this, 52));
            add.setPaddingRelative(dp(this, 21), dp(this, 8), dp(this, 16), dp(this, 8));
            add.setBackgroundResource(ripple(this, false));
            TextView at = text(this, getString(R.string.chat_allowed_add), 15, ACCENT_TEXT);
            at.setTypeface(sans(this, 600));
            at.setPaddingRelative(dp(this, 5), 0, 0, 0);
            add.addView(at, weight1());
            lead(add, icon(this, R.drawable.ms_add, ACCENT_TEXT, 22));
            add.setOnClickListener(v -> pickAllowedApp(fill[0]));
            list.addView(add, full());
        };
        fill[0].run();
        bottomSheet(this, c).show();
    }

    /** Where the chat works: a folder of its own, a project, or the whole workspace. */
    private String folderName() {
        return ownFolder() ? getString(R.string.chat_own_folder) : ses.folder.isEmpty() ? getString(R.string.chat_project_none) : ses.folder;
    }

    /** How much was sent to this chat's Linux tools, which can be a lot; nothing said when it is nothing. */
    private void sentSize(java.util.function.Consumer<String> say) {
        new Thread(() -> { // (walking a folder the agent unpacked into can take a moment)
            long n = LinuxFiles.kept(this, ses.id);
            if (n > 0) runOnUiThread(() -> say.accept(android.text.format.Formatter.formatShortFileSize(this, n)));
        }, "linux-files-size").start();
    }

    /**
     * Chat options: the project folder, Files (the browser of Buddy's Linux, opened at this chat's place), and whether
     * the files sent to this chat's Linux tools stay when the chat is deleted.
     */
    private void filesSheet() {
        LinearLayout c = protect(column(this)); // (as the options it comes from)
        sheetTitle(c, getString(R.string.chat_project_files), null);
        final Dialog[] sheet = new Dialog[1];
        LinearLayout g = sheetGroup(this, c, null, 50);
        g.addView(lead(linkRow(this, getString(R.string.chat_project), folderName(), null, v -> {
            sheet[0].dismiss();
            projectSheet();
        }), icon(this, R.drawable.ms_folder, MUTED, 22)), full());
        ListRow files = linkRow(this, getString(R.string.files_title), getString(R.string.chat_files_row), null, v -> {
            sheet[0].dismiss();
            openFiles(null);
        });
        sentSize(size -> files.sub(getString(R.string.chat_files_row_size, size)));
        g.addView(lead(files, icon(this, R.drawable.ms_description, MUTED, 22)), full());
        g.addView(lead(switchRow(this, getString(R.string.chat_linux_files_keep), getString(R.string.chat_linux_files_keep_info),
                ses.keepFiles, on -> hub.setKeepFiles(ses, on)), icon(this, R.drawable.ms_archive, MUTED, 22)), full());
        sheet[0] = bottomSheet(this, c);
        sheet[0].show();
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
     * The chat's schedule: the message Buddy sends as if the user typed it (at first the chat's first message), the times
     * and days, the events that send it too (a sheet of their own), and whether to wake the phone for it. Nothing changes
     * until Save.
     */
    private void scheduleSheet() {
        final Schedules.Plan p = ses.schedule != null ? ses.schedule.copy() : new Schedules.Plan();
        if (ses.schedule == null) p.text = Schedules.firstMessage(ses);
        LinearLayout c = column(this);
        LinearLayout head = row(this);
        LinearLayout says = column(this);
        sheetTitle(says, getString(R.string.schedule_title), getString(R.string.schedule_short));
        head.addView(says, weight1());
        ImageButton all = infoButton(this, getString(R.string.schedule_title), getString(R.string.schedule_info));
        ((LinearLayout.LayoutParams) all.getLayoutParams()).gravity = Gravity.TOP;
        head.addView(all);
        c.addView(head, full());

        c.addView(groupHead(getString(R.string.schedule_message)), full());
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
        msg.setBackground(outlined(this, BG, 16, OUTLINE, 1));
        msg.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 12));
        c.addView(msg, full());

        // at set times (none is fine: then the events alone send it), three to a line (two with a 12-hour clock, whose
        // times are longer): a tap changes one, its ✕ takes it away, + adds another
        c.addView(groupHead(getString(R.string.schedule_at_times)), full());
        LinearLayout times = column(this);
        c.addView(times, full());
        LinearLayout days = column(this);
        c.addView(days, full());
        final Runnable[] paintTimes = new Runnable[1];
        paintTimes[0] = () -> {
            days.setVisibility(p.timed ? View.VISIBLE : View.GONE);
            times.removeAllViews();
            final boolean h24 = android.text.format.DateFormat.is24HourFormat(this);
            final int per = h24 ? 3 : 2, n = p.timed ? p.minutes.length : 0;
            LinearLayout line = null;
            for (int i = 0; i <= n; i++) {
                if (i % per == 0) {
                    line = row(this);
                    LinearLayout.LayoutParams lp = full();
                    if (i > 0) lp.topMargin = dp(this, 8);
                    times.addView(line, lp);
                }
                View box = i == n ? addTime(p, paintTimes[0]) : timeBox(p, i, paintTimes[0]);
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(this, 48), 1);
                if (i % per > 0) bp.setMarginStart(dp(this, 8));
                line.addView(box, bp);
            }
            // a last line that isn't full: empty places, so its boxes are as wide as those above
            while (line.getChildCount() < per) {
                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, 1, 1);
                sp.setMarginStart(dp(this, 8));
                line.addView(new View(this), sp);
            }
        };
        paintTimes[0].run();

        final Runnable[] paintDays = new Runnable[1];
        String[] names = new java.text.DateFormatSymbols(Ui.locale(this)).getShortWeekdays();
        String[] full = new java.text.DateFormatSymbols(Ui.locale(this)).getWeekdays();
        paintDays[0] = () -> {
            days.removeAllViews();
            LinearLayout dh = row(this);
            dh.addView(groupHead(getString(R.string.schedule_days)), weight1());
            // (all seven, or the five of the week, in one tap)
            final boolean every = p.days == Schedules.Plan.EVERY_DAY;
            dh.addView(textAction(this, getString(every ? R.string.schedule_weekdays : R.string.schedule_daily), v -> {
                p.days = every ? Schedules.Plan.WEEKDAYS : Schedules.Plan.EVERY_DAY;
                paintDays[0].run();
            }), wrap());
            days.addView(dh, full());
            LinearLayout picks = row(this);
            boolean first = true;
            for (int d : Schedules.week()) {
                boolean on = p.on(d);
                TextView t = text(this, names[d], 13, on ? ON_ACCENT : TEXT2);
                t.setGravity(Gravity.CENTER);
                t.setMaxLines(1);
                t.setPadding(dp(this, 2), 0, dp(this, 2), 0);
                t.setAutoSizeTextTypeUniformWithConfiguration(8, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
                t.setBackground(rounded(this, on ? ACCENT : BG, 14));
                t.setForeground(getDrawable(ripple(this, true)));
                t.setContentDescription(full[d]);
                t.setSelected(on);
                t.setOnClickListener(v -> {
                    p.days ^= 1 << (d - 1);
                    paintDays[0].run();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(this, 44), 1);
                if (!first) lp.setMarginStart(dp(this, 4));
                first = false;
                picks.addView(t, lp);
            }
            days.addView(picks, full());
        };
        paintDays[0].run();

        LinearLayout g = sheetGroup(this, c, null, 16);
        final ListRow[] also = new ListRow[1];
        final Runnable sayEvents = () -> {
            also[0].sub(p.events.isEmpty() ? null : Events.summary(this, p));
            also[0].value(p.events.isEmpty() ? getString(R.string.chat_value_off) : null);
        };
        also[0] = linkRow(this, getString(R.string.schedule_also), null, null, v -> eventsSheet(p, sayEvents));
        sayEvents.run();
        g.addView(also[0], full());
        if (extras != null) extras.wakeRow(g, p);
        g.addView(infoSwitchRow(this, getString(R.string.schedule_quiet), getString(R.string.schedule_quiet_line),
                getString(R.string.schedule_quiet_info), p.quiet, on -> p.quiet = on), full());

        if (!Schedules.exact(this)) { // Android 14+ asks the user for exact alarms
            LinearLayout.LayoutParams wp = full();
            wp.topMargin = dp(this, 12);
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
        if (Edition.ON_DEMAND_SERVICE) OnDemandUi.batteryInSheet(this, c);

        final Dialog[] d = new Dialog[1];
        Button save = button(this, getString(R.string.schedule_save), true);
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
        LinearLayout btns;
        if (ses.schedule != null) {
            Button remove = dangerButton(this, getString(R.string.schedule_remove));
            remove.setOnClickListener(v -> {
                d[0].dismiss();
                hub.setSchedule(ses, null);
            });
            btns = sheetButtons(this, remove, save);
        } else {
            btns = sheetButtons(this, save);
        }
        d[0] = footerSheet(this, c, btns, true); // only the user sets what runs on its own
        d[0].show();
    }

    private void pickTime(int from, java.util.function.IntConsumer picked) {
        new android.app.TimePickerDialog(this, (tp, h, m) -> picked.accept(h * 60 + m), from / 60, from % 60,
                android.text.format.DateFormat.is24HourFormat(this)).show();
    }

    /** One of the schedule's times: a tap changes it, its ✕ takes it away (the last one's too: no set time then). */
    private View timeBox(Schedules.Plan p, int at, Runnable repaint) {
        LinearLayout box = row(this);
        box.setBackground(outlined(this, BG, 16, OUTLINE, 1));
        String label = Schedules.Plan.time(this, p.minutes[at]);
        TextView t = title(this, label, 17); // (it takes what the ✕ leaves, and shrinks before it would be cut off)
        t.setFontFeatureSettings("tnum");
        t.setMaxLines(1);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPaddingRelative(dp(this, 14), 0, 0, 0);
        t.setAutoSizeTextTypeUniformWithConfiguration(11, 17, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        t.setOnClickListener(v -> pickTime(p.minutes[at], picked -> {
            int[] changed = p.minutes.clone();
            changed[at] = picked;
            p.minutes = Schedules.Plan.tidy(changed);
            repaint.run();
        }));
        box.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1));
        ImageButton x = iconButton(this, R.drawable.ms_close, getString(R.string.schedule_remove_time, label), MUTED);
        x.setScaleType(ImageView.ScaleType.FIT_CENTER);
        x.setPadding(dp(this, 13), dp(this, 15), dp(this, 13), dp(this, 15));
        x.setOnClickListener(v -> {
            if (p.minutes.length == 1) {
                p.timed = false; // (the time itself stays in the plan, to start from when one is added again)
            } else {
                int[] fewer = new int[p.minutes.length - 1];
                for (int k = 0, n = 0; k < p.minutes.length; k++) if (k != at) fewer[n++] = p.minutes[k];
                p.minutes = fewer;
            }
            repaint.run();
        });
        box.addView(x, new LinearLayout.LayoutParams(dp(this, 44), LinearLayout.LayoutParams.MATCH_PARENT));
        return box;
    }

    /** The + after the schedule's times. */
    private View addTime(Schedules.Plan p, Runnable repaint) {
        FrameLayout box = new FrameLayout(this);
        box.setBackground(outlined(this, BG, 16, OUTLINE, 1));
        box.setForeground(getDrawable(ripple(this, true)));
        box.addView(icon(this, R.drawable.ms_add, ACCENT_TEXT, 22), new FrameLayout.LayoutParams(dp(this, 22), dp(this, 22), Gravity.CENTER));
        box.setContentDescription(getString(R.string.schedule_add_time));
        box.setOnClickListener(v -> {
            int last = p.minutes[p.minutes.length - 1], from = p.timed ? last + 120 : last; // two hours after the last, to start from
            pickTime(from >= 24 * 60 ? last : from, picked -> {
                int[] more = p.timed ? java.util.Arrays.copyOf(p.minutes, p.minutes.length + 1) : new int[1];
                more[more.length - 1] = picked;
                p.minutes = Schedules.Plan.tidy(more);
                p.timed = true;
                repaint.run();
            });
        });
        return box;
    }

    /** The events that send the schedule's message too, over its sheet: a switch each, its choices, and how often a day. */
    private void eventsSheet(Schedules.Plan p, Runnable changed) {
        LinearLayout c = column(this);
        sheetTitle(c, getString(R.string.schedule_also), getString(R.string.schedule_events_info));
        LinearLayout box = sheetGroup(this, c, null, 16);
        final Runnable[] paint = new Runnable[1];
        paint[0] = () -> {
            changed.run();
            box.removeAllViews();
            for (String k : Events.ALL) {
                boolean on = p.events.contains(k);
                box.addView(switchRow(this, Events.label(this, p, k), null, on, v -> {
                    if (v) p.events.add(k);
                    else p.events.remove(k);
                    // Android 12+ tells Buddy about Bluetooth devices only with Nearby devices allowed
                    if (v && Events.BT_ON.equals(k) && !Events.bluetoothAllowed(this)) askEventPermission(true);
                    box.post(paint[0]);
                }), full());
                if (on && Events.NAMED_WIFI && Events.WIFI_ON.equals(k)) box.addView(wifiChoice(p, paint[0]), full());
                if (on && Events.BT_ON.equals(k)) box.addView(bluetoothChoice(p, paint[0]), full());
                if (on && Events.UNLOCK.equals(k)) box.addView(unlockChoice(p, paint[0]), full());
            }
            if (!p.events.isEmpty()) box.addView(capRow(p), full());
        };
        eventsPaint = paint[0];
        paint[0].run();
        Button done = button(this, getString(R.string.signin_done), true);
        Dialog d = footerSheet(this, c, sheetButtons(this, done), true); // (as the schedule's own sheet)
        done.setOnClickListener(v -> d.dismiss());
        d.setOnDismissListener(x -> eventsPaint = null);
        d.show();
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
        r.setMinimumHeight(dp(this, 44));
        r.setPaddingRelative(dp(this, 16), dp(this, 6), dp(this, 16), dp(this, 6));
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
        t.setPaddingRelative(dp(this, 16), dp(this, 6), dp(this, 16), dp(this, 12));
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

    /** First unlock of the day: the earliest time one counts (00:00: any does). */
    private LinearLayout unlockChoice(Schedules.Plan p, Runnable repaint) {
        LinearLayout box = column(this);
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 16), dp(this, 6), dp(this, 16), dp(this, 6));
        r.setBackgroundResource(ripple(this, false));
        r.addView(text(this, getString(R.string.schedule_unlock_from), 14, TEXT), weight1());
        TextView t = monoText(this, Schedules.Plan.time(this, p.unlockFrom), 16, TEXT);
        t.setMaxLines(1);
        t.setBackground(outlined(this, CARD, 12, OUTLINE, 1));
        t.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        r.addView(t, wrap());
        r.setOnClickListener(v -> new android.app.TimePickerDialog(this, (tp, h, m) -> {
            p.unlockFrom = h * 60 + m;
            repaint.run();
        }, p.unlockFrom / 60, p.unlockFrom % 60, android.text.format.DateFormat.is24HourFormat(this)).show());
        box.addView(r, full());
        box.addView(eventNote(getString(R.string.schedule_unlock_from_info), null), full());
        return box;
    }

    /** Runs from events a day: − n + (1 to 20). */
    private LinearLayout capRow(Schedules.Plan p) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 16), dp(this, 10), dp(this, 4), dp(this, 10));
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
        r.addView(less, new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        r.addView(n, new LinearLayout.LayoutParams(dp(this, 32), LinearLayout.LayoutParams.WRAP_CONTENT));
        r.addView(more, new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        return r;
    }

    /**
     * Pick an app for "Allowed without asking": launchable apps, without those it never covers (Guard.allowable); the
     * ones picked last come first (issue #151: they are picked again in each task, as the list ends with the task).
     */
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
                    // (not from an incognito chat, or a member or helper of one: it leaves nothing behind)
                    Sessions.Session top = ses.parent.isEmpty() ? ses : hub.sessions.find(ses.parent);
                    if (!ses.incognito && (top == null || !top.incognito)) Prefs.addRecentAllowed(this, a[0]);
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
            java.util.List<String> recent = Prefs.recentAllowed(this);
            out.sort((x, y) -> {
                int rx = recent.indexOf(x[0]), ry = recent.indexOf(y[0]);
                if (rx >= 0 || ry >= 0) return rx < 0 ? 1 : ry < 0 ? -1 : rx - ry;
                return x[1].compareToIgnoreCase(y[1]);
            });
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
    private LinearLayout composerRow;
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
            if (!on) ManualMic.settleRow(composerRow);
            ManualMic.composerHeld(on && held, modelChipView, toChip, attachButton, langChip);
            // Codex's live button: gone at once while the mic records (no fading, no row moving), back once sent or deleted
            if (live != null) ManualMic.hideAtOnce(live, on, liveShows());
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

    /** Intent extra, for a chat opened to listen (ShortcutActivity.listen): TALK or LIVE. */
    static final String LISTEN = "listen", TALK = "talk", LIVE = "live";
    private static final int ASK_TALK = 6;
    /** What starts once this screen is in front: TALK, LIVE, or null. */
    private String listenNext;

    /** Starts it, now that the screen is in front; not if the phone was locked meanwhile, and not a second time. */
    private void listenNow() {
        String what = listenNext;
        listenNext = null;
        if (what == null || Triggers.locked(this)) return;
        if (LIVE.equals(what)) startLive();
        else if (TALK.equals(what)) talk();
    }

    /**
     * Listens hands-free, as the bubble's mic does: a pause ends it, and what was said is sent. Cut off (the chat left,
     * the bar's Pause), the words stay in the message box.
     */
    private void talk() {
        if (!Voice.micAllowed(this)) {
            Voice.askMic(this, ASK_TALK);
            return;
        }
        showVoiceBar(true);
        String err = Voice.listen(this, new Voice.Listener() {
            private String heard = "";

            @Override
            public void onPartial(String text) {
                heard = text == null ? "" : text.trim();
                voiceBar.setHeard(text);
            }

            @Override
            public void onFinal(String text) {
                talkDone();
                boolean cut = Voice.takeInterrupted();
                if (hub.sessions.find(ses.id) != ses) return; // (deleted meanwhile)
                keepUnsent(ses, text); // (into the box, of the chat's new screen if the phone was turned)
                if (!cut && resumed) send();
            }

            @Override
            public void onEnd(String message) {
                talkDone();
                // cut off, and then no final words (the microphone of another chat took over before they were written,
                // or the engine failed): the ones shown so far stay, as with the mic by hand (ManualMic)
                if (Voice.takeInterrupted() && !heard.isEmpty() && hub.sessions.find(ses.id) == ses) keepUnsent(ses, heard);
                if (message != null) Toast.makeText(ChatActivity.this, message, Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onLevel(float level) {
                voiceBar.level(level);
            }

            @Override
            public void onStatus(String status) {
                voiceBar.setState(status);
            }
        });
        if (err != null) {
            showVoiceBar(false);
            Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            return;
        }
        talkingIn = ses;
        voiceBar.postDelayed(talkWatch, 1000);
    }

    /** The chat talk() listens in, until its words are sent or in its message box; null: none. */
    private static Sessions.Session talkingIn;

    /** The chat that listens hands-free, or whose words are still being written after that; null: none. Main thread. */
    static Sessions.Session talking() {
        Sessions.Session s = Voice.listening() ? talkingIn : null; // (the recognizer may have ended without a word: talkWatch)
        return s != null && ChatHub.get(BuddyApp.context()).sessions.find(s.id) == s ? s : null;
    }

    /**
     * The chat's screen is there, and no other chat's: opened with FLAG_ACTIVITY_SINGLE_TOP that one comes back as it is,
     * its voice bar too. With another chat's screen over it, Android would bring that one back instead.
     */
    static boolean onlyScreen(Sessions.Session s) {
        return SCREENS.size() == 1 && SCREENS.containsKey(s.id);
    }

    /**
     * The recognizer can end without a word to its listener (another app took it, issue #71): the bar goes then too, as
     * nothing on it would work any more and the message box is behind it.
     */
    private final Runnable talkWatch = this::watchTalk;

    private void watchTalk() {
        if (talkingIn != ses) return;
        if (Voice.listening()) voiceBar.postDelayed(talkWatch, 1000);
        else talkDone();
    }

    private void talkDone() {
        if (talkingIn == ses) talkingIn = null;
        voiceBar.removeCallbacks(talkWatch);
        ManualMic.settleRow(composerRow);
        micIdle();
    }

    /**
     * Without phone control nothing keeps the phone's screen on over other apps (KeepAwake), so the chat's own window
     * does while it is open: while Buddy listens, during this chat's live call, while the chat works if it is to keep the
     * screen on, and while Qwen4 works for any chat (not dimmed: the window can't hear every touch). Main thread.
     */
    private void holdScreen() {
        boolean alone = BuddyCore.get().localScreen() == null, atWork = !RunControl.paused() && RunControl.revoked() == null;
        boolean engine = alone && OnPhone.holdsScreen(this, atWork);
        getWindow().getDecorView().removeCallbacks(holdAgain);
        if ((engine || alone && OnPhone.screenWaits()) && !isDestroyed()) {
            getWindow().getDecorView().postDelayed(holdAgain, EngineScreen.LOOK_MS);
        }
        boolean on = alone && (Voice.listening() || CodexLive.on(ses) || ses.running && ses.awake && atWork || engine);
        final int keep = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (on == ((getWindow().getAttributes().flags & keep) != 0)) return; // (each set lays the window out again)
        getWindow().setFlags(on ? keep : 0, keep);
    }

    private final Runnable holdAgain = this::holdScreen;

    /** Listening began or ended, or the model on this phone got a request (Voice; main thread): the open chats look again. */
    static void holdScreens() {
        for (ChatActivity a : SCREENS.values()) a.holdScreen();
    }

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
        if (!resumed) { // right after the microphone was allowed: a call starts from the chat in front (CoreService.Why.LIVE)
            listenNext = LIVE;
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
        langChip.setVisibility(roomy() && langs.length > 1 ? View.VISIBLE : View.GONE);
        if (send != null) paintSend(); // (with something to send, Send stands there instead)
        mic.setText("");
        mic.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ms_mic_fill, 0, 0, 0); // (filled, as on WhatsApp)
        mic.setCompoundDrawablePadding(0);
        mic.setPaddingRelative(dp(this, 11), 0, dp(this, 11), 0); // (the icon centred in 46 dp)
        micQuiet = null;
        mic.setForeground(getDrawable(ripple(this, true)));
        paintMic();
        input.setHint(hint());
    }

    /** This chat's model runs on this phone. */
    private boolean onPhoneChat() {
        return OnPhone.chat(ses);
    }

    /** Next shows in a chat set to Auto once its agent has waited a minute for its model (see WorkLine.showsNext). */
    private void paintSkip(Sessions.Session busy) {
        skipBtn.setVisibility(WorkLine.showsNext(ses, busy) ? View.VISIBLE : View.GONE);
    }

    /**
     * A model on this phone at work for this chat (loading, reading the request, writing): its card in place of the
     * strip's line, with the same Stop. The line stays for everything else, while Next shows (see paintSkip), and
     * with a live picture, where it says what the engine does (WorkLine).
     */
    private void paintEngineCard(Sessions.Session busy) {
        boolean asking = approval.getVisibility() == View.VISIBLE && approval.getChildCount() > 0;
        boolean live = engineCard.paint(ses, busy, skipBtn.getVisibility() == View.VISIBLE, asking);
        window.engineLive(live);
    }

    /** The slim line over the chat, as the run is now (see WorkLine). */
    private void paintWindow() {
        if (window == null) return;
        Sessions.Session busy = WorkLine.busyMember(hub, ses);
        window.low(keyboardUp || getResources().getConfiguration().screenHeightDp < 480);
        // (what goes on, and how long it has worked unless the line says a wait of its own or the engine's work)
        window.refresh(ses.running || busy != null, WorkLine.line(this, ses, busy), WorkLine.timed(ses, busy));
        // its page and its hidden screen are in the running card while it works (paused in the page by the user: the
        // page's own card stays, with its Continue)
        boolean paused = RunControl.pausedForBrowser();
        if (ses.running && !paused && browser != null) browser.setVisibility(View.GONE);
        // (and once it's done its card has the picture: a tap on it, then on the window, has Show on my screen)
        if ((ses.running || turns.pictured()) && extras != null) extras.hidePanel();
    }

    private void tickStrip() {
        if (!resumed || !ses.running) return;
        paintSkip(null);
        paintEngineCard(null);
        paintWindow();
        waitRows.sync(); // (one on its way to the agent that came back, say)
        // a model on this phone at work: its live progress and speed, a few times a second
        strip.postDelayed(stripTick, WorkLine.tickMs(ses));
    }

    /**
     * Who the message box says gets the next message: the chat's agent, or in a chat on Auto the agent Auto would send
     * it to now (as its chip says). It said "Ask Antigravity…" under "Auto · GitHub Copilot" once Antigravity was unticked.
     */
    static String hintName(android.content.Context c, Sessions.Session ses) {
        if (!ses.running && Auto.applies(c, ses)) {
            AutoPlan.Route r = Auto.pick(c, ses);
            if (r != null) return r.name;
        }
        return ses.brainName();
    }

    /** The message box's hint (the bubble's too): who gets the next message, or that it goes to the run at work. */
    static String inputHint(android.content.Context c, Sessions.Session ses) {
        return ses.running ? c.getString(R.string.chat_input_hint_running) : c.getString(R.string.chat_input_hint, hintName(c, ses));
    }

    /** This chat's hint: in a chat with a team, the ones its message goes to (see sendTo). */
    private String hint() {
        boolean leader = sendTo.contains(Team.LEADER);
        if (ses.team == null || !ses.parent.isEmpty() || leader && (sendTo.size() == 1 || ses.running)) return inputHint(this, ses);
        if (sendTo.size() > 1) return getResources().getQuantityString(R.plurals.chat_input_hint_team, sendTo.size(), sendTo.size());
        for (Team.Member m : ses.team.members) if (sendTo.contains(m.id)) return getString(R.string.chat_input_hint, m.name);
        return inputHint(this, ses);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == 3 && Voice.micAllowed(this)) manualMic.tap(); // (the mic's tap asked for it)
        if (code == 4 && Voice.micAllowed(this)) startLive();
        if (code == ASK_TALK) {
            if (!Voice.micAllowed(this)) Toast.makeText(this, R.string.voice_mic_needed, Toast.LENGTH_LONG).show();
            else {
                listenNext = TALK;
                if (resumed) listenNow(); // (else onResume, which comes next)
            }
        }
        if (code == ASK_EVENTS && eventsPaint != null) eventsPaint.run(); // the network's name, the paired devices
    }

    /** The note of the pause that interruptedBox shows; 0: none. */
    private int pausedNote;

    /** Android closed Buddy mid-run: Dismiss or Continue. And the phone's pause, where only the chats can say so. */
    private void renderInterrupted() {
        View paused = ChatCards.paused(this);
        // (an agent's lines redraw the chat again and again: a button that is there already isn't taken from under a finger)
        if (paused != null && pausedNote == RunControl.pauseNote()) return;
        pausedNote = paused == null ? 0 : RunControl.pauseNote();
        interruptedBox.removeAllViews();
        if (paused != null) {
            interruptedBox.addView(paused, full());
            return;
        }
        View card = ChatCards.interrupted(this, hub, ses);
        if (card != null) interruptedBox.addView(card, full());
    }

    /** One line per scheduled message: when, what (a tap: all of it, and Cancel). */
    private void renderLater() {
        laterList.removeAllViews();
        ChatCards.later(this, ses, laterList, l -> ChatCards.laterSheet(this, ses, l, false));
    }

    private void refresh() {
        if (extras != null) extras.showPanel(resumed && !ses.running && !turns.pictured());
        window.setShown(resumed);
        if (recheck != null) recheck.setVisibility(Triggers.canRecheck(this, ses) ? View.VISIBLE : View.GONE);
        boolean speak = Prefs.speakReplies(this);
        speaker.setImageResource(speak ? R.drawable.ms_volume_up : R.drawable.ms_volume_off);
        speaker.setImageTintList(ColorStateList.valueOf(speak ? ACCENT : MUTED));
        title.setText(headTitle());
        chipText.setText(Models.chip(ses));
        paintAgentChip();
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
        paintPill(this, linux, ses.dev);
        // (the choice is about steps in other apps: without a way to their screens there is nothing to choose)
        approvals.setVisibility((Edition.FULL || Edition.screenReady()) && hub.approvalsEditable(ses) ? View.VISIBLE : View.GONE);
        // App by app is quiet; any other choice stands out in the accent, so it can't be on without being seen
        pillText(approvals).setText(approvalsName(this, ses.approvals));
        approvals.setContentDescription(getString(R.string.chat_approvals) + ": " + approvalsName(this, ses.approvals));
        paintPill(this, approvals, !ses.approvals.isEmpty());
        if (extras != null) extras.refresh();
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
        Sessions.Session busy = WorkLine.busyMember(hub, ses);
        input.setHint(hint());
        // (not while the mic records; and turning a team on or off takes or gives live voice and the language room)
        if (!manualMic.active()) paintSend();
        paintSkip(busy);
        paintEngineCard(busy);
        strip.removeCallbacks(stripTick);
        if (resumed && ses.running && busy == null) strip.postDelayed(stripTick, WorkLine.tickMs(ses));
        if (ses.running) turns.syncLive();
        else turns.endStreams();
        if (webPanel != null && !webPanel.refresh()) closeWeb(false); // (its messages left the chat)
        liveTick(); // (the running card's picture, and the running step's text under it, or away once the run is over)
        if (stepFull != null) stepFull.check();
        turns.syncOpen();
        renderApproval();
        paintWindow();
        renderLater();
        renderInterrupted();
        renderAutoWait();
        onBrowserChanged();
        paintLive();
        holdScreen();
        if (resumed) restoreUnsent(ses);
        waitRows.sync();
    }

    /**
     * Words that couldn't be sent (a dictated note refused while its agent updates, ChatHub.addNote): into the chat's
     * message box if its screen is there, else into the box's draft, kept as any draft is (only in memory for an
     * incognito chat). Main thread.
     */
    static void keepUnsent(Sessions.Session ses, String text) {
        ChatActivity a = SCREENS.get(ses.id);
        if (a != null && !a.isFinishing() && a.input != null) {
            String now = a.input.getText().toString();
            a.input.setText(now.trim().isEmpty() ? text : now + "\n" + text);
            a.input.setSelection(a.input.length());
            return;
        }
        String kept = KEPT.get(ses.id);
        KEPT.put(ses.id, kept == null || kept.trim().isEmpty() ? text : kept + "\n" + text);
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
        if (ses.running && !RunControl.pausedForBrowser()) on = false; // (the window has its page then)
        // (nor over the answer of a turn that searched: its line has the pages, and this one full screen if it is still there)
        if (on && !ses.running && WebUi.last(ses) && pageListed() && !browserNeedsUser()) on = false;
        browser.setVisibility(on ? View.VISIBLE : View.GONE);
        browser.setShown(on && resumed);
        if (on) browser.refresh();
        if (webPanel != null) webPanel.refresh(); // (a page that is still in it can be seen there)
    }

    /** The user has something to do on the page (a sign-in, a captcha, a message of the page), or was asked about it. */
    private boolean browserNeedsUser() {
        String key = Browser.key(ses.id);
        org.json.JSONArray marks = Browser.marks(key);
        if (RunControl.pausedForBrowser() || Browser.dialog(key) != null || marks != null && marks.length() > 0 || BuddyCore.cardWaiting(ses.id)) return true;
        for (int i = ses.messages.size() - 1, from = WebUi.lastRun(ses); i >= from; i--) {
            Sessions.Msg m = ses.messages.get(i);
            if (m.work == null || !m.work.tool.startsWith("browser_")) continue;
            if (!m.work.isWeb()) return true; // (it tapped or typed there last: a form filled in, a cart to look at)
            // (back to the last one that says how the page is: a picture of it says nothing)
            Boolean waits = WebFound.waitsOnPage(m.work.detail("out"));
            if (waits != null) return waits;
        }
        return false;
    }

    /** The last run's line has the page this chat's tab is on. One the agent came to by a tap isn't there: only the card shows it. */
    private boolean pageListed() {
        String[] page = Browser.page(Browser.key(ses.id));
        if (page == null) return true;
        String key = WebFound.key(page[0]);
        for (int i = ses.messages.size() - 1, from = WebUi.lastRun(ses); i >= from; i--) {
            Sessions.Msg m = ses.messages.get(i);
            if (m.work != null && m.work.isWeb() && !m.work.isSearch() && key.equals(WebFound.key(m.work.pageUrl()))) return true;
        }
        return false;
    }

    private final Runnable waitingChanged = this::renderApproval;
    private String shownApproval;
    private Cards.Card shownCard;

    /** A timeout or another answer may have advanced the queue before the next redraw. */
    private boolean stillWaiting() {
        Cards cards = BuddyCore.get().cards();
        return shownCard != null && shownCard == cards.currentCard() && cardHere(cards);
    }

    /**
     * Is the waiting card for this chat screen? Without the bubble, a card that belongs to no chat (pairing, a setting
     * from the web page, a paired computer) has nowhere else to show, so any open chat shows it.
     */
    private boolean cardHere(Cards cards) {
        if (cards.pendingChat() == ses) return true;
        return cards instanceof InlineCards && cards.currentCard() != null && cards.pendingChat() == null;
    }

    /** This chat's reply waiting in the user's list (a notification rule's run), or null. */
    private Waiting.Item waiting() {
        for (Waiting.Item it : Waiting.all(this)) if (it.chat.equals(ses.id)) return it;
        return null;
    }

    private void renderApproval() {
        Cards cards = BuddyCore.get().cards();
        String ask = cardHere(cards) ? cards.pendingConfirmText() : null;
        // a step that waits for the user's tap shows once no card of this chat waits for their answer
        Cards.Card step = ask == null ? cards.handOff(ses) : null;
        if (step != null) ask = step.text;
        java.util.List<String> options = ask == null || step != null ? null : cards.pendingOptions();
        long[] countdown = ask == null || step != null ? new long[]{0, 0} : cards.countdown();
        Waiting.Item waiting = ask == null ? waiting() : null; // no card now: its reply may wait in the list
        // A countdown hides itself when stopped. Replacing the whole card then would close the Change editor.
        String key = ask != null ? ask
                : waiting != null ? "\u0002" + waiting.at + Waiting.state(waiting) : null;
        Cards.Card current = step != null ? step : ask == null ? null : cards.currentCard();
        if (current == shownCard && java.util.Objects.equals(key, shownApproval)) return;
        shownCard = current;
        shownApproval = key;
        approval.removeAllViews();
        page.text = null;
        page.card.scrollTo(0, 0); // (another card starts at its top)
        if (waiting != null) approval.addView(WaitingActivity.card(this, waiting, true), full());
        if (ask == null) return;
        LinearLayout card = column(this);
        card.setPaddingRelative(dp(this, 16), dp(this, 16), dp(this, 16), dp(this, 16));
        card.setBackground(outlined(this, CARD, 24, Theme.withAlpha(ACCENT, 0x73), 1));
        LinearLayout hr = row(this);
        hr.addView(icon(this, step != null ? R.drawable.ms_open_in_new : R.drawable.ms_shield_person, ACCENT_TEXT, 20));
        TextView lab = title(this, step != null ? cards.label(step, getString(R.string.chat_card_step_title))
                : cards.label(getString(options != null ? R.string.chat_card_question_title : R.string.chat_card_ok_title)), 17);
        lab.setAccessibilityHeading(true);
        lab.setPaddingRelative(dp(this, 10), 0, 0, 0);
        hr.addView(lab, weight1());
        card.addView(hr, full());
        TextView well = text(this, ask, 15, TEXT);
        well.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 12));
        // long texts scroll inside the card, so its buttons and the message box stay on the screen (see ChatPage)
        ChatPage.CardText ws = page.text = new ChatPage.CardText(this);
        ws.setScrollbarFadingEnabled(false); // (that there is more to read before the OK)
        ws.setBackground(rounded(this, BG, 14));
        ws.addView(well);
        LinearLayout.LayoutParams wp = full();
        wp.topMargin = dp(this, 12);
        wp.bottomMargin = dp(this, 14);
        card.addView(ws, wp);
        if (step != null) {
            renderStep(card, step);
            approval.addView(card, full());
            return;
        }
        if (options != null) {
            renderQuestion(card, options);
            approval.addView(card, full());
            return;
        }
        if (countdown[0] > 0) card.addView(countdownView(countdown), full());
        LinearLayout btns = column(this);
        LinearLayout two = new FitRow(this, dp(this, 8)); // (stacked when the buttons don't fit: issue #69)
        Button deny = dangerButton(this, getString(R.string.chat_deny));
        Button ok = uncovered(button(this, getString(R.string.chat_approve), true));
        two.addView(deny, new LinearLayout.LayoutParams(0, dp(this, 50), 1));
        LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(0, dp(this, 50), 1.6f);
        op.setMarginStart(dp(this, 10));
        two.addView(ok, op);
        btns.addView(two, full());
        Button change = button(this, getString(R.string.chat_change), false);
        change.setBackgroundResource(ripple(this, false));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 44));
        cp.topMargin = dp(this, 6);
        btns.addView(change, cp);
        card.addView(btns, full());
        deny.setOnClickListener(v -> answer(false));
        ok.setOnClickListener(v -> answer(true));
        change.setOnClickListener(v -> askChange(card, btns));
        approval.addView(card, full());
    }

    /** A step Android starts only from the user's tap (Cards.Card.handOff): Cancel, and Continue, which opens its screen. */
    private void renderStep(LinearLayout card, Cards.Card step) {
        LinearLayout btns = new FitRow(this, dp(this, 8)); // (stacked when the buttons don't fit: issue #69)
        btns.setGravity(Gravity.CENTER_VERTICAL);
        Button cancel = button(this, getString(R.string.tools_handoff_cancel), false);
        Button go = uncovered(button(this, getString(R.string.tools_handoff_continue), true));
        btns.addView(cancel, new LinearLayout.LayoutParams(0, dp(this, 50), 1));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(0, dp(this, 50), 1);
        gp.setMarginStart(dp(this, 10));
        btns.addView(go, gp);
        card.addView(btns, full());
        cancel.setOnClickListener(v -> {
            BuddyCore.get().cards().cancelHandOff(step);
            renderApproval();
        });
        go.setOnClickListener(v -> {
            go.setEnabled(false); // (the card goes once its screen is open: one tap is enough)
            startActivity(step.handOff);
        });
    }

    /** A question from the ask tool: a button per answer, then Skip and "Type my own answer". */
    private void renderQuestion(LinearLayout card, java.util.List<String> options) {
        LinearLayout opts = column(this);
        for (String o : options) {
            Button b = uncovered(button(this, o, false));
            b.setSingleLine(false);
            b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            b.setBackground(outlined(this, CARD2, 14, Theme.withAlpha(ACCENT, 0x40), 1));
            b.setOnClickListener(v -> {
                Cards cards = BuddyCore.get().cards();
                if (stillWaiting()) cards.pickFromApp(o);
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
        btns.addView(skip, new LinearLayout.LayoutParams(0, dp(this, 50), 1));
        LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(0, dp(this, 50), 2);
        op.setMarginStart(dp(this, 10));
        btns.addView(own, op);
        LinearLayout.LayoutParams rp = full();
        rp.topMargin = dp(this, 4);
        card.addView(btns, rp);
        if (shownCard != null && shownCard.noSkip) skip.setVisibility(View.GONE); // (its options say it already)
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
        if (!stillWaiting()) return;
        BuddyCore.get().cards().stopCountdown(); // keep the editor open when the timer disappears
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
        what.setBackground(rounded(this, BG, 14));
        card.addView(what, full());
        LinearLayout row = new FitRow(this, dp(this, 8)); // (stacked when they don't fit: issue #69)
        row.setGravity(Gravity.CENTER_VERTICAL);
        Button back = button(this, getString(R.string.chat_back), false);
        Button send = button(this, getString(answering ? R.string.chat_send_answer : R.string.chat_send_change), true);
        row.addView(back, new LinearLayout.LayoutParams(0, dp(this, 50), 1));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(this, 50), 1);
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
            Cards cards = BuddyCore.get().cards();
            if (stillWaiting()) cards.changeFromApp(text);
            renderApproval();
        });
        what.requestFocus();
        what.postDelayed(() -> getSystemService(android.view.inputmethod.InputMethodManager.class)
                .showSoftInput(what, 0), 150);
    }

    /** A notification rule's countdown on the card, as in the bubble: it approves itself at the end; Wait for me stops it. */
    private View countdownView(long[] cd) {
        CountdownRow box = new CountdownRow(this, () -> {
            Cards cards = BuddyCore.get().cards();
            if (stillWaiting()) cards.stopCountdown();
        });
        box.setPaddingRelative(0, 0, 0, dp(this, 12));
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                long[] now = BuddyCore.get().cards().countdown();
                long left = now[0] - android.os.SystemClock.elapsedRealtime();
                if (now[0] == 0 || left <= 0) {
                    box.setVisibility(View.GONE);
                    return;
                }
                box.show(left, now[1]);
                if (box.isAttachedToWindow()) box.postDelayed(this, 50);
            }
        };
        tick.run(); // draws it now; the loop starts once it's on screen
        box.post(tick);
        return box;
    }

    private void answer(boolean approved) {
        Cards cards = BuddyCore.get().cards();
        if (stillWaiting()) cards.answerFromApp(approved);
        renderApproval();
    }

    /**
     * A message; in a chat with a team, the user's with who it went to over it, and what the leader or a member said
     * in a frame of its colour, under its name, with the message it answers.
     */
    private void show(Sessions.Msg m) {
        boolean framed = TeamUi.framed(m);
        // a member's plain answer may join a round (see fold); anything else ends the round
        boolean foldable = framed && m.kind == Kind.BUDDY && !m.from.isEmpty() && !m.direct && m.files.isEmpty()
                && m.linux.isEmpty() && ses.member.isEmpty();
        if (!foldable) round = null;
        if (m.kind == Kind.USER || m.turn) turns.endTurn();
        if (framed) turns.gap();
        if (m.kind == Kind.USER && !m.to.isEmpty()) messages.addView(TeamUi.toLine(this, m.to), overMessage(this));
        int before = messages.getChildCount();
        showPlain(m);
        waitRows.under(messages, ses, m);
        if (!framed || messages.getChildCount() <= before) return;
        java.util.List<View> made = new java.util.ArrayList<>();
        for (int i = before; i < messages.getChildCount(); i++) made.add(messages.getChildAt(i));
        LinearLayout f = TeamUi.frameFor(this, m);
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
        if (found != null && rd.msgs.contains(found)) roundsOpen.add(rd.msgs.get(0)); // (Search's message: in sight)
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

    private View userBubble(String text) {
        View bubble = Ui.userBubble(this, text, maxBubble, null, ChatActivity::links);
        trackBubble(bubble);
        return bubble;
    }

    // Ui.userBubble gives the quote and its body different insets. Keep those without duplicating its dimensions.
    private void trackBubble(View v) {
        if (v instanceof TextView) {
            TextView text = (TextView) v;
            bubbleInsets.put(text, maxBubble - text.getMaxWidth());
        } else if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) trackBubble(group.getChildAt(i));
        }
    }

    private void resizeBubbles(int width) {
        if (width == maxBubble) return;
        maxBubble = width;
        bubbleInsets.forEach((text, inset) -> text.setMaxWidth(Math.max(1, width - inset)));
    }

    private void showPlain(Sessions.Msg m) {
        if (m.scheduled) messages.addView(scheduledTag(this), overMessage(this)); // sent by Buddy at the chat's scheduled time
        if (m.kind == Kind.USER && (!m.files.isEmpty() || !m.linux.isEmpty())) {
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
                View lv = linuxFileChip(this, path, this::openFiles);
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
                col.addView(editedMark(this), ep);
            }
            LinearLayout.LayoutParams p = full();
            p.topMargin = dp(this, 12);
            messages.addView(col, p);
            return;
        }
        int from = messages.getChildCount();
        if (!m.text.isEmpty() || m.files.isEmpty()) show(m.kind, m.text, m);
        // (its words between steps fold with them, if short: not a team's framed ones)
        if (m.kind == Kind.BUDDY && m.fromName.isEmpty() && messages.getChildCount() == from + 1)
            turns.turn(m).said(m, messages.getChildAt(from));
        if (m.kind == Kind.BUDDY) { // pictures the reply names (see ChatHub.pictures), under it
            for (String id : m.files) {
                LinearLayout.LayoutParams fp = wrap();
                fp.setMarginStart(dp(this, 4));
                fp.topMargin = dp(this, 6);
                messages.addView(attachmentView(id, true), fp);
            }
            if (Edition.PLAY && m.text.isEmpty() && !m.files.isEmpty()) { // (only words have the row that holds Report)
                LinearLayout acts = row(this);
                Edition.replyActions(this, ses, m, "", acts);
                messages.addView(acts, wrap());
            }
        }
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
        if (!roomy()) { // what the message box has no room for in a chat with a team
            LinearLayout g = rowGroup(this, BG, 50);
            if (CodexLive.available(this, ses)) g.addView(lead(linkRow(this, getString(R.string.live_option), null, null, v -> {
                d[0].dismiss();
                startLive();
            }), icon(this, R.drawable.ms_graphic_eq, MUTED, 22)), full());
            if (Prefs.voiceLangs(this).split(",").length > 1) g.addView(lead(linkRow(this, getString(R.string.chat_mic_language), null,
                    Voice.languageName(Prefs.voiceLang(this)), v -> {
                        d[0].dismiss();
                        languageSheet();
                    }), icon(this, R.drawable.ms_mic_fill, MUTED, 22)), full());
            LinearLayout.LayoutParams gp = full();
            gp.topMargin = dp(this, 10);
            if (g.getChildCount() > 0) c.addView(g, gp);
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
            takeOff(f, () -> { // (the file stays in the chat's Linux folder; only this message leaves it out)
                pendingLinux.remove(path);
                renderTray();
            });
            LinearLayout.LayoutParams p = wrap();
            p.setMarginEnd(dp(this, 8));
            tray.addView(f, p);
        }
        for (final String id : new java.util.ArrayList<>(pending)) {
            FrameLayout f = new FrameLayout(this);
            f.addView(attachmentView(id, false));
            takeOff(f, () -> {
                pending.remove(id);
                renderTray();
            });
            LinearLayout.LayoutParams p = wrap();
            p.setMarginEnd(dp(this, 8));
            tray.addView(f, p);
        }
        paintSend();
    }

    /** The ✕ in the corner of what is attached: a 22 dp circle, 40 dp for the finger. */
    private void takeOff(FrameLayout f, Runnable gone) {
        ImageButton x = new ImageButton(this);
        x.setImageResource(R.drawable.ms_close);
        x.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
        x.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int near = dp(this, 4), far = dp(this, 14), in = dp(this, 3);
        boolean rtl = rtl(this);
        x.setBackground(new android.graphics.drawable.InsetDrawable(oval(0xB3000000), rtl ? near : far, near, rtl ? far : near, far));
        x.setPaddingRelative(far + in, near + in, near + in, far + in);
        x.setContentDescription(getString(R.string.chat_attachment_remove));
        x.setOnClickListener(v -> gone.run());
        f.addView(x, new FrameLayout.LayoutParams(dp(this, 40), dp(this, 40), Gravity.TOP | Gravity.END));
    }

    /** A photo thumbnail (rounded) or a file chip; tapping opens it in another app. */
    private View attachmentView(final String id, boolean inThread) {
        return inThread ? Attachments.view(this, id, true, 180, 240, 18, () -> openAttachment(id))
                : Attachments.view(this, id, false, 64, 64, 14, () -> openAttachment(id));
    }

    /**
     * A link in a reply to a file the agent made (Codex writes sandbox:/mnt/data/…, outside the folders Files shows):
     * the newest attachment of this chat with that file's name, opened as a tap on it would. False: none.
     */
    boolean openFileNamed(String path) {
        return Attachments.openNamed(this, ses, path);
    }

    /** A picture opens in Buddy's own viewer (PictureActivity); another file in the app the user picks for it. */
    private void openAttachment(String id) {
        Attachments.open(this, id);
    }

    /** m: the message drawn, for its long press and marks (null: none, e.g. a line added live). */
    private void show(Kind kind, final String text, final Sessions.Msg m) {
        if (kind == Kind.STEP) {
            if (m != null) turns.turn(m).step(m);
            return;
        }
        turns.gap();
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
                    col.addView(editedMark(this), wrap());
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
                // under it: copy all of it, read it aloud, quote it, fork the chat from here (Ui.replyActions)
                LinearLayout whole = column(this);
                whole.addView(v, full());
                final Sessions.Msg reply = m;
                swipeToQuote(v, text);
                LinearLayout acts = Ui.replyActions(this, text,
                        () -> Toast.makeText(this, R.string.chat_copied, Toast.LENGTH_SHORT).show(), () -> quote(text),
                        reply != null && ses.parent.isEmpty() ? () -> fork(reply) : null);
                Edition.replyActions(this, ses, reply, text, acts);
                LinearLayout.LayoutParams ap = wrap();
                ap.topMargin = -dp(this, 8); // (the icons' 44dp reach up under the text: a reply isn't taller for them)
                whole.addView(acts, ap);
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

    /** A long press on the user's own message: Copy, Quote, Edit, Fork from here (issue #44). */
    private void messageMenuOnLongPress(View v, final Sessions.Msg m) {
        v.setOnLongClickListener(x -> {
            LinearLayout c = column(this);
            final Dialog[] d = new Dialog[1];
            java.util.List<Object[]> items = messageItems(this, hub, ses, m, input,
                    () -> Toast.makeText(this, R.string.chat_copied, Toast.LENGTH_SHORT).show(), () -> quote(m.text),
                    () -> editMessage(m, v), () -> fork(m));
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

    /**
     * What a long press on the user's message offers, {icon, label, action}: this screen shows them in a sheet, the
     * bubble in a row under the message. Copy and Quote when it has words, Edit and Fork on the chat's own message
     * (left out when null), and first Take back while the agent hasn't had it yet: its words go back into the
     * message box, box (null: it is another chat's now, so no Take back); and Send now, which stops the agent's run for it (ChatHub.sendNow). copied: after the copy, to say so.
     */
    static java.util.List<Object[]> messageItems(android.content.Context c, ChatHub hub, Sessions.Session ses,
            Sessions.Msg m, EditText box, Runnable copied, Runnable quote, Runnable edit, Runnable fork) {
        java.util.List<Object[]> items = new java.util.ArrayList<>();
        if (!m.text.isEmpty()) { // (files only: nothing to copy or quote)
            items.add(new Object[]{R.drawable.ms_content_copy, R.string.chat_copy, (Runnable) () -> {
                c.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Buddy", m.text));
                copied.run();
            }});
            if (quote != null) items.add(new Object[]{R.drawable.ms_format_quote, R.string.chat_quote, quote});
        }
        boolean own = ses.parent.isEmpty() && ses.messages.contains(m);
        if (own && edit != null && !Team.working(hub, ses) && m.editable()) items.add(new Object[]{R.drawable.ms_edit, R.string.chat_edit, edit});
        if (own && fork != null) items.add(new Object[]{R.drawable.ms_call_split, R.string.chat_fork, fork});
        // a message added while the agent works, not yet passed on: back into the message box; or at once, for an agent
        // that would get it late (both also stand under the message: WaitRows)
        if (own && box != null && hub.notePending(ses, m)) items.add(0, new Object[]{R.drawable.ms_undo, R.string.chat_take_back,
                (Runnable) () -> takeBack(c, hub, ses, m, box)});
        if (own && hub.canSendNow(ses, m)) items.add(1, new Object[]{R.drawable.ms_arrow_upward, R.string.chat_send_now,
                (Runnable) () -> sendNow(c, hub, ses, m)});
        return items;
    }

    /** Take back: the waiting message goes back into the message box, after what's typed there. */
    static void takeBack(android.content.Context c, ChatHub hub, Sessions.Session ses, Sessions.Msg m, EditText box) {
        if (!hub.takeBack(ses, m)) {
            Toast.makeText(c, c.getString(R.string.chat_take_back_late, ses.brainName()), Toast.LENGTH_SHORT).show();
            return;
        }
        // (the chat draws itself again on the removal: see onChatsChanged)
        String typed = box.getText().toString();
        box.setText(typed.trim().isEmpty() ? m.text : typed + "\n" + m.text);
        box.setSelection(box.getText().length());
    }

    /** Send now: the agent's run is stopped for the message, which it gets at once. */
    static void sendNow(android.content.Context c, ChatHub hub, Sessions.Session ses, Sessions.Msg m) {
        if (!hub.sendNow(ses, m)) Toast.makeText(c, c.getString(R.string.chat_take_back_late, ses.brainName()), Toast.LENGTH_SHORT).show();
    }

    /** Quote: the text goes into the message box as a Markdown quote, before what's typed there. */
    private void quote(String text) {
        String q = quoteOf(text); // (a message that quoted another: what it said itself)
        if (q == null) return;
        quoting.set(q);
        input.requestFocus();
        input.setSelection(input.getText().length());
        getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(input, 0);
    }

    private Ui.Quoting quoting;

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
        copyOnLongPress(v, () -> text);
    }

    private void copyOnLongPress(View v, java.util.function.Supplier<String> text) {
        v.setOnLongClickListener(x -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Buddy", text.get()));
            Toast.makeText(this, R.string.chat_copied, Toast.LENGTH_SHORT).show();
            return true;
        });
    }

    private void scrollToEnd() {
        following = true; // (the layout listener keeps it there as what was just added gets its height)
        // a jump: during fullScroll's animation a new message read the chat as scrolled up and didn't follow
        scroll.post(() -> scroll.scrollTo(0, scroll.getChildCount() > 0 ? scroll.getChildAt(0).getHeight() : 0));
    }

    // ------------------------------------------------------------------ a turn: the agent's steps and words

    /** The agent's steps and words since each of the user's messages, as they come and once folded (see Turns). */
    private final WaitRows waitRows = new WaitRows(this, () -> input);
    private final Turns turns = new Turns(this, new Turns.Host() {
        @Override
        public LinearLayout messages() {
            return messages;
        }

        @Override
        public Sessions.Session ses() {
            return ses;
        }

        @Override
        public WorkUi.Host rows() {
            return rowHost;
        }

        @Override
        public Sessions.Msg found() {
            return found;
        }

        @Override
        public void longPress(View v, java.util.function.Supplier<String> text) {
            copyOnLongPress(v, text);
        }

        @Override
        public void copied() {
            Toast.makeText(ChatActivity.this, R.string.chat_copied, Toast.LENGTH_SHORT).show();
        }

        @Override
        public void oldSteps() {
            FullFeatures full = Edition.full();
            if (full != null) full.openSteps(ChatActivity.this, ses.id);
        }

        @Override
        public boolean web() {
            return true;
        }

        @Override
        public void openWeb(Sessions.Msg first) {
            ChatActivity.this.openWeb(first, false);
        }
    });

    // ------------------------------------------------------------------ what a turn searched and read on the web

    /** All of it, over the messages: of the turn that begins at first, or (run) of the whole run. */
    private void openWeb(Sessions.Msg first, boolean run) {
        closeWeb(false);
        if (first == null) return;
        getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
        webPanel = new WebPanel(this, ses, first, run, new WebPanel.Host() {
            @Override
            public WorkUi.Host rows() {
                return rowHost;
            }

            @Override
            public void close() {
                closeWeb(true);
            }

            @Override
            public void copied() {
                Toast.makeText(ChatActivity.this, R.string.chat_copied, Toast.LENGTH_SHORT).show();
            }

            @Override
            public void command() {
                commandSheet();
            }
        });
        if (!webPanel.refresh()) {
            webPanel = null;
            return;
        }
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        p.setMargins(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 4));
        chatArea.addView(webPanel.view, p);
        behindWeb(true);
        window.webOpen(run);
        webPanel.focus();
    }

    /** back: the user closed it, so a screen reader goes on at what opened it. */
    private void closeWeb(boolean back) {
        WebPanel p = webPanel;
        if (p == null) return;
        webPanel = null;
        chatArea.removeView(p.view);
        p.clear();
        behindWeb(false);
        window.webOpen(false);
        if (back && !(p.run && window.focusWeb())) WebUi.focus(turns.webLine(p.first));
    }

    /** The messages behind it aren't read out, and Back closes it rather than the chat. */
    private void behindWeb(boolean on) {
        for (int i = 0; i < chatArea.getChildCount(); i++) {
            View v = chatArea.getChildAt(i);
            if (webPanel == null || v != webPanel.view) v.setImportantForAccessibility(on ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        }
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        if (webBack == null) webBack = (android.window.OnBackInvokedCallback) () -> closeWeb(true);
        android.window.OnBackInvokedCallback cb = (android.window.OnBackInvokedCallback) webBack;
        if (on) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(cb);
    }

    /** On Android 13+, where onBackPressed isn't called (an OnBackInvokedCallback: the class doesn't exist before). */
    private Object webBack;

    @Override
    public void onBackPressed() { // Android 11 and 12
        if (webPanel != null) closeWeb(true);
        else super.onBackPressed();
    }

    // ------------------------------------------------------------------ steps opened under themselves

    /** The message of the run's running step, or null. */
    private Sessions.Msg liveMsg() {
        return !ses.running || ses.open.isEmpty() ? null : msgOf(ses.open.get(ses.open.size() - 1));
    }

    /** The run's running step on the hidden screen or a page, or null (another step may have started beside it since). */
    private Sessions.Msg screenMsg() {
        for (int i = ses.open.size() - 1; ses.running && i >= 0; i--)
            if (WorkUi.Row.livePicture(ses.open.get(i))) return msgOf(ses.open.get(i));
        return null;
    }

    private Sessions.Msg msgOf(Work w) {
        for (int i = ses.messages.size() - 1; i >= 0; i--) if (ses.messages.get(i).work == w) return ses.messages.get(i);
        return null;
    }

    private final WorkUi.Host rowHost = new WorkUi.Host() {
        @Override
        public void full(Sessions.Msg m) {
            if (m.work == null || stepFull != null) return;
            getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
            livePane.detach(); // (the step's panel lets go of it: the whole screen has it now)
            window.look(false, null);
            final WorkUi.Full[] f = new WorkUi.Full[1];
            f[0] = stepFull = new WorkUi.Full(ChatActivity.this, m, livePane, this, () -> {
                if (stepFull == f[0]) stepFull = null;
                liveTick();
            });
        }

        @Override
        public void opened(WorkUi.Row r) {
            liveTick();
        }

        @Override
        public void livePicture(Sessions.Msg m) {
            Work w = m.work;
            if (w == null) return;
            if (w.kind == Work.WEB) { // the page, to use
                startActivity(new android.content.Intent(ChatActivity.this, BrowserActivity.class).putExtra("key", ses.id));
                return;
            }
            if (extras == null || !extras.hasScreen(ses.id)) {
                full(m);
                return;
            }
            extras.openScreen(true); // the app on the chat's hidden screen, bigger, with Show on my screen
        }

        @Override
        public void toggled() {
            following = false; // (the row the user touched stays where it is)
        }

        @Override
        public void liveToggle() {
            liveClosed = !liveClosed;
            liveTick();
        }

        @Override
        public boolean opensLive(Work w) {
            return !WorkUi.Row.livePicture(w);
        }

        @Override
        public boolean liveShown() {
            return !liveClosed;
        }
    };

    /** The run's one live panel (WorkUi.Live): made with the chat, under its running step while it runs. */
    private WorkUi.Live livePanel;
    /** The user closed the live panel (a tap on the running step's row): it stays closed for this run. */
    private boolean liveClosed;
    private long liveRun = -1;

    private WorkUi.Live live() {
        if (livePanel == null) livePanel = new WorkUi.Live(this, () -> {
            Sessions.Msg m = liveMsg();
            if (m != null) rowHost.full(m);
        });
        return livePanel;
    }

    /**
     * What is live: the hidden screen or the page in the running card, and a file or an output under its running step.
     * A finished step opens its own saved details.
     */
    private void liveTick() {
        if (webPanel != null) webPanel.tick();
        if (stepFull != null) return; // (the step on the whole screen has it)
        WorkUi.Live l = live();
        Sessions.Msg m = liveMsg();
        window.look(resumed, screenMsg());
        WorkUi.Row r = m == null || WorkUi.Row.livePicture(m.work) ? null : turns.rowOf(m); // (null too for a search of the web)
        if (r == null) {
            if (l.view.getParent() != null) {
                livePane.detach();
                l.reset();
            }
            if (!ses.running) liveRun = -1;
            return;
        }
        if (ses.runFrom != liveRun) { // a new run: its panel opens again
            liveRun = ses.runFrom;
            liveClosed = false;
        }
        if (l.view.getParent() != r.view) {
            livePane.detach();
            l.reset();
            l.under(r);
        }
        l.view.setVisibility(liveClosed ? View.GONE : View.VISIBLE);
        if (!resumed || liveClosed || l.view.getParent() == null) {
            livePane.close();
            return;
        }
        livePane.into(l.work);
        livePane.lookAt(m.work);
        l.paint(livePane.any);
    }
}
