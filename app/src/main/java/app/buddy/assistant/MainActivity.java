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
import java.util.Locale;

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
        if (intent.getBooleanExtra("newChat", false) && list != null) list.post(this::newChat);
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
        list.setPaddingRelative(0, dp(this, 8), 0, dp(this, 88));
        scroll.addView(list);
        column.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        navSlot = new FrameLayout(this);
        column.addView(navSlot, full());
        root.addView(column);

        // "New chat" extended FAB above the nav
        LinearLayout fab = row(this);
        fab.setPaddingRelative(dp(this, 18), 0, dp(this, 22), 0);
        fab.setBackground(rounded(this, ACCENT, 20));
        fab.setElevation(dp(this, 8));
        fab.addView(icon(this, R.drawable.ms_add, ON_ACCENT, 24));
        TextView ft = title(this, getString(R.string.main_new_chat), 15);
        ft.setTextColor(ON_ACCENT);
        ft.setPaddingRelative(dp(this, 8), 0, 0, 0);
        fab.addView(ft);
        fab.setOnClickListener(v -> newChat());
        fab.setOnLongClickListener(v -> {
            newChatSheet();
            return true;
        });
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(this, 56),
                Gravity.BOTTOM | Gravity.END);
        fp.setMarginEnd(dp(this, 16));
        fp.bottomMargin = dp(this, 104); // above the floating nav
        root.addView(fab, fp);
        setContentView(root);
        // New chat from the home screen: same as the button, so the user's choice (#141) applies too
        if (state == null && getIntent().getBooleanExtra("newChat", false)) list.post(this::newChat);
    }

    /** The chat list is in front: it lists the cards waiting, so the bubble needn't bring them up (issue #73). */
    static volatile boolean shown;

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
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

        // header
        SetupState setup = new SetupState(this);
        boolean ready = setup.canRun();
        LinearLayout top = row(this);
        top.setPaddingRelative(dp(this, 20), dp(this, 12), dp(this, 20), 0);
        FrameLayout tile = new FrameLayout(this);
        tile.setBackgroundResource(R.drawable.header_ground);
        tile.setClipToOutline(true);
        tile.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(MainActivity.this, 12));
            }
        });
        ImageView face = new ImageView(this);
        Face.set(face, R.drawable.bubble_face);
        int fs = dp(this, Face.size(this, 26, 32));
        tile.addView(face, new FrameLayout.LayoutParams(fs, fs, Gravity.CENTER));
        top.addView(tile, new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36)));
        LinearLayout name = column(this);
        name.setPaddingRelative(dp(this, 12), 0, 0, 0);
        name.addView(title(this, "Buddy", 15));
        LinearLayout status = row(this);
        status.addView(dot(this, ready ? OK : ACCENT, 7));
        TextView st = monoText(this, ready ? getString(R.string.main_status_ready, "127.0.0.1:" + McpServer.PORT)
                : getString(R.string.main_status_setup, setup.count(), setup.total), 12, MUTED);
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
        list.addView(largeTitle(this, getString(showArchived ? R.string.main_archived_title : R.string.ui_nav_chats)), full());
        if (showArchived) { // only the archived chats, newest first
            if (!archived.isEmpty()) list.addView(chatGroup(archived), inset(this));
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
            warn.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            warn.setOnClickListener(v -> go(SetupActivity.class));
            LinearLayout.LayoutParams wp = full();
            wp.leftMargin = wp.rightMargin = dp(this, 16);
            wp.topMargin = dp(this, 12);
            wp.bottomMargin = 0;
            list.addView(warn, wp);
        }

        List<Waiting.Item> waiting = Waiting.all(this);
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
            wb.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            wb.setOnClickListener(v -> go(WaitingActivity.class));
            LinearLayout.LayoutParams wp = full();
            wp.leftMargin = wp.rightMargin = dp(this, 16);
            wp.topMargin = dp(this, 12);
            wp.bottomMargin = 0;
            list.addView(wb, wp);
        }

        // approvals and questions waiting in the bubble, one row each: a tap opens the chat with its card
        Cards bubble = BuddyCore.get().cards();
        List<String[]> cards = bubble == null ? new ArrayList<>() : bubble.openCards();
        if (!cards.isEmpty()) {
            list.addView(sectionHeader(getString(R.string.waiting_title), cards.size()));
            LinearLayout g = group(this);
            for (String[] c : cards) addToGroup(this, g, cardRow(c, bubble), 52); // a 24dp icon: text at 14+24+14
            list.addView(g, inset(this));
        }

        ChatLists lists = new ChatLists(hub.sessions, bubble);
        List<Sessions.Session> working = lists.working, pinned = lists.pinned, recent = lists.recent;
        if (!working.isEmpty()) {
            list.addView(sectionHeader(getString(R.string.main_section_working), working.size()));
            list.addView(chatGroup(working), inset(this));
        }
        if (!pinned.isEmpty()) {
            list.addView(sectionLabel(this, getString(R.string.main_section_pinned)));
            list.addView(chatGroup(pinned), inset(this));
        }
        if (!recent.isEmpty()) {
            list.addView(sectionLabel(this, getString(R.string.main_section_recent)));
            list.addView(chatGroup(recent), inset(this));
        }
        if (!archived.isEmpty()) { // one row at the end that opens them (as the archive button at the top does)
            LinearLayout head = listRow(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPaddingRelative(dp(this, 20), dp(this, 18), dp(this, 20), dp(this, 10));
            head.addView(text(this, getString(R.string.main_section_archived, archived.size()), 14, MUTED), weight1());
            head.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            head.setOnClickListener(v -> setArchivedView(true));
            list.addView(head, full());
        }
        if (working.isEmpty() && pinned.isEmpty() && recent.isEmpty() && archived.isEmpty()) {
            LinearLayout empty = column(this);
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPaddingRelative(dp(this, 32), dp(this, 64), dp(this, 32), 0);
            empty.addView(icon(this, R.drawable.ms_forum, MUTED, 40));
            TextView et = title(this, getString(R.string.main_empty_title), 17);
            et.setPaddingRelative(0, dp(this, 12), 0, dp(this, 4));
            empty.addView(et);
            TextView es = text(this, getString(R.string.main_empty_text), 14, MUTED);
            es.setGravity(Gravity.CENTER);
            empty.addView(es);
            list.addView(empty, full());
        }
    }

    private View sectionHeader(String label, int count) {
        LinearLayout r = row(this);
        TextView l = sectionLabel(this, label);
        l.setPaddingRelative(dp(this, 20), dp(this, 20), dp(this, 8), dp(this, 8));
        r.addView(l);
        TextView n = text(this, String.valueOf(count), 12, ON_ACCENT);
        n.setTypeface(sans(this, 700));
        n.setGravity(Gravity.CENTER);
        n.setMinWidth(dp(this, 20));
        n.setPaddingRelative(dp(this, 6), dp(this, 1), dp(this, 6), dp(this, 1));
        n.setBackground(rounded(this, ACCENT, 10));
        LinearLayout.LayoutParams np = wrap();
        np.topMargin = dp(this, 12);
        n.setLayoutParams(np);
        r.addView(n);
        return r;
    }

    /** A card waiting in the bubble ({chat id, text, "ask" or ""}, see Bubble.openCards). */
    private View cardRow(String[] card, Cards bubble) {
        Sessions.Session ses = card[0] == null ? null : hub.sessions.find(card[0]);
        LinearLayout r = listRow(this);
        r.setPaddingRelative(dp(this, 14), dp(this, 14), dp(this, 14), dp(this, 14));
        r.addView(icon(this, "ask".equals(card[2]) ? R.drawable.ms_chat_bubble : R.drawable.ms_shield_person, ACCENT, 24));
        LinearLayout col = column(this);
        col.setPaddingRelative(dp(this, 14), 0, 0, 0);
        col.addView(single(title(this, ses != null ? ses.label() : card.length > 3 && card[3] != null ? card[3]
                : getString(R.string.main_card_other_session), 15)));
        TextView t = text(this, card[1].replace('\n', ' '), 14, MUTED);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(t);
        r.addView(col, weight1());
        r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
        r.setOnClickListener(v -> {
            bubble.bringForward(card[0], card[1]);
            if (ses != null) open(ses);
            else if (bubble.ownsNotices()) bubble.expand(); // the bubble: the card is there
            else if (bubble.pendingChat() != null) open(bubble.pendingChat());
            else if (hub.sessions.current != null) open(hub.sessions.current); // (a card of no chat shows in any)
        });
        return r;
    }

    /** Chats in one rounded card, a hairline between them. */
    private LinearLayout chatGroup(List<Sessions.Session> chats) {
        LinearLayout g = group(this);
        for (Sessions.Session s : chats) addToGroup(this, g, chatRow(s));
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
        r.setPaddingRelative(dp(this, 14), dp(this, 14), dp(this, 14), dp(this, 14));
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
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 4), dp(this, 12));
        r.setBackgroundResource(ripple(this, false));
        r.addView(icon(this, R.drawable.ms_folder, ACCENT_TEXT, 22));
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 14), 0, dp(this, 8), 0);
        t.addView(text(this, getString(R.string.new_chat_works_in), 13, MUTED));
        final TextView v = text(this, getString(R.string.chat_own_folder), 15, TEXT);
        t.addView(v);
        r.addView(t, weight1());
        r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
        r.setOnClickListener(x -> whereSheet(where[0], rel -> {
            where[0] = rel;
            v.setText(rel == null ? getString(R.string.chat_own_folder) : rel);
        }));
        return r;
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
        String only = SetupState.onlyReady(this);
        if (only != null) open(hub.create(only, true, Prefs.devMode(this)));
        else if (Prefs.newChatDefaultAgent(this) && SetupState.signedIn(this, Prefs.backend(this))) open(hub.create(Prefs.backend(this), true, Prefs.devMode(this)));
        else newChatSheet();
    }

    private void newChatSheet() {
        LinearLayout c = column(this);
        TextView h = title(this, getString(R.string.main_new_chat), 18);
        h.setPaddingRelative(0, 0, 0, dp(this, 8));
        c.addView(h);
        final Dialog[] d = new Dialog[1];
        // Linux tools for the new chat: the Settings default to start with; agents can't flip it, as in Settings
        final boolean[] dev = {Prefs.devMode(this)};
        LinearLayout sw = protect(switchRow(this, getString(R.string.chat_linux_tools),
                getString(R.string.chat_linux_tools_info), dev[0], on -> dev[0] = on));
        sw.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 4), dp(this, 12));
        c.addView(sw, full());
        // where the chat works: a folder of its own unless the user continues a project (null: its own)
        final String[] where = {null};
        c.addView(worksInRow(where), full());
        final String autoAgent = Auto.firstAgent(this);
        if (autoAgent != null) { // Auto (issue #32): free agents, one after the other
            LinearLayout r = row(this);
            r.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 12));
            r.setBackgroundResource(ripple(this, false));
            r.addView(iconTile(this, R.drawable.ms_auto_awesome));
            LinearLayout t = column(this);
            t.setPaddingRelative(dp(this, 14), 0, 0, 0);
            LinearLayout tr = row(this);
            tr.addView(title(this, getString(R.string.auto_name), 15));
            LinearLayout.LayoutParams tp = wrap();
            tp.setMarginStart(dp(this, 8));
            tr.addView(freeTag(this), tp);
            t.addView(tr);
            t.addView(text(this, getString(R.string.auto_new_chat_sub), 13, MUTED));
            r.addView(t, weight1());
            r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            r.setOnClickListener(v -> {
                d[0].dismiss();
                Sessions.Session made = hub.create(autoAgent, true, dev[0]);
                hub.setAuto(made, true);
                if (where[0] != null) hub.setFolder(made, where[0]);
                open(made);
            });
            c.addView(r, full());
        }
        String def = Prefs.backend(this);
        for (Account acc : Account.ALL) {
            String[] a = {acc.agent, acc.name(), acc.tagline()};
            // agents that aren't set up are greyed out; tapping one opens its setup instead of a chat
            boolean ready = SetupState.signedIn(this, acc.agent);
            if (!ready) a[2] = getString(SetupState.installed(this, acc.agent) ? R.string.main_new_chat_not_signed_in
                    : R.string.main_new_chat_not_installed);
            LinearLayout r = row(this);
            r.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 12));
            r.setBackgroundResource(ripple(this, false));
            if (!ready) r.setAlpha(0.45f);
            r.addView(agentTile(this, a[0]));
            LinearLayout t = column(this);
            t.setPaddingRelative(dp(this, 14), 0, 0, 0);
            LinearLayout tr = row(this);
            tr.addView(title(this, a[1], 15));
            if (a[0].equals(def)) {
                TextView tag = monoText(this, getString(R.string.main_new_chat_default), 11, ACCENT_TEXT);
                tag.setPaddingRelative(dp(this, 6), dp(this, 1), dp(this, 6), dp(this, 1));
                tag.setBackground(rounded(this, ACCENT_SOFT, 6));
                LinearLayout.LayoutParams tp = wrap();
                tp.setMarginStart(dp(this, 8));
                tr.addView(tag, tp);
            }
            if (acc.freeTier()) {
                LinearLayout.LayoutParams tp = wrap();
                tp.setMarginStart(dp(this, 8));
                tr.addView(freeTag(this), tp);
            }
            t.addView(tr);
            t.addView(text(this, a[2], 13, MUTED));
            r.addView(t, weight1());
            r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            r.setOnClickListener(v -> {
                d[0].dismiss();
                if (ready) {
                    Sessions.Session made = hub.create(a[0], true, dev[0]);
                    if (where[0] != null) hub.setFolder(made, where[0]);
                    open(made);
                }
                else startActivity(new Intent(this, SignInActivity.class).putExtra("agent", a[0]));
            });
            c.addView(r, full());
        }
        d[0] = bottomSheet(this, c);
        d[0].show();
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
     * unread dot; agent · model; what it does now, or its last message.
     */
    static LinearLayout chatColumn(Context c, Sessions.Session ses, Cards b) {
        LinearLayout col = column(c);
        col.setPaddingRelative(dp(c, 14), 0, 0, 0);

        LinearLayout first = row(c);
        first.addView(single(title(c, ses.label(), 15)), weight1());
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
        TextView time = monoText(c, ago(ses.updated), 12, MUTED);
        time.setPaddingRelative(dp(c, 8), 0, 0, 0);
        first.addView(time);
        if (ses.unread) {
            View d = dot(c, ACCENT, 8);
            ((LinearLayout.LayoutParams) d.getLayoutParams()).setMarginStart(dp(c, 6));
            first.addView(d);
        }
        col.addView(first, full());

        TextView meta = single(text(c, "", 12, MUTED));
        android.text.SpannableStringBuilder mb = new android.text.SpannableStringBuilder(Account.nameOf(ses.backend) + " · ");
        int ms = mb.length();
        mb.append(Models.shownModel(ses).toLowerCase(Ui.locale(c)));
        mb.setSpan(new android.text.style.TypefaceSpan(mono(c, 400)), ms, mb.length(), 0);
        meta.setText(mb);
        meta.setPaddingRelative(0, dp(c, 2), 0, 0);
        col.addView(meta);
        if (ses.running) {
            TextView s = single(monoText(c, b != null && b.waitingIn(ses) ? c.getString(R.string.main_chat_waiting)
                    : ses.status.isEmpty() ? c.getString(R.string.main_chat_working) : ses.status, 12, ACCENT_TEXT));
            s.setPaddingRelative(0, dp(c, 4), 0, dp(c, 6));
            col.addView(s);
            col.addView(thinBar(c));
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
                TextView l = text(c, last, 14, TEXT2);
                l.setLineSpacing(0, 1.1f);
                l.setMaxLines(2);
                l.setEllipsize(TextUtils.TruncateAt.END);
                l.setPaddingRelative(0, dp(c, 4), 0, 0);
                col.addView(l);
            }
        }
        return col;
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
        leaving = true; // (select changes the chats: the list would be drawn again for nothing)
        list.removeCallbacks(renderLater);
        renderQueued = false;
        hub.select(ses);
        startActivity(new Intent(this, ChatActivity.class).putExtra("id", ses.id));
    }
}
