package app.buddy.assistant;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static app.buddy.assistant.Ui.*;

/**
 * Conversation-organisation Projects (ChatGPT-style groupings of chats), opened from the Chats heading shortcut.
 *
 * Strictly separate from ses.folder / working folders / agent workspaces: nothing here reads or writes a folder.
 * Unassigned chats stay in the normal Chats list and search untouched (Chats itself never filters by project).
 * Assigned top-level non-incognito chats appear here whether pinned, archived or running; archived, resting ones
 * sit in an "Archived" section as in ChatLists, and pin/archive flags are only read, never changed. Helper chats
 * (parent non-empty) and incognito chats never appear or get offered. Deleting a project deletes only its name and
 * memberships — every chat and its history stays in Chats. Instructions and shared files per project are future
 * enhancements, intentionally not part of this first version.
 */
public final class ProjectsActivity extends Screen implements ChatHub.Listener {
    private static final String STATE_PROJECT = "projects.openId";
    private static final String STATE_FILTER = "projects.filter";

    private ChatHub hub;
    private ChatProjects store;
    private LinearLayout body;
    private TextView topTitle;
    private ImageButton newBtn, moreBtn;
    private View filterBar;
    private EditText filterInput;
    private String filterText = "";
    private String openProjectId;

    private boolean loading = true;
    private boolean failed;
    private List<ChatProjects.Project> projects = Collections.emptyList();
    /** pid -> number of assigned chats currently in Sessions, and pid -> last activity millis. */
    private Map<String, Integer> counts = new HashMap<>();
    private Map<String, Long> activity = new HashMap<>();
    private Map<String, String> assignedByChat = Collections.emptyMap();

    private final AtomicInteger seq = new AtomicInteger();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable delayedRefresh = () -> refresh(false);
    private boolean backOn;
    private Object backCallback;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        hub = ChatHub.get(this);
        store = ProjectsUi.store(this);
        if (state != null) {
            openProjectId = state.getString(STATE_PROJECT);
            filterText = state.getString(STATE_FILTER, "");
        }

        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 8), dp(this, 4));

        ImageButton backBtn = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        backBtn.setOnClickListener(v -> {
            if (!goBack()) finish();
        });
        top.addView(backBtn);

        topTitle = single(title(this, getString(R.string.projects_title), 20));
        topTitle.setAccessibilityHeading(true);
        topTitle.setPaddingRelative(dp(this, 4), 0, dp(this, 4), 0);
        top.addView(topTitle, weight1());

        newBtn = iconButton(this, R.drawable.ms_create_new_folder, getString(R.string.projects_new_title));
        newBtn.setOnClickListener(v -> ProjectsUi.editProjectSheet(this, null, made -> refresh(true)));
        top.addView(newBtn);

        moreBtn = iconButton(this, R.drawable.ms_more_vert, getString(R.string.projects_project_options));
        moreBtn.setOnClickListener(v -> showProjectOptions());
        top.addView(moreBtn);
        root.addView(top, full());

        filterBar = makeFilterBar();
        root.addView(filterBar, full());

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        body = column(this);
        body.setPaddingRelative(dp(this, 16), dp(this, 4), dp(this, 16), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(frame);

        syncChrome();
        renderBody();
        refresh(true);
    }

    private View makeFilterBar() {
        LinearLayout wrap = column(this);
        wrap.setPaddingRelative(dp(this, 16), dp(this, 2), dp(this, 16), dp(this, 8));
        filterInput = searchBox(this, getString(R.string.projects_filter_hint), q -> {
            filterText = q;
            if (openProjectId == null && !loading && !failed && !projects.isEmpty()) renderList();
        });
        if (!filterText.isEmpty()) filterInput.setText(filterText);
        wrap.addView(filterInput, full());
        return wrap;
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(STATE_PROJECT, openProjectId);
        out.putString(STATE_FILTER, filterText);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hub.addListener(this);
        refresh(true);
    }

    @Override
    protected void onPause() {
        hub.removeListener(this);
        handler.removeCallbacks(delayedRefresh);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(delayedRefresh);
        if (backOn && android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) backCallback);
            backOn = false;
        }
        super.onDestroy();
    }

    @Override
    public void onChatsChanged() {
        handler.removeCallbacks(delayedRefresh);
        handler.postDelayed(delayedRefresh, 200);
    }

    @Override
    public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
    }

    // ------------------------------------------------------------------ navigation & back

    private boolean goBack() {
        if (openProjectId != null) {
            showList();
            return true;
        }
        return false;
    }

    private void openProject(String projectId) {
        openProjectId = projectId;
        syncChrome();
        renderLoading();
        refresh(true);
    }

    private void showList() {
        openProjectId = null;
        syncChrome();
        renderBody();
        refresh(false);
    }

    @Override
    public void onBackPressed() { // Android 11 and 12
        if (!goBack()) super.onBackPressed();
    }

    private void syncBack() {
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        boolean want = openProjectId != null;
        if (want == backOn) return;
        backOn = want;
        if (backCallback == null) backCallback = (android.window.OnBackInvokedCallback) this::goBack;
        android.window.OnBackInvokedCallback cb = (android.window.OnBackInvokedCallback) backCallback;
        if (want) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(cb);
    }

    private void syncChrome() {
        boolean detail = openProjectId != null;
        newBtn.setVisibility(detail ? View.GONE : View.VISIBLE);
        moreBtn.setVisibility(detail ? View.VISIBLE : View.GONE);
        filterBar.setVisibility(detail ? View.GONE : View.VISIBLE);
        if (!detail) topTitle.setText(R.string.projects_title);
        syncBack();
    }

    // ------------------------------------------------------------------ background load

    private void renderLoading() {
        loading = true;
        failed = false;
        renderBody();
    }

    private void refresh(boolean fromDisk) {
        final int ticket = seq.incrementAndGet();
        // Sessions lists are maintained on the main thread: snapshot what prune and counting need here.
        List<Sessions.Session> snapshot = new ArrayList<>(hub.sessions.all);
        Set<String> knownIds = new HashSet<>();
        for (Sessions.Session s : snapshot)
            if (s.parent.isEmpty() && !s.incognito) knownIds.add(s.id);

        ProjectsUi.IO.execute(() -> {
            try {
                store.load(fromDisk);
                store.prune(knownIds); // drop memberships of deleted/missing chats and dangling project ids
                List<ChatProjects.Project> ps = store.list();
                Map<String, String> byChat = store.assignments();
                Map<String, Integer> cnt = new HashMap<>();
                Map<String, Long> act = new HashMap<>();
                for (ChatProjects.Project p : ps) {
                    cnt.put(p.id, 0);
                    act.put(p.id, p.updatedAt);
                }
                for (Sessions.Session s : snapshot) {
                    if (!s.parent.isEmpty() || s.incognito) continue;
                    String pid = byChat.get(s.id);
                    if (pid == null || !cnt.containsKey(pid)) continue;
                    cnt.put(pid, cnt.get(pid) + 1);
                    if (s.updated > act.get(pid)) act.put(pid, s.updated);
                }
                final boolean corrupt = store.consumeCorruptNotice();
                final List<ChatProjects.Project> outProjects = ps;
                final Map<String, Integer> outCounts = cnt;
                final Map<String, Long> outActivity = act;
                final Map<String, String> outByChat = byChat;
                ProjectsUi.main(() -> {
                    if (ticket != seq.get() || isFinishing() || isDestroyed()) return;
                    loading = false;
                    failed = false;
                    projects = outProjects;
                    counts = outCounts;
                    activity = outActivity;
                    assignedByChat = outByChat;
                    renderBody();
                    if (corrupt) toast(getString(R.string.projects_corrupt_notice), Toast.LENGTH_LONG);
                });
            } catch (IOException e) {
                ProjectsUi.main(() -> {
                    if (ticket != seq.get() || isFinishing() || isDestroyed()) return;
                    loading = false;
                    failed = true;
                    renderBody();
                });
            }
        });
    }

    // ------------------------------------------------------------------ list rendering

    private void renderBody() {
        if (openProjectId != null) renderDetail();
        else renderList();
    }

    private void renderList() {
        body.removeAllViews();
        topTitle.setText(R.string.projects_title);
        newBtn.setVisibility(View.VISIBLE);
        moreBtn.setVisibility(View.GONE);
        filterBar.setVisibility(loading || failed || projects.isEmpty() ? View.GONE : View.VISIBLE);

        if (loading) {
            body.addView(statusRow(spinner(this, 28), getString(R.string.projects_loading)), full());
            return;
        }
        if (failed) {
            body.addView(errorPanel(), full());
            return;
        }
        if (projects.isEmpty()) {
            body.addView(emptyProjectsPanel(), full());
            return;
        }

        List<ChatProjects.Project> shown = new ArrayList<>();
        for (ChatProjects.Project p : projects)
            if (filterText.isEmpty() || p.name.toLowerCase(Locale.ROOT).contains(filterText)) shown.add(p);

        if (shown.isEmpty()) {
            TextView none = text(this, getString(R.string.projects_no_match, filterText), 14, MUTED);
            none.setPaddingRelative(dp(this, 4), dp(this, 18), dp(this, 4), dp(this, 12));
            body.addView(none, full());
            Button clear = button(this, getString(R.string.projects_clear_filter), false);
            clear.setOnClickListener(v -> filterInput.setText(""));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            body.addView(clear, cp);
            return;
        }

        LinearLayout group = rowGroup(this, CARD, 68);
        for (ChatProjects.Project p : shown) {
            final String pid = p.id;
            LinearLayout r = listRow(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 12), dp(this, 12));
            r.setMinimumHeight(dp(this, 68));
            r.addView(iconTile(this, R.drawable.ms_folder));

            LinearLayout mid = column(this);
            mid.setPaddingRelative(dp(this, 14), 0, dp(this, 8), 0);
            mid.addView(single(title(this, p.name, 15)), full());
            TextView sub = single(text(this, summaryLine(p), 12, MUTED));
            sub.setPaddingRelative(0, dp(this, 3), 0, 0);
            mid.addView(sub, full());
            r.addView(mid, weight1());
            r.addView(MainActivity.chevron(this));
            r.setOnClickListener(v -> openProject(pid));
            group.addView(r, full());
        }
        body.addView(group, full());

        TextView note = text(this, getString(R.string.projects_policy_note), 12, MUTED);
        note.setLineSpacing(0, 1.25f);
        note.setPaddingRelative(dp(this, 4), dp(this, 14), dp(this, 4), 0);
        body.addView(note, full());
    }

    private String summaryLine(ChatProjects.Project p) {
        int n = counts.containsKey(p.id) ? counts.get(p.id) : 0;
        long when = activity.containsKey(p.id) ? activity.get(p.id) : p.updatedAt;
        String count = getResources().getQuantityString(R.plurals.projects_chat_count, n, n);
        return count + " · " + getString(R.string.projects_updated_line, MainActivity.ago(when));
    }

    // ------------------------------------------------------------------ detail rendering

    private void renderDetail() {
        body.removeAllViews();
        ChatProjects.Project p = null;
        for (ChatProjects.Project it : projects)
            if (it.id.equals(openProjectId)) p = it;

        if (p == null) {
            if (!loading && !failed) {
                openProjectId = null;
                syncChrome();
                toast(getString(R.string.projects_gone), Toast.LENGTH_SHORT);
                renderList();
                return;
            }
            topTitle.setText(R.string.projects_title);
        } else {
            topTitle.setText(p.name);
        }
        newBtn.setVisibility(View.GONE);
        moreBtn.setVisibility(View.VISIBLE);
        filterBar.setVisibility(View.GONE);

        if (loading && projects.isEmpty()) {
            body.addView(statusRow(spinner(this, 28), getString(R.string.projects_loading)), full());
            return;
        }
        if (failed && projects.isEmpty()) {
            body.addView(errorPanel(), full());
            return;
        }
        if (p == null) return; // deleted while loading: refreshed result will bring us back to the list

        final String pid = p.id;
        List<Sessions.Session> active = new ArrayList<>(), archived = new ArrayList<>();
        for (Sessions.Session s : hub.sessions.all) {
            if (!ProjectsLayout.showsInProject(s.parent.isEmpty(), s.incognito, assignedByChat.get(s.id), pid)) continue;
            if (ProjectsLayout.inArchivedSection(s.archived, s.running)) archived.add(s);
            else active.add(s);
        }
        Collections.sort(active, (a, b) -> ProjectsLayout.compareChatOrder(a.pinned, a.updated, b.pinned, b.updated));
        Collections.sort(archived, (a, b) -> Long.compare(b.updated, a.updated));

        int n = active.size() + archived.size();
        long last = p.updatedAt;
        for (Sessions.Session s : active) if (s.updated > last) last = s.updated;
        for (Sessions.Session s : archived) if (s.updated > last) last = s.updated;

        TextView sum = text(this, getResources().getQuantityString(R.plurals.projects_chat_count, n, n)
                + " · " + getString(R.string.projects_updated_line, MainActivity.ago(last)), 13, MUTED);
        sum.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 4), dp(this, 10));
        body.addView(sum, full());

        Button addBtn = button(this, getString(R.string.projects_add_chats), false);
        addBtn.setOnClickListener(v -> addChatsSheet(pid));
        Button newChatBtn = button(this, getString(R.string.projects_new_chat), true);
        newChatBtn.setOnClickListener(v -> startNewChatIn(pid));
        LinearLayout.LayoutParams bp = full();
        bp.topMargin = dp(this, 2);
        bp.bottomMargin = dp(this, 4);
        body.addView(sheetButtons(this, addBtn, newChatBtn), bp);

        if (n == 0) {
            LinearLayout card = panel();
            TextView t = title(this, getString(R.string.projects_no_chats_title), 16);
            card.addView(t, full());
            TextView b = text(this, getString(R.string.projects_no_chats_text), 14, TEXT2);
            b.setPaddingRelative(0, dp(this, 6), 0, 0);
            b.setLineSpacing(0, 1.2f);
            card.addView(b, full());
            LinearLayout.LayoutParams cp = full();
            cp.topMargin = dp(this, 14);
            body.addView(card, cp);
            return;
        }

        if (!active.isEmpty()) {
            body.addView(sectionLabel(getString(R.string.ui_nav_chats)), full());
            body.addView(chatGroup(active), full());
        }
        if (!archived.isEmpty()) {
            body.addView(sectionLabel(getString(R.string.main_archived_title)), full());
            body.addView(chatGroup(archived), full());
        }
    }

    private TextView sectionLabel(String s) {
        TextView t = text(this, s, 12, MUTED);
        t.setTypeface(sans(this, 600));
        t.setPaddingRelative(dp(this, 4), dp(this, 16), dp(this, 4), dp(this, 8));
        return t;
    }

    private LinearLayout chatGroup(List<Sessions.Session> list) {
        LinearLayout group = rowGroup(this, CARD, 68);
        for (Sessions.Session s : list) {
            final Sessions.Session ses = s;
            LinearLayout r = listRow(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 4), dp(this, 10));
            r.setMinimumHeight(dp(this, 68));
            r.addView(agentTile(this, ses.backend));
            r.addView(MainActivity.chatColumn(this, ses, BuddyCore.get().cards()), weight1());
            ImageButton opt = iconButton(this, R.drawable.ms_more_vert,
                    getString(R.string.projects_chat_options, ses.label()));
            opt.setOnClickListener(v -> chatOptions(ses));
            r.addView(opt);
            r.setOnClickListener(v -> openChat(ses));
            r.setOnLongClickListener(v -> {
                chatOptions(ses);
                return true;
            });
            group.addView(r, full());
        }
        return group;
    }

    // ------------------------------------------------------------------ state panels

    private View statusRow(View iconView, String label) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 8), dp(this, 28), dp(this, 8), dp(this, 28));
        r.addView(iconView);
        TextView t = text(this, label, 14, MUTED);
        t.setPaddingRelative(dp(this, 12), 0, 0, 0);
        r.addView(t, weight1());
        return r;
    }

    private LinearLayout panel() {
        LinearLayout c = column(this);
        c.setBackground(rounded(this, CARD, 20));
        c.setPaddingRelative(dp(this, 18), dp(this, 18), dp(this, 18), dp(this, 18));
        return c;
    }

    private View errorPanel() {
        LinearLayout card = panel();
        card.addView(title(this, getString(R.string.projects_error_title), 17), full());
        TextView b = text(this, getString(R.string.projects_error_text), 14, TEXT2);
        b.setPaddingRelative(0, dp(this, 6), 0, 0);
        card.addView(b, full());
        Button retry = button(this, getString(R.string.signin_try_again), true);
        retry.setOnClickListener(v -> {
            renderLoading();
            refresh(true);
        });
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.topMargin = dp(this, 14);
        card.addView(retry, rp);
        return card;
    }

    private View emptyProjectsPanel() {
        LinearLayout card = panel();
        card.addView(iconTile(this, R.drawable.ms_folder));
        TextView t = title(this, getString(R.string.projects_empty_title), 18);
        t.setPaddingRelative(0, dp(this, 14), 0, 0);
        card.addView(t, full());
        TextView b = text(this, getString(R.string.projects_empty_text), 14, TEXT2);
        b.setPaddingRelative(0, dp(this, 6), 0, 0);
        b.setLineSpacing(0, 1.25f);
        card.addView(b, full());
        Button make = button(this, getString(R.string.projects_new_title), true);
        make.setOnClickListener(v -> ProjectsUi.editProjectSheet(this, null, made -> refresh(true)));
        LinearLayout.LayoutParams mp = full();
        mp.topMargin = dp(this, 16);
        card.addView(make, mp);
        return card;
    }

    // ------------------------------------------------------------------ chat & project actions

    private void openChat(Sessions.Session ses) {
        hub.select(ses);
        startActivity(new Intent(this, ChatActivity.class).putExtra("id", ses.id));
    }

    private void startNewChatIn(String projectId) {
        // Reuses MainActivity's existing new-chat flow; MainActivity tags only the resulting chat id's membership.
        startActivity(new Intent(this, MainActivity.class)
                .putExtra("projectNewChat", projectId)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
    }

    private ChatProjects.Project loadedProject(String id) {
        for (ChatProjects.Project p : projects) if (p.id.equals(id)) return p;
        return null;
    }

    private void chatOptions(Sessions.Session ses) {
        final String chatId = ses.id;
        LinearLayout c = column(this);
        sheetTitle(c, ses.label(), null);
        final Dialog d = bottomSheet(this, c);
        c.addView(ProjectsUi.menuSheetRow(this, getString(R.string.monitor_open_chat), TEXT, () -> {
            d.dismiss();
            Sessions.Session live = hub.sessions.find(chatId);
            if (live != null) openChat(live);
        }), full());
        c.addView(ProjectsUi.menuSheetRow(this, getString(R.string.projects_move_to), TEXT, () -> {
            d.dismiss();
            Sessions.Session live = hub.sessions.find(chatId);
            if (live != null) ProjectsUi.pickerForChat(this, live, () -> refresh(true));
        }), full());
        c.addView(ProjectsUi.menuSheetRow(this, getString(R.string.projects_remove_from), TEXT, () -> {
            d.dismiss();
            ProjectsUi.unassign(this, chatId, ok -> {
                if (ok) toast(getString(R.string.projects_removed_toast), Toast.LENGTH_SHORT);
                refresh(true);
            });
        }), full());
        d.show();
    }

    private void showProjectOptions() {
        if (openProjectId == null) return;
        final ChatProjects.Project p = loadedProject(openProjectId);
        if (p == null) {
            refresh(true);
            return;
        }
        LinearLayout c = column(this);
        sheetTitle(c, p.name, getString(R.string.projects_policy_note));
        final Dialog d = bottomSheet(this, c);
        c.addView(ProjectsUi.menuSheetRow(this, getString(R.string.projects_rename_title), TEXT, () -> {
            d.dismiss();
            ProjectsUi.editProjectSheet(this, p, made -> refresh(true));
        }), full());
        c.addView(ProjectsUi.menuSheetRow(this, getString(R.string.projects_add_chats), TEXT, () -> {
            d.dismiss();
            addChatsSheet(p.id);
        }), full());
        c.addView(ProjectsUi.menuSheetRow(this, getString(R.string.projects_new_chat), TEXT, () -> {
            d.dismiss();
            startNewChatIn(p.id);
        }), full());
        c.addView(ProjectsUi.menuSheetRow(this, getString(R.string.main_delete_action), ERR, () -> {
            d.dismiss();
            confirmDelete(p.id, p.name);
        }), full());
        d.show();
    }

    private void confirmDelete(String pid, String name) {
        Ui.confirmSheet(this, getString(R.string.projects_delete_title),
                getString(R.string.projects_delete_message, name),
                getString(R.string.main_delete_action), true, true, () -> ProjectsUi.IO.execute(() -> {
                    boolean ok;
                    try {
                        store.load(true);
                        store.delete(pid);
                        ok = true;
                    } catch (Exception e) {
                        ok = false;
                    }
                    final boolean done = ok;
                    ProjectsUi.main(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (done) {
                            toast(getString(R.string.projects_deleted_toast), Toast.LENGTH_SHORT);
                            if (openProjectId != null && openProjectId.equals(pid)) openProjectId = null;
                            syncChrome();
                            refresh(true);
                        } else {
                            toast(getString(R.string.projects_error_save), Toast.LENGTH_SHORT);
                        }
                    });
                }));
    }

    /** Multi-select sheet of unassigned, top-level, non-incognito chats; assigning never removes them from Chats. */
    private void addChatsSheet(String pid) {
        final List<Sessions.Session> candidates = new ArrayList<>();
        for (Sessions.Session s : hub.sessions.all)
            if (ProjectsLayout.offersForAdd(s.parent.isEmpty(), s.incognito, assignedByChat.get(s.id)))
                candidates.add(s);
        Collections.sort(candidates, (a, b) -> Long.compare(b.updated, a.updated));

        final LinearLayout c = column(this);
        sheetTitle(c, getString(R.string.projects_add_chats), getString(R.string.projects_add_sub));

        if (candidates.isEmpty()) {
            TextView empty = text(this, getString(R.string.projects_none_to_add), 14, MUTED);
            empty.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 16));
            c.addView(empty, full());
            Button close = button(this, getString(R.string.common_close), true);
            final Dialog only = bottomSheet(this, c);
            close.setOnClickListener(v -> only.dismiss());
            c.addView(close, full());
            only.show();
            return;
        }

        final Set<String> chosen = new LinkedHashSet<>();
        final String[] query = {""};
        final LinearLayout holder = column(this);
        final Button add = button(this, getString(R.string.projects_add_selected, 0), true);
        EditText search = searchBox(this, getString(R.string.projects_search_chats_hint), q -> {
            query[0] = q;
            rebuildCandidates(holder, add, chosen, candidates, query);
        });
        LinearLayout.LayoutParams sp = full();
        sp.topMargin = dp(this, 12);
        c.addView(search, sp);

        LinearLayout.LayoutParams hp = full();
        hp.topMargin = dp(this, 10);
        c.addView(holder, hp);

        LinearLayout footer = column(this);
        Button cancel = button(this, getString(android.R.string.cancel), false);
        add.setEnabled(false);
        final Dialog d = footerSheet(this, c, footer, false);
        cancel.setOnClickListener(v -> d.dismiss());
        add.setOnClickListener(v -> {
            if (chosen.isEmpty()) return;
            add.setEnabled(false);
            final List<String> ids = new ArrayList<>(chosen);
            ProjectsUi.IO.execute(() -> {
                boolean ok;
                try {
                    store.load(true);
                    store.assignAll(ids, pid);
                    ok = true;
                } catch (Exception e) {
                    ok = false;
                }
                final boolean done = ok;
                ProjectsUi.main(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!d.isShowing()) return;
                    if (done) {
                        d.dismiss();
                        toast(getString(R.string.projects_added_toast,
                                loadedProjectName(pid)), Toast.LENGTH_SHORT);
                        refresh(true);
                    } else {
                        add.setEnabled(true);
                        toast(getString(R.string.projects_error_save), Toast.LENGTH_SHORT);
                    }
                });
            });
        });
        footer.addView(sheetButtons(this, cancel, add), full());
        rebuildCandidates(holder, add, chosen, candidates, query);
        d.show();
    }

    private String loadedProjectName(String pid) {
        ChatProjects.Project p = loadedProject(pid);
        return p != null ? p.name : "";
    }

    private void rebuildCandidates(LinearLayout holder, Button add, Set<String> chosen, List<Sessions.Session> all,
                                   String[] query) {
        final String q = query[0];
        holder.removeAllViews();
        List<Sessions.Session> shown = new ArrayList<>();
        for (Sessions.Session s : all) {
            if (shown.size() >= 200) break; // like Ui.Rows: never build thousands of views in one sheet
            if (q.isEmpty() || s.label().toLowerCase(Locale.ROOT).contains(q)) shown.add(s);
        }

        if (shown.isEmpty()) {
            TextView none = text(this, getString(R.string.projects_no_chat_match), 13, MUTED);
            none.setPaddingRelative(dp(this, 8), dp(this, 14), dp(this, 8), dp(this, 14));
            holder.addView(none, full());
        } else {
            LinearLayout group = rowGroup(this, CARD, 60);
            for (Sessions.Session s : shown) {
                final String id = s.id;
                boolean on = chosen.contains(id);
                LinearLayout r = row(this);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPaddingRelative(dp(this, 14), dp(this, 10), dp(this, 14), dp(this, 10));
                r.setMinimumHeight(dp(this, 56));
                r.setBackgroundResource(ripple(this, false));
                r.addView(checkBox(on), new LinearLayout.LayoutParams(dp(this, 22), dp(this, 22)));

                LinearLayout mid = column(this);
                mid.setPaddingRelative(dp(this, 12), 0, 0, 0);
                mid.addView(single(text(this, s.label(), 15, TEXT)), full());
                TextView meta = single(text(this, Account.nameOf(s.backend) + " · " + MainActivity.ago(s.updated), 12, MUTED));
                meta.setPaddingRelative(0, dp(this, 2), 0, 0);
                mid.addView(meta, full());
                r.addView(mid, weight1());

                r.setOnClickListener(v -> {
                    if (chosen.contains(id)) chosen.remove(id);
                    else chosen.add(id);
                    rebuildCandidates(holder, add, chosen, all, query);
                });
                group.addView(r, full());
            }
            holder.addView(group, full());
        }
        add.setText(getString(R.string.projects_add_selected, chosen.size()));
        add.setEnabled(!chosen.isEmpty());
    }

    private View checkBox(boolean on) {
        FrameLayout f = new FrameLayout(this);
        GradientDrawable bg = outlined(this, on ? ACCENT : Color.TRANSPARENT, 6, on ? ACCENT : MUTED, 2);
        f.setBackground(bg);
        if (on) {
            android.widget.ImageView tick = icon(this, R.drawable.ms_check, ON_ACCENT, 16);
            f.addView(tick, new FrameLayout.LayoutParams(dp(this, 16), dp(this, 16), Gravity.CENTER));
        }
        return f;
    }

    private void toast(String s, int length) {
        if (!isFinishing()) Toast.makeText(this, s, length).show();
    }
}
