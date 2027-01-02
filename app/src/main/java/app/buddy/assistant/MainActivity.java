package app.buddy.assistant;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import static app.buddy.assistant.Ui.*;

/** Home screen: the list of chats. */
public class MainActivity extends Screen implements ChatHub.Listener, Account.Listener {
    private ChatHub hub;
    private LinearLayout list;
    /** The archived chats are shown instead of the others (see setArchivedView). */
    private boolean showArchived;
    private FrameLayout navSlot;

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        updateFromNotice(intent);
        askedForChat(intent);
        reopenLeftChat(intent);
    }

    /** Opened from the "update available" notification: what's new, and Update. */
    private void updateFromNotice(Intent intent) {
        Sideload updates = Sideload.get();
        if (updates != null && intent.getBooleanExtra("update", false)) updates.openUpdateSheet(this);
    }

    /**
     * Buddy's icon tapped after leaving a chat for another app: that chat again (#133). This screen is the task's
     * root, so Android closes the chat above it on that tap; its unsent text is kept (ChatActivity's KEPT).
     */
    private void reopenLeftChat(Intent intent) {
        if (intent == null || !Intent.ACTION_MAIN.equals(intent.getAction()) || !intent.hasCategory(Intent.CATEGORY_LAUNCHER)) return;
        String id = Prefs.leftChat(this);
        Prefs.setLeftChat(this, null);
        Sessions.Session ses = id == null ? null : hub.sessions.find(id);
        if (ses == null) return;
        Sessions.Session owner = ses.member.isEmpty() || ses.parent.isEmpty() ? null : hub.sessions.find(ses.parent);
        hub.select(ses);
        if (owner == null) startActivity(new Intent(this, ChatActivity.class).putExtra("id", ses.id));
        else startActivities(new Intent[]{ // a team member's chat: over its team's chat, as it was (Back goes there)
                new Intent(this, ChatActivity.class).putExtra("id", owner.id),
                new Intent(this, ChatActivity.class).putExtra("id", ses.id).putExtra("over_chat", owner.id)});
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        hub = ChatHub.get(this);
        if (!Prefs.onboarded(this)) {
            // already set up: no need for the guide
            SetupState setup = new SetupState(this);
            if (setup.count() >= 3 || setup.canRun()) Prefs.setOnboarded(this, true);
            else startActivity(new Intent(this, OnboardingActivity.class));
        }
        // Needed for the "Buddy is hidden" notification after dragging the bubble away.
        if (state == null) updateFromNotice(getIntent());
        if (state == null && Prefs.onboarded(this)) reopenLeftChat(getIntent()); // (also when Android had closed the app)
        if (getIntent().getBooleanExtra("askMic", false) && !Voice.micAllowed(this)) {
            Voice.askMic(this, 3);
        } else if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);
        LinearLayout column = column(this);
        ScrollView scroll = new ScrollView(this);
        list = column(this);
        list.setPaddingRelative(0, dp(this, 8), 0, dp(this, 16));
        scroll.addView(list);
        column.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        navSlot = new FrameLayout(this);
        column.addView(navSlot, full());
        root.addView(column);

        setContentView(root);
        // New chat from the home screen: same as the button, so the user's choice (#141) applies too
        if (state == null) askedForChat(getIntent());
        else asked = state.getInt("asked");
    }

    /** Opened for a new chat: from the home screen, or New chat in the bottom bar of Sessions or Settings. */
    private void askedForChat(Intent i) {
        if (i.getBooleanExtra("newChat", false)) asked = 1;
        else if (i.getBooleanExtra("pickChat", false)) asked = 2;
    }

    /** A new chat asked for (1) or its list of agents (2), until this screen shows: see onResume. */
    private int asked;

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("asked", asked);
    }

    /** New chat in the bottom bar; pick: a long press on it, for the agents. */
    void newChat(boolean pick) {
        if (pick) newChatSheet(null);
        else newChat();
    }

    /** The chat list is in front: it lists the cards waiting, so the bubble needn't bring them up (issue #73). */
    static volatile boolean shown;

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
        if (asked != 0 && !madeAgain) { // (made again for a new look: the next one opens it)
            boolean pick = asked == 2;
            asked = 0;
            list.post(() -> newChat(pick));
        }
        Prefs.setLeftChat(this, null); // the list is what the user sees now: Buddy's icon opens it next time (#133)
        AssistActivity.syncButtons(this); // (back from Android's settings, maybe with Buddy as the assistant now)
        shown = true;
        leaving = false;
        bubbleFollows();
        hub.addListener(this);
        Waiting.listener = waitingChanged;
        Providers.refresh(this); // fresh model lists before a picker opens (a local server's every time)
        render();
        Account.addListener(this);
        Account.CLAUDE.refreshIfStale(this);
        Account.CODEX.refreshIfStale(this);
        Account.OPENCODE.refreshIfStale(this);
        Account.AGY.refreshIfStale(this);
        Account.GROK.refreshIfStale(this);
        Account.COPILOT.refreshIfStale(this);
        Account.PI.refreshIfStale(this);
        Account.VIBE.refreshIfStale(this);
        Account.HERMES.refreshIfStale(this);
        Account.MUSE.refreshIfStale(this);
    }

    private final Runnable waitingChanged = this::render;

    private static void bubbleFollows() {
        ScreenLayer screen = BuddyCore.get().screen();
        if (screen != null) screen.uiSettingsChanged();
    }

    @Override
    public void onAccountChanged() {
        if (!isFinishing() && !isDestroyed()) render();
    }

    @Override
    protected void onPause() {
        shown = false;
        hold.up(); // (a touch may end elsewhere now)
        bubbleFollows();
        hub.removeListener(this);
        if (Waiting.listener == waitingChanged) Waiting.listener = null;
        Account.removeListener(this);
        super.onPause();
    }

    @Override
    public void onChatsChanged() {
        if (leaving || renderQueued) return; // (opening a chat: the list isn't seen again before onResume draws it)
        renderQueued = true;
        // a run changes the chats many times a second: the list is drawn at most every 300 ms
        list.postDelayed(renderLater, Math.max(0, lastRender + 300 - android.os.SystemClock.uptimeMillis()));
    }

    /** A chat being opened: no drawing of the list until it shows again. */
    private boolean leaving;
    private boolean renderQueued;
    private long lastRender;
    private final Runnable renderLater = () -> {
        renderQueued = false;
        if (!leaving && !isFinishing()) render();
    };
    /** No drawing of the list and the bottom bar under a finger: the row or button it is on would be replaced, and the tap lost. */
    private final TouchHold hold = new TouchHold(r -> list.post(r), () -> {
        if (!leaving && !isFinishing()) render();
    });

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        int a = e.getActionMasked();
        if (a == android.view.MotionEvent.ACTION_DOWN) hold.down();
        try {
            return super.dispatchTouchEvent(e);
        } finally {
            if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) hold.up();
        }
    }

    /** Each chat's row as last drawn, with what it showed: drawn again only when that changes. */
    private final java.util.Map<String, Object[]> rowCache = new java.util.HashMap<>();
    private final java.util.Set<String> rowsUsed = new java.util.HashSet<>();

    @Override
    public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
    }

    /**
     * Back from the archived chats to all of them, on Android 13+ where onBackPressed isn't called (an
     * OnBackInvokedCallback, made only there: the class doesn't exist before).
     */
    private Object archivedBack;

    private void setArchivedView(boolean on) {
        if (showArchived == on) return;
        archivedMode(on);
        render();
    }

    /** As setArchivedView, without drawing again (render itself may call it). */
    private void archivedMode(boolean on) {
        showArchived = on;
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        if (archivedBack == null) archivedBack = (android.window.OnBackInvokedCallback) () -> setArchivedView(false);
        android.window.OnBackInvokedCallback cb = (android.window.OnBackInvokedCallback) archivedBack;
        if (on) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(cb);
    }

    @Override
    public void onBackPressed() { // Android 11 and 12
        if (showArchived) setArchivedView(false);
        else super.onBackPressed();
    }

    private void render() {
        if (hold.holds()) return;
        rowsUsed.clear();
        try {
            draw();
        } finally {
            // (the rows of chats this drawing didn't show go, an empty list's too: a deleted chat was held by its row)
            rowCache.keySet().retainAll(rowsUsed);
        }
    }

    private void draw() {
        lastRender = android.os.SystemClock.uptimeMillis();
        list.removeCallbacks(renderLater);
        renderQueued = false;
        list.removeAllViews();
        navSlot.removeAllViews();
        navSlot.addView(bottomNav(this, NAV_CHATS, hub.runningCount()));

        // what waits for the user and what works: the header counts them, the groups below list them
        Cards bubble = BuddyCore.get().cards();
        List<String[]> cards = bubble == null ? new ArrayList<>() : bubble.openCards();
        List<Waiting.Item> waiting = Waiting.all(this);
        ChatLists lists = new ChatLists(hub.sessions, bubble);
        List<Sessions.Session> working = lists.working, pinned = lists.pinned, recent = lists.recent;
        for (String[] c : cards) working.removeIf(ses -> ses.id.equals(c[0])); // (its card's own row is there already)

        // header
        SetupState setup = new SetupState(this);
        boolean ready = setup.canRun();
        LinearLayout top = row(this);
        top.setPaddingRelative(dp(this, 20), dp(this, 8), dp(this, 12), 0);
        top.addView(faceTile(this, 44));
        LinearLayout name = column(this);
        name.setPaddingRelative(dp(this, 12), 0, dp(this, 4), 0);
        TextView big = title(this, getString(showArchived ? R.string.main_archived_title : R.string.ui_nav_chats), 26);
        big.setMaxLines(1);
        big.setLetterSpacing(-0.02f);
        big.setAccessibilityHeading(true);
        // (a long translation beside the two buttons shrinks; the shrinking needs a height of its own)
        int high = big.getLineHeight() + dp(this, 2);
        big.setEllipsize(null);
        big.setAutoSizeTextTypeUniformWithConfiguration(dp(this, 15), Math.max(dp(this, 16), Math.round(big.getTextSize())), 1,
                android.util.TypedValue.COMPLEX_UNIT_PX);
        name.addView(big, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, high));
        LinearLayout status = row(this);
        int needs = cards.size() + waiting.size();
        status.addView(dot(this, ready && needs == 0 ? OK : ACCENT, 7));
        TextView st = single(text(this, !ready ? getString(R.string.main_status_setup, setup.count(), setup.total)
                : statusLine(needs, working.size()), 13, TEXT2));
        st.setPaddingRelative(dp(this, 6), 0, 0, 0);
        status.addView(st);
        name.addView(status);
        top.addView(name, weight1());
        // archived chats: a view of their own, one tap from the top (it was a section at the very end of the list)
        final List<Sessions.Session> archived = new ArrayList<>(); // (a helper's chat is listed by its parent's)
        for (Sessions.Session ses : hub.sessions.all)
            if (ses.parent.isEmpty() && ses.archived && !ses.running && !ses.messages.isEmpty()) archived.add(ses);
        java.util.Collections.sort(archived, (a, b) -> Long.compare(b.updated, a.updated));
        int archivedCount = archived.size();
        if (archivedCount == 0 && showArchived) archivedMode(false); // the last one was taken out of the archive
        if (archivedCount > 0 || showArchived) {
            android.widget.ImageButton arch = iconButton(this, showArchived ? R.drawable.ms_arrow_back : R.drawable.ms_archive,
                    getString(showArchived ? R.string.main_archived_back : R.string.main_archived_open));
            arch.setOnClickListener(v -> setArchivedView(!showArchived));
            top.addView(arch, new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        }
        android.widget.ImageButton search = iconButton(this, R.drawable.ms_search, getString(R.string.search_title));
        search.setOnClickListener(v -> go(SearchActivity.class));
        top.addView(search, new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        list.addView(top, full());
        if (showArchived) { // only the archived chats, newest first
            LinearLayout.LayoutParams ap = inset(this);
            ap.topMargin = dp(this, 16);
            if (!archived.isEmpty()) list.addView(chatGroup(archived), ap);
            return;
        }

        if (!ready || setup.next() >= 0 && setup.next() < 3) {
            LinearLayout warn = row(this);
            warn.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 12), dp(this, 14));
            warn.setBackground(rounded(this, ACCENT_SOFT, 20));
            warn.addView(icon(this, R.drawable.ms_build_circle, ACCENT_TEXT, 24));
            LinearLayout wt = column(this);
            wt.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
            wt.addView(title(this, getString(R.string.main_setup_title), 15));
            int n = setup.next();
            // with every step done, what is missing is the connection of phone control's service
            wt.addView(text(this, n >= 0 ? getString(R.string.main_setup_next, SetupState.step(n))
                    : SetupState.accessText(this, FullFeatures.ACCESS_HEADER), 13, MUTED));
            warn.addView(wt, weight1());
            warn.addView(chevron(this));
            FullFeatures full = Edition.full();
            warn.setOnClickListener(v -> {
                if (n < 0 && full != null) full.openAccessibility(this, null); // the switch itself, not Buddy's settings
                else go(SetupActivity.class);
            });
            LinearLayout.LayoutParams wp = full();
            wp.leftMargin = wp.rightMargin = dp(this, 16);
            wp.topMargin = dp(this, 12);
            wp.bottomMargin = 0;
            list.addView(warn, wp);
        }

        if (!waiting.isEmpty()) { // replies the rules wrote that wait for the user's OK
            List<String> names = new ArrayList<>();
            for (Waiting.Item it : waiting) if (!names.contains(it.who)) names.add(it.who);
            LinearLayout wb = row(this);
            wb.setGravity(Gravity.CENTER_VERTICAL);
            wb.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 12), dp(this, 14));
            wb.setBackground(rounded(this, ACCENT_SOFT, 20));
            wb.addView(icon(this, R.drawable.ms_chat_bubble, ACCENT_TEXT, 24));
            LinearLayout wt = column(this);
            wt.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
            wt.addView(title(this, getString(R.string.waiting_title) + " · " + waiting.size(), 15));
            wt.addView(text(this, getString(R.string.waiting_banner_text, android.text.TextUtils.join(", ", names)), 13, MUTED));
            wb.addView(wt, weight1());
            wb.addView(chevron(this));
            wb.setOnClickListener(v -> go(WaitingActivity.class));
            LinearLayout.LayoutParams wp = full();
            wp.leftMargin = wp.rightMargin = dp(this, 16);
            wp.topMargin = dp(this, 12);
            wp.bottomMargin = 0;
            list.addView(wb, wp);
        }

        // approvals and questions waiting for the user, a card each: Review opens the chat with that one in front
        if (!cards.isEmpty()) {
            list.addView(sectionLabel(this, getString(R.string.main_section_needs_you)));
            for (int i = 0; i < cards.size(); i++) {
                LinearLayout.LayoutParams cp = inset(this);
                if (i > 0) cp.topMargin = dp(this, 8);
                list.addView(waitingCard(cards.get(i), bubble), cp);
            }
        }
        if (!working.isEmpty()) {
            list.addView(sectionLabel(this, getString(R.string.main_section_working)));
            list.addView(chatGroup(working), inset(this));
        }
        if (!pinned.isEmpty()) {
            list.addView(sectionLabel(this, getString(R.string.main_section_pinned)));
            list.addView(chatGroup(pinned), inset(this));
        }
        boolean none = recent.isEmpty();
        List<ChatGroups.Group> groups = Prefs.chatGroups(this);
        for (ChatGroups.Group g : groups) {
            List<Sessions.Session> in = new ArrayList<>();
            for (Sessions.Session ses : recent) if (ses.group.equals(g.id)) in.add(ses);
            recent.removeAll(in);
            list.addView(groupHead(g, in), full());
            if (!g.folded && !in.isEmpty()) list.addView(chatGroup(in), inset(this));
        }
        if (!recent.isEmpty()) {
            // (alone on the page they need no heading)
            boolean alone = cards.isEmpty() && working.isEmpty() && pinned.isEmpty() && groups.isEmpty();
            if (!alone) list.addView(sectionLabel(this, getString(R.string.main_section_recent)));
            LinearLayout.LayoutParams rp = inset(this);
            if (alone) rp.topMargin = dp(this, 16);
            list.addView(chatGroup(recent), rp);
        }
        if (!archived.isEmpty()) { // one row at the end that opens them (as the archive button at the top does)
            LinearLayout g = rowGroup(this, CARD, 16);
            g.addView(linkRow(this, getString(R.string.main_archived_title), null,
                    java.text.NumberFormat.getIntegerInstance(locale(this)).format(archivedCount), v -> setArchivedView(true)));
            LinearLayout.LayoutParams ap = inset(this);
            ap.topMargin = dp(this, 12);
            list.addView(g, ap);
        }
        if (cards.isEmpty() && working.isEmpty() && pinned.isEmpty() && none && archived.isEmpty()) firstSteps();
    }

    /** A group's heading: a tap folds its chats (in: the ones listed here) open or shut; its settings, and a new chat in it. */
    private View groupHead(ChatGroups.Group g, List<Sessions.Session> in) {
        LinearLayout r = row(this);
        r.setPaddingRelative(dp(this, 20), dp(this, 8), dp(this, 10), 0);
        LinearLayout fold = folds(row(this), !g.folded);
        fold.setGravity(Gravity.CENTER_VERTICAL);
        fold.setMinimumHeight(dp(this, 44));
        fold.setBackgroundResource(ripple(this, false));
        fold.setAccessibilityHeading(true);
        TextView t = single(sectionLabel(this, in.isEmpty() ? g.name : g.name + " · " + in.size()));
        t.setPaddingRelative(0, 0, dp(this, 4), 0);
        fold.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        boolean unread = false;
        for (Sessions.Session s : in) unread |= s.unread;
        if (g.folded && unread) fold.addView(dot(this, ACCENT, 8));
        fold.addView(icon(this, g.folded ? R.drawable.ms_expand_more : R.drawable.ms_expand_less, MUTED, 20));
        fold.setOnClickListener(v -> hub.editChatGroup(g.id, x -> x.folded = !x.folded));
        r.addView(fold, weight1());
        android.widget.ImageButton set = iconButton(this, R.drawable.ms_tune, getString(R.string.groups_settings, g.name), MUTED);
        set.setOnClickListener(v -> GroupActivity.open(this, g.id));
        r.addView(set, new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        android.widget.ImageButton add = iconButton(this, R.drawable.ms_add, getString(R.string.groups_new_chat, g.name), MUTED);
        add.setOnClickListener(v -> newChatIn(g));
        r.addView(add, new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        return r;
    }

    /** "Ready", or while something goes on "1 needs you · 1 working". */
    private String statusLine(int needs, int working) {
        List<String> parts = new ArrayList<>();
        if (needs > 0) parts.add(getResources().getQuantityString(R.plurals.work_team_needs, needs, needs));
        if (working > 0) parts.add(getResources().getQuantityString(R.plurals.work_team_busy, working, working));
        return parts.isEmpty() ? getString(R.string.main_ready) : TextUtils.join(" · ", parts);
    }

    /** No chats yet: what Buddy is for, and a few requests to start with, each in a new chat's message box to send. */
    private void firstSteps() {
        TextView lead = text(this, getString(R.string.main_empty_lead), 15, TEXT2);
        lead.setPaddingRelative(dp(this, 20), dp(this, 16), dp(this, 20), 0);
        list.addView(lead, full());
        list.addView(sectionLabel(this, getString(R.string.main_empty_try)));
        LinearLayout g = rowGroup(this, CARD, 50);
        g.addView(example(R.drawable.ms_schedule, R.string.main_try_calendar));
        // (only what this Buddy can do as it is set up: with phone control, with Linux tools)
        boolean phone = Edition.localScreen() && Prefs.accessWanted(this), linux = Prefs.devMode(this);
        if (phone) g.addView(example(R.drawable.ms_smartphone, R.string.main_try_quiet));
        if (linux) g.addView(example(R.drawable.ms_terminal, R.string.main_try_build));
        if (!phone || !linux) g.addView(example(R.drawable.ms_auto_awesome, R.string.main_try_plan));
        list.addView(g, inset(this));
    }

    private View example(int icon, int words) {
        ListRow r = linkRow(this, getString(words), null, null, v -> newChat(getString(words)));
        return lead(r, icon(this, icon, ACCENT_TEXT, 22));
    }

    /** A card that waits ({chat id, text, "ask" or "", the session's name}, see Cards.openCards): whose it is, what it asks. */
    private View waitingCard(String[] card, Cards bubble) {
        Sessions.Session ses = card[0] == null ? null : hub.sessions.find(card[0]);
        boolean ask = "ask".equals(card[2]);
        LinearLayout box = column(this);
        box.setPaddingRelative(dp(this, 14), dp(this, 14), dp(this, 14), dp(this, 14));
        box.setBackground(outlined(this, CARD, 20, ACCENT, 1));
        LinearLayout r = row(this);
        r.setGravity(Gravity.TOP);
        r.addView(ses != null ? agentTile(this, ses.backend) : iconTile(this, ask ? R.drawable.ms_chat_bubble : R.drawable.ms_shield_person));
        LinearLayout col = column(this);
        col.setPaddingRelative(dp(this, 14), 0, 0, 0);
        col.addView(single(title(this, ses != null ? ses.label() : card.length > 3 && card[3] != null ? card[3]
                : getString(R.string.main_card_other_session), 15)));
        TextView t = text(this, card[1].replace('\n', ' '), 14, TEXT);
        t.setPaddingRelative(0, dp(this, 3), 0, 0);
        t.setMaxLines(3); // (the whole of it is on the card in the chat, where it is answered)
        t.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(t);
        r.addView(col, weight1());
        box.addView(r, full());
        android.widget.Button review = button(this, getString(ask ? R.string.main_card_answer : R.string.main_card_review), true);
        review.setOnClickListener(v -> {
            bubble.bringForward(card[0], card[1]);
            if (ses != null) open(ses);
            else if (bubble.ownsNotices()) bubble.expand(); // the bubble: the card is there
            else if (bubble.pendingChat() != null) open(bubble.pendingChat());
            else if (hub.sessions.current != null) open(hub.sessions.current); // (a card of no chat shows in any)
        });
        box.setOnClickListener(v -> review.performClick());
        LinearLayout.LayoutParams bp = full();
        bp.topMargin = dp(this, 14);
        if (ses == null) {
            box.addView(sheetButtons(this, review), bp);
            return box;
        }
        android.widget.Button chat = button(this, getString(R.string.monitor_open_chat), false);
        chat.setOnClickListener(v -> open(ses));
        box.addView(sheetButtons(this, chat, review), bp);
        if (ses.parent.isEmpty()) box.setOnLongClickListener(v -> { // (its row isn't under Working as well: the same menu)
            chatMenu(ses);
            return true;
        });
        return box;
    }

    /** Chats in one rounded card, a hairline between them. */
    private LinearLayout chatGroup(List<Sessions.Session> chats) {
        LinearLayout g = rowGroup(this, CARD, 68);
        for (Sessions.Session s : chats) g.addView(chatRow(s), full());
        return g;
    }

    private View chatRow(final Sessions.Session ses) {
        Cards b = BuddyCore.get().cards();
        String sig = System.identityHashCode(ses) + "|" + ses.label() + "|" + ses.pinned + ses.archived + (ses.schedule != null)
                + ses.unread + ses.running + "|" + ses.updated + "|" + ago(ses.updated) + "|" + ses.backend + "|"
                + Models.shownModel(ses) + "|" + ses.status + "|" + (b != null && b.waitingIn(ses)) + "|" + ses.messages.size();
        rowsUsed.add(ses.id);
        Object[] had = rowCache.get(ses.id);
        if (had != null && sig.equals(had[0])) {
            View v = (View) had[1];
            if (v.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) v.getParent()).removeView(v);
            return v;
        }
        View made = makeChatRow(ses);
        rowCache.put(ses.id, new Object[]{sig, made});
        return made;
    }

    private View makeChatRow(final Sessions.Session ses) {
        LinearLayout r = listRow(this);
        r.setGravity(Gravity.TOP);
        r.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 12));
        r.addView(agentTile(this, ses.backend));
        r.addView(chatColumn(this, ses, BuddyCore.get().cards()), weight1());
        r.setOnClickListener(v -> open(ses));
        r.setOnLongClickListener(v -> {
            chatMenu(ses);
            return true;
        });
        return r;
    }

    /** A long press on a chat: rename, pin, archive, what it keeps (Storage) or delete it. */
    private void chatMenu(Sessions.Session ses) {
        LinearLayout c = column(this);
        TextView h = single(title(this, ses.label(), 18));
        h.setPaddingRelative(0, 0, 0, dp(this, 8));
        c.addView(h);
        final Dialog[] d = new Dialog[1];
        c.addView(menuRow(getString(R.string.chat_menu_rename), TEXT, () -> {
            d[0].dismiss();
            renameSheet(ses);
        }), full());
        if (!ses.archived) c.addView(menuRow(getString(ses.pinned ? R.string.chat_menu_unpin : R.string.chat_menu_pin), TEXT, () -> {
            d[0].dismiss();
            hub.setPinned(ses, !ses.pinned);
        }), full());
        c.addView(menuRow(getString(R.string.groups_title), TEXT, () -> {
            d[0].dismiss();
            GroupActivity.pick(this, ses.group, true, id -> hub.setChatGroup(ses, id));
        }), full());
        c.addView(menuRow(getString(ses.archived ? R.string.chat_menu_unarchive : R.string.chat_menu_archive), TEXT, () -> {
            d[0].dismiss();
            hub.setArchived(ses, !ses.archived);
            if (ses.archived) android.widget.Toast.makeText(this, ses.schedule != null || !ses.later.isEmpty()
                    ? R.string.chat_archived_scheduled : R.string.chat_archived, android.widget.Toast.LENGTH_SHORT).show();
        }), full());
        c.addView(menuRow(getString(R.string.storage_title), TEXT, () -> {
            d[0].dismiss();
            StorageActivity.chatSheet(this, ses, null);
        }), full());
        c.addView(menuRow(getString(R.string.main_delete_action), ERR, () -> {
            d[0].dismiss();
            StorageActivity.deleteChatSheet(this, ses, null);
        }), full());
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    private View menuRow(String label, int color, Runnable onTap) {
        LinearLayout r = listRow(this);
        r.setPaddingRelative(dp(this, 4), dp(this, 14), dp(this, 4), dp(this, 14));
        r.addView(text(this, label, 16, color), weight1());
        r.setOnClickListener(v -> onTap.run());
        return r;
    }

    /** The chat's name: empty goes back to its first message. */
    private void renameSheet(Sessions.Session ses) {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.chat_rename_title), 18));
        android.widget.EditText name = new android.widget.EditText(this);
        Ui.caret(name);
        name.setText(ses.title);
        name.setSelectAllOnFocus(true);
        name.setHint(R.string.chat_rename_hint);
        name.setHintTextColor(MUTED);
        name.setTextColor(TEXT);
        name.setTextSize(15);
        name.setSingleLine(true);
        name.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        name.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        LinearLayout.LayoutParams np = full();
        np.topMargin = dp(this, 12);
        c.addView(name, np);
        android.widget.Button save = button(this, getString(R.string.chat_rename_save), true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 52));
        sp.topMargin = dp(this, 14);
        c.addView(save, sp);
        Dialog d = bottomSheet(this, c);
        save.setOnClickListener(v -> {
            hub.rename(ses, name.getText().toString());
            d.dismiss();
        });
        name.setOnEditorActionListener((v, id, ev) -> {
            save.performClick();
            return true;
        });
        android.view.Window w = d.getWindow();
        if (w != null) w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.show();
        name.requestFocus();
    }

    /** New chat: the row that says where the chat will work, and changes it. */
    private View worksInRow(final String[] where) {
        final ListRow[] r = new ListRow[1];
        r[0] = linkRow(this, getString(R.string.new_chat_works_in), null, getString(R.string.chat_own_folder),
                x -> whereSheet(where[0], rel -> {
                    where[0] = rel;
                    r[0].value(rel == null ? getString(R.string.chat_own_folder) : rel);
                }));
        return lead(r[0], icon(this, R.drawable.ms_folder, MUTED, 22));
    }

    /** New chat: the group it goes into, if any. */
    private View groupRow(final String[] into) {
        final ListRow[] r = new ListRow[1];
        final Runnable say = () -> {
            ChatGroups.Group g = ChatGroups.find(Prefs.chatGroups(this), into[0]);
            r[0].value(g == null ? getString(R.string.groups_none) : g.name);
        };
        r[0] = linkRow(this, getString(R.string.groups_title), null, null, v -> GroupActivity.pick(this, into[0], false, id -> {
            into[0] = id;
            say.run();
        }));
        say.run();
        return lead(r[0], icon(this, R.drawable.ms_layers, MUTED, 22));
    }

    private void join(Sessions.Session made, String group) {
        ChatGroups.Group g = ChatGroups.find(Prefs.chatGroups(this), group);
        if (g != null) hub.joinNew(made, g);
    }

    /** A folder of its own, or one of the workspace's projects to continue. */
    private void whereSheet(final String now, final java.util.function.Consumer<String> pick) {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.new_chat_where_title), 18));
        final LinearLayout rows = column(this);
        rows.setPaddingRelative(0, dp(this, 6), 0, 0);
        c.addView(rows, full());
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(c);
        final Dialog d = bottomSheet(this, sv);
        rows.addView(whereRow(getString(R.string.chat_own_folder), getString(R.string.chat_own_folder_info), now == null, () -> {
            pick.accept(null);
            d.dismiss();
        }), full());
        new Thread(() -> {
            final List<String> names = new ArrayList<>();
            try {
                String[] kids = FilePlaces.folder(this, null, FilePlaces.work(this)).list();
                if (kids != null) for (String k : kids) {
                    FilePlaces.Entry e = FilePlaces.stat(new java.io.File(FilePlaces.work(this), k));
                    if (e != null && e.dir && !e.hidden() && FilePlaces.offeredProject(k)) names.add(k);
                }
            } catch (Exception ignored) {
            }
            java.util.Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
            runOnUiThread(() -> {
                if (names.isEmpty()) return;
                TextView h = text(this, getString(R.string.new_chat_continue_project), 13, MUTED);
                h.setPaddingRelative(dp(this, 4), dp(this, 12), 0, dp(this, 2));
                rows.addView(h);
                for (String n : names) rows.addView(whereRow(n, null, n.equals(now), () -> {
                    pick.accept(n);
                    d.dismiss();
                }), full());
            });
        }, "new-chat-projects").start();
        d.show();
    }

    private View whereRow(String name, String sub, boolean on, Runnable tap) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 4), dp(this, 10), dp(this, 4), dp(this, 10));
        r.setBackgroundResource(ripple(this, false));
        r.addView(icon(this, R.drawable.ms_folder, on ? ACCENT_TEXT : MUTED, 22));
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 14), 0, dp(this, 8), 0);
        t.addView(text(this, name, 15, TEXT));
        if (sub != null) t.addView(text(this, sub, 13, MUTED));
        r.addView(t, weight1());
        if (on) r.addView(icon(this, R.drawable.ms_check, ACCENT_TEXT, 22));
        r.setOnClickListener(v -> tap.run());
        return r;
    }

    /**
     * New chat (the button, the home screen's shortcut): one agent set up opens a chat with it at once (#106);
     * with several, the user's choice (#141) skips the picker for the default agent — the picker a long press away.
     */
    private void newChat() {
        newChat(null);
    }

    /** draft: what the new chat's message box starts with (null: empty). */
    private void newChat(String draft) {
        String only = SetupState.onlyReady(this);
        if (only != null) open(hub.create(only, true, Prefs.devMode(this)), draft);
        else if (Prefs.newChatDefaultAgent(this) && SetupState.signedIn(this, Prefs.backend(this))) open(hub.create(Prefs.backend(this), true, Prefs.devMode(this)), draft);
        else newChatSheet(draft);
    }

    /** New chat in a group: with what the group's chats start with, or as above where that is open or not set up now. */
    private void newChatIn(ChatGroups.Group g) {
        String free = ChatGroups.AUTO.equals(g.agent) ? Auto.firstAgent(this) : null;
        String agent = free != null ? free : SetupState.signedIn(this, g.agent) ? g.agent : SetupState.onlyReady(this);
        if (agent == null && Prefs.newChatDefaultAgent(this) && SetupState.signedIn(this, Prefs.backend(this))) agent = Prefs.backend(this);
        if (agent == null) {
            newChatSheet(null, g.id);
            return;
        }
        Sessions.Session made = hub.create(agent, true, Prefs.devMode(this));
        if (free != null) hub.setAuto(made, true);
        hub.joinNew(made, g);
        open(made, null);
    }

    private void newChatSheet(String draft) {
        newChatSheet(draft, "");
    }

    /** group: the one the chat goes into, as the sheet opens. */
    private void newChatSheet(final String draft, String group) {
        LinearLayout c = column(this);
        sheetTitle(c, getString(R.string.main_new_chat), null);
        final Dialog[] d = new Dialog[1];
        // first what goes for any agent: a tap on one starts the chat at once
        LinearLayout how = sheetGroup(this, c, null, 50);
        // where the chat works: a folder of its own unless the user continues a project (null: its own)
        final String[] where = {null};
        how.addView(worksInRow(where));
        final String[] into = {group};
        how.addView(groupRow(into));
        // Linux tools for the new chat: the Settings default to start with; agents can't flip it, as in Settings
        final boolean[] dev = {Prefs.devMode(this)};
        how.addView(protect(lead(switchRow(this, getString(R.string.chat_linux_tools),
                getString(R.string.new_chat_linux_info), dev[0], on -> dev[0] = on), icon(this, R.drawable.ms_terminal, MUTED, 22))));

        final LinearLayout agents = sheetGroup(this, c, getString(R.string.new_chat_start_with), 68);
        final String autoAgent = Auto.firstAgent(this);
        if (autoAgent != null) // Auto (issue #32): free agents, one after the other
            agents.addView(agentRow(iconTile(this, R.drawable.ms_auto_awesome), getString(R.string.auto_name), false, true,
                    getString(R.string.auto_new_chat_sub), () -> {
                        d[0].dismiss();
                        Sessions.Session made = hub.create(autoAgent, true, dev[0]);
                        hub.setAuto(made, true);
                        if (where[0] != null) hub.setFolder(made, where[0]);
                        join(made, into[0]);
                        open(made, draft);
                    }));
        // the ones that can start a chat, the default first; the others behind one row, or all shown when none can
        String def = Prefs.backend(this);
        final List<Account> ready = new ArrayList<>(), others = new ArrayList<>();
        for (Account acc : Account.ALL) (SetupState.signedIn(this, acc.agent) ? ready : others).add(acc);
        for (List<Account> l : java.util.Arrays.asList(ready, others))
            java.util.Collections.sort(l, (a, b) -> Boolean.compare(b.agent.equals(def), a.agent.equals(def)));
        for (Account acc : ready) agents.addView(agentRow(agentTile(this, acc.agent), acc.name(), acc.agent.equals(def),
                acc.freeTier(), acc.tagline(), () -> {
                    d[0].dismiss();
                    Sessions.Session made = hub.create(acc.agent, true, dev[0]);
                    if (where[0] != null) hub.setFolder(made, where[0]);
                    join(made, into[0]);
                    open(made, draft);
                }));
        final Runnable showOthers = () -> {
            for (Account acc : others) {
                View tile = agentTile(this, acc.agent);
                tile.setAlpha(0.5f); // (only the tile: the line that says what to do stays easy to read)
                agents.addView(agentRow(tile, acc.name(), acc.agent.equals(def), acc.freeTier(),
                        getString(SetupState.installed(this, acc.agent) ? R.string.main_new_chat_not_signed_in
                                : R.string.main_new_chat_not_installed), () -> {
                            d[0].dismiss();
                            startActivity(new Intent(this, SignInActivity.class).putExtra("agent", acc.agent));
                        }));
            }
        };
        if (ready.isEmpty()) showOthers.run();
        else if (!others.isEmpty()) agents.addView(othersRow(others, showOthers));
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    /** New chat's row of an agent (or Auto): its tile, its name with what to know of it, a line under it. */
    private View agentRow(View tile, String name, boolean isDefault, boolean free, String sub, Runnable tap) {
        LinearLayout r = row(this);
        r.setPaddingRelative(dp(this, 14), dp(this, 11), dp(this, 12), dp(this, 11));
        r.setBackgroundResource(ripple(this, false));
        r.addView(tile);
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 14), 0, dp(this, 6), 0);
        Flow first = new Flow(this, 8); // (a tag that doesn't fit beside the name goes under it)
        TextView n = title(this, name, 15);
        first.addView(n);
        if (isDefault) first.addView(beside(n, text(this, getString(R.string.main_new_chat_default), 12, MUTED)));
        if (free) first.addView(beside(n, freeTag(this)));
        t.addView(first, full());
        TextView s = text(this, sub, 13, MUTED);
        s.setPaddingRelative(0, dp(this, 2), 0, 0);
        t.addView(s);
        r.addView(t, weight1());
        r.addView(chevron(this));
        r.setOnClickListener(v -> tap.run());
        return r;
    }

    /** A tag as high as the name it stands beside, so that both share a middle line. */
    private View beside(TextView name, View tag) {
        LinearLayout r = row(this);
        r.setMinimumHeight(name.getLineHeight());
        r.addView(tag, wrap());
        return r;
    }

    /** The agents that aren't set up, as one row; a tap shows them in its place. */
    private View othersRow(List<Account> others, Runnable show) {
        LinearLayout r = row(this);
        r.setMinimumHeight(dp(this, 56));
        r.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 12), dp(this, 12));
        r.setBackgroundResource(ripple(this, false));
        r.addView(title(this, getString(R.string.agents_set_up_another), 15), weight1());
        LinearLayout few = row(this);
        few.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        for (int i = 0; i < Math.min(3, others.size()); i++) {
            TextView tile = agentTile(this, others.get(i).agent);
            tile.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 10); // (letters in a small box: not with the font size)
            tile.setBackground(rounded(this, Theme.withAlpha(agentColor(others.get(i).agent), 0x29), 9));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(this, 26), dp(this, 26));
            p.setMarginStart(dp(this, i == 0 ? 10 : 4));
            few.addView(tile, p);
        }
        r.addView(few);
        r.addView(chevron(this));
        r.setOnClickListener(v -> {
            ((ViewGroup) r.getParent()).removeView(r);
            show.run();
        });
        return r;
    }

    /** The arrow at the end of a row that opens something. */
    static ImageView chevron(Context c) {
        ImageView v = icon(c, R.drawable.ms_chevron_right, MUTED, 22);
        if (rtl(c)) v.setScaleX(-1);
        ((LinearLayout.LayoutParams) v.getLayoutParams()).setMarginStart(dp(c, 6));
        return v;
    }

    /**
     * The Chats tab's chats, also the bubble's list: working ones (archived too, the ones a card waits in first), then
     * pinned, then recent, both newest first. Helpers and untouched new chats stay out, archived ones that rest too.
     */
    static final class ChatLists {
        final List<Sessions.Session> working = new ArrayList<>(), pinned = new ArrayList<>(), recent = new ArrayList<>();

        ChatLists(Sessions sessions, Cards bubble) {
            for (Sessions.Session ses : sessions.all) {
                if (!ses.parent.isEmpty()) continue; // a helper: its parent's chat lists it
                if (ses.running) working.add(ses);
                else if (ses.messages.isEmpty()) continue; // hide untouched new chats
                else if (ses.archived) continue; // in the archived list
                else if (ses.pinned) pinned.add(ses);
                else recent.add(ses);
            }
            java.util.Collections.sort(pinned, (a, b) -> Long.compare(b.updated, a.updated));
            java.util.Collections.sort(recent, (a, b) -> Long.compare(b.updated, a.updated));
            if (bubble != null) java.util.Collections.sort(working, (a, b) -> Boolean.compare(bubble.waitingIn(b), bubble.waitingIn(a)));
        }
    }

    /**
     * A chat's row next to its agent tile, the same in the Chats tab and the bubble's list: title, pin, clock, time and
     * unread dot; what it does now, or its last message (two lines while unread); agent · model.
     */
    static LinearLayout chatColumn(Context c, Sessions.Session ses, Cards b) {
        LinearLayout col = column(c);
        col.setPaddingRelative(dp(c, 14), 0, 0, 0);

        LinearLayout first = row(c);
        TextView name = single(title(c, ses.label(), 15));
        if (ses.unread) name.setTypeface(sans(c, 700));
        first.addView(name, weight1());
        if (ses.pinned && !ses.archived) {
            android.widget.ImageView pin = icon(c, R.drawable.ms_push_pin, MUTED, 14);
            pin.setContentDescription(c.getString(R.string.chat_pinned_marker));
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(dp(c, 14), dp(c, 14));
            pp.setMarginStart(dp(c, 8));
            first.addView(pin, pp);
        }
        if (ses.schedule != null) { // a scheduled task
            android.widget.ImageView clock = icon(c, R.drawable.ms_schedule, MUTED, 14);
            clock.setContentDescription(c.getString(R.string.schedule_marker));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(c, 14), dp(c, 14));
            cp.setMarginStart(dp(c, 8));
            first.addView(clock, cp);
        }
        TextView time = text(c, ago(ses.updated), 12, ses.unread ? ACCENT_TEXT : MUTED);
        if (ses.unread) time.setTypeface(sans(c, 600));
        time.setPaddingRelative(dp(c, 8), 0, 0, 0);
        first.addView(time);
        if (ses.unread) {
            View d = dot(c, ACCENT, 8);
            ((LinearLayout.LayoutParams) d.getLayoutParams()).setMarginStart(dp(c, 6));
            first.addView(d);
        }
        col.addView(first, full());

        if (ses.running) {
            boolean waits = b != null && b.waitingIn(ses);
            col.addView(nowRow(c, waits ? c.getString(R.string.main_chat_waiting)
                    : ses.status.isEmpty() ? c.getString(R.string.main_chat_working) : ses.status, waits));
        } else {
            String last = "";
            for (int i = ses.messages.size() - 1; i >= 0; i--) {
                Sessions.Msg m = ses.messages.get(i);
                if ((m.kind == Kind.BUDDY || m.kind == Kind.USER) && !m.preview().isEmpty()) {
                    String preview = Ui.linkText(m.preview()).replace('\n', ' ');
                    last = m.kind == Kind.USER ? c.getString(R.string.main_chat_last_you, preview) : preview;
                    break;
                }
            }
            if (!last.isEmpty()) {
                TextView l = text(c, last, 14, ses.unread ? TEXT : TEXT2);
                if (ses.unread) {
                    l.setMaxLines(2);
                    l.setEllipsize(TextUtils.TruncateAt.END);
                } else single(l);
                l.setPaddingRelative(0, dp(c, 2), 0, 0);
                col.addView(l);
            }
        }
        TextView meta = single(text(c, Account.nameOf(ses.backend) + " · " + Models.shownModel(ses), 12, MUTED));
        meta.setPaddingRelative(0, dp(c, 3), 0, 0);
        col.addView(meta);
        return col;
    }

    /** What a chat does now, one line: a spinner before it, or a still icon while it waits for the user. */
    static LinearLayout nowRow(Context c, String words, boolean waits) {
        LinearLayout r = row(c);
        r.setPaddingRelative(0, dp(c, 2), 0, 0);
        r.addView(waits ? icon(c, R.drawable.ms_shield_person, ACCENT_TEXT, 16) : spinner(c, 14));
        TextView t = single(text(c, words, 14, ACCENT_TEXT));
        t.setPaddingRelative(dp(c, 8), 0, 0, 0);
        r.addView(t, weight1());
        return r;
    }

    static String ago(long t) {
        long s = Math.max(0, (System.currentTimeMillis() - t) / 1000);
        if (s < 60) return BuddyApp.str(R.string.main_ago_now);
        if (s < 3600) return BuddyApp.plural(R.plurals.main_ago_minutes, (int) (s / 60), s / 60);
        if (s < 86400) return BuddyApp.plural(R.plurals.main_ago_hours, (int) (s / 3600), s / 3600);
        return BuddyApp.plural(R.plurals.main_ago_days, (int) (s / 86400), s / 86400);
    }

    private void go(Class<?> c) {
        startActivity(new Intent(this, c));
    }

    private void open(Sessions.Session ses) {
        open(ses, null);
    }

    /** draft: what its message box starts with (null: what was left in it). */
    private void open(Sessions.Session ses, String draft) {
        leaving = true; // (select changes the chats: the list would be drawn again for nothing)
        list.removeCallbacks(renderLater);
        renderQueued = false;
        hub.select(ses);
        Intent i = new Intent(this, ChatActivity.class).putExtra("id", ses.id);
        if (draft != null) i.putExtra("draft", draft);
        startActivity(i);
    }
}
