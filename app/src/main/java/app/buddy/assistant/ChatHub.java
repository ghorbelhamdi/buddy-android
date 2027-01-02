package app.buddy.assistant;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Chats shared by the app screens and the bubble. Runs on the main thread. */
final class ChatHub {
    interface Listener {
        void onChatsChanged();

        void onMessage(Sessions.Session ses, Sessions.Msg msg);
    }

    /** After this long with nothing from the agent, the run is given up on. */
    private static final long GIVE_UP_MS = 180000;
    /** A model on the user's own computer can read for minutes before its first word (no GPU big enough). */
    private static final long LOCAL_GIVE_UP_MS = 15 * 60_000;
    static final String TOOL_PREFIX = "mcp__phone__";
    private static ChatHub instance;

    final Sessions sessions;
    final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    private final List<Sessions.Session> viewing = new ArrayList<>();
    private String flash;
    /** The chat whose reply the flash shows. */
    private Sessions.Session flashChat;
    /** Receives buddy_procs / buddy_recent / buddy_transcript replies for the monitor screens. */
    interface MonitorListener {
        void onMonitor(JSONObject ev);
    }

    MonitorListener monitor;

    void onMonitorEvent(JSONObject ev) {
        if (monitor != null) monitor.onMonitor(ev);
    }

    /** Turn an existing Claude Code / Codex session into a Buddy chat that continues it. */
    Sessions.Session adopt(String backend, String agentSessionId, String title) {
        Sessions.Session s = sessions.create(backend);
        s.wantsOwn = false; // (its agent's conversation is where it was started: the folder doesn't change under it)
        s.title = title == null ? "" : title;
        try {
            Helper.run(app, "adopt", s.id, backend, agentSessionId);
        } catch (Exception e) {
            add(s, Kind.ERROR, e.getMessage());
        }
        add(s, Kind.STEP, app.getString(R.string.hub_continuing, s.brainName()));
        changed();
        return s;
    }

    /** The line a scheduled run with nothing to report ends with (see Schedules.start): no notification then. */
    static final String QUIET = "[QUIET]";

    static synchronized ChatHub get(Context c) {
        if (Edition.MCP) throw new IllegalStateException("Buddy MCP has no chats"); // (see BuddyCore.get)
        if (instance == null) {
            instance = new ChatHub(c.getApplicationContext());
            instance.startUp(); // (with instance set: what it changes calls get() again, which must find this one)
        }
        return instance;
    }

    private ChatHub(Context app) {
        this.app = app;
        // (2.5.0: the team took over from sub-agents; switched off in Settings, its tools are off too)
        Prefs.carryTool(app, "delegate", "team", "team_change", "team_start");
        Prefs.carryTool(app, "subagents");
        sessions = new Sessions(app);
        // a chat still marked working when Buddy starts was cut off: Android closed Buddy (an update, low memory), and
        // its agent with it
        for (String id : Prefs.busyChats(app)) {
            Sessions.Session s = sessions.find(id);
            Prefs.setBusy(app, id, false);
            if (s == null) continue;
            s.interrupted = true;
            sessions.add(s, Kind.STEP, app.getString(R.string.hub_interrupted), null);
            cutOff.add(id);
        }
    }

    /** The chats that were at work when Buddy ended (until leftRuns has looked at them). */
    private final List<String> cutOff = new ArrayList<>();

    /** Right after the hub is made (get): incognito chats go, and folders nobody has any more. */
    private void startUp() {
        // incognito chats don't outlive Buddy: they go as any incognito chat's delete takes them, with what their agent
        // kept of them, their own folders and their attachments
        List<String> forgetting = new ArrayList<>();
        // (all of them as one group: one doesn't keep another's folder or attachments, a fork's say)
        for (Sessions.Session s : sessions.all) if (s.incognito) groupOf(s, deletingGroup);
        try {
            for (Sessions.Session s : new ArrayList<>(sessions.all)) {
                if (!s.incognito || sessions.find(s.id) == null) continue;
                forgetting.add(s.id); // its folder is the delete's to remove: it reads it first
                for (Sessions.Session h : new ArrayList<>(sessions.all)) if (h.parent.equals(s.id)) forgetting.add(h.id);
                delete(s, true, true);
            }
        } finally {
            deletingGroup.clear();
        }
        // and what an incognito chat deleted before left behind, its removal never confirmed (see PrivateLeft); not
        // the ones deleted just now, whose removal is under way
        for (PrivateLeft.Entry e : PrivateLeft.all(app)) {
            if (forgetting.contains(e.id)) continue;
            Sessions.Session back = sessions.find(e.id);
            if (back != null) {
                // (a backup from before it went incognito brought it back: a chat like any other, and in backups again)
                if (!back.incognito && back.parent.isEmpty()) PrivateLeft.back(app, e.id);
                continue;
            }
            forgetting.add(e.id);
            if (!PrivateLeft.isDone(app, e.id, "forget") && Linux.installed(app)) {
                try {
                    forget(e.id);
                } catch (Exception ignored) {
                }
            }
            if (!PrivateLeft.isDone(app, e.id, "folders")) removePrivateFolders(e.id, e.folders, true);
        }
        pruneLinux(forgetting);
        leftRuns();
        // sub-agents from before 2.5.0, when the team took over from them: nothing ends them any more, so they go
        // now (their reports went back long ago; Buddy starts with none running)
        main.post(() -> {
            for (Sessions.Session s : new ArrayList<>(sessions.all)) if (!s.parent.isEmpty() && s.member.isEmpty()) delete(s);
        });
    }

    /**
     * The runs of the chats that were at work when Buddy ended: one whose proot Android ended with Buddy can neither work
     * nor end, and would hold the chat's next message up, so the helper takes it away. One in good health goes on (see
     * buddy-run, reap-orphan). And a chat a backup brought back after it was deleted is there again: without the mark
     * its delete left, which refuses every run of it.
     */
    private void leftRuns() {
        List<String> left = new ArrayList<>(cutOff);
        cutOff.clear();
        if (!Linux.installed(app)) return;
        String[] gone = new java.io.File(Linux.root(app), "root/.buddy/gone").list();
        for (String id : gone == null ? new String[0] : gone) {
            if (sessions.find(id) != null) LinuxPath.delete(Linux.root(app), "root/.buddy/gone/" + id);
        }
        for (String id : left) {
            if (sessions.find(id) == null) continue; // (incognito: its delete ends its run)
            try {
                Helper.run(app, "reap-orphan", id);
            } catch (Exception ignored) { // (the chat's next message sees to it)
            }
        }
    }

    /**
     * Removes the folders in Buddy's Linux of chats Buddy no longer has (before 2.2.26 the 21st chat dropped the oldest,
     * but its folder stayed), once per version of Buddy. Only when every chat was read, so one that failed to read
     * keeps its agent's session; chats being forgotten (incognito) keep theirs for their own delete, which reads it.
     */
    private void pruneLinux(List<String> forgetting) {
        if (!sessions.complete || sessions.all.isEmpty() || !Linux.installed(app)) return;
        if (Prefs.prunedFor(app) == BuildInfo.VERSION_CODE) return;
        StringBuilder ids = new StringBuilder();
        List<String> keep = new ArrayList<>(forgetting);
        for (Sessions.Session s : sessions.all) keep.add(s.id);
        for (String id : keep) {
            if (!id.matches("[0-9a-f]{12}")) return; // not one Buddy made: better keep everything
            if (ids.length() > 0) ids.append(',');
            ids.append(id);
        }
        try {
            Helper.run(app, "prune", ids.toString());
            Prefs.setPrunedFor(app, BuildInfo.VERSION_CODE);
        } catch (Exception ignored) {
        }
    }

    /**
     * A new chat's first message stands in as its name at once; when its first run is over, the small-jobs model of the
     * chat's own agent is asked for a short one (Reviewer.title). text: that message. Kept until then, or not at all:
     * incognito chats, teams and sub-agents, and messages short enough to be a name already.
     */
    private static void nameLater(Sessions.Session ses, String text) {
        ses.nameFrom = null; // (an earlier try's, whose message didn't go)
        if (ses.incognito || ses.team != null || !ses.parent.isEmpty() || text.trim().length() <= 25) return;
        if (ses.title.equals(Sessions.autoTitle(text, null))) ses.nameFrom = text.trim(); // (not one named after a file)
    }

    /** The chat's first run is over (not stopped or failed: then its agent may be at its limit, and nothing is asked). */
    private void nameNow(final Sessions.Session ses) {
        final String from = ses.nameFrom, first = ses.title;
        ses.nameFrom = null;
        if (from == null || ses.outcome != null || ses.incognito || !Reviewer.names(app, ses)) return;
        final String harness = ses.backend;
        if (Edition.ON_DEMAND_SERVICE) CoreService.need(app, CoreService.Why.RUN, "name " + ses.id, null); // (part of the run)
        new Thread(() -> {
            final String t = Reviewer.title(app, harness, from);
            if (Edition.ON_DEMAND_SERVICE) CoreService.release(app, CoreService.Why.RUN, "name " + ses.id);
            if (t == null) return;
            main.post(() -> {
                if (!ses.title.equals(first) || sessions.find(ses.id) != ses) return; // renamed meanwhile, or gone
                ses.title = t;
                ses.autoNamed = true;
                sessions.save(ses);
                changed();
            });
        }, "chat-title").start();
    }

    /** A chat's name in the list; empty goes back to its first message's. */
    void rename(Sessions.Session ses, String title) {
        String t = title.trim().replace('\n', ' ');
        if (t.isEmpty()) { // as it was named: the first message the chat still has (it keeps its last 150)
            for (Sessions.Msg m : ses.messages) {
                if (m.kind != Kind.USER) continue;
                t = Sessions.autoTitle(m.text, m.files);
                break;
            }
        }
        ses.title = t;
        ses.autoNamed = false;
        ses.nameFrom = null;
        sessions.save(ses);
        changed();
    }

    /** Pinned chats stay at the top of the list; pinning brings an archived chat back. */
    void setPinned(Sessions.Session ses, boolean on) {
        ses.pinned = on;
        if (on) ses.archived = false;
        if (on) ses.editCopy = false; // (taken back into use: see Session.editCopy)
        sessions.save(ses);
        changed();
    }

    /** An archived chat leaves the list, the bubble and sharing, and keeps its schedules and history. */
    void setArchived(Sessions.Session ses, boolean on) {
        if (on) endWait(ses); // (Auto's wait for a free agent ends with it)
        ses.archived = on;
        if (!on) ses.editCopy = false; // (taken back into use: see Session.editCopy)
        if (on) ses.pinned = false;
        if (on && sessions.current == ses) { // the bubble shows the current chat: one that isn't archived
            for (Sessions.Session s : sessions.all) {
                if (s.archived) continue;
                sessions.select(s);
                break;
            }
        }
        sessions.save(ses);
        changed();
    }

    /** After a cut-off run: the agent checks what's done and goes on. */
    String resume(Sessions.Session ses) {
        boolean was = userSend;
        userSend = true; // (the user's tap: in a chat set to Auto, Auto picks the route, and a limit hands it on)
        resuming = true;
        // (cut off on a model that isn't a small one, which needs no liteAsk, and the chat was put on the small one since)
        if (Lite.small(ses) && ses.liteAsk.isEmpty()) {
            int at = askedAt(ses);
            Sessions.Msg m = at < ses.messages.size() ? ses.messages.get(at) : null;
            if (m != null && m.text != null && !othersWords(m)) ses.liteAsk = m.text.trim();
        }
        // (lite: the agent starts a conversation of its own, with no record of the task: it is told the task again)
        boolean lite = Lite.on(ses) && !ses.liteAsk.isEmpty();
        // (the small model, told all that before its task, asked what it should do)
        String go = lite && Lite.small(ses) ? again(ses)
                : "(From Buddy, not the user) Android closed Buddy "
                + "in the middle of your last task, and stopped you with it. Check what is already done ("
                + (Edition.screenReady() ? "the screen, the " : "the ") + (lite ? "files" : "files, the conversation so far") + "), then carry on from where you stopped. Don't "
                + "redo steps that already happened, such as sending a message again."
                + (lite ? "\n\nThe task you were doing:\n\n" + ses.liteAsk : "");
        try {
            return send(ses, app.getString(R.string.hub_resume_message), null, go, false, false);
        } finally {
            userSend = was;
            resuming = false;
        }
    }

    /** While Continue sends (main thread): in a chat on Auto, the route it was on carries on when it can. */
    private boolean resuming;

    void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** The chat whose own screen (ChatActivity) is in front, or null. */
    private Sessions.Session onScreen;

    void setOnScreen(Sessions.Session ses, boolean on) {
        if (on) onScreen = ses;
        else if (onScreen == ses) onScreen = null;
    }

    /**
     * This chat's own screen is in front with nothing over it (a sheet or dialog takes its window's focus, and the
     * card under it would not be seen): a card for it shows there, so the bubble's panel need not open over it.
     */
    boolean onScreen(Sessions.Session ses) {
        return ses != null && ses == onScreen;
    }

    void setViewing(Sessions.Session ses, boolean on) {
        if (on) {
            viewing.add(ses);
            ses.unread = false;
            RunNotices.seen(app, ses.id);
        } else {
            viewing.remove(ses);
        }
        BuddyCore.get().viewChanged(); // a card shown in the chat needs no notification while it's open, and one after
        changed();
    }

    /** Is this chat open on a screen of Buddy's (its own, or the bubble's panel), whatever is over it now? */
    boolean viewing(Sessions.Session ses) {
        return ses != null && viewing.contains(ses);
    }

    /**
     * Buddy Code has no bubble to say that a chat is done while the user is in another app or another chat, so a
     * notification does. Not when they stopped it, when a live call reads the answer aloud, when the chat's team
     * has more to come, or for a notification rule's run that went well (one that failed: unless the rule tells it).
     */
    private boolean left(Sessions.Session ses) {
        return Edition.PLAY && !viewing.contains(ses) && !"stopped".equals(ses.outcome) && CodexLive.session() != ses
                && !Team.moreToCome(this, ses) && (!Triggers.ruleRun(ses.id) || "failed".equals(ses.outcome));
    }

    /** Is any chat open on a screen of Buddy's? */
    boolean viewingAny() {
        return !viewing.isEmpty();
    }

    Sessions.Session create(String backend) {
        return create(backend, true);
    }

    /** A new chat; select: make it the one the bubble shows (a rule's chat doesn't take over the bubble). */
    Sessions.Session create(String backend, boolean select) {
        Sessions.Session s = sessions.create(backend, select);
        changed();
        return s;
    }

    /** A new chat from a New chat sheet, with Linux tools as its switch says (the others get the Settings default). */
    Sessions.Session create(String backend, boolean select, boolean dev) {
        Sessions.Session s = sessions.create(backend, select, dev);
        changed();
        return s;
    }

    void select(Sessions.Session s) {
        sessions.select(s);
        changed();
    }

    void delete(Sessions.Session s) {
        delete(s, false);
    }

    /**
     * withFolder: the chat's own folder goes too (the user's tick on the delete sheet). Without it the folder stays
     * unless it's empty, or the chat is incognito, which leaves nothing behind. Never a project folder, and never
     * one another chat works in.
     */
    void delete(Sessions.Session s, boolean withFolder) {
        delete(s, withFolder, false);
    }

    /** What the helper couldn't remove of the agents' records, from chats deleted together: shown once, as it came. */
    private final StringBuilder notForgotten = new StringBuilder();

    /**
     * Deletes a chat's folder in Linux with its agents' records of the conversation. What couldn't be removed is shown
     * as the helper wrote it down (forget-failed-<chat>, exit 3); nothing is tried again.
     */
    /** The chats whose forget runs now: one at a time for a chat (two would race on its folder). */
    private final java.util.Set<String> forgetRuns = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private void forget(final String id) {
        if (!forgetRuns.add(id)) return;
        try {
            forgetRun(id);
        } catch (RuntimeException e) {
            forgetRuns.remove(id);
            throw e;
        }
    }

    private void forgetRun(final String id) {
        Helper.run(app, code -> {
            forgetRuns.remove(id);
            if (code == 0) PrivateLeft.done(app, id, "forget"); // (an incognito chat's: confirmed gone)
            if (code != 3) return;
            String f = "root/.buddy/forget-failed-" + id, said = LinuxPath.text(Linux.root(app), f, 8001);
            if (said == null) return; // (nothing written down: not a removal that failed)
            LinuxPath.delete(Linux.root(app), f);
            said = said.trim();
            if (said.isEmpty()) return;
            if (said.length() > 2000) said = said.substring(0, 2000) + "…";
            final String text = said;
            main.post(() -> {
                boolean first = notForgotten.length() == 0;
                if (!first) notForgotten.append('\n');
                notForgotten.append(text);
                if (first) main.postDelayed(() -> { // (a chat's team members are deleted with it: one message for all)
                    android.widget.Toast.makeText(app, app.getString(R.string.delete_record_failed, notForgotten.toString()),
                            android.widget.Toast.LENGTH_LONG).show();
                    notForgotten.setLength(0);
                }, 1500);
            });
        }, "delete", id, "forget");
    }

    /**
     * forget: its agent's own records of the conversation go too (the user's choice on the delete sheet). An incognito
     * chat always forgets: its folder, with the ids its agent's records are found by, goes now, so nothing could
     * remove them later.
     */
    void delete(Sessions.Session s, boolean withFolder, boolean forget) {
        // a chat and its members and helpers go together: none of them keeps another's folder or attachments
        boolean outer = deletingGroup.isEmpty();
        if (outer) groupOf(s, deletingGroup);
        try {
            deleteOne(s, withFolder, forget);
        } finally {
            if (outer) deletingGroup.clear();
        }
    }

    /** The chats deleted together now (see delete): "another chat uses it" doesn't count them. Main thread. */
    private final java.util.Set<Sessions.Session> deletingGroup = new java.util.HashSet<>();

    /** A chat, its members and helpers, theirs, into the set. */
    private void groupOf(Sessions.Session s, java.util.Set<Sessions.Session> into) {
        if (!into.add(s)) return;
        for (Sessions.Session o : new ArrayList<>(sessions.all)) if (o.parent.equals(s.id)) groupOf(o, into);
    }

    private void deleteOne(Sessions.Session s, boolean withFolder, boolean forget) {
        // an incognito chat (or a member or helper of one) leaves nothing: what it has in Linux is listed until its
        // removal is confirmed (a backup leaves it out meanwhile, and the next start tries again), its attachments go
        Sessions.Session top = s.parent.isEmpty() ? s : sessions.find(s.parent);
        final boolean hidden = s.incognito || top != null && top.incognito;
        final boolean forgetAll = forget || hidden;
        List<String> privateFolders = new ArrayList<>(), inUse = new ArrayList<>();
        if (hidden) {
            // its own folder, only that: one an incognito fork still works in is handed to the fork (it goes with the
            // last of them), or, with the fork in a folder below it, listed for a later start; one a chat that isn't
            // incognito works in stays
            if (s.ownFolder && FilePlaces.isOwnPath(s.folder)) {
                if (folderUsers(s) == 0) privateFolders.add(s.folder);
                else if (handFolder(s, s.folder)) inUse.add(s.folder);
            }
            // (and the one it made before it moved to a project: an incognito fork still there gets that one)
            if (FilePlaces.isOwnPath(s.madeFolder) && !s.madeFolder.equals(s.folder)) {
                if (!folderTaken(s, s.madeFolder)) privateFolders.add(s.madeFolder);
                else if (handFolder(s, s.madeFolder)) inUse.add(s.madeFolder);
            }
            // (a helper's or a look-up member's scratch folder, listed too until it is gone)
            if (!s.parent.isEmpty() && Linux.installed(app)) privateFolders.add(BackupPlan.helperFolder(s.id));
            // (and its team's, where the members of a chat without a folder work)
            String team = BackupPlan.teamFolder(s.id);
            if (s.parent.isEmpty() && Linux.installed(app) && (!Team.all(this, s.id).isEmpty()
                    || new java.io.File(Linux.root(app), "root/.buddy/work/" + team).exists())) {
                int use = folderUse(s.id, team);
                if (use == 0) privateFolders.add(team);
                else if (use == 1) inUse.add(team);
            }
            List<String> listed = new ArrayList<>(privateFolders);
            listed.addAll(inUse);
            Backup.goes(app, s);
            PrivateLeft.begin(app, s.id, listed);
            Triggers.forget(app, s.id);
            dropAttachments(s);
        } else if (!s.folder.isEmpty()) PrivateLeft.keep(app, s.folder); // (what it leaves there is the user's)
        final java.io.File own = hidden ? null : ownFolderOf(s);
        final boolean all = withFolder || s.incognito;
        final String rel = s.folder;
        savedFiles.remove(s.id);
        if (s.running) { // (stopped below; its end won't be heard of for a chat that's gone: over now, its screen with it)
            s.running = false;
            Prefs.setBusy(app, s.id, false);
            Hidden.close(app, s.id);
        }
        if (CodexLive.on(s)) CodexLive.end(null);
        StepLog.deleteChat(app, s.id);
        FullFeatures full = Edition.full();
        if (full != null) full.chatDeleted(s.id);
        ScreenLayer screen = BuddyCore.get().screen();
        if (screen != null) screen.control(ScreenLayer.FORGET, s.id); // (steps of it noted in the app that lends the screen)
        LinuxFiles.cancel(s.id);
        try { // and what the Files screen was copying into the chat's own folders: they go with it
            LinuxFiles.cancelUnder(FilePlaces.chat(app, s.id));
        } catch (java.io.IOException ignored) {
        }
        // files sent to Linux tools stay if the chat says so (not an incognito one's: it leaves nothing behind)
        if (s.keepFiles && !s.incognito && s.parent.isEmpty() && Linux.installed(app)) LinuxFiles.keepAfterChat(app, s.id);
        try {
            if (forgetAll) forget(s.id);
            else Helper.run(app, "delete", s.id);
        } catch (Exception ignored) {
        }
        viewing.remove(s);
        Team.releaseApps(s.id);
        // (a team member's own folder is the user's work: it stays; one that only looked things up has a helper's; an
        // incognito one's goes below)
        if (!hidden && !s.parent.isEmpty() && s.dev && (s.member.isEmpty() || !s.works)) { // a helper's own folder goes with it
            final String dir = Helpers.folder(s.id);
            new Thread(() -> {
                try {
                    Linux.exec(app, "rm -rf " + dir, 30);
                } catch (Exception ignored) {
                }
            }).start();
        }
        if (s.parent.isEmpty()) { // its helpers and its team's members go with it
            for (Sessions.Session h : Helpers.of(this, s.id)) delete(h, false, forgetAll);
            for (Sessions.Session h : Team.all(this, s.id)) delete(h, false, forgetAll);
        }
        // (after its run and its members' were stopped above)
        if (hidden) removePrivateFolders(s.id, privateFolders, inUse.isEmpty());
        if (own != null) { // (after its run and its members' were stopped above: nothing writes into it any more)
            new Thread(() -> {
                if (!all) {
                    dropEmpty(own); // (only when no file is in it)
                    return;
                }
                try { // (inside Linux, as its other deletes: links in it aren't followed out of it)
                    String out = Linux.exec(app, "cd /root/.buddy/work && rm -rf -- '" + rel.replace("'", "'\\''") + "'", 300);
                    if (!out.trim().endsWith("[exit 0]")) android.util.Log.w("Buddy", "own folder not removed: " + out.trim());
                } catch (Exception e) {
                    android.util.Log.w("Buddy", "own folder not removed: " + e.getMessage());
                }
            }, "own-folder").start();
        }
        sessions.remove(s);
        Schedules.cancelAll(app, s);
        Events.forget(app, s.id);
        McpServer.forget(s.id); // (its latest run's token, kept for Stop and the notes: one more for each chat otherwise)
        changed();
    }

    /** Sends a message. Returns an error text, or null when sent. */
    String send(final Sessions.Session ses, String text) {
        return send(ses, text, null);
    }

    /** Sends a message with attachments (ids from Attachments); the helper fetches them before the agent runs. */
    String send(final Sessions.Session ses, String text, List<String> files) {
        boolean was = userSend;
        userSend = true; // (the user's own message: in a chat set to Auto, Auto picks where it goes)
        try {
            switchNow(ses, false); // (a pick that waited for the work to end: the user's next message is that end at the latest)
            String skill = ses.running ? null : Skills.prompt(app, ses.backend, text); // "/name …": a skill picked with /
            if (skill != null) return send(ses, text, files, skill, false, false);
            return send(ses, text, files, (String) null);
        } finally {
            userSend = was;
        }
    }

    /** While a message of the user's own is sent (main thread): see Auto. */
    private boolean userSend;

    /**
     * A message with files in the chat's Linux tools (see LinuxFiles): the chat shows them as chips, the agent gets
     * where they are after the message (one path a line: a name can have spaces).
     */
    String send(final Sessions.Session ses, String text, List<String> files, List<String> linux) {
        if (linux == null || linux.isEmpty()) return send(ses, text, files);
        if (ses.running) return app.getString(R.string.hub_still_working_attachments);
        switchNow(ses, false);
        String skill = Skills.prompt(app, ses.backend, text);
        String forAgent = withLinux(skill != null ? skill : text, linux);
        sendingLinux = linux; // (main thread: the message made in there takes them, before the chat hears of it)
        boolean was = userSend;
        userSend = true;
        try {
            return send(ses, text, files, forAgent, false, false);
        } finally {
            sendingLinux = null;
            userSend = was;
        }
    }

    private List<String> sendingLinux;

    /** What the agent gets of a message with files and no words. */
    private static final String LOOK_ATTACHED = "Have a look at what I attached.";

    /** A message with where its files in the chat's Linux tools are. */
    private static String withLinux(String text, List<String> linux) {
        return (text.isEmpty() ? "Have a look at these files." : text) + "\n\nFiles in Linux tools:\n"
                + android.text.TextUtils.join("\n", linux);
    }

    /** A notification rule's run (see Triggers): the chat shows a short line, the agent gets the whole prompt. */
    String sendFromRule(Sessions.Session ses, String shown, String prompt) {
        return send(ses, shown, null, prompt, false);
    }

    /**
     * "Check again" in a rule's chat (see Triggers.recheck): the user's own run, but over other people's messages, so
     * without shell, files or web like a rule's.
     */
    String sendRecheck(Sessions.Session ses, String shown, String prompt) {
        return send(ses, shown, null, prompt, false, true);
    }

    /**
     * A scheduled task's run (see Schedules): the user's saved message, shown as theirs and marked "Scheduled", with
     * the chat's own settings (Linux tools included). The agent gets it with a line saying when and why it came.
     * byAgent: one the agent scheduled for itself.
     */
    String sendScheduled(Sessions.Session ses, String text, String prompt, boolean byAgent) {
        if (ses.running) return app.getString(R.string.schedule_skip_running);
        String err = send(ses, text, null, prompt, true);
        if (err == null && byAgent) {
            int i = ses.messages.size() - 1;
            while (i > 0 && ses.messages.get(i).kind != Kind.USER) i--;
            ses.messages.get(i).byAgent = true;
            sessions.save(ses);
        }
        return err;
    }

    /** A helper's one run (see Helpers): the chat shows its task, the agent gets it with the helper's rules. */
    String sendHelper(Sessions.Session ses, String shown, String prompt) {
        return send(ses, shown, null, prompt, false, false);
    }

    /** A team's member is told something (see Team.tell): its chat shows the words, its agent gets them with who they are from. */
    String sendMember(Sessions.Session ses, String shown, List<String> files, String prompt) {
        return sendMember(ses, shown, files, prompt, null);
    }

    /** linux: files in Linux tools, chips on the member's message (the prompt has their paths). */
    String sendMember(Sessions.Session ses, String shown, List<String> files, String prompt, List<String> linux) {
        if (ses.running) return addNote(ses, shown); // (it gets it with its next step, as any chat does)
        if (linux == null || linux.isEmpty()) return send(ses, shown, files, prompt, false, false);
        sendingLinux = linux;
        try {
            return send(ses, shown, files, prompt, false, false);
        } finally {
            sendingLinux = null;
        }
    }

    /**
     * A message in a chat with a team, to the ones the user ticked (Team.LEADER and members' ids; none: the leader).
     * The leader gets it as any message; each member ticked gets it too, directly, and what it answers shows in the
     * chat. Without the leader the chat's own agent doesn't run: it hears of it with its next turn (Team.digest).
     */
    String sendTeam(final Sessions.Session ses, String text, List<String> files, List<String> linux, java.util.Collection<String> to) {
        Team t = ses.team;
        if (t == null || !ses.parent.isEmpty()) return send(ses, text, files, linux);
        List<Team.Member> members = new ArrayList<>();
        boolean leader = to == null || to.isEmpty() || to.contains(Team.LEADER);
        if (to != null) for (Team.Member m : t.members) if (to.contains(m.id)) members.add(m);
        if (members.isEmpty()) leader = true;
        StringBuilder names = new StringBuilder(leader ? app.getString(R.string.team_leader) : "");
        for (Team.Member m : members) names.append(names.length() > 0 ? ", " : "").append(m.name);
        boolean hasFiles = files != null && !files.isEmpty(), hasLinux = linux != null && !linux.isEmpty();
        if (text.isEmpty() && !hasFiles && !hasLinux) return null;
        // (the leader's agent too, when the message goes to it: it doesn't start while that agent is being updated)
        if (leader && !ses.running && AgentUpdates.updating(ses.backend))
            return AgentUpdates.wait(app, ses.backend);
        for (Team.Member m : members) { // checked before anything is sent: all of them get it, or none
            if (!SetupState.signedIn(app, m.agent)) return app.getString(R.string.team_not_signed_in, m.name, Account.nameOf(m.agent));
            if (AgentUpdates.updating(m.agent)) return AgentUpdates.wait(app, m.agent);
            Sessions.Session h = Team.session(this, ses.id, m.id);
            if (h != null && h.running && (hasFiles || hasLinux)) return app.getString(R.string.hub_still_working_attachments);
        }
        sendingTo = names.toString();
        sendingToLeader = leader;
        try {
            if (leader) {
                sendingAlso = members.isEmpty() ? null : names.substring(names.indexOf(", ") + 2);
                boolean note = ses.running;
                String err = send(ses, text, files, linux);
                if (err != null) return err;
                if (note && sendingAlso != null) { // (the leader works: the message is a note, which says it too)
                    synchronized (ses.notes) {
                        int i = ses.notes.size() - 1;
                        if (i >= 0) ses.notes.set(i, ses.notes.get(i) + "\n[This also went to " + sendingAlso
                                + " directly: what they answer shows in the chat, so don't pass it on to them.]");
                    }
                }
            } else { // only members: the chat shows the message, its own agent doesn't run
                // (the chat's folder first: the members' folders are in it, and they'd start in the shared workspace)
                settleOwn(ses, text, files);
                if (ses.archived) ses.archived = false;
                ses.carriedOn = 0; // (the user's word: the leader may carry on by itself again)
                sessions.add(ses, Kind.USER, text, hasFiles ? new ArrayList<>(files) : null);
                Sessions.Msg um = ses.messages.get(ses.messages.size() - 1);
                um.to = sendingTo;
                um.toLeader = false;
                if (hasLinux) um.linux.addAll(linux);
                sessions.save(ses);
                for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, um);
            }
        } finally {
            sendingTo = null;
            sendingAlso = null;
        }
        StringBuilder errors = new StringBuilder();
        for (Team.Member m : members) {
            String err = Team.tell(this, ses, m, null, text, hasFiles ? new ArrayList<>(files) : null, hasLinux ? new ArrayList<>(linux) : null);
            if (err != null) errors.append(errors.length() > 0 ? "\n" : "").append(m.name).append(": ").append(err);
        }
        changed();
        // (the message is in the chat by now: what didn't reach a member is said there, not as an unsent message)
        if (errors.length() > 0) add(ses, Kind.ERROR, errors.toString());
        return null;
    }

    /**
     * What the user writes in a chat (the chat screen, the bubble): a member's own chat gets it as a message ticked for
     * that member in the team's chat, a team's chat sends it to the ones in to (none: the leader), any other chat as it
     * is. files, linux, to: null for none. Returns an error text, or null when sent.
     */
    String sendFromUser(Sessions.Session ses, String text, List<String> files, List<String> linux, java.util.Collection<String> to) {
        Sessions.Session lead = ses.member.isEmpty() ? null : sessions.find(ses.parent);
        Team.Member me = lead == null || lead.team == null ? null : lead.team.byId(ses.member);
        if (me != null) // (files in Linux tools: chips on the message, their paths to its agent, as sendTeam gives them)
            return Team.tell(this, lead, me, null, text, files == null ? null : new ArrayList<>(files), linux);
        if (ses.team != null && ses.parent.isEmpty()) return sendTeam(ses, text, files, linux, to);
        return send(ses, text, files, linux);
    }

    /** Turns a chat's team on, and has its agent ask the user the rest (what each member is for, the hand-off, rules). */
    String startTeam(Sessions.Session ses, Team team) {
        return startTeam(ses, team, Team.interview(team));
    }

    /** interview: what the leader asks the user once the team is on (null: nothing left to ask, it is just on). */
    String startTeam(Sessions.Session ses, Team team, String interview) {
        Team.Draft draft = ses.teamDraft; // (setTeam drops it: back on failure, with what the user had said)
        setTeam(ses, team, null);
        if (interview == null) return null;
        boolean untitled = ses.title.isEmpty();
        String err = send(ses, app.getString(Team.KICKOFF.equals(interview) ? R.string.team_started_go : R.string.team_setup_sent),
                null, interview, false, false);
        if (err != null) { // the leader couldn't ask the rest: the team isn't on (the setup starts from it next time)
            ses.team = null;
            ses.lastTeam = team;
            ses.teamDraft = draft;
            Sessions.Msg last = ses.messages.isEmpty() ? null : ses.messages.get(ses.messages.size() - 1);
            if (last != null && last.kind == Kind.NOTE) ses.messages.remove(ses.messages.size() - 1); // ("Team on")
            sessions.save(ses);
            changed();
            return err;
        }
        // (the chat isn't named after this line: its first own message names it, as in any chat)
        if (untitled && !ses.title.isEmpty()) {
            ses.title = "";
            sessions.save(ses);
            changed();
        }
        return err;
    }

    /** Members' answers a run of the leader is told of (main thread): heard once that run has started. */
    private final List<Sessions.Msg> heardNow = new ArrayList<>();

    /**
     * A team the user set up from one they asked for in the chat: started once the leader's turn is over (it was told
     * to end it), up to half an hour; still working then, the team is on all the same and its next turn's brief says so.
     * Main thread.
     */
    void startTeamWhenFree(final Sessions.Session ses, final Team team, final String ask, final String agent, final String model) {
        final int[] waited = {0};
        main.post(new Runnable() {
            @Override
            public void run() {
                if (ses.team != null || !sessions.all.contains(ses)) return;
                if (Team.working(ChatHub.this, ses) && waited[0]++ < 1800) { // (up to half an hour: it was told to end its turn)
                    main.postDelayed(this, 1000);
                    return;
                }
                if (Team.working(ChatHub.this, ses)) {
                    setTeam(ses, team, null); // still working: on all the same, its next turn's brief says so
                    // (another agent or model for it can't be set while it works: said so)
                    // (a note comes in a tool's answer, with no brief: the kickoff names the team itself there)
                    if (ask != null && ses.running) addNote(ses, Team.KICKOFF.equals(ask)
                            ? "[The user set up the team you proposed and started it. " + Team.brief(team, ses).trim()
                            + " Carry on now with what they asked for before the setup, with the team: they won't say it again.]"
                            : ask);
                    boolean other = !agent.equals(ses.backend) || !model.equals(ses.model == null ? "" : ses.model);
                    if (other) note(ses, Kind.NOTE, app.getString(R.string.team_started_busy_agent));
                    return;
                }
                if (!agent.equals(ses.backend)) switchAgent(ses, agent);
                if (!model.equals(ses.model == null ? "" : ses.model)) setModel(ses, model);
                String err = startTeam(ses, team, ask);
                if (err != null) note(ses, Kind.ERROR, err);
            }
        });
    }

    /** While sendTeam sends (main thread): who the message goes to, for the message made in there. */
    private String sendingTo, sendingAlso;
    /** The message being sent is Buddy's own line to the leader (Team.carryOn): a note in the chat, not the user's. */
    private boolean sendingOwn;

    /**
     * The leader carries on by itself (see Team.carryOn): the chat shows line as a note, the leader gets prompt with
     * its digest. Not when it can't start (said in the chat then, as any failed send).
     */
    void carryOn(Sessions.Session ses, String line, String prompt) {
        if (ses.running) return;
        // (a scheduled run's turn: scheduled still, with its wait for an unlock and its end told when it is over)
        boolean scheduled = ses.carryScheduled, quiet = ses.carryQuiet;
        ses.carryScheduled = false;
        sendingOwn = true;
        String err;
        try {
            err = send(ses, line, null, prompt, scheduled, false);
        } finally {
            sendingOwn = false;
        }
        if (err != null) {
            note(ses, Kind.ERROR, err);
            if (scheduled) RunNotices.notifyEnded(app, ses);
        } else if (scheduled) {
            ses.quietRun = quiet;
            Schedules.carriedOn(app, ses);
        }
    }
    private boolean sendingToLeader = true;

    /**
     * A member's answer (or its error, as it came) in the team's chat: under the member's name and colour, with the
     * message it answers. Main thread.
     */
    Sessions.Msg addFrom(Sessions.Session parent, Kind kind, String text, List<String> files, Team.Member m, String quoteFrom, String quote) {
        if (!sessions.all.contains(parent)) return null;
        sessions.add(parent, kind, text, files);
        Sessions.Msg msg = parent.messages.get(parent.messages.size() - 1);
        msg.from = m.id;
        msg.fromName = m.name;
        msg.fromOn = m.on();
        msg.color = m.color;
        msg.quoteFrom = quoteFrom == null ? "" : quoteFrom;
        msg.quote = clip(quote == null ? "" : quote, 300);
        msg.direct = msg.quoteFrom.isEmpty();
        sessions.save(parent);
        if (!viewing.contains(parent)) parent.unread = true;
        for (Listener l : new ArrayList<>(listeners)) l.onMessage(parent, msg);
        changed();
        return msg;
    }

    /**
     * Turns a chat's team on, changes it or (null) turns it off. Members that left (gone, or all of them when the
     * team is turned off) have their chats deleted; their own folders stay. A member moved to another agent or model
     * keeps its chat: the new agent is handed what was said there. Main thread.
     */
    void setTeam(Sessions.Session ses, Team team, java.util.Collection<String> gone) {
        if (!ses.parent.isEmpty()) return;
        Team before = ses.team;
        ses.team = team;
        if (team != null) ses.teamDraft = null; // (a setup that waited for it is done)
        // turned off: kept, to start from when it is turned on again. Helpers the agent added for a task don't take
        // the place of a team the user set up, nor clear it
        if (team == null && before != null && !(before.helpersOnly() && ses.lastTeam != null)) ses.lastTeam = before;
        if (team != null && !team.helpersOnly()) ses.lastTeam = null;
        boolean wasWorking = false; // a member that worked was taken out
        for (Sessions.Session h : Team.all(this, ses.id)) {
            Team.Member m = team == null ? null : team.byId(h.member);
            if (m == null || (gone != null && gone.contains(h.member))) {
                if (h.running) {
                    stop(h);
                    wasWorking = true;
                }
                delete(h);
                continue;
            }
            h.title = m.name;
            if (!h.running) Team.follow(this, h, m);
            sessions.save(h);
        }
        if (before == null && team != null) add(ses, Kind.NOTE, app.getString(R.string.team_note_on, app.getString(Team.structureName(team.structure)), team.names()));
        if (before != null && team == null) add(ses, Kind.NOTE, app.getString(R.string.team_note_off));
        if (before == null && team != null) ses.teamAt = ses.messages.size(); // (a change keeps what the leader hasn't heard yet)
        sessions.save(ses);
        changed();
        // (the leader isn't waiting for that member any more: it carries on with what the others answered; with the
        // team off, a scheduled run whose end waited for the team is told now)
        if (wasWorking || (team == null && ses.carryScheduled)) Team.carryOnSoon(this, ses);
    }

    private String send(final Sessions.Session ses, String text, List<String> files, String prompt) {
        return send(ses, text, files, prompt, false);
    }

    private String send(final Sessions.Session ses, String text, List<String> files, String prompt, boolean scheduled) {
        return send(ses, text, files, prompt, scheduled, prompt != null && !scheduled);
    }

    /**
     * Why a run can't start now, or null. With Phone control on, a run needs Buddy's accessibility service, as it
     * always did. With it off, the chat works without the screen. restore: first ask for the service back where Buddy
     * may (a message the user sends), so the next one finds it on.
     */
    private String screenMissing(boolean restore) {
        if (!Schedules.noScreen(app)) return null;
        if (restore) Edition.restoreAccess(app);
        return SetupState.accessText(app, FullFeatures.ACCESS_RUN);
    }

    /** rule: a notification rule's run (someone else's message): no shell, files or web. */
    private String send(final Sessions.Session ses, String text, List<String> files, String prompt, boolean scheduled,
                        boolean rule) {
        // an edit's copy the user writes in again is a chat like any: its folder counts as its from now on
        if (ses.editCopy) {
            ses.editCopy = false;
            sessions.save(ses);
        }
        if (ses.running) {
            if (files != null && !files.isEmpty()) return app.getString(R.string.hub_still_working_attachments);
            return addNote(ses, text);
        }
        boolean hasFiles = files != null && !files.isEmpty();
        if (text.isEmpty() && !hasFiles && sendingLinux == null) return null;
        // with Phone control on, the phone tools need Buddy's accessibility service: without it the run would go on
        // without the screen. Said as what it is (issue #54), before Auto picks a route, so a message refused here
        // doesn't move the chat to another agent.
        String noScreen = screenMissing(true);
        if (noScreen != null) return noScreen;
        BuddyCore.get().keepRunning();
        // a chat set to Auto (issue #32): the user's message goes to the route that answered last while it can take it,
        // else to the first free one not at its limit
        final boolean auto = userSend && !scheduled && !rule && !sendingOwn && Auto.applies(app, ses);
        final Object[] before = autoSnapshot(ses); // (Auto's move is undone when the message is refused after it)
        AutoPlan.Route route = null;
        if (auto) {
            List<AutoPlan.Route> routes = Auto.routes(app, ses);
            boolean any = false;
            for (AutoPlan.Route r : routes) any |= r.on && r.ready;
            if (!any) return app.getString(R.string.auto_none_set_up);
            java.util.Map<String, AutoPlan.Mark> marks = Auto.marks(app);
            long now = System.currentTimeMillis();
            // (Continue: the agent that was cut off carries on with its own work, also when a row was moved since)
            route = AutoPlan.start(routes, marks, resuming ? ses.autoRoute : Auto.own(ses), now);
            if (route != null) {
                // (refused before the move: the chat stays where it was)
                Providers.P off = Providers.of(route.model);
                if (off != null && off.off) return app.getString(R.string.hub_service_off, off.name);
                autoMove(ses, route);
            }
        }
        // the leader carrying on by itself in a chat on Auto: it stays on its agent, unless the user unticked that one
        // meanwhile; then the first ticked one that's ready takes over, handed the chat as for a message of the user's
        // (it carried on on the unticked agent before). None ready: it stays, rather than not carrying on at all
        if (sendingOwn && Auto.applies(app, ses)) {
            List<AutoPlan.Route> routes = Auto.routes(app, ses);
            AutoPlan.Route cur = Auto.find(routes, ses.autoRoute);
            if (cur != null && !cur.on) {
                AutoPlan.Route next = AutoPlan.next(routes, Auto.marks(app), new java.util.HashSet<>(), System.currentTimeMillis());
                Providers.P off = next == null ? null : Providers.of(next.model);
                if (next != null && (off == null || !off.off)) autoMove(ses, next);
            }
        }
        // the agent it goes to is being updated (from a chat or its page): nothing runs it until that's over (Auto
        // passes such an agent by; one it moved to anyway is undone)
        if (AgentUpdates.updating(ses.backend)) {
            autoRestore(ses, before);
            return AgentUpdates.wait(app, ses.backend);
        }
        Providers.P service = Providers.of(ses.model); // the chat's own pick: said, not quietly swapped for another model
        if (!auto && service != null && service.off) return app.getString(R.string.hub_service_off, service.name);
        // (a model of the user's own, removed since)
        String gone = auto ? null : OnPhone.gone(app, Models.effective(ses), ses.model.isEmpty() ? ses.backend : null);
        if (gone != null) return gone;
        String forAgent = prompt != null ? prompt : text.isEmpty() && hasFiles ? LOOK_ATTACHED : text;
        if (auto) { // what Auto hands on if this route hits its limit (before the hand-over and the chat so far)
            endWait(ses); // (a new message ends a wait: it goes now, or waits anew)
            ses.autoTried.clear();
            ses.autoGone.clear();
            ses.autoSteps = "";
            ses.autoPrompt = forAgent;
            ses.autoFiles.clear();
            if (hasFiles) ses.autoFiles.addAll(files);
        }
        if (auto && route == null) { // every free route is at its limit already: the message is in the chat, and waits
            settleOwn(ses, text, files);
            ses.interrupted = false;
            ses.archived = false;
            ses.carriedOn = 0;
            boolean unnamed = ses.title.isEmpty();
            sessions.add(ses, Kind.USER, text, hasFiles ? new ArrayList<>(files) : null);
            if (unnamed) nameLater(ses, text);
            ses.said++;
            SpeechPause.sent(app);
            Sessions.Msg um = ses.messages.get(ses.messages.size() - 1);
            if (sendingLinux != null) um.linux.addAll(sendingLinux);
            ses.autoMsgAt = ses.messages.size() - 1;
            for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, um);
            java.util.Map<String, AutoPlan.Mark> marks = Auto.marks(app);
            startWait(ses, AutoPlan.waiting(Auto.routes(app, ses), marks, System.currentTimeMillis()), marks);
            changed();
            return null;
        }
        // the chat was switched to this agent: it begins anew, with the chat so far (before this message is added)
        // or it's a fork, or the user edited a message (issue #44): the agent starts fresh with the chat up to here
        final boolean lite = liteBefore(ses);
        // (lite: the leader carrying on by itself starts a conversation of its own too, so it is told the user's
        // request it carries on with; that request stays the one Continue tells again)
        if (lite && sendingOwn && !ses.liteAsk.isEmpty()) {
            forAgent += "\n\n[The user's last message to you, which the team works on:]\n\n" + ses.liteAsk;
        }
        final String ask = forAgent; // (what a lite run is for: Continue tells it again)
        final boolean fresh = ses.handover != null || ses.reseed;
        if (fresh) forAgent = chatSoFar(ses, ses.messages.size()) + forAgent;
        // lite: the chat so far in words, before this message. Continue, and the leader carrying on by itself, go on with
        // the task liteAsk tells again: they get the words its run got, without that task (it isn't one of the earlier,
        // done ones). A rule's run works for someone else's message: none. The small model gets them made anew: those kept
        // may be another model's, which had room for more than its whole window
        final boolean goesOn = (resuming || sendingOwn) && !ses.liteAsk.isEmpty();
        final String earlier = !lite || rule ? "" : goesOn && !Lite.small(ses) ? ses.liteEarlier
                : liteHistory(ses, goesOn ? askedAt(ses) : ses.messages.size(), null);
        // a chat with a team: its agent leads it, and hears what was said past it since its last turn
        final Team team = rule || !ses.parent.isEmpty() || Lite.small(ses) ? null : ses.team; // (the small model has neither the tool for it nor the room)
        if (team == null) forAgent = earlier + forAgent;
        else {
            forAgent = Team.brief(team, ses) + earlier + Team.digest(ses, heardNow)
                    + (sendingAlso == null ? "" : "[This message also went to " + sendingAlso + " directly: what they "
                    + "answer shows in the chat, so don't pass it on to them.]\n\n") + forAgent;
        }
        // a new chat gets a folder of its own with its first message, named after it: until now every chat without a
        // project worked in the one shared workspace, where one chat's files got in another's way
        if (!rule) settleOwn(ses, text, files);
        // only the user's own message lifts a Stop: a queued rule run must not undo it
        if (prompt == null) RunControl.allow();
        if (!sendingOwn) ses.carriedOn = 0; // (the user's word: the leader may carry on by itself again)
        final int[] run = {-1}; // this run's id, once it has started
        try {
            // a rule's run works for someone else's message: no shell, files or web, even with Linux tools on
            Helper.runFor(app, ses.id, code -> main.postDelayed(() -> helperGone(ses, run[0], code), HELPER_GONE_MS),
                    "ask", ses.id, ses.backend, rule ? "rule" : devArg(ses), forAgent,
                    model(ses), hasFiles ? android.text.TextUtils.join(",", files) : "", ses.effort, fresh ? "fresh" : "",
                    lite ? "lite" : "", ses.folder, ses.incognito ? "incognito" : "");
        } catch (Exception e) {
            heardNow.clear();
            autoRestore(ses, before); // (refused: the chat stays on the agent it was on)
            return e.getMessage();
        }
        if (!lite) {
            ses.liteAsk = "";
            ses.liteEarlier = "";
        } else if (!resuming && !sendingOwn) { // (Continue's own text says the task, from this)
            ses.liteAsk = ask;
            ses.liteEarlier = earlier;
        }
        for (Sessions.Msg m : heardNow) m.heard = true; // (the leader has them now)
        heardNow.clear();
        ses.interrupted = false;
        // the user writing in an archived chat brings it back (not a sub-agent's: its parent's chat lists it)
        if (!scheduled && !rule && !sendingOwn && ses.parent.isEmpty()) ses.archived = false;
        boolean unnamed = ses.title.isEmpty();
        sessions.add(ses, sendingOwn ? Kind.NOTE : Kind.USER, text, hasFiles ? new ArrayList<>(files) : null);
        // (a schedule that opens a new chat each time would ask each time)
        if (unnamed && !sendingOwn && !rule && !scheduled) nameLater(ses, text);
        if (!sendingOwn) ses.said++; // (a message that starts its agent's run: a helper's turn, see Helpers; not a note or a member's message)
        if (!scheduled && !rule && !sendingOwn) SpeechPause.sent(app);
        Sessions.Msg um = ses.messages.get(ses.messages.size() - 1);
        if (auto) ses.autoMsgAt = ses.messages.size() - 1;
        // (it went, so a moved row has had its say; a message refused above keeps it for the next, and so does Continue,
        // which didn't go by the list)
        if (auto && !resuming) ses.autoAnew = false;
        if (sendingOwn) um.turn = true;
        if (team != null) {
            if (!sendingOwn) um.to = sendingTo != null ? sendingTo : app.getString(R.string.team_leader);
            ses.teamAt = ses.messages.size(); // the leader has had word of everything up to here
            sessions.save(ses);
        }
        if (sendingLinux != null) {
            um.linux.addAll(sendingLinux);
            // (a chat that starts with only a file is named after it, as one that starts with an attachment is)
            if (ses.title.isEmpty()) ses.title = Sessions.autoTitle(sendingLinux.get(0).substring(sendingLinux.get(0).lastIndexOf('/') + 1), null);
            sessions.save(ses);
        }
        if (scheduled && !sendingOwn) {
            um.scheduled = true;
            sessions.save(ses);
        }
        if (rule) { // (its line holds someone else's message: a lite chat's history leaves it out)
            um.rule = true;
            sessions.save(ses);
        }
        for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, um);
        startRun(ses);
        if (!rule) ses.asked = new Sessions.Asked(ask, files, um);
        ses.autoRun = auto;
        if (auto) sessions.save(ses);
        ses.scheduledRun = scheduled;
        ses.status = app.getString(R.string.hub_thinking);
        changed();
        run[0] = ses.runId;
        watch(ses);
        return null;
    }

    /** The working line shows a wait. Only a timeout belongs in the conversation. */
    private void watch(final Sessions.Session ses) {
        final int id = ses.runId;
        Providers.P lp = Providers.of(Models.effective(ses));
        final boolean local = lp != null && lp.local(), onPhone = lp != null && OnPhone.ID.equals(lp.id);
        final long giveUp = local ? LOCAL_GIVE_UP_MS : GIVE_UP_MS;
        main.postDelayed(new Runnable() {
            boolean again; // a check after the first: only an engine stuck on a request ends the run then

            @Override
            public void run() {
                if (!ses.running || id != ses.runId) return;
                // a model on this phone counts as answering while its engine moves (a slow phone's CPU reads a long
                // request for many minutes: the Nord CE4 Lite was given up on at 15 while still reading)
                long last = onPhone ? Math.max(ses.lastEventAt, OnPhone.movedAt(app)) : ses.lastEventAt;
                long quiet = SystemClock.elapsedRealtime() - last;
                // (later on, a quiet engine with no request is the agent waiting: on a card the user hasn't answered,
                // a long tool; that isn't a model that stopped answering)
                if (quiet >= giveUp - 100 && (!again || OnPhone.busy())) giveUp(ses, app.getString(R.string.hub_model_silent));
                else if (onPhone) {
                    again = true;
                    main.postDelayed(this, Math.max(60_000, giveUp - quiet));
                }
            }
        }, giveUp);
    }

    /**
     * The agent stopped answering: its run is stopped (the helper, still there, would refuse the chat's next message as
     * busy), and ends as failed, with why. When the stop doesn't end it, it ends here.
     */
    private void giveUp(Sessions.Session ses, String why) {
        final int id = ses.runId;
        ses.gaveUp = why;
        try {
            final String tag = McpServer.runTag(ses.id); // (this run's: one begun since isn't stopped by it)
            Helper.run(app, code -> main.postDelayed(() -> {
                if (!ses.running || ses.runId != id) return;
                // (the user's Stop came meanwhile: its own give-up ends the run)
                if (ses.gaveUp == null && "stopped".equals(ses.outcome)) return;
                // (its stop was reported, with why, but the run's end never came: ended without saying it again)
                failRun(ses, ses.gaveUp != null ? why : null);
            }, HELPER_GONE_MS), "stop", ses.id, tag);
        } catch (Exception e) {
            failRun(ses, why);
        }
    }

    /** After the helper process of a run ended, its last events get this long to arrive. */
    private static final long HELPER_GONE_MS = 5000;
    /** After Stop, a run has this long to say it ended (the helper kills what is left of it after 5 s). */
    private static final long STOP_GIVE_UP_MS = 20000;

    /**
     * The helper that ran this chat's agent is gone. It says buddy_done however it ends, except when it is killed
     * outright (Android freeing memory, Buddy's Linux crashing): then the chat stayed "working" for good, and a chat
     * waiting for it as its sub-agent with it. The run ends here, as failed.
     */
    private void helperGone(Sessions.Session ses, int runId, int code) {
        if (!ses.running || ses.runId != runId) return;
        // the chat's earlier run is still going (this helper only said so): that run's own end ends the chat's work,
        // and until then Stop must still reach it. One tapped before this was known went to the run that was refused:
        // the chat's latest run is the earlier one again by now (McpServer.refused), so it goes to that one too
        if (code == Helper.BUSY) {
            // (that run's end came while the refused one was the chat's latest, and was taken for a late one's: none comes)
            if (ses.ends.saidDone(McpServer.runTag(ses.id))) {
                failRun(ses, null);
                return;
            }
            if ("stopped".equals(ses.outcome) && ses.gaveUp == null) {
                try {
                    Helper.run(app, "stop", ses.id, stopSteps(ses));
                } catch (Exception ignored) { // (as the first one: the chat's own give-up ends it)
                }
            }
            return;
        }
        if (code == Helper.NO_PORT) { // nothing was started, so nothing is left to end
            failRun(ses, McpServer.noPort(app));
            return;
        }
        // with how it ended, for a report: 137 is a kill from outside (Android ending an app's child processes)
        // 137: killed from outside, which on a phone is Android ending an app's child processes when there are too
        // many (confirmed on a Pixel 10 Pro with sub-agents, issue #50): say what lets them run
        String why = app.getString(R.string.hub_helper_gone) + (code > 0 ? " (exit " + code + ")" : "")
                + (code == 137 ? "\n\n" + app.getString(R.string.hub_helper_killed) : "");
        // what the dead helper left running (its shell and the agent, without the proot they ran under) is ended:
        // it would spin at full CPU for good, and its pid file would have the chat's next message refused as busy.
        // The chat stays working until that is done: a message sent meanwhile would start a run the reap then ends
        try {
            Helper.run(app, reaped -> main.post(() -> {
                if (ses.running && ses.runId == runId) failRun(ses, why);
            }), "reap", ses.id, McpServer.runTag(ses.id));
        } catch (Exception e) {
            failRun(ses, why);
        }
    }

    /** The run is over without the helper's buddy_done: ended here as failed, with why and the agent's last error. */
    private void failRun(Sessions.Session ses, String why) {
        foldThought(ses); // (the run is over: so is its thinking)
        ses.running = false;
        ses.ends.over(McpServer.runTag(ses.id));
        ses.status = "";
        if (!sessions.all.contains(ses)) return; // deleted meanwhile: a message would bring the chat back
        if (why != null) { // (null: why was said already)
            String err = lastError(ses);
            addRunError(ses, why + (err.isEmpty() ? "" : "\n\n" + ses.brainName() + ": " + err));
        }
        if (ses.outcome == null) ses.outcome = "failed";
        boolean handed = autoEnd(ses);
        runEnded(ses, handed);
        settleNotes(ses, handed);
        if (!ses.member.isEmpty()) Team.reported(this, ses);
        changed();
    }

    private static long read(JSONObject modelUsage) {
        return modelUsage.optLong("inputTokens") + modelUsage.optLong("cacheReadInputTokens");
    }

    /** The end of what the agent wrote to stderr this run (buddy-run keeps it), or "": a hung agent often says why there. */
    private String lastError(Sessions.Session ses) {
        String s = LinuxPath.tail(Linux.root(app), "root/.buddy/sessions/" + ses.id + "/last-error.log", 4000);
        return s == null ? "" : s.trim();
    }

    /**
     * Change a chat's model; the next message uses it, and the conversation continues. An effort level the new model
     * doesn't have goes back to Auto. A model set in a team member's own chat is the member's in its team too: each
     * message to a member puts its chat on the model the team has for it (see Team.tell).
     */
    void setModel(Sessions.Session ses, String model) {
        leaveAuto(ses); // (a model picked by hand: the chat isn't on Auto any more)
        ses.model = model == null ? "" : model.trim();
        if (!ses.effort.isEmpty()) { // (the new model may not have the level the chat had)
            boolean has = false;
            String[][] e = Models.efforts(ses);
            if (e != null) for (String[] l : e) has |= ses.effort.equals(l[0]);
            if (!has) ses.effort = "";
        }
        Sessions.Session lead = ses.member.isEmpty() ? null : sessions.find(ses.parent);
        Team.Member me = lead == null || lead.team == null ? null : lead.team.byId(ses.member);
        if (me != null && ses.backend.equals(me.agent)) { // (moved to another agent while it works: that one's model stays)
            me.model = ses.model;
            me.modelChanged();
            sessions.save(lead);
        }
        // (no line in the chat: it showed up as "1 tool call", and the chip in the message box says the model and effort)
        sessions.save(ses);
        changed();
    }

    /**
     * The user picks the model of the chat's next message (the pickers): the chat's, or that of the agent which waits to
     * take over, whose switch would clear a model set now (see switchLater).
     */
    void pickModel(Sessions.Session ses, String model) {
        String m = model == null ? "" : model.trim();
        if (ses.nextAgent.isEmpty()) {
            setModel(ses, m);
            return;
        }
        // (what the chat has now: nothing waits any more; one on Auto still has to leave it, see switchNow)
        if (ses.nextAgent.equals(ses.backend) && m.equals(ses.model) && !ses.auto) {
            switchLater(ses, ses.backend, m);
            return;
        }
        ses.nextModel = m;
        // (the new model may not have the level picked before; Models.next leaves such a one out)
        if (ses.nextEffort != null && !ses.nextEffort.equals(Models.next(ses).effort)) ses.nextEffort = null;
        sessions.save(ses);
        changed();
    }

    /** The same for the effort. */
    void pickEffort(Sessions.Session ses, String effort) {
        if (ses.nextAgent.isEmpty()) {
            setEffort(ses, effort);
            return;
        }
        ses.nextEffort = effort == null ? "" : effort;
        sessions.save(ses);
        changed();
    }

    /**
     * Another agent takes this chat over from the next message on. It has no part in what the first one did, so it
     * starts a conversation of its own and is given the chat so far as text (see handover): what was said, not the
     * steps, files and tool results the other agent had in mind. The model and effort go back to the new agent's
     * defaults, as their names differ per agent.
     */
    void switchAgent(Sessions.Session ses, String backend) {
        // (not a sub-agent's chat; a team's member may move to another agent, see setTeam)
        if (ses.running || backend == null || backend.equals(ses.backend) || (!ses.parent.isEmpty() && ses.member.isEmpty())) return;
        leaveAuto(ses); // (an agent picked by hand, or the team's: the chat isn't on Auto any more)
        if (backend.equals(ses.handover)) { // straight back, before the other agent answered: as if never switched
            ses.backend = backend; // its own conversation is still there, with its steps and files
            ses.model = ses.handoverModel;
            ses.effort = ses.handoverEffort;
            ses.actualModel = ses.handoverActual;
            ses.ctxUsed = ses.handoverCtxUsed;
            ses.ctxWindow = ses.handoverCtxWindow;
            ses.cut = ses.handoverCut;
            ses.handover = null;
            java.util.Set<String> switched = new java.util.HashSet<>();
            for (Account acc : Account.ALL) switched.add(app.getString(R.string.hub_agent_switched, acc.name()));
            for (int i = ses.messages.size() - 1; i >= 0 && ses.messages.get(i).kind == Kind.NOTE; i--) {
                // the lines that said it was switched (a file sent to Linux tools meanwhile keeps its line)
                if (switched.contains(ses.messages.get(i).text)) ses.messages.remove(i);
            }
            sessions.save(ses);
            changed();
            return;
        }
        if (ses.handover == null) {
            ses.handover = ses.backend;
            ses.handoverModel = ses.model;
            ses.handoverEffort = ses.effort;
            ses.handoverActual = ses.actualModel;
            ses.handoverCtxUsed = ses.ctxUsed;
            ses.handoverCtxWindow = ses.ctxWindow;
            ses.handoverCut = ses.cut;
        }
        ses.backend = backend;
        ses.model = "";
        ses.effort = "";
        ses.actualModel = "";
        ses.ctxUsed = 0;
        ses.ctxWindow = 0;
        ses.cut = false;
        ses.interrupted = false;
        add(ses, Kind.NOTE, app.getString(R.string.hub_agent_switched, Account.nameOf(backend)));
        sessions.save(ses);
        changed();
    }

    /** The chat may have started or ended while the agent picker was open. */
    void pickAgent(Sessions.Session ses, String backend) {
        // (the agent that waits already, picked again: it keeps the model and effort picked for it)
        if (backend != null && backend.equals(ses.nextAgent) && !backend.equals(ses.backend)) {
            if (!Team.working(this, ses)) switchNow(ses, false);
            return;
        }
        if (Team.working(this, ses)) switchLater(ses, backend, null);
        else {
            switchLater(ses, ses.backend, null); // replace a waiting pick
            switchAgent(ses, backend);
        }
    }

    /** The leader's agent and model as the team's sheet has them: left as they were, a waiting pick stays, with its effort. */
    void pickLeader(Sessions.Session ses, String agent, String model) {
        NextAgent next = Models.next(ses);
        boolean same = agent.equals(next.agent) && model.equals(next.model), busy = Team.working(this, ses);
        if (same && !busy) switchNow(ses, false);
        if (same) return;
        if (busy) {
            switchLater(ses, agent, model);
            return;
        }
        if (!ses.nextAgent.isEmpty()) switchLater(ses, ses.backend, null); // replace a waiting pick
        if (!agent.equals(ses.backend)) switchAgent(ses, agent);
        if (!model.equals(ses.model == null ? "" : ses.model)) setModel(ses, model);
    }

    /**
     * The user picked another agent (or model, null: none picked) for this chat while it or its team worked: a run
     * isn't cut short for it, so the pick waits and takes effect when the work is done (see switchSoon), or with the
     * user's next message at the latest. Picking what the chat has now takes a waiting pick back.
     */
    void switchLater(Sessions.Session ses, String backend, String model) {
        if (backend == null || !ses.parent.isEmpty()) return;
        String has = ses.model == null ? "" : ses.model;
        boolean same = backend.equals(ses.backend) && (model == null || model.equals(has));
        dropLaterNotes(ses);
        ses.nextAgent = same ? "" : backend;
        ses.nextModel = same ? null : model;
        ses.nextEffort = null;
        if (!same) {
            add(ses, Kind.NOTE, backend.equals(ses.backend) ? app.getString(R.string.hub_model_later)
                    : app.getString(R.string.hub_agent_later, Account.nameOf(backend)));
        }
        sessions.save(ses);
        changed();
    }

    /** The lines that said a pick waits: gone once it took effect, was replaced or was taken back. */
    private void dropLaterNotes(Sessions.Session ses) {
        java.util.Set<String> later = new java.util.HashSet<>();
        later.add(app.getString(R.string.hub_model_later));
        for (Account acc : Account.ALL) later.add(app.getString(R.string.hub_agent_later, acc.name()));
        synchronized (ses.messages) {
            for (int i = ses.messages.size() - 1; i >= 0; i--) {
                Sessions.Msg m = ses.messages.get(i);
                if (m.kind == Kind.NOTE && later.contains(m.text)) ses.messages.remove(i);
            }
        }
    }

    /**
     * The waiting pick takes effect now, unless the chat still works. wait: nor while its team has more to come (the
     * leader carries on by itself then, and the work isn't done); the user's own message doesn't wait for that.
     */
    void switchNow(Sessions.Session ses, boolean wait) {
        if (ses.nextAgent.isEmpty() || ses.running || !sessions.all.contains(ses)) return;
        if (wait && (Team.working(this, ses) || Team.moreToCome(this, ses)
                || ses.carrySoonUntil > android.os.SystemClock.elapsedRealtime())) return;
        String agent = ses.nextAgent, model = ses.nextModel, effort = ses.nextEffort;
        ses.nextAgent = "";
        ses.nextModel = ses.nextEffort = null;
        dropLaterNotes(ses);
        if (!agent.equals(ses.backend)) switchAgent(ses, agent);
        else leaveAuto(ses); // (Auto came to the picked agent by itself: it stays there)
        if (model != null && !model.equals(ses.model == null ? "" : ses.model)) setModel(ses, model);
        if (effort != null && !effort.equals(ses.effort) && TeamEffort.has(effort, Models.efforts(ses))) setEffort(ses, effort);
        sessions.save(ses);
        changed();
    }

    /** A run ended: the pick that waited on its chat (a member's: on its leader's) takes effect if the work is done. */
    private void switchSoon(Sessions.Session ended) {
        final Sessions.Session ses = ended.member.isEmpty() ? ended : sessions.find(ended.parent);
        if (ses == null || ses.nextAgent.isEmpty()) return;
        // (after the leader had its chance to carry on with its members' answers, see Team.carryOnSoon)
        main.postDelayed(() -> switchNow(ses, true), 2500);
    }

    // ------------------------------------------------------------------ Auto

    /** Auto on or off for this chat (issue #32): on, its messages go to the free routes, from the next one on. */
    void setAuto(Sessions.Session ses, boolean on) {
        if (!on) {
            leaveAuto(ses);
        } else {
            if (!ses.nextAgent.isEmpty()) switchLater(ses, ses.backend, null); // (an agent picked before that, which waits)
            ses.auto = true;
            sessions.save(ses);
        }
        changed();
    }

    /** One of Auto's rows ticked or unticked in this chat. */
    void setAutoRoute(Sessions.Session ses, String group, boolean on) {
        if (on) ses.autoOff.remove(group);
        else ses.autoOff.add(group);
        sessions.save(ses);
        changed();
    }

    /**
     * Auto's rows in a new order (every chat's). The next message of each chat on Auto goes by it, not to the agent that
     * answered last: moving a row is how the user picks another one. The chips and message boxes name it.
     */
    void setAutoOrder(List<String> order) {
        Auto.setOrder(app, order);
        for (Sessions.Session s : new ArrayList<>(sessions.all)) {
            if (!s.auto || s.autoAnew) continue;
            s.autoAnew = true;
            sessions.save(s);
        }
        changed();
    }

    /** The chat leaves Auto: the user picked a model or agent by hand. It stays on the route it had. */
    private void leaveAuto(Sessions.Session ses) {
        if (!ses.auto) return;
        endWait(ses);
        ses.auto = false;
        ses.autoRoute = "";
        ses.autoAnew = false;
        ses.autoPrompt = ses.autoSteps = "";
        ses.autoFiles.clear();
        ses.autoTried.clear();
        sessions.save(ses);
    }

    /**
     * Auto moves the chat to a route by itself: another model of the same agent keeps its conversation; another agent
     * starts its own, handed the chat so far (as at a switch, but with no line in the chat: Auto's note says it). What
     * the chat allowed and its approvals choice stay as they are.
     */
    /** What autoMove changes. */
    private static Object[] autoSnapshot(Sessions.Session s) {
        return new Object[]{s.backend, s.model, s.effort, s.actualModel, s.ctxUsed, s.ctxWindow, s.cut, s.handover,
                s.handoverModel, s.handoverEffort, s.handoverActual, s.handoverCtxUsed, s.handoverCtxWindow,
                s.handoverCut, s.autoRoute};
    }

    /** Puts back what autoMove changed (a message refused after the move). */
    private void autoRestore(Sessions.Session s, Object[] v) {
        if (v[0].equals(s.backend) && v[1].equals(s.model) && v[14].equals(s.autoRoute)) return; // (no move)
        s.backend = (String) v[0];
        s.model = (String) v[1];
        s.effort = (String) v[2];
        s.actualModel = (String) v[3];
        s.ctxUsed = (Long) v[4];
        s.ctxWindow = (Long) v[5];
        s.cut = (Boolean) v[6];
        s.handover = (String) v[7];
        s.handoverModel = (String) v[8];
        s.handoverEffort = (String) v[9];
        s.handoverActual = (String) v[10];
        s.handoverCtxUsed = (Long) v[11];
        s.handoverCtxWindow = (Long) v[12];
        s.handoverCut = (Boolean) v[13];
        s.autoRoute = (String) v[14];
        sessions.save(s);
    }

    private void autoMove(Sessions.Session ses, AutoPlan.Route r) {
        if (!r.agent.equals(ses.backend)) {
            // (back to the agent the chat had before, which never answered since: it is handed the chat anew too)
            if (ses.handover == null || ses.handover.equals(r.agent)) {
                ses.handover = ses.backend;
                ses.handoverModel = ses.model;
                ses.handoverEffort = ses.effort;
                ses.handoverActual = ses.actualModel;
                ses.handoverCtxUsed = ses.ctxUsed;
                ses.handoverCtxWindow = ses.ctxWindow;
                ses.handoverCut = ses.cut;
            }
            ses.backend = r.agent;
            ses.effort = "";
            ses.actualModel = "";
            ses.ctxUsed = 0;
            ses.ctxWindow = 0;
            ses.cut = false;
        }
        if (!r.model.equals(ses.model)) ses.actualModel = "";
        ses.model = r.model;
        ses.autoRoute = r.key;
        sessions.save(ses);
    }

    /** A wait for a free route ends (a new message, a model picked by hand, the chat archived or Stop waiting). */
    private void endWait(Sessions.Session ses) {
        if (ses.autoWaitAt == 0) return;
        ses.autoWaitAt = ses.autoTriedAt = 0;
        Auto.cancel(app, ses.id);
        // the message Auto carried won't go on: what was allowed without asking for it ends here (as a run's end does)
        if (!ses.running && ses.schedule == null) ses.allowed.clear();
        sessions.save(ses);
    }

    /**
     * The message Auto handed on can't go on (the chat left Auto or was archived, or the next agent couldn't
     * start): the task ends here, which the run that hit the limit didn't say. What was allowed without asking ends,
     * and someone who isn't looking is told, as at any run's end.
     */
    private void autoGaveUp(Sessions.Session ses, boolean tell) {
        if (ses.running) return;
        if (ses.schedule == null) ses.allowed.clear();
        if (!tell) return;
        CodexLive.agentDone(ses, ses.outcome, !ses.lastReply.isEmpty());
        boolean away = Triggers.locked(app) || (ses.background && !viewing.contains(ses));
        if ((ses.awake || away || left(ses) || ses.answerNotice) && ses.parent.isEmpty()) RunNotices.notifyEnded(app, ses);
        ses.answerNotice = false;
    }

    /** Stop waiting, under the chat: the message stays as it is, unsent. */
    void stopWaiting(Sessions.Session ses) {
        if (ses.autoWaitAt == 0) return;
        endWait(ses);
        ses.answerNotice = false; // (the user is here)
        WatchDesk.stopped(ses.id);
        add(ses, Kind.NOTE, app.getString(R.string.auto_stopped_waiting));
        changed();
    }

    /** Every free route is at its limit: the chat says when the first is back, and waits for it (an alarm). */
    private void startWait(Sessions.Session ses, AutoPlan.Outcome o, java.util.Map<String, AutoPlan.Mark> marks) {
        long now = System.currentTimeMillis();
        AutoPlan.Mark back = o.back == null ? null : marks.get(o.back.key);
        String note = o.busy ? app.getString(R.string.auto_note_all_busy) // (it tries again in a minute)
                : back == null ? app.getString(R.string.auto_note_all_out_hourly)
                : app.getString(o.hourly ? R.string.auto_note_all_out_mixed : R.string.auto_note_all_out, o.back.name,
                Auto.about(back.until - now));
        add(ses, Kind.NOTE, note);
        // nobody looking (as at a run's end): the wait is told, or the task looked like it was still going or done
        if ((ses.awake || Triggers.locked(app) || !viewing.contains(ses)) && ses.parent.isEmpty()) RunNotices.notifyWaiting(app, ses, note);
        ses.autoTried.clear(); // (a new round when it wakes: each route once again)
        ses.autoWaitAt = o.wakeAt;
        ses.autoTriedAt = 0;
        sessions.save(ses);
        Auto.arm(app, ses);
    }

    /**
     * The run of a chat set to Auto is over (main thread, before runEnded): when it ended on a limit, the route is
     * marked and the message goes on to the next route, or waits; true then (the run's end isn't the task's). Not after
     * Stop. A try while waiting: its errors are shown now if it failed for another reason, which ends the wait.
     */
    private boolean autoEnd(Sessions.Session ses) {
        if (!ses.autoRun) return false;
        boolean hold = ses.autoHold, skipped = ses.autoSkip;
        ses.autoRun = ses.autoHold = ses.autoSkip = false;
        List<String> held = new ArrayList<>(ses.heldErrors);
        ses.heldErrors.clear();
        List<AutoPlan.Route> routes = Auto.routes(app, ses);
        AutoPlan.Route failed = Auto.find(routes, ses.autoRoute);
        // (an archived chat isn't handed on, nor waits: its run ends as any run does, its error shown)
        boolean on = sessions.all.contains(ses) && Auto.applies(app, ses) && !ses.archived;
        Limits.Limit limit = !on ? null : skipped ? (failed == null ? null : Limits.Limit.busy())
                : "failed".equals(ses.outcome) ? Auto.limitOf(ses, failed, ses.runErrors) : null;
        boolean picked = !ses.nextAgent.isEmpty(); // (by the user meanwhile: that agent is next, not one Auto finds)
        if (limit == null || picked) {
            for (String e : held) add(ses, Kind.ERROR, e); // (as they came, now that they aren't the limit)
            if (hold || picked || !"failed".equals(ses.outcome)) endWait(ses); // (it worked, or failed for another reason)
            return false;
        }
        // a model that isn't available isn't a limit: a try's errors are shown too, the agent's own words
        if (limit.unavailable) for (String e : held) add(ses, Kind.ERROR, e);
        long now = System.currentTimeMillis();
        int steps = ses.runSteps;
        String done = stepText(ses);
        if (!done.isEmpty()) ses.autoSteps = clipStart(ses.autoSteps + "[" + failed.name + "]\n" + done + "\n", STEPS_MAX);
        java.util.Map<String, AutoPlan.Mark> marks = Auto.marks(app);
        AutoPlan.Outcome o = AutoPlan.afterLimit(routes, marks, ses.autoTried, failed, limit, now);
        // no agent answered: a message the user sends now goes by the list, not to the one that happened to be tried last
        if (o.kind == AutoPlan.Outcome.WAIT) ses.autoAnew = true;
        // no ticked agent's model is there: no wait brings one back. The run ends with the agent's own error (it waited,
        // tried hourly and added the same errors each time)
        if (limit.unavailable && failed != null) ses.autoGone.add(failed.key);
        if (limit.unavailable && o.kind == AutoPlan.Outcome.WAIT) {
            boolean others = false;
            for (AutoPlan.Route r : routes) others |= r.on && r.ready && !ses.autoGone.contains(r.key);
            if (!others) {
                for (String k : ses.autoGone) marks.remove(k); // (the next message tries them again)
                Auto.saveMarks(app, routes, marks);
                endWait(ses);
                return false;
            }
        }
        Auto.saveMarks(app, routes, marks);
        if (o.kind == AutoPlan.Outcome.SWITCH) {
            if (skipped) {
                add(ses, Kind.NOTE, steps > 0 ? app.getString(R.string.auto_note_skipped_after, failed.name, o.to.name)
                        : app.getString(R.string.auto_note_skipped, failed.name, o.to.name));
            } else if (limit.unavailable) { // (also on a try while waiting: its error is in the chat)
                add(ses, Kind.NOTE, app.getString(R.string.auto_note_unavailable, failed.name, o.to.name));
            } else if (!hold) {
                add(ses, Kind.NOTE, limit.busy ? (steps > 0
                        ? BuddyApp.plural(R.plurals.auto_note_busy_after, steps, failed.name, steps, o.to.name)
                        : app.getString(R.string.auto_note_busy, failed.name, o.to.name))
                        : steps > 0
                        ? BuddyApp.plural(R.plurals.auto_note_after, steps, failed.name, steps, o.to.name)
                        : limit.timed ? app.getString(R.string.auto_note_before, failed.name, Auto.about(limit.until - now), o.to.name)
                        : app.getString(R.string.auto_note_before_no_time, failed.name, o.to.name));
            }
            final int runId = ses.runId;
            main.post(() -> {
                if (ses.runId == runId) autoResend(ses, o.to, hold);
            });
        } else if (hold) { // still none back: the wait goes on, its card says when Auto last tried (nothing in the chat)
            ses.autoTried.clear();
            ses.autoWaitAt = o.wakeAt;
            ses.autoTriedAt = now;
            Auto.arm(app, ses);
        } else {
            startWait(ses, o, marks);
        }
        sessions.save(ses);
        return true;
    }

    /** At most this much of the steps done for a message is handed on (its end: where the work stands). */
    private static final int STEPS_MAX = 16_000;

    /** The start of s cut so that it fits in max UTF-8 bytes. */
    private static String clipStart(String s, int max) {
        String t = ChatWords.tail(s, max);
        return t.length() < s.length() ? "…" + t : t;
    }

    /** This run's steps and words, in order, each phone action with the first line of what it returned. */
    private String stepText(Sessions.Session ses) {
        List<String[]> out = StepLog.steps(ses.id);
        boolean[] used = new boolean[out.size()];
        StringBuilder b = new StringBuilder();
        for (String l : ses.runLog) {
            String line = l;
            if (l.startsWith("Step: ")) {
                String label = l.substring(6);
                for (int i = 0; i < out.size(); i++) {
                    if (used[i] || !out.get(i)[0].equals(label)) continue;
                    used[i] = true;
                    if (!out.get(i)[1].isEmpty()) line = l + " → " + out.get(i)[1];
                    break;
                }
            }
            b.append("- ").append(line.replace('\n', ' ')).append('\n');
        }
        return b.toString();
    }

    /** The message Auto carries goes to the route r now (no second bubble). hold: a try while waiting. */
    private void autoResend(Sessions.Session ses, AutoPlan.Route r, boolean hold) {
        // (a run of the chat's own: a message of the user's ended the hand-over already; or the chat is deleted)
        if (ses.running || !sessions.all.contains(ses)) return;
        if (SetupState.aside()) { // no run can start now (FullFeatures.aside): handed on once Buddy is back
            final int runId = ses.runId;
            main.postDelayed(() -> {
                if (ses.runId == runId) autoResend(ses, r, hold);
            }, 5000);
            return;
        }
        if (!Auto.applies(app, ses) || ses.archived || ses.autoPrompt.isEmpty()) {
            if (hold) endWait(ses);
            else autoGaveUp(ses, false); // (the user did this, and is looking)
            changed();
            return;
        }
        String from = ses.handover != null ? Account.nameOf(ses.handover) : null;
        AutoPlan.Route was = Auto.find(Auto.routes(app, ses), ses.autoRoute);
        boolean same = was != null && was.key.equals(r.key); // (the same route again, after a wait)
        // (back on the agent the chat was handed to, which never answered: the chat came from the one before it)
        String fromName = was != null && !(was.agent.equals(r.agent) && from != null) ? was.name
                : from != null ? from : ses.brainName();
        autoMove(ses, r);
        liteBefore(ses);
        boolean fresh = ses.handover != null || ses.reseed;
        String err = screenMissing(false);
        if (err == null) {
            BuddyCore.get().keepRunning();
            err = autoLaunch(ses, autoText(ses, fromName, fresh, same), fresh, hold);
        }
        if (err == null) return;
        if (hold) { // (Buddy can't run it now: the wait goes on, and tries again soon)
            ses.autoWaitAt = System.currentTimeMillis() + AUTO_RETRY_MS;
            sessions.save(ses);
            Auto.arm(app, ses);
            return;
        }
        add(ses, Kind.ERROR, err);
        autoGaveUp(ses, true);
        changed();
    }

    /** A wait's try that couldn't start, or one under way, has Auto try again after this long (its alarm). */
    private static final long AUTO_RETRY_MS = 15 * 60_000L;

    /** Starts the chat's agent on Auto's text, as a message does, without a bubble of the user's. Null when it went. */
    private String autoLaunch(final Sessions.Session ses, String forAgent, boolean fresh, boolean hold) {
        if (AgentUpdates.updating(ses.backend)) return AgentUpdates.wait(app, ses.backend);
        final int[] run = {-1};
        try {
            Helper.runFor(app, ses.id, code -> main.postDelayed(() -> helperGone(ses, run[0], code), HELPER_GONE_MS),
                    "ask", ses.id, ses.backend, devArg(ses), forAgent, model(ses),
                    android.text.TextUtils.join(",", ses.autoFiles), ses.effort, fresh ? "fresh" : "",
                    Lite.on(ses) ? "lite" : "", ses.folder, ses.incognito ? "incognito" : "");
        } catch (Exception e) {
            return e.getMessage();
        }
        ses.liteAsk = Lite.on(ses) ? ses.autoPrompt : ""; // (the user's message Auto carries: see liteBefore)
        ses.liteEarlier = Lite.on(ses) ? liteHistory(ses, autoAt(ses), null) : ""; // (the words autoText gave with it)
        ses.interrupted = false;
        startRun(ses);
        int at = autoAt(ses);
        ses.asked = new Sessions.Asked(autoTask(ses), ses.autoFiles, at < ses.messages.size() ? ses.messages.get(at) : null);
        ses.autoRun = true;
        ses.autoHold = hold;
        run[0] = ses.runId;
        ses.status = app.getString(R.string.hub_thinking);
        if (hold) { // (the wait's alarm is set again for while it tries: if Android closes Buddy now, it tries again)
            ses.autoWaitAt = System.currentTimeMillis() + AUTO_RETRY_MS;
            Auto.arm(app, ses);
        }
        sessions.save(ses);
        changed();
        watch(ses);
        return null;
    }

    /** How an agent that takes a chat over sees for itself what it isn't given: on the screen only while it can use it. */
    private static String lookAgain() {
        return Edition.screenReady() ? "read the screen, open the file" : "open the file, call the tool again";
    }

    /** Where the message Auto carries is in the chat (its size when it isn't known). */
    private static int autoAt(Sessions.Session ses) {
        return ses.autoMsgAt >= 0 && ses.autoMsgAt < ses.messages.size()
                && ses.messages.get(ses.autoMsgAt).kind == Kind.USER ? ses.autoMsgAt : ses.messages.size();
    }

    /**
     * What the next route is given: the user's message, and when it is another agent (or one that starts anew), the
     * chat before that message; when steps were done for it, those steps and their outcomes, and to carry on.
     */
    private String autoText(Sessions.Session ses, String from, boolean fresh, boolean same) {
        int at = autoAt(ses);
        boolean steps = !ses.autoSteps.isEmpty();
        StringBuilder b = new StringBuilder();
        // lite: a conversation of its own, with the chat before the message in words (see liteBefore)
        if (Lite.on(ses)) b.append(liteHistory(ses, at, null));
        if (fresh && ses.handover == null) { // (a fork or an edited message, still on its own agent: no other one to name)
            String[] t = transcript(ses, at);
            if (!t[0].isEmpty()) {
                b.append("[This chat starts from an earlier conversation: the user forked it here, edited their message, ")
                        .append("or gave the chat another project folder. Below is the conversation before the user's latest message")
                        .append(t[1].isEmpty() ? "" : " (its earlier part is left out)")
                        .append(", oldest first. It is context: what was asked and answered. You don't have the steps, files ")
                        .append("or tool results from then, so look again at anything you need (").append(lookAgain())
                        .append(") rather than assuming.]\n\n").append(t[0]).append("[End of the earlier conversation.]\n\n");
            }
        }
        if (fresh && ses.handover != null) {
            String[] t = transcript(ses, at);
            b.append("[This chat was with another agent (").append(from).append(") until now. The user set the chat to ")
                    .append("Auto (free agents, one after the other), and Buddy moved it to you because that agent hit its ")
                    .append("usage limit.");
            if (!t[0].isEmpty()) {
                b.append(" Below is the conversation before the user's latest message").append(t[1].isEmpty() ? "" : " (its earlier part is left out)")
                        .append(", oldest first. It is context: what was asked and answered. You don't have that agent's ")
                        .append("files or tool results, so look again at anything you need (").append(lookAgain())
                        .append(") rather than assuming.]\n\n").append(t[0]).append("[End of the earlier conversation.]\n\n");
            } else {
                b.append("]\n\n");
            }
            b.append(steps ? "[The user's message, which the other agent started on:]\n\n" : "[The user's message to you now:]\n\n");
        } else if (same) { // (after a wait: the same agent and model, back from its limit)
            b.append(steps ? "(From Buddy, not the user) Your usage limit stopped you in the middle of this task, and "
                    + "you're back now. The user's message was:\n\n"
                    : "(From Buddy, not the user) Your usage limit stopped you before you answered this message, and "
                    + "you're back now. The user's message again:\n\n");
        } else {
            b.append(steps ? "(From Buddy, not the user) The model you were on hit its usage limit in the middle of this "
                    + "task, and you go on with another model now. The user's message was:\n\n"
                    : "(From Buddy, not the user) The model you were on hit its usage limit before it answered, and you go "
                    + "on with another model now. The user's message again:\n\n");
        }
        return b.append(autoTask(ses)).toString();
    }

    /** The message Auto carries, with what was done for it so far. */
    private static String autoTask(Sessions.Session ses) {
        StringBuilder b = new StringBuilder(ses.autoPrompt);
        if (!ses.autoSteps.isEmpty()) {
            b.append("\n\n[What was done for it before the limit, step by step, with what each step returned:]\n")
                    .append(ses.autoSteps)
                    .append("[Carry on from where it stopped: ").append(Edition.screenReady() ? "check the screen first, and " : "")
                    .append("don't redo what was done, such as ")
                    .append("sending a message again.]");
        }
        return b.toString();
    }

    /**
     * A chat's wait for a free route is up (its alarm, main thread): the first route back gets the message, its errors
     * held back. When Buddy can't run it now (another chat works, no service, no internet), it tries again soon.
     */
    void autoWake(String chat) {
        Sessions.Session ses = sessions.find(chat);
        if (ses == null || ses.autoWaitAt == 0) return;
        if (!Auto.applies(app, ses) || ses.archived) {
            endWait(ses);
            changed();
            return;
        }
        long now = System.currentTimeMillis();
        // (the chat works meanwhile: a scheduled run, Auto's own try, or a note sent as a message; again once it's done)
        if (ses.running || Schedules.noScreen(app) || Schedules.busy(this)) {
            ses.autoWaitAt = now + 5 * 60_000L;
            sessions.save(ses);
            Auto.arm(app, ses);
            return;
        }
        List<AutoPlan.Route> routes = Auto.routes(app, ses);
        AutoPlan.Route r = AutoPlan.next(routes, Auto.marks(app), ses.autoTried, now);
        if (r == null) { // (none back yet, a clock moved): again when the first one is due
            ses.autoWaitAt = AutoPlan.waiting(routes, Auto.marks(app), now).wakeAt;
            sessions.save(ses);
            Auto.arm(app, ses);
            return;
        }
        ses.autoTriedAt = now;
        autoResend(ses, r, true);
        if (ses.running && ses.autoAnew) { // (it went, by the list: the chat stays with the one that answers now)
            ses.autoAnew = false;
            sessions.save(ses);
        }
    }

    /**
     * The most of a chat's text a new agent is handed, in UTF-8 bytes: the end of it, where the work stands. The
     * message goes to the agent as one argument, which Linux caps at 128 KB, and it shares that with the user's
     * own message and, for some agents, Buddy's instructions.
     */
    private static final int HANDOVER_MAX = 60_000;

    /** For an agent that starts anew in the chat (handover, or a reseed): the chat before the message at upTo. */
    private static String chatSoFar(Sessions.Session ses, int upTo) {
        return ses.handover != null ? handover(ses, upTo) : reseedText(ses, upTo);
    }

    /**
     * Who said what in the chat before the message at upTo (left out, with what follows it), oldest first, its end within
     * HANDOVER_MAX; {text, "cut" or ""}.
     */
    private static String[] transcript(Sessions.Session ses, int upTo) {
        // lite (a small model): never this; its every run gets the chat's words from liteHistory (see liteBefore)
        if (Lite.on(ses)) return new String[]{"", ""};
        ChatWords said = new ChatWords();
        List<Sessions.Msg> msgs = new ArrayList<>(ses.messages);
        for (Sessions.Msg m : msgs.subList(0, Math.max(0, Math.min(upTo, msgs.size())))) {
            if (m.kind != Kind.USER && m.kind != Kind.BUDDY) continue;
            if (m.text == null || m.text.trim().isEmpty()) continue;
            // (in a chat with a team: who a message went to, and which member said what)
            said.add(othersWords(m) ? ChatWords.NOTIFICATION : m.byAgent ? ChatWords.SCHEDULED
                    : m.kind == Kind.USER ? ChatWords.USER + (m.to.isEmpty() || m.toLeader && !m.to.contains(",") ? "" : " (to " + m.to + ")")
                    : m.from.isEmpty() ? ChatWords.AGENT : m.fromName + " (team member)", m.text);
        }
        return new String[]{said.text(HANDOVER_MAX), said.cut(HANDOVER_MAX) ? "cut" : ""};
    }

    /**
     * Lite: the chat before the message at upTo, in words only (see LiteHistory), for its run, a conversation of its
     * own (see liteBefore); skip: messages left out (a late note, which is the run's own message). A message the user
     * added while the agent worked (its "Added while working" line follows it) is part of the exchange it came in. In a
     * chat with a team, what the leader hasn't heard yet stays out: it is in the leader's digest (Team.digest). A
     * notification rule's line (someone else's message) stays out, what its run answered stays; Continue's message
     * isn't a new task: what came after it belongs to the task it carried on.
     */
    private String liteHistory(Sessions.Session ses, int upTo, java.util.Set<Sessions.Msg> skip) {
        boolean leader = ses.team != null && ses.parent.isEmpty() && !Lite.small(ses); // (the small model gets no digest)
        String[] noted = app.getString(R.string.hub_note_added, "\u0000").split("\u0000", -1);
        String resumed = app.getString(R.string.hub_resume_message).trim();
        List<Sessions.Msg> msgs = new ArrayList<>(ses.messages);
        List<LiteHistory.Item> items = new ArrayList<>();
        int end = Math.max(0, Math.min(upTo, msgs.size()));
        for (int i = 0; i < end; i++) {
            Sessions.Msg m = msgs.get(i);
            if (skip != null && skip.contains(m)) continue;
            if (m.thought != null) continue; // (its thinking: never in what an agent gets, nor a step that cuts an answer)
            LiteHistory.Kind k = LiteHistory.Kind.OTHER;
            String who = "";
            String text = m.text == null ? "" : m.text.trim();
            if (m.kind == Kind.USER) {
                if (leader && !m.toLeader && i >= ses.teamAt) continue;
                boolean note = i + 1 < msgs.size() && noteLine(msgs.get(i + 1), noted); // (its line may be past upTo)
                // a rule's run: its line holds someone else's message; Continue: the task it carried on goes on
                if (othersWords(m)) k = LiteHistory.Kind.RULE;
                else if (!note && text.equals(resumed)) k = LiteHistory.Kind.OTHER;
                else k = note ? LiteHistory.Kind.NOTE : LiteHistory.Kind.USER;
                who = m.to.isEmpty() || m.toLeader && !m.to.contains(",") ? "" : m.to;
            } else if (m.kind == Kind.BUDDY && !m.from.isEmpty()) {
                if (leader && !m.heard) continue;
                k = LiteHistory.Kind.MEMBER;
                who = m.fromName;
            } else if (m.kind == Kind.BUDDY) {
                k = LiteHistory.Kind.AGENT;
            } else if (m.kind == Kind.STEP && !noteLine(m, noted) || m.kind == Kind.ERROR && m.cut) {
                // (Buddy's line for a note isn't a step; an error that ended the run cut off what the agent was
                // saying, as a step does; any other error, such as a message that couldn't go, leaves the answer be)
                k = LiteHistory.Kind.STEP;
            }
            StringBuilder files = new StringBuilder();
            if (k != LiteHistory.Kind.OTHER && k != LiteHistory.Kind.STEP && k != LiteHistory.Kind.RULE) {
                for (String f : m.files) files.append(files.length() > 0 ? ", " : "").append(Attachments.name(f));
                for (String f : m.linux) files.append(files.length() > 0 ? ", " : "").append(f);
            }
            items.add(new LiteHistory.Item(k, who, k == LiteHistory.Kind.STEP || k == LiteHistory.Kind.RULE ? "" : m.text,
                    files.toString()));
        }
        return Lite.small(ses) ? LiteHistory.of(items, false, TpuEngine.HISTORY, TpuEngine.HISTORY / 3) : LiteHistory.of(items, Edition.screenReady());
    }

    /**
     * Lite: where the message is that liteAsk tells again (the chat's end when it isn't there): the user's last one, but for
     * Continue's own and a note that came while its run worked.
     */
    private int askedAt(Sessions.Session ses) {
        String[] noted = app.getString(R.string.hub_note_added, "\u0000").split("\u0000", -1);
        String resumed = app.getString(R.string.hub_resume_message).trim();
        List<Sessions.Msg> msgs = new ArrayList<>(ses.messages);
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Sessions.Msg m = msgs.get(i);
            String t = m.text == null ? "" : m.text.trim();
            if (m.kind != Kind.USER || !m.toLeader || t.equals(resumed)) continue;
            // (a late note had a run of its own: liteAsk is that note then)
            if (i + 1 < msgs.size() && noteLine(msgs.get(i + 1), noted) && !ses.liteAsk.contains(t)) continue;
            return i;
        }
        return msgs.size();
    }

    /** The small model's tools that only look or ask. The others must not run twice: an alarm set again is a second alarm. */
    private static final java.util.Set<String> LOOKS = new java.util.HashSet<>(java.util.Arrays.asList(
            "ask", "confirm", "device_status", "notifications", "calendar_events"));

    /**
     * The small model's Continue: its task again. When it had done something of it already, which it has no record of, it only
     * says what: given the task too, it set the alarm again, also when it was told not to.
     */
    private String again(Sessions.Session ses) {
        StringBuilder did = new StringBuilder();
        List<Sessions.Msg> msgs = new ArrayList<>(ses.messages);
        for (int i = askedAt(ses) + 1; i < msgs.size(); i++) {
            Sessions.Msg m = msgs.get(i);
            if (m.kind == Kind.STEP && m.work != null && !LOOKS.contains(m.work.tool) && !m.work.draft && !m.notDone && m.text != null) did.append("\n- ").append(m.text);
        }
        return did.length() == 0 ? ses.liteAsk + "\n\n(Buddy was closed before you answered this. Answer it now.)"
                : "Buddy was closed just now. What did you get done of what I asked?\n\n(You did this:" + did + "\nThe request was: \""
                + ses.liteAsk + "\". Say what is done and what is left. Don't do anything now.)";
    }

    /** Buddy's "Added while working" line after a note of the user's (noted: that line's text around the name). */
    private static boolean noteLine(Sessions.Msg m, String[] noted) {
        return noted.length == 2 && m.kind == Kind.STEP && m.text != null && m.text.startsWith(noted[0])
                && m.text.endsWith(noted[1]);
    }

    /** A fork's chat so far, or the chat before an edited message, for its agent that starts anew (issue #44). */
    private static String reseedText(Sessions.Session ses, int upTo) {
        String[] t = transcript(ses, upTo);
        if (t[0].isEmpty()) return "";
        return "[This chat starts from an earlier conversation: the user forked it here, edited their message and "
                + "is asking again from this point, or gave the chat another project folder. Below is the conversation so far" + (t[1].isEmpty() ? "" : " (its "
                + "earlier part is left out)") + ", oldest first. It is context: what was asked and answered. You don't "
                + "have the steps, files or tool results from then, so look again at anything you need (" + lookAgain()
                + ") rather than assuming. Don't redo actions it reports as done.]\n\n" + t[0]
                + "[End of the earlier conversation. The user's message to you now:]\n\n";
    }

    /**
     * Fork from here (issue #44): a new chat with this one's messages up to and including index, the same agent,
     * model and Linux tools, and nothing approved or pending. Null when it can't be made.
     */
    Sessions.Session fork(Sessions.Session ses, int index) {
        if (!ses.parent.isEmpty() || index < 0 || index >= ses.messages.size()) return null;
        Sessions.Session f = sessions.copy(ses, index + 1, app.getString(R.string.chat_fork_title, ses.label()));
        if (f == null) return null;
        sessions.add(f, Kind.NOTE, app.getString(R.string.chat_forked_from, ses.label()), null);
        sessions.select(f);
        changed();
        return f;
    }

    /**
     * The user edited their message at index (issue #44): it and everything after it go, and the edited text is sent
     * from there, to an agent that starts fresh with the chat before it. The chat as it was is kept, archived, as
     * "… (before edit)". Returns an error to show, or null.
     */
    String edit(Sessions.Session ses, int index, String text) {
        // (members too: an answer of one that ends later would land in the chat cut short)
        if (Team.working(this, ses)) return app.getString(R.string.chat_edit_running);
        if (!ses.parent.isEmpty() || index < 0 || index >= ses.messages.size()
                || !ses.messages.get(index).editable() || text.trim().isEmpty()) {
            return app.getString(R.string.chat_edit_failed); // (the message isn't there any more): said, not dropped
        }
        Sessions.Session before = sessions.copy(ses, ses.messages.size(),
                app.getString(R.string.chat_before_edit_title, ses.label()));
        if (before == null) return app.getString(R.string.chat_edit_failed);
        before.archived = true;
        before.editCopy = true;
        sessions.save(before);
        java.util.List<String> files = new ArrayList<>(ses.messages.get(index).files);
        java.util.List<Sessions.Msg> cut = new ArrayList<>(ses.messages.subList(index, ses.messages.size()));
        boolean wasReseed = ses.reseed, wasInterrupted = ses.interrupted;
        String wasHandover = ses.handover;
        while (ses.messages.size() > index) ses.messages.remove(ses.messages.size() - 1);
        ScreenLayer screen = BuddyCore.get().screen();
        if (screen != null) screen.redrawLater(ses); // the bubble's panel shows it whole again
        String wasTitle = ses.title;
        // the first message edited: a chat named after it (not by the user) is named after the new one
        boolean wasNamed = ses.autoNamed;
        if (index == 0 && (wasNamed || ses.title.equals(Sessions.autoTitle(cut.get(0).text, cut.get(0).files)))) {
            ses.title = "";
            ses.autoNamed = false;
        }
        ses.reseed = true;
        ses.handover = null;
        ses.interrupted = false;
        sessions.save(ses);
        String err = send(ses, text.trim(), files.isEmpty() ? null : files);
        if (err != null && !ses.running) { // it didn't go: the chat as it was, and no copy of it in Archived
            while (ses.messages.size() > index) ses.messages.remove(ses.messages.size() - 1);
            ses.messages.addAll(cut);
            ses.reseed = wasReseed;
            ses.title = wasTitle;
            ses.autoNamed = wasNamed;
            ses.nameFrom = null;
            ses.handover = wasHandover;
            ses.interrupted = wasInterrupted;
            sessions.save(ses);
            sessions.remove(before);
        } else if (err == null) {
            for (int i = ses.messages.size() - 1; i >= 0; i--) {
                Sessions.Msg m = ses.messages.get(i);
                if (m.kind != Kind.USER) continue;
                m.edited = true;
                break;
            }
            sessions.save(ses);
        }
        changed();
        return err;
    }

    /** The chat so far, for the agent that takes it over: who said what, oldest first, marked as context. */
    private static String handover(Sessions.Session ses, int upTo) {
        String[] t = transcript(ses, upTo);
        if (t[0].isEmpty()) return "";
        String all = t[0];
        boolean cutOff = !t[1].isEmpty();
        return "[This chat was with another agent (" + Account.nameOf(ses.handover) + ") until now, and the user switched it to you. "
                + "Below is the conversation so far" + (cutOff ? " (its earlier part is left out)" : "") + ", oldest "
                + "first. It is context: what was asked and answered. You don't have that agent's steps, files or tool "
                + "results, so look again at anything you need (" + lookAgain() + ") rather than assuming. "
                + "Don't redo actions it reports as done.]\n\n" + all + "[End of the earlier conversation. The user's "
                + "message to you now:]\n\n";
    }

    /**
     * Change a chat's effort ("" = the agent's default); the next message uses it. One set in a team member's own chat
     * is the member's in its team too, as its model is (see setModel).
     */
    void setEffort(Sessions.Session ses, String effort) {
        ses.effort = effort == null ? "" : effort;
        Sessions.Session lead = ses.member.isEmpty() ? null : sessions.find(ses.parent);
        Team.Member me = lead == null || lead.team == null ? null : lead.team.byId(ses.member);
        if (me != null && ses.backend.equals(me.agent)) {
            me.effort = ses.effort;
            if (!me.model.equals(ses.model)) me.modelChanged(); // (moved to another model while it works, which may lack the level)
            sessions.save(lead);
        }
        // (no line in the chat: it showed up as "1 tool call", and the chip in the message box says the model and effort)
        sessions.save(ses);
        changed();
    }

    /** Turn a chat's Linux tools on or off; the next message uses them (a running one keeps what it started with). */
    void setDev(Sessions.Session ses, boolean on) {
        ses.dev = on;
        sessions.save(ses);
        changed();
    }

    /**
     * Set or remove (null) a chat's scheduled task, and its alarm with it. Removing it also ends the "Allowed without
     * asking" apps kept for it (a running chat keeps them until its run ends, as any chat).
     */
    void setSchedule(Sessions.Session ses, Schedules.Plan plan) {
        ses.schedule = plan;
        if (plan == null && !ses.running) ses.allowed.clear();
        sessions.save(ses);
        Schedules.set(app, ses);
        Events.saved(app, ses);
        changed();
    }

    /** A restore is under way (Backup): no chat goes incognito, as its clean-up would be lost. Set on the main thread. */
    static volatile boolean restoring;

    /** Incognito on or off for a chat. False: not now (a backup is being restored). */
    boolean setIncognito(Sessions.Session ses, boolean on) {
        if (on && restoring) return false;
        // the chat and its team's members and helpers alike: they work for it, and keep what it keeps (a member made
        // later takes it from the chat, see Team). Always all of them, whichever was asked for
        java.util.Set<Sessions.Session> all = new java.util.HashSet<>();
        groupOf(topChat(ses), all);
        for (Sessions.Session h : all) {
            h.incognito = on;
            if (on) {
                StepLog.deleteChat(app, h.id); // (what was kept of its steps goes, and a run under way keeps no more)
                Triggers.hide(app, h.id);
            } else if (!h.folder.isEmpty()) PrivateLeft.keep(app, h.folder);
            sessions.save(h);
        }
        for (Sessions.Session h : all) Waiting.incognito(app, h.id);
        changed();
        return true;
    }

    /** Chat options → Tools: this chat's own on or off for a tool (null: as in Settings again). */
    void setTool(Sessions.Session ses, String tool, Boolean on) {
        if (on == null) ses.tools.remove(tool);
        else ses.tools.put(tool, on);
        sessions.save(ses);
        changed();
    }

    /** Chat options → Tools → Same as Settings. */
    void clearTools(Sessions.Session ses) {
        ses.tools.clear();
        sessions.save(ses);
        changed();
    }

    /** Lite mode (see Lite): the user's pick for this chat, from its next message on. */
    void setLite(Sessions.Session ses, boolean on) {
        ses.lite = on;
        sessions.save(ses);
        changed();
    }

    /** Can this chat's missing start be looked up? Claude Code and Codex keep a record Buddy can read. */
    static boolean canRestore(Sessions.Session ses) {
        return ses.cut && ("claude".equals(ses.backend) || "codex".equals(ses.backend));
    }

    /**
     * A chat that lost its start to the old 150-message limit gets it back from its agent's own record of the
     * conversation (Claude Code's or Codex's session file in Buddy's Linux): what the user and the agent said before
     * the first message Buddy still has. The tool steps of that part aren't rebuilt, only the words. done gets how
     * many messages came back (0: none found), on the main thread.
     */
    void restoreEarlier(final Sessions.Session ses, final java.util.function.IntConsumer done) {
        final boolean codex = "codex".equals(ses.backend);
        final List<String> have = new ArrayList<>(); // Buddy's first messages with words, as "U…" or "B…"
        for (Sessions.Msg m : ses.messages) {
            if (m.kind != Kind.USER && m.kind != Kind.BUDDY || m.text.trim().length() < 8) continue;
            have.add((m.kind == Kind.USER ? "U" : "B") + key(m.text));
            if (have.size() >= 8) break;
        }
        new Thread(() -> {
            final List<Sessions.Msg> early = new ArrayList<>();
            try {
                String dir = "$HOME/.buddy/sessions/" + ses.id;
                String words = codex
                        ? "select(.type==\"response_item\" and .payload.type==\"message\" and (.payload.role==\"user\" or "
                        + ".payload.role==\"assistant\")) | {role:.payload.role, text:([.payload.content[]? | .text // empty] | join(\"\\n\"))}"
                        : "select(.type==\"user\" or .type==\"assistant\") | {role:.message.role, text:(if (.message.content|type)==\"string\" "
                        + "then .message.content else ([.message.content[]? | select(.type==\"text\") | .text] | join(\"\\n\")) end)}";
                String find = codex
                        ? "id=$(cat " + dir + "/codex-thread 2>/dev/null); f=$(find $HOME/.codex/sessions -name \"*$id.jsonl\" 2>/dev/null | head -1); "
                        : "id=$(cat " + dir + "/claude-session 2>/dev/null); f=$(ls $HOME/.claude/projects/*/$id.jsonl 2>/dev/null | head -1); ";
                Linux.exec(app, find + "[ -n \"$id\" ] && [ -f \"$f\" ] && jq -c '" + words
                        + " | select(.text != \"\" and (.text|startswith(\"<\")|not))' \"$f\" 2>/dev/null"
                        + " | jq -cs 'map(.text |= .[0:8000])' > " + dir + "/history.json", 180);
                String f = "root/.buddy/sessions/" + ses.id + "/history.json";
                byte[] b = LinuxPath.read(Linux.root(app), f, Integer.MAX_VALUE);
                LinuxPath.delete(Linux.root(app), f);
                JSONArray all = new JSONArray(new String(b, java.nio.charset.StandardCharsets.UTF_8));
                List<String> keys = new ArrayList<>();
                for (int i = 0; i < all.length(); i++) {
                    JSONObject o = all.getJSONObject(i);
                    keys.add(("user".equals(o.optString("role")) ? "U" : "B") + key(o.optString("text")));
                }
                // where Buddy's part begins in the record: its first message with words (or, if that one reads
                // differently there, the next ones, minus those before them)
                int from = -1;
                for (int j = 0; j < have.size() && from < 0; j++) {
                    int i = keys.indexOf(have.get(j));
                    if (i >= 0) from = Math.max(0, i - j);
                }
                for (int i = 0; i < from; i++) {
                    JSONObject o = all.getJSONObject(i);
                    early.add(new Sessions.Msg("user".equals(o.optString("role")) ? Kind.USER : Kind.BUDDY,
                            o.optString("text")));
                }
            } catch (Exception ignored) { // no record any more, or one that can't be read: nothing comes back
            }
            main.post(() -> {
                if (sessions.find(ses.id) == null) return;
                int room = Math.max(0, Sessions.MAX_MESSAGES - ses.messages.size());
                List<Sessions.Msg> add = early.size() > room ? early.subList(early.size() - room, early.size()) : early;
                ses.messages.addAll(0, add);
                ses.cut = false;
                sessions.save(ses);
                changed();
                done.accept(add.size());
            });
        }).start();
    }

    /** A message's words for comparing Buddy's copy with the agent's record: the start, spaces evened out. */
    private static String key(String text) {
        String t = text.trim().replaceAll("\\s+", " ");
        return t.length() > 160 ? t.substring(0, 160) : t;
    }

    /** Background mode for a chat; switched off, its display goes (with what's on it). */
    void setBackground(Sessions.Session ses, boolean on) {
        ses.background = on;
        sessions.save(ses);
        if (!on) Hidden.close(BuddyApp.context(), ses.id);
        changed();
    }

    /** Whether this chat's phone commands ask first (issue #101), whatever Settings says for the others. */
    void setShellAsk(Sessions.Session ses, boolean on) {
        ses.shellAsk = on ? "ask" : "never";
        sessions.save(ses);
        changed();
    }

    /** Long-task mode for a chat: the screen stays on while it works (see KeepAwake); a running one gets it at once. */
    void setAwake(Sessions.Session ses, boolean on) {
        ses.awake = on;
        sessions.save(ses);
        changed();
    }

    /**
     * The chat's project folder ("" = the workspace itself): its agent starts there from the next message. The
     * agent's own conversation was begun in the folder the chat had, and agents keep them by folder each in its own
     * way (Pi and Claude Code file them under the folder's name). So, the same for all of them and as after a fork, a
     * chat that has messages starts its agent anew there, with the chat so far as text. Null when done, else why not.
     */
    String setFolder(Sessions.Session ses, String folder) {
        String f = folder == null ? "" : folder;
        if (!f.isEmpty() && !FilePlaces.validProject(f)) return app.getString(R.string.files_outside);
        if (f.equals(ses.folder) && !(f.isEmpty() && ses.wantsOwn)) return null;
        if (ses.running) return app.getString(R.string.chat_folder_busy);
        leaveOwn(ses);
        ses.folder = f;
        ses.ownFolder = ses.wantsOwn = false; // the user's choice: a project, or the whole workspace
        if (!ses.messages.isEmpty()) ses.reseed = true;
        sessions.save(ses);
        changed();
        return null;
    }

    /**
     * A new chat's own folder is settled with the first message that starts a run in it, or goes to its team's
     * members: named after that message, and from then on the chat's.
     */
    private void settleOwn(Sessions.Session ses, String text, List<String> files) {
        if (!ses.wantsOwn || !ses.parent.isEmpty()) return;
        ses.wantsOwn = false;
        // (no run yet: a note in the chat before it, of a team set up, another agent chosen or a file sent to its
        // Linux tools, doesn't make it an old chat)
        if (ses.folder.isEmpty() && ses.said == 0) {
            ses.folder = ses.madeFolder = FilePlaces.ownName(ses.title.isEmpty() ? Sessions.autoTitle(text, files) : ses.title, ses.id);
            ses.ownFolder = true;
        }
        sessions.save(ses);
    }

    /** The chat goes back to a folder of its own (chat options): made now when it has messages, else with its first. */
    String setOwnFolder(Sessions.Session ses) {
        if (ses.ownFolder || (ses.wantsOwn && ses.folder.isEmpty())) return null;
        if (ses.running) return app.getString(R.string.chat_folder_busy);
        if (ses.messages.isEmpty()) {
            ses.folder = "";
            ses.wantsOwn = true;
        } else {
            if (!FilePlaces.isOwnPath(ses.madeFolder)) ses.madeFolder = FilePlaces.ownName(ses.label(), ses.id);
            ses.folder = ses.madeFolder; // (the one it had before, with what it left there)
            ses.ownFolder = true;
            ses.wantsOwn = false;
            ses.reseed = true;
        }
        sessions.save(ses);
        changed();
        return null;
    }

    /** How many other chats work in this folder or inside it (a chat's own team members don't count). */
    int folderUsers(Sessions.Session ses) {
        int n = 0;
        for (Sessions.Session o : sessions.all) {
            // (the copy Buddy keeps of a chat before a message was edited doesn't hold it: it would keep the folder
            // for good, also an incognito chat's. A chat the user archived does: it comes back with its next message)
            if (o == ses || o.parent.equals(ses.id) || o.folder.isEmpty() || o.editCopy || deletingGroup.contains(o)) continue;
            if (o.folder.equals(ses.folder) || o.folder.startsWith(ses.folder + "/")) n++;
        }
        return n;
    }

    /** The chat's own folder, when it has one that is only its own (what deleting the chat may take along), else null. */
    java.io.File ownFolderOf(Sessions.Session ses) {
        if (!ses.ownFolder || !FilePlaces.isOwnPath(ses.folder) || folderUsers(ses) > 0) return null;
        try {
            java.io.File f = FilePlaces.project(app, ses.folder);
            return f.isDirectory() ? f : null;
        } catch (java.io.IOException e) {
            return null;
        }
    }

    /**
     * An incognito chat's own folder, which it leaves while incognito forks of it still work there: the first of them
     * owns it from now on (Backup leaves it out by that, and it goes with that chat). Not when a chat that isn't
     * incognito works there too: then it is that one's work as well, and stays. A chat never gains a folder it didn't
     * have from its own or from one of these. True: nobody could own it, as they only work in folders below it (it is
     * listed in PrivateLeft until they are gone).
     */
    private boolean handFolder(Sessions.Session s, String rel) {
        Sessions.Session heir = null;
        for (Sessions.Session o : sessions.all) {
            if (o == s || o.parent.equals(s.id) || o.editCopy || deletingGroup.contains(o)) continue;
            if (!o.folder.equals(rel) && !o.folder.startsWith(rel + "/")) continue;
            if (!o.incognito) return false;
            if (heir == null && o.folder.equals(rel)) heir = o;
        }
        if (heir == null) return true;
        heir.ownFolder = true; // (it works in it: its own folder now, gone with it)
        if (heir.madeFolder.isEmpty()) heir.madeFolder = rel; // (one it made itself before stays its own too)
        sessions.save(heir);
        return false;
    }

    /** Does another chat work in this folder (or in one inside it)? */
    private boolean folderTaken(Sessions.Session ses, String rel) {
        return folderUse(ses.id, rel) > 0;
    }

    /** Who else works in this folder or in one inside it: 0 nobody, 1 only incognito chats, 2 one that isn't. */
    private int folderUse(String id, String rel) {
        int use = 0;
        for (Sessions.Session o : sessions.all) {
            if (o.id.equals(id) || o.parent.equals(id) || o.folder.isEmpty() || o.editCopy || deletingGroup.contains(o)) continue;
            if (!o.folder.equals(rel) && !o.folder.startsWith(rel + "/")) continue;
            if (!o.incognito) return 2;
            use = 1;
        }
        return use;
    }

    /**
     * An incognito chat's own folders, removed in Linux (links in them aren't followed out), unless a chat works there;
     * confirmed to PrivateLeft once all of them are gone (whole: these are all it has listed).
     */
    private void removePrivateFolders(final String id, final List<String> folders, final boolean whole) {
        new Thread(() -> {
            boolean ok = whole;
            for (String rel : folders) {
                if (!FilePlaces.isOwnPath(rel) && !BackupPlan.isHelperFolder(rel) && !BackupPlan.isTeamFolder(rel)) continue;
                try {
                    int use = Backup.onMain(app, R.string.hub_something_wrong, () -> { // (right before: one may be there by now)
                        int u = folderUse(id, rel);
                        if (u == 2) PrivateLeft.keep(app, rel); // (its work as well now)
                        return u;
                    });
                    if (use > 0) {
                        ok &= use == 2;
                        continue;
                    }
                    String out = Linux.exec(app, "cd /root/.buddy/work && rm -rf -- '" + rel.replace("'", "'\\''") + "'", 300);
                    if (!out.trim().endsWith("[exit 0]")) {
                        ok = false;
                        android.util.Log.w("Buddy", "own folder of " + id + " not removed"); // (its name has the chat's title)
                    }
                } catch (Exception e) {
                    ok = false;
                    android.util.Log.w("Buddy", "own folder of " + id + " not removed: " + e.getClass().getSimpleName());
                }
            }
            if (ok) PrivateLeft.done(app, id, "folders");
        }, "private-folders").start();
    }

    /** An incognito chat's attachments, unless another chat (a fork's) has them too. */
    private void dropAttachments(Sessions.Session s) {
        java.util.Set<String> mine = new java.util.HashSet<>();
        for (Sessions.Msg m : new ArrayList<>(s.messages)) mine.addAll(m.files);
        if (mine.isEmpty()) return;
        for (Sessions.Session o : sessions.all) {
            if (o == s || deletingGroup.contains(o)) continue; // (its team's leader copies members' files: same group)
            for (Sessions.Msg m : new ArrayList<>(o.messages)) mine.removeAll(m.files);
        }
        java.io.File dir = Attachments.dir(app);
        for (String id : mine) {
            if (id.contains("/") || id.contains("..")) continue;
            //noinspection ResultOfMethodCallIgnored
            new java.io.File(dir, id).delete();
        }
    }

    /** The chat moves out of its own folder: an empty one isn't left behind. */
    private void leaveOwn(Sessions.Session ses) {
        java.io.File own = ownFolderOf(ses);
        if (own != null) dropEmpty(own);
    }

    /** Removes a folder that holds no file (empty folders in it go along: a team's, say); true when it is gone. */
    static boolean dropEmpty(java.io.File dir) {
        java.io.File[] kids = dir.listFiles();
        if (kids == null) return false;
        for (java.io.File k : kids) {
            // (a link is a file here, wherever it points: it isn't followed)
            if (java.nio.file.Files.isSymbolicLink(k.toPath()) || !k.isDirectory() || !dropEmpty(k)) return false;
        }
        return dir.delete();
    }

    /**
     * A folder of the workspace was renamed on the Files screen: the chats whose project it was, or was in, follow it
     * (not a working one: its agent is in the folder under its old name, and makes it again).
     */
    void folderRenamed(String from, String to) {
        for (Sessions.Session s : new ArrayList<>(sessions.all)) {
            if (s.madeFolder.equals(from) || s.madeFolder.startsWith(from + "/")) { // (where "its own folder" leads back to)
                String made = to + s.madeFolder.substring(from.length());
                s.madeFolder = FilePlaces.isOwnPath(made) ? made : "";
                sessions.save(s);
            }
            if (s.running || (!s.folder.equals(from) && !s.folder.startsWith(from + "/"))) continue;
            s.folder = to + s.folder.substring(from.length());
            s.ownFolder = s.ownFolder && FilePlaces.isOwnPath(s.folder); // (moved out of chats/: a plain project now)
            if (!s.messages.isEmpty()) s.reseed = true;
            sessions.save(s);
        }
        changed();
    }

    void setKeepFiles(Sessions.Session ses, boolean on) {
        ses.keepFiles = on;
        sessions.save(ses);
        changed();
    }

    /**
     * Add or take away an app from a chat's "Allowed without asking" (until its run ends, see Guard.runRule; with a
     * schedule, kept for its scheduled runs).
     */
    void setAllowed(Sessions.Session ses, String pkg, boolean on) {
        if (on) ses.allowed.add(pkg);
        else ses.allowed.remove(pkg);
        if (ses.schedule != null) sessions.save(ses);
        changed();
    }

    /**
     * The calling chat's approvals choice (any thread, see Session.approvals): "", "routine" or "strict". Always ""
     * for a session outside Buddy's chats and for a sub-agent, which only looks things up.
     */
    String approvalsFor(String chat) {
        Sessions.Session s = byId(chat);
        if (s != null && !s.parent.isEmpty()) { // a working member or sub-agent: its chat's "Always ask" holds for it too
            Sessions.Session p = s.works ? byId(s.parent) : null;
            return p != null && "strict".equals(p.approvals) ? "strict" : "";
        }
        return s != null ? s.approvals : "";
    }

    /** The chat with this id, for a tool's thread (a copy of the list: it changes on the main thread); or null. */
    private Sessions.Session byId(String chat) {
        if (chat == null) return null;
        for (Sessions.Session s : new ArrayList<>(sessions.all)) if (s.id.equals(chat)) return s;
        return null;
    }

    /** The calling chat's agent acted in this app (any thread): kept with the chat (see Session.apps), saved when new. */
    void appUsed(String chat, String pkg) {
        final Sessions.Session s = byId(chat);
        if (s == null || pkg == null || !s.apps.add(pkg)) return;
        main.post(() -> {
            if (sessions.all.contains(s)) sessions.save(s);
        });
    }

    /** The line under a chat's header applies to it: not a sub-agent's chat, nor a notification rule's. */
    boolean approvalsEditable(Sessions.Session ses) {
        return ses != null && ses.parent.isEmpty() && !Triggers.ruleChat(app, ses.id);
    }

    void setApprovals(Sessions.Session ses, String choice) {
        // what the old choice approved and the agent hasn't used yet doesn't carry over into the new one
        if (!choice.equals(ses.approvals)) Guard.forget(ses.id);
        ses.approvals = choice;
        sessions.save(ses);
        changed();
    }

    /** The calling chat's "Allowed without asking" apps (any thread); empty for a session outside Buddy's chats. */
    java.util.Set<String> allowedFor(String chat) {
        Sessions.Session s = byId(chat);
        if (s == null) return java.util.Collections.emptySet();
        synchronized (s.allowed) {
            return new java.util.HashSet<>(s.allowed);
        }
    }

    /**
     * Whether the agent behind a phone tool call has Linux tools (any thread): its chat's own, or for the user's own
     * sessions outside Buddy's chats (no chat), the Settings default.
     */
    boolean devFor(String chat) {
        if (chat == null) return Prefs.devMode(app);
        for (Sessions.Session s : new ArrayList<>(sessions.all)) if (s.id.equals(chat)) return s.dev;
        return false;
    }

    /** Stop every chat that is working (the bubble's stop button). */
    void stopAll() {
        for (Sessions.Session s : new java.util.ArrayList<>(sessions.all)) {
            s.sendNow = 0; // (also where Send now's run is over and the next is about to start: see settleNotes)
            if (!s.running) continue;
            if (!s.member.isEmpty()) { // (its team's leader doesn't carry on by itself after it: until the user writes)
                Sessions.Session lead = sessions.find(s.parent);
                if (lead != null) {
                    lead.carriedOn = Team.MAX_CARRY_ON;
                    WatchDesk.stopped(lead.id);
                }
            }
            stop(s);
        }
    }

    /**
     * The user skips an agent that is slow to answer in a chat set to Auto: its run stops and the message goes on to
     * the next route with the steps done so far, as when the agent is overloaded (the route isn't marked, so the list
     * can pick it again; the chat itself stays with the one that answers now).
     */
    void skip(Sessions.Session ses) {
        if (!ses.running || !ses.autoRun || ses.team != null) return;
        ses.autoSkip = true;
        stop(ses);
    }

    /**
     * The steps on the phone of the chat's latest run end now: its agent ends only once the helper's stop has reached it,
     * seconds later. Its tag, for that stop.
     */
    private static String stopSteps(Sessions.Session ses) {
        McpServer.stopped(ses.id);
        ScreenLayer screen = BuddyCore.get().screen();
        String tag = McpServer.runTag(ses.id);
        if (screen != null && !tag.isEmpty()) screen.control(ScreenLayer.STOP, tag);
        return tag;
    }

    void stop(Sessions.Session ses) {
        ses.sendNow = 0; // (Stop means stop, also after Send now)
        if (ses.parent.isEmpty()) { // a stopped task's helpers stop with it, and its team's members
            Helpers.stop(this, ses.id);
            Team.stop(this, ses.id);
            // (and its leader doesn't carry on by itself, also when it wasn't working: until the user writes again)
            if (ses.team != null) ses.carriedOn = Team.MAX_CARRY_ON;
        }
        if (!ses.running) {
            WatchDesk.stopped(ses.id);
            return;
        }
        String tag = stopSteps(ses);
        RunControl.stopPaused();
        try {
            Helper.run(app, "stop", ses.id, tag); // (this run: not one begun after the tap)
            // set now: the run's own buddy_done can arrive before buddy_stopped, and must not send the notes
            ses.outcome = "stopped";
            ses.gaveUp = null; // (the user's Stop, also when Buddy was stopping it already: see giveUp)
            ses.status = app.getString(R.string.hub_stopping);
            // a run that can no longer speak (see buddy-run's end_run) never says it has ended: the stop that killed
            // it is its end, and the chat doesn't stay on "Stopping" (issue #53)
            final int id = ses.runId;
            main.postDelayed(() -> {
                if (!ses.running || ses.runId != id) return;
                ses.running = false;
                ses.ends.over(McpServer.runTag(ses.id)); // (not the tag stopped: a refused run's Stop went on to the earlier one)
                ses.status = "";
                if (!sessions.all.contains(ses)) return; // deleted meanwhile: a line would bring the chat back
                // (stopped: Auto's try lets its held errors go; after Skip it hands the message on, the notes with it)
                boolean handed = autoEnd(ses);
                runEnded(ses, handed);
                settleNotes(ses, handed);
                if (!ses.member.isEmpty()) Team.reported(this, ses); // (its team's leader isn't waiting for it any more)
                changed();
            }, STOP_GIVE_UP_MS);
        } catch (Exception e) {
            add(ses, Kind.ERROR, e.getMessage());
        }
        changed();
    }

    void note(Sessions.Session ses, Kind kind, String text) {
        add(ses, kind, text);
        changed();
    }

    /**
     * A request of the chat's agent couldn't connect to this service's server (the relay): the chat's line names it
     * instead of waiting for an answer, until a request gets through (service null). Any thread.
     */
    void unreachable(String chat, String service) {
        main.post(() -> {
            Sessions.Session ses = sessions.find(chat);
            if (ses == null || !ses.running || java.util.Objects.equals(service, ses.unreachable)) return;
            ses.unreachable = service;
            changed();
        });
    }

    /**
     * This chat's agent used a phone tool, or one of its calls waits: it hasn't stopped answering, and nor has the leader
     * that waits for it. Only them: another chat's agent may have. Null (a session outside Buddy): none.
     */
    void onToolActivity(String chat) {
        Sessions.Session s = chat == null ? null : sessions.find(chat);
        if (s == null) return;
        long now = SystemClock.elapsedRealtime();
        if (s.running) s.lastEventAt = now;
        Sessions.Session lead = s.parent.isEmpty() ? null : sessions.find(s.parent);
        if (lead != null && lead.running) lead.lastEventAt = now;
    }

    /** The latest chat on this model of the phone has Linux tools (false: it hasn't, or there is none). */
    boolean usedWithLinux(String model) {
        synchronized (sessions) {
            for (Sessions.Session s : sessions.all) if (Lite.on(s) && ("@" + OnPhone.ID + "/" + model).equals(Models.effective(s))) return s.dev;
        }
        return false;
    }

    /** The latest OpenCode chat on a model on this phone (lite): what the warm-up copies its model and settings from. */
    Sessions.Session warmTemplate() {
        Sessions.Session any = null; // (one on Buddy's engine first: its effort is the first line of the prompt the warm-up reads)
        synchronized (sessions) {
            for (Sessions.Session s : sessions.all) {
                if (!Lite.on(s)) continue;
                String ref = Models.effective(s);
                Providers.P p = Providers.of(ref);
                if (p == null || !OnPhone.ID.equals(p.id)) continue;
                if (BuddyEngine.runs(Providers.model(ref))) return s;
                if (any == null) any = s;
            }
        }
        return any;
    }

    void onEvent(JSONObject ev) {
        Sessions.Session ses = sessions.find(ev.optString("buddy_session", null));
        if (ses == null) return; // unknown chat (deleted, or started outside Buddy)
        if (ses.ends.late(ev.optString("type"), ev.optString("buddy_run"), McpServer.runTag(ses.id))) return;
        long before = ses.streamAt; // (its thinking began after the event before, or the message that started the run)
        ses.lastEventAt = SystemClock.elapsedRealtime();
        ses.streamAt = ses.lastEventAt;
        String type = ev.optString("type");
        if (!ses.running && (("system".equals(type) && !"model".equals(ev.optString("subtype"))) || "assistant".equals(type))) {
            startRun(ses);
            before = ses.streamAt;
        }
        // thinking of the chat's own agent only: a Claude Code sub-agent's (parent_tool_use_id) would mix into it
        final boolean own = ev.isNull("parent_tool_use_id");
        switch (type) {
            case "stream_event": { // a piece of a thinking block as it comes (see buddy-run): its step grows live
                JSONObject e = ev.optJSONObject("event"), d = e == null ? null : e.optJSONObject("delta");
                if (own && ses.running && d != null && "thinking_delta".equals(d.optString("type"))) think(ses, d.optString("thinking"), false, before);
                break;
            }
            case "system":
                if ("model".equals(ev.optString("subtype"))) { // Codex, after its turn (see buddy-run)
                    String m = ev.optString("model", "");
                    if (!m.isEmpty() && !m.equals(ses.actualModel)) {
                        ses.actualModel = m;
                        sessions.save(ses);
                        changed();
                    }
                } else if ("status".equals(ev.optString("subtype"))) { // Claude Code: compacting the conversation
                    if ("compacting".equals(ev.optString("status"))) ses.status = app.getString(R.string.hub_compacting);
                } else if ("api_retry".equals(ev.optString("subtype"))) { // Claude Code: its request failed
                    tryingAgain(ses, new ApiRetry(ev.optInt("attempt"), ev.optInt("max_retries"), ev.optString("error"),
                            ev.optInt("error_status"), ev.optLong("retry_delay_ms"), ses.streamAt));
                } else if ("compact_boundary".equals(ev.optString("subtype"))) {
                    JSONObject cm = ev.optJSONObject("compact_metadata");
                    if (cm != null && cm.optLong("post_tokens") > 0) {
                        ses.ctxUsed = cm.optLong("post_tokens");
                        add(ses, Kind.STEP, app.getString(R.string.hub_compacted,
                                Models.tokens(cm.optLong("pre_tokens")), Models.tokens(ses.ctxUsed)));
                    }
                } else if ("init".equals(ev.optString("subtype"))) {
                    ses.status = app.getString(R.string.hub_thinking);
                    // the model really in use (Claude Code says it here), shown when the chat is on "Default"
                    String m = ev.optString("model", "");
                    if (!m.isEmpty() && !m.equals(ses.actualModel)) {
                        ses.actualModel = m;
                        sessions.save(ses);
                    }
                }
                break;
            case "assistant": {
                JSONObject msg = ev.optJSONObject("message");
                JSONObject u = msg == null ? null : msg.optJSONObject("usage");
                // Claude Code: what this request sent and got is how full the context is now (not a subagent's)
                if (u != null && ev.isNull("parent_tool_use_id")) {
                    long used = u.optLong("input_tokens") + u.optLong("cache_creation_input_tokens")
                            + u.optLong("cache_read_input_tokens") + u.optLong("output_tokens");
                    if (used > 0) ses.ctxUsed = used;
                }
                JSONArray content = msg == null ? null : msg.optJSONArray("content");
                if (content == null) break;
                for (int i = 0; i < content.length(); i++) {
                    JSONObject c = content.optJSONObject(i);
                    if (c == null) continue;
                    if ("thinking".equals(c.optString("type"))) { // whole (one kept to itself comes empty: nothing)
                        if (own) think(ses, c.optString("thinking"), true, before);
                    } else if ("text".equals(c.optString("type"))) {
                        // its own words or step after its thinking: that thinking is over (Buddy's own lines and the
                        // user's notes don't end it: a block still coming would be split in two)
                        if (own) {
                            foldThought(ses);
                            if (!c.optString("text").trim().isEmpty()) ownStepsOver(ses); // (it speaks: it has had their results)
                        }
                        String t = c.optString("text").trim();
                        if (own && Lite.small(ses) && t.startsWith("Buddy:")) t = t.substring(6).trim(); // (it sometimes begins with its name, as in a script)
                        if (t.contains(QUIET)) { // the agent's "no news" for a quiet scheduled run: not shown
                            ses.quietSaid = true;
                            t = t.replace(QUIET, "").trim();
                        }
                        if (!t.isEmpty()) {
                            if (!commandRuns(ses)) ses.cmd = null; // it speaks again: the command it ran before is behind it
                            if (ses.autoRun) ses.runLog.add("Said: " + t);
                            add(ses, Kind.BUDDY, t, replyFiles(ses, t));
                            ses.lastReply = t;
                            ses.gotText = true;
                            CodexLive.agentSaid(ses, t); // a live voice call in this chat tells the user
                        }
                    } else if ("tool_use".equals(c.optString("type"))) {
                        final Sessions.Msg words = own ? ses.thought : null; // (told just before it: they belong above it)
                        if (own) foldThought(ses);
                        // a step that isn't the phone's (a Linux command, a file edit): the screen is the user's again
                        String tn = c.optString("name");
                        ses.phoneStep = tn.startsWith(TOOL_PREFIX);
                        if (tn.startsWith(TOOL_PREFIX)) ses.phoneToolAt = SystemClock.elapsedRealtime();
                        else if (!BOOKKEEPING.contains(tn)) ses.otherToolAt = SystemClock.elapsedRealtime();
                        ses.reseed = false; // its agent got the conversation and is at work on it
                        String step = describeTool(c.optString("name"), c.optJSONObject("input"));
                        // (every agent's shell step comes here as Bash: see buddy-run's stream_<agent>)
                        JSONObject tin = c.optJSONObject("input");
                        if ("Bash".equals(tn) && tin != null && !tin.optString("command").trim().isEmpty()) {
                            ses.cmd = tin.optString("command");
                            ses.cmdAt = SystemClock.elapsedRealtime();
                        } else if (step != null && !commandRuns(ses)) {
                            ses.cmd = null;
                        }
                        String full = step == null ? null : describeTool(c.optString("name"), c.optJSONObject("input"), true);
                        boolean teamStep = tn.equals(TOOL_PREFIX + "team") || tn.equals(TOOL_PREFIX + "team_change");
                        if (full != null && teamStep && ses.stepsShown.remove(full)) {
                            // (Buddy showed it when the call came in: not twice)
                            for (Work w : ses.open) if (w.id.isEmpty() && tn.endsWith(w.tool)) w.id = c.optString("id");
                        } else if (step != null) {
                            if (teamStep) ses.stepsReported.add(full); // (its call comes in after: not shown again then)
                            if (!BOOKKEEPING.contains(tn)) { // a step of the task, for Auto's hand-over (issue #32)
                                ses.runSteps++;
                                if (ses.autoRun) ses.runLog.add("Step: " + full);
                            }
                            Work w = Work.of(tn, tin, c.optString("id"));
                            Work shown = typed(ses, w, full);
                            if (shown != null) w = shown;
                            else addStep(ses, full, w);
                            if (words != null && ses.answer != null) above(ses, words, row(ses, w));
                            if (tn.startsWith(TOOL_PREFIX)) {
                                failedBefore(ses, w, full); // (it failed before it was reported)
                                if (w != null && !w.met) seenBefore(ses, w);
                            }
                            ses.status = w == null ? step : w.now;
                            String n = c.optString("name");
                            if (n.equals(TOOL_PREFIX + "confirm") || n.equals(TOOL_PREFIX + "ask")) CodexLive.agentWaiting(ses, step, c.optJSONObject("input"));
                        }
                    }
                }
                break;
            }
            case "user": { // Claude Code: what its steps came to
                JSONObject msg = ev.optJSONObject("message");
                JSONArray content = msg == null ? null : msg.optJSONArray("content");
                JSONObject more = ev.optJSONObject("tool_use_result");
                // (a sub-agent's: its results say nothing of the agent's own message, whose step may still be written)
                boolean sub = !ev.isNull("parent_tool_use_id") && !ev.optString("parent_tool_use_id").isEmpty();
                for (int i = 0; content != null && i < content.length(); i++) {
                    JSONObject c = content.optJSONObject(i);
                    if (c == null || !"tool_result".equals(c.optString("type"))) continue;
                    if (!sub) dropDrafts(ses, c.optString("tool_use_id"));
                    result(ses, c.optString("tool_use_id"), said(c.opt("content")), c.optBoolean("is_error"), -1,
                            more == null ? "" : Work.patch(more.optJSONArray("structuredPatch")), false, null);
                }
                break;
            }
            case "buddy_typing": // a file or a command as the model writes it (see buddy-run's typed)
                if (ses.running) typing(ses, ev.optString("id"), ev.optString("name"), ev.optString("json"));
                break;
            case "buddy_result": // the other agents' (see buddy-run's WORK)
                if (!ev.optBoolean("live") && !ev.optString("id").isEmpty()) dropDrafts(ses, ev.optString("id"));
                result(ses, ev.optString("id"), ev.optBoolean("background") ? app.getString(R.string.work_background) : ev.optString("text"),
                        ev.optBoolean("failed"), ev.optLong("ms", -1),
                        ev.optString("diff"), ev.optBoolean("live"), ev.optJSONObject("web"));
                break;
            case "result": {
                foldThought(ses); // (the run's end: its thinking is over, answer or not)
                // Claude Code: the context size it works with for the chat's model (its own idea of an unknown one)
                JSONObject mu = ev.optJSONObject("modelUsage");
                if (mu != null) {
                    JSONObject m = mu.optJSONObject(ses.actualModel);
                    if (m == null) { // otherwise the one that did most of the reading (a helper model reads little)
                        for (java.util.Iterator<String> it = mu.keys(); it.hasNext(); ) {
                            JSONObject o = mu.optJSONObject(it.next());
                            if (o != null && (m == null || read(o) > read(m))) m = o;
                        }
                    }
                    if (m != null && m.optLong("contextWindow") > 0) ses.ctxWindow = m.optLong("contextWindow");
                    sessions.save(ses);
                }
                boolean error = ev.optBoolean("is_error") || !"success".equals(ev.optString("subtype", "success"));
                String r = ev.optString("result", "").trim();
                if (error && ses.outcome == null) ses.outcome = "failed";
                if (error) {
                    String shown = r.isEmpty() ? app.getString(R.string.hub_agent_stopped, ses.brainName()) : r;
                    addRunError(ses, shown);
                    CodexLive.agentSaid(ses, shown);
                } else if (r.contains(QUIET)) {
                    ses.quietSaid = true;
                    r = r.replace(QUIET, "").trim();
                    if (!ses.gotText && !r.isEmpty()) {
                        add(ses, Kind.BUDDY, r, replyFiles(ses, r));
                        ses.lastReply = r;
                    }
                } else if (!ses.gotText && !r.isEmpty()) {
                    add(ses, Kind.BUDDY, r, replyFiles(ses, r));
                    ses.lastReply = r;
                    CodexLive.agentSaid(ses, r);
                }
                break;
            }
            case "buddy_pictures": { // Codex: pictures its image tool made, which the reply may not name
                // a reply this turn already showed a picture, often a copy saved in the project: not the same one twice
                boolean shown = false;
                for (int i = ses.messages.size() - 1; i >= 0 && !shown; i--) {
                    Sessions.Msg m = ses.messages.get(i);
                    if (m.kind == Kind.USER || m.turn) break;
                    if (m.kind != Kind.BUDDY) continue;
                    for (String f : m.files) if (Attachments.isImage(f)) shown = true; // (a saved PDF's chip isn't one)
                }
                if (shown) break;
                JSONArray paths = ev.optJSONArray("paths");
                List<String> files = new ArrayList<>();
                for (int i = 0; paths != null && i < paths.length(); i++) {
                    String file = picture(paths.optString(i));
                    if (file != null) files.add(file);
                }
                if (!files.isEmpty()) add(ses, Kind.BUDDY, "", files);
                break;
            }
            case "buddy_error": {
                // the helper's own word on a run whose agent said nothing: not after the run said why itself
                if (ev.optBoolean("quiet") && ses.outcome != null) break;
                if (ses.outcome == null) ses.outcome = "failed";
                String text = ev.optString("text", app.getString(R.string.hub_something_wrong));
                addRunError(ses, text);
                CodexLive.agentSaid(ses, text);
                break;
            }
            case "buddy_stopped":
                // (Buddy stopped it: the agent had stopped answering, see giveUp; not when the user's Stop came too)
                if (ses.gaveUp != null && !"stopped".equals(ses.outcome)) {
                    String err = lastError(ses);
                    addRunError(ses, ses.gaveUp + (err.isEmpty() ? "" : "\n\n" + ses.brainName() + ": " + err));
                    ses.outcome = "failed";
                    ses.gaveUp = null;
                    break;
                }
                ses.outcome = "stopped";
                break;
            case "rate_limit_event": { // Claude Code, Codex: how much of the plan's 5-hour and weekly limits is used
                String warning = Usage.onEvent(app, ses.backend, ev);
                if (warning != null) add(ses, Kind.STEP, warning);
                break;
            }
            case "buddy_context": // Codex, after its turn (see buddy-run): how full the context is, and its size
                if (ev.optLong("used") > 0) ses.ctxUsed = ev.optLong("used");
                if (ev.optLong("window") > 0) ses.ctxWindow = ev.optLong("window");
                sessions.save(ses);
                break;
            case "buddy_step": // a line from the helper under the steps (Antigravity: a refused step)
                foldThought(ses);
                add(ses, Kind.STEP, ev.optString("text"));
                break;
            case "buddy_done":
                foldThought(ses);
                if (ses.running) {
                    ses.running = false;
                    ses.ends.over(ev.optString("buddy_run"));
                    ses.status = "";
                    List<String> left0 = savedFiles.remove(ses.id); // saved, but no reply came to show them under
                    if (left0 != null && !left0.isEmpty()) add(ses, Kind.BUDDY, "", left0);
                    boolean handed = autoEnd(ses);
                    runEnded(ses, handed);
                    if (!ses.member.isEmpty()) Team.reported(this, ses); // a team's member: its answer, in the team's chat
                    if (!ses.lastReply.isEmpty()) {
                        Prefs.setHadReply(app);
                        if (ses.parent.isEmpty()) flash(ses, ses.lastReply);
                    }
                    settleNotes(ses, handed);
                }
                break;
            default:
                break;
        }
        changed();
    }

    /**
     * The chat's line says that its agent tries again, and why, until that try starts: nothing tells when it works before
     * its answer is there, whole, so from then on the line is what it was (its running step's, that it thinks, or that it
     * makes the conversation shorter).
     */
    private void tryingAgain(Sessions.Session ses, ApiRetry r) {
        r.said(app.getString(R.string.hub_trying_again, r.attempt, r.of, r.why), ses.status, ses.retry);
        ses.retry = r;
        ses.status = r.line;
        main.postDelayed(() -> {
            if (ses.retry != r || !ses.running || !r.stands(ses.status)) return; // (a later one's, or something since)
            ses.status = r.before;
            changed();
        }, r.until - ses.streamAt);
    }

    // ---------------------------------------------------------------- state

    int runningCount() {
        return sessions.runningCount();
    }

    /**
     * For the smart reviewer, of the chat whose agent acts (call on the main thread): what the user asked for, what the
     * run came from when they didn't write it, and the agent's latest note; null for a session outside Buddy. A team
     * member's own chat holds its leader's words: what the user asked for is in the chat they talk to.
     */
    ReviewWords.Asked reviewContext(String chat) {
        Sessions.Session ses = chat == null ? null : sessions.find(chat);
        if (ses == null) return null;
        ReviewWords.Asked a = new ReviewWords.Asked();
        a.backend = ses.backend;
        for (int i = ses.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = ses.messages.get(i);
            if (m.kind == Kind.USER) break;
            if (m.kind != Kind.BUDDY && m.kind != Kind.STEP || m.text == null || m.text.isEmpty()) continue;
            a.note = m.text;
            break;
        }
        if (a.note.isEmpty() && ses.lastReply != null) a.note = ses.lastReply;
        Sessions.Session asked = sessions.find(Helpers.cardChat(app, chat));
        for (int i = asked == null ? -1 : asked.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = asked.messages.get(i);
            if (m.kind != Kind.USER) continue;
            if (othersWords(m)) { // (the user's part in it is their rule)
                String[] task = Triggers.task(app, asked.id);
                if (task != null) a.request = task[0];
                a.from = task != null && task[1] != null ? task[1] : m.text;
                break;
            }
            if (m.byAgent) { // (what the user asked for is before it)
                if (a.from == null) a.from = m.text;
                continue;
            }
            a.request = m.text;
            break;
        }
        return a;
    }

    /**
     * Is this line of the user's side somebody else's message, a notification rule's? (Older ones have no mark.)
     */
    private static boolean othersWords(Sessions.Msg m) {
        return m.kind == Kind.USER && (m.rule || ChatWords.ruleLine(m.text));
    }

    /**
     * Something the user says while the chat works (typed or dictated): shown in the chat now, passed to the
     * agent with its next phone action (see takeNotes), or sent as the next message if the task ends first.
     */
    String addNote(Sessions.Session ses, String text) {
        text = text == null ? "" : text.trim();
        if (text.isEmpty()) return null;
        if (sessions.find(ses.id) != ses) return null; // (deleted meanwhile: a message would bring it back)
        if (!ses.running) {
            String err = send(ses, text, null);
            // (refused, its agent being updated say: the words wait in the chat's message box, kept as its draft)
            if (err != null) {
                ChatActivity.keepUnsent(ses, text);
                changed();
            }
            return err;
        }
        ses.carriedOn = 0; // (the user's word, while it works: its leader may carry on by itself again)
        // writing to the agent while paused in the browser's live view: the user is done there
        if (RunControl.pausedForBrowser()) RunControl.resume();
        add(ses, Kind.USER, text);
        Sessions.Msg note = ses.messages.get(ses.messages.size() - 1);
        synchronized (ses.notes) {
            ses.notes.add(text);
            ses.noteMsgs.add(note);
        }
        add(ses, Kind.STEP, noteLine(ses));
        note.noteLine = ses.messages.get(ses.messages.size() - 1);
        changed();
        return null;
    }

    /** The chat's line under a note added while it works ("Added while working: …"); the bubble says it too. */
    String noteLine(Sessions.Session ses) {
        return app.getString(R.string.hub_note_added, ses.brainName());
    }

    /** A message the user added while the agent works, which the agent hasn't had yet (see takeBack). Main thread. */
    boolean notePending(Sessions.Session ses, Sessions.Msg m) {
        if (m.noteLine == null || !ses.running) return false;
        synchronized (ses.notes) {
            return indexOf(ses.noteMsgs, m) >= 0;
        }
    }

    /** Where this very message is in the list (not one equal to it), or -1. */
    private static int indexOf(List<Sessions.Msg> l, Sessions.Msg m) {
        for (int i = 0; i < l.size(); i++) if (l.get(i) == m) return i;
        return -1;
    }

    /**
     * Takes back a message the user added while the agent works (issues #135, #153): it and its line leave the chat,
     * and the agent never gets it. False when it is too late: the agent has it already. Main thread.
     */
    boolean takeBack(Sessions.Session ses, Sessions.Msg m) {
        if (m.noteLine == null) return false;
        synchronized (ses.notes) {
            int i = indexOf(ses.noteMsgs, m); // (by the message itself: on its way or passed on, it's too late)
            if (!ses.running || i < 0) return false;
            ses.notes.remove(i);
            ses.noteMsgs.remove(i);
        }
        ses.messages.remove(m.noteLine);
        ses.messages.remove(m);
        m.noteLine = null;
        ses.removals++;
        sessions.save(ses);
        changed();
        return true;
    }

    /** Whether Send now is offered on this message: it still waits, and stopping stops this one run alone (NoteEnd). */
    boolean canSendNow(Sessions.Session ses, Sessions.Msg m) {
        if (!notePending(ses, m)) return false;
        Sessions.Msg task = taskOf(ses, null); // (Check again over a rule's message has a rule's limits too)
        return NoteEnd.offered(!ses.parent.isEmpty(), ses.team != null, Triggers.ruleRun(ses.id) || task != null && task.rule,
                ses.autoSkip || ses.autoHold);
    }

    /**
     * Send now on a message added while the agent works (issue #153): its run is stopped, and once it is over all that
     * waits goes to it as the next message (settleNotes). False when it is too late: the agent has it already. Main thread.
     */
    boolean sendNow(Sessions.Session ses, Sessions.Msg m) {
        if (!canSendNow(ses, m)) return false;
        if (!"stopped".equals(ses.outcome)) stop(ses);
        if (!"stopped".equals(ses.outcome)) return true; // (it couldn't be stopped, and the chat says why)
        ses.sendNow = ses.runId;
        changed();
        return true;
    }

    /**
     * The user's latest message before what they added while the agent worked: all that was added, or only these (a run
     * can be for messages added in the one before it). Null when there is none.
     */
    private static Sessions.Msg taskOf(Sessions.Session ses, List<Sessions.Msg> added) {
        for (int i = ses.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = ses.messages.get(i);
            if (m.kind == Kind.USER && (added == null ? m.noteLine == null : indexOf(added, m) < 0)) return m;
        }
        return null;
    }

    /** What the run that ended was for, told again after Send now. Null when not known, or not the user's own (a rule's run). */
    private static Sessions.Asked askedOf(Sessions.Session ses, List<Sessions.Msg> added) {
        if (ses.asked != null) return ses.asked;
        Sessions.Msg task = taskOf(ses, added); // (Buddy started again during the run)
        if (task == null || task.rule) return null;
        String text = task.text == null ? "" : task.text;
        if (text.isEmpty() && !task.files.isEmpty()) text = LOOK_ATTACHED;
        if (!task.linux.isEmpty()) text = withLinux(text, task.linux);
        return new Sessions.Asked(text, task.files, task);
    }

    /** Is the run that ends now one the user stopped with Send now, with something to send? The next one starts at once. */
    private static boolean goesOnWithNotes(Sessions.Session ses, boolean handed) {
        if (NoteEnd.of(handed, ses.outcome, ses.runId, ses.sendNow) != NoteEnd.To.SEND_NOW) return false;
        synchronized (ses.notes) {
            return !ses.notes.isEmpty() || ses.handId != null;
        }
    }

    /**
     * The model to run. OpenCode's own default free model can take over 30 seconds to answer, so without
     * connected providers Buddy uses Big Pickle, which answers in seconds.
     */
    /** The helper's mode for a chat's run: "1" with Linux tools, "0" without. */
    private static String devArg(Sessions.Session ses) {
        return ses.dev ? "1" : "0";
    }

    private static String model(Sessions.Session ses) {
        String eff = Models.effective(ses); // the chat's pick, or a service the agent uses by default
        if (!eff.isEmpty() || !"opencode".equals(ses.backend)) return eff;
        String plan = Account.OPENCODE.plan;
        // the quick free model (OpenCode's own free default took 36 s for a "Hi"), while OpenCode still lists it. An
        // OpenCode account or Go key isn't in plan, on purpose: it changes nothing here (OpenCode's own default could
        // then be a Zen model billed to the account), and the user picks Go's or Zen's models in the model menu
        return (plan.isEmpty() || plan.equals("free models")) && Models.has("opencode", "opencode/big-pickle")
                ? "opencode/big-pickle" : "";
    }

    /**
     * Lite (a small model, see Lite): every run is an OpenCode conversation of its own (buddy-run), given its message
     * and the chat before it in words only (liteHistory): what the user said and what the agent answered, never the
     * earlier tasks' steps, screens and tool results (an on-phone model given those tapped their old element ids, and
     * lost its request when OpenCode summed them up). Before a run: in lite, the agent starts with the core tools
     * again; a chat that was in lite and isn't any more starts its agent anew with the chat so far, since its own
     * conversation holds only the last message. Main thread. Is this run in lite?
     */
    private static boolean liteBefore(Sessions.Session ses) {
        boolean lite = Lite.on(ses);
        if (lite) ses.liteGroups.clear();
        else if (!ses.liteAsk.isEmpty() && "opencode".equals(ses.backend)) ses.reseed = true;
        return lite;
    }

    /** The user's notes as the agent gets them: more than one are told apart, as they were sent (issue #135). */
    private static String joinNotes(List<String> notes) {
        if (notes.size() == 1) return notes.get(0);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < notes.size(); i++) {
            b.append(i > 0 ? "\n\n" : "").append("Message ").append(i + 1).append(" of ").append(notes.size()).append(":\n").append(notes.get(i));
        }
        return b.toString();
    }

    /**
     * A note that arrived too late for the run: becomes the next message (already shown in the chat). plain: as typed;
     * lead: what the agent is told before it (NoteEnd). files: those of the message lead tells again. anew: its agent
     * starts a conversation of its own, with the chat before the message at from.
     */
    private void sendNoteAsMessage(Sessions.Session ses, String text, String plain, String lead, List<String> files,
                                   boolean anew, Sessions.Msg from) {
        if (AgentUpdates.updating(ses.backend)) { // (its agent is being updated: the words wait in the message box)
            ses.unsent = ses.unsent == null ? plain : ses.unsent + "\n" + plain;
            add(ses, Kind.STEP, AgentUpdates.wait(app, ses.backend));
            ReplyNotices.notStarted(app, ses, AgentUpdates.wait(app, ses.backend));
            return;
        }
        final int[] run = {-1}; // this run's id, once it has started (as in send)
        boolean team = ses.team != null && ses.parent.isEmpty() && !Lite.small(ses);
        String earlier = "";
        if (Lite.on(ses)) { // (a conversation of its own too, with the chat in words: see liteBefore)
            ses.liteGroups.clear();
            // without the notes themselves, which this run is for: the answer that followed them was to the task
            // before them (from the end back to the last message of the user's that isn't one of them)
            java.util.Set<Sessions.Msg> notes = new java.util.HashSet<>();
            List<Sessions.Msg> msgs = new ArrayList<>(ses.messages);
            String[] noted = app.getString(R.string.hub_note_added, "\u0000").split("\u0000", -1);
            for (int i = msgs.size() - 1; i >= 0; i--) {
                Sessions.Msg m = msgs.get(i);
                if (m.kind != Kind.USER) continue;
                String t = m.text == null ? "" : m.text.trim();
                // (a note has Buddy's "Added while working" line after it: a short message of the user's that the
                // notes happen to contain isn't one)
                if (t.isEmpty() || !text.contains(t) || !(i + 1 < msgs.size() && noteLine(msgs.get(i + 1), noted))) break;
                notes.add(m);
            }
            earlier = liteHistory(ses, msgs.size(), notes);
        }
        int at0 = indexOf(ses.messages, from);
        String soFar = anew ? chatSoFar(ses, at0 < 0 ? ses.messages.size() : at0) : "";
        try {
            Helper.runFor(app, ses.id, code -> main.postDelayed(() -> helperGone(ses, run[0], code), HELPER_GONE_MS),
                    "ask", ses.id, ses.backend, devArg(ses),
                    (team ? Team.brief(ses.team, ses) + earlier + Team.digest(ses, heardNow) : earlier)
                            + soFar + lead + text, model(ses), android.text.TextUtils.join(",", files), ses.effort,
                    anew ? "fresh" : "", Lite.on(ses) ? "lite" : "", ses.folder, ses.incognito ? "incognito" : ""); // (in its project folder, as its other runs)
        } catch (Exception e) {
            heardNow.clear();
            add(ses, Kind.ERROR, e.getMessage());
            ReplyNotices.notStarted(app, ses, e.getMessage());
            return;
        }
        for (Sessions.Msg m : heardNow) m.heard = true;
        heardNow.clear();
        if (Lite.on(ses) && !team) { // (Continue tells this run's message again, with the words it was given; a
            // leader's stays the user's message the team works on, which it is told when it carries on)
            ses.liteAsk = lead + text;
            ses.liteEarlier = earlier;
        }
        if (team) {
            ses.teamAt = ses.messages.size(); // (the leader has had word of everything up to here)
            sessions.save(ses); // (so a restart doesn't tell it again)
        }
        if (!ses.member.isEmpty()) { // a member's late note is what this run answers
            int at = ses.messages.size() - 1;
            while (at > 0 && ses.messages.get(at).kind != Kind.USER) at--; // (the note's own message)
            ses.toldAt = Math.max(0, at);
            boolean leader = plain.startsWith("[From the leader]");
            ses.toldBy = leader ? app.getString(R.string.team_leader) : "";
            ses.told = leader ? text.substring(text.indexOf('\n') + 1) : text;
        }
        startRun(ses);
        ses.asked = new Sessions.Asked(lead + text, files, from);
        run[0] = ses.runId;
        ses.status = app.getString(R.string.hub_thinking);
        changed();
        watch(ses); // (an agent that stops answering is given up on, as in send)
    }

    /** The user dismissed the offer to continue a cut-off run. */
    void dismissInterrupted(Sessions.Session ses) {
        ses.interrupted = false;
        sessions.save(ses);
        changed();
    }

    /** Notes the user added before stopping this chat, for its message box; taken once (null when none). */
    String takeUnsent(Sessions.Session ses) {
        String text = ses.unsent;
        ses.unsent = null;
        return text;
    }

    /** The newest working chat, or null. */
    /** The working chat with the latest step: one the user talks to, not a sub-agent (those work for their parent). */
    Sessions.Session latestRunning() {
        Sessions.Session latest = null;
        for (Sessions.Session s : sessions.all)
            if (s.running && s.parent.isEmpty() && (latest == null || s.lastEventAt > latest.lastEventAt)) latest = s;
        return latest;
    }

    /**
     * Notes for the agent that's working, to attach to a phone tool's result (any thread). Taken once: null
     * when there are none.
     */
    /**
     * chat: the calling chat, whose notes these are. A session outside Buddy's chats (null: a terminal, a paired
     * computer) never gets any chat's: what the user added is for the chat it was written in.
     */
    /** Whether takeNotes(chat) would hand something over. */
    boolean hasNotes(String chat) {
        if (chat == null) return false;
        for (Sessions.Session s : new ArrayList<>(sessions.all)) {
            if (!s.running || (chat != null ? !s.id.equals(chat) : !s.parent.isEmpty())) continue;
            synchronized (s.notes) {
                if (!s.notes.isEmpty()) return true;
            }
        }
        return false;
    }

    String takeNotes(String chat) {
        if (chat == null) return null;
        for (Sessions.Session s : new ArrayList<>(sessions.all)) {
            if (!s.running || "stopped".equals(s.outcome)) continue; // (stopped: they go back into the message box)
            // (a sub-agent's phone step must not take what the user told its parent, which waits in delegate)
            if (chat != null ? !s.id.equals(chat) : !s.parent.isEmpty()) continue;
            String joined;
            synchronized (s.notes) {
                if (s.notes.isEmpty()) continue;
                joined = joinNotes(s.notes);
                s.notes.clear();
                s.noteMsgs.clear();
            }
            main.post(() -> {
                if (sessions.find(s.id) != s) return; // (deleted meanwhile: a line would bring it back)
                add(s, Kind.STEP, app.getString(R.string.hub_note_passed));
                changed();
            });
            return joined;
        }
        return null;
    }

    /**
     * The run is over, however it ended (its buddy_done, a failure, Stop's give-up): what the user added that the
     * agent never got is settled here, once. Some on their way to Claude Code's hook come back first (a late answer
     * from the hook is refused, see notesHanded). Stopped: back into the message box, or at once to the agent when the
     * user stopped it with Send now. Handed on by Auto: with the message to the next agent. Otherwise sent as the next
     * message; if a new run has started meanwhile, they wait for its next step instead. Main thread.
     */
    private void settleNotes(Sessions.Session ses, boolean handed) {
        String left;
        List<Sessions.Msg> msgs;
        final List<String> texts;
        final int run = ses.runId;
        final NoteEnd.To to = NoteEnd.of(handed, ses.outcome, run, ses.sendNow);
        synchronized (ses.notes) {
            restoreHand(ses);
            left = ses.notes.isEmpty() ? null : android.text.TextUtils.join("\n", ses.notes);
            msgs = new ArrayList<>(ses.noteMsgs);
            texts = new ArrayList<>(ses.notes);
            ses.notes.clear();
            ses.noteMsgs.clear();
            if (left == null) return;
            if (to == NoteEnd.To.MESSAGE || to == NoteEnd.To.SEND_NOW) {
                final String msg = left, forAgent = joinNotes(texts);
                // a run that showed nothing: its agent may have had neither the chat it was handed nor its message
                final boolean lite = Lite.on(ses), showed = ses.gotText || ses.runSteps > 0 || !ses.lastReply.isEmpty();
                final boolean anew = !showed && (ses.handover != null || ses.reseed);
                // (lite: each run is a conversation of its own, with that message in its words, but not the files)
                final Sessions.Asked was = NoteEnd.again(to, showed && !lite, anew) ? askedOf(ses, msgs) : null;
                final String lead = NoteEnd.lead(to, was == null || lite ? null : was.text);
                final List<String> files = was == null ? new ArrayList<>() : was.files;
                final Sessions.Msg from = was != null && was.msg != null ? was.msg : msgs.isEmpty() ? null : msgs.get(0);
                main.post(() -> {
                    if (sessions.find(ses.id) != ses) return; // (deleted meanwhile: nothing starts its agent again)
                    if (!ses.running && to == NoteEnd.To.SEND_NOW) {
                        if (ses.sendNow != run) { // (Stop came after it, in this last moment)
                            backInBox(ses, msg);
                            changed();
                            return;
                        }
                        ses.sendNow = 0;
                        RunControl.allow(); // (the user's own message: it lifts the minute after a Stop, as one from the box does)
                    }
                    if (!ses.running) {
                        sendNoteAsMessage(ses, forAgent, msg, lead, files, anew, from);
                        return;
                    }
                    synchronized (ses.notes) { // (a new run began meanwhile: they wait for its next step)
                        ses.notes.addAll(0, texts);
                        ses.noteMsgs.addAll(0, msgs);
                    }
                    changed();
                });
                return;
            }
        }
        if (to == NoteEnd.To.NEXT_AGENT) { // Auto hands the message on: the next agent gets them with it
            ses.autoPrompt += "\n\n(The user added this while the other agent was working; if it asks something, answer it:) " + joinNotes(texts);
            sessions.save(ses);
        } else { // Stop means stop: no new run
            backInBox(ses, left);
        }
    }

    /** Notes the agent never got go back into the chat's message box, which a line in the chat says. */
    private void backInBox(Sessions.Session ses, String notes) {
        ses.unsent = ses.unsent == null ? notes : ses.unsent + "\n" + notes;
        add(ses, Kind.STEP, app.getString(R.string.hub_note_not_sent));
    }

    /** How long Claude Code's hook has to say it handed the notes over before they come back (ms). */
    private static final long HAND_MS = 20_000;

    /**
     * The user's notes for Claude Code's hook between two of its steps (linux/buddy-claude-notes): "id\ntext", or ""
     * when there are none, the run was stopped, or some are on their way already. They stay Buddy's (handId) until the
     * hook says it handed them over (notesHanded); else they come back after HAND_MS or at the run's end. Any thread.
     */
    String handNotes(String chat) {
        Sessions.Session s = byId(chat);
        if (s == null || !s.running || "stopped".equals(s.outcome)) return "";
        String joined, id;
        synchronized (s.notes) {
            if (s.notes.isEmpty() || s.handId != null) return "";
            byte[] b = new byte[12];
            new java.security.SecureRandom().nextBytes(b);
            StringBuilder h = new StringBuilder();
            for (byte x : b) h.append(String.format("%02x", x));
            id = h.toString();
            s.handId = id;
            s.handNotes = new ArrayList<>(s.notes);
            s.handMsgs = new ArrayList<>(s.noteMsgs);
            joined = joinNotes(s.notes);
            s.notes.clear();
            s.noteMsgs.clear();
        }
        main.postDelayed(() -> {
            synchronized (s.notes) {
                if (!id.equals(s.handId)) return;
                restoreHand(s);
            }
            changed(); // (it waits again: Take back and Send now show again)
        }, HAND_MS);
        return id + "\n" + Tools.noteText(Untrusted.updateMark(chat), joined);
    }

    /**
     * The hook takes the notes it was given (handNotes), before it hands them over: true while they are still its to
     * hand (the same id, not given back, the run not stopped), and again for the same id after that, so a repeat of
     * the request changes nothing. False and the hook says nothing: they came back to the chat. Any thread.
     */
    boolean notesHanded(String chat, String id) {
        Sessions.Session s = byId(chat);
        if (s == null || id == null || id.isEmpty()) return false;
        synchronized (s.notes) {
            if (id.equals(s.handedId)) return true;
            if (!id.equals(s.handId) || !s.running || "stopped".equals(s.outcome)) return false;
            s.handedId = id;
            s.handId = null;
            s.handNotes = null;
            s.handMsgs = null;
        }
        main.post(() -> {
            if (sessions.find(s.id) != s) return; // (deleted meanwhile: a line would bring it back)
            add(s, Kind.STEP, app.getString(R.string.hub_note_passed));
            changed();
        });
        return true;
    }

    /** Notes on their way that never arrived go back to the front of the chat's notes. Holding s.notes. */
    private static void restoreHand(Sessions.Session s) {
        if (s.handId == null) return;
        s.notes.addAll(0, s.handNotes);
        s.noteMsgs.addAll(0, s.handMsgs);
        s.handId = null;
        s.handNotes = null;
        s.handMsgs = null;
    }

    /**
     * Text for the bubble's status pill, or null for none: what the chat screen's line says for the chat it is about
     * (without the clock: the pill isn't painted each second), and how many chats work when more than one does.
     */
    String pillText() {
        if (runningCount() == 0) return flash;
        Sessions.Session chat = pillChat(), busy = chat == null ? null : WorkLine.busyMember(this, chat);
        String st;
        if (chat != null && (chat.running || busy != null)) { // (when the chat screen shows its line)
            st = WorkLine.words(app, this, chat, WorkLine.line(app, chat, busy), false, WorkLine.crew(this, chat));
        } else { // a sub-agent at work for a chat that isn't: its own step
            Sessions.Session latest = latestWorking();
            st = latest == null || latest.status.isEmpty() ? app.getString(R.string.chat_working) : latest.status;
        }
        int n = runningChats();
        return n > 1 ? app.getResources().getQuantityString(R.plurals.hub_pill_chats, n, n, st) : st;
    }

    /** How many of the user's chats work: one with its sub-agents or its team's members at work counts once. */
    private int runningChats() {
        java.util.Set<Sessions.Session> chats = new java.util.HashSet<>();
        for (Sessions.Session s : sessions.all) if (s.running) chats.add(topChat(s));
        return chats.size();
    }

    /** The chat the user talks to that s works for: s itself, or the one up from a sub-agent or a team's member. */
    Sessions.Session topChat(Sessions.Session s) {
        for (int i = 0; !s.parent.isEmpty() && i < 8; i++) {
            Sessions.Session p = sessions.find(s.parent);
            if (p == null) break;
            s = p;
        }
        return s;
    }

    /**
     * The chat the pill's text is about (see pillText), or null: the working chat with the latest step (a sub-agent's
     * step: the chat it works for), else the one whose reply shows.
     */
    Sessions.Session pillChat() {
        Sessions.Session latest = latestWorking();
        if (latest == null) return flash != null && sessions.all.contains(flashChat) ? flashChat : null;
        Sessions.Session parent = latest.parent.isEmpty() ? null : sessions.find(latest.parent);
        return parent != null ? parent : latest;
    }

    /** The working chat or sub-agent with the latest step: the one whose status the pill shows. */
    private Sessions.Session latestWorking() {
        Sessions.Session latest = null;
        for (Sessions.Session s : sessions.all)
            if (s.running && (latest == null || s.lastEventAt > latest.lastEventAt)) latest = s;
        return latest;
    }

    boolean anyUnread() {
        return sessions.anyUnread();
    }

    private void flash(Sessions.Session ses, String reply) {
        flashChat = ses;
        final String text = Ui.linkText(reply).replace('\n', ' ');
        flash = text.length() > 60 ? text.substring(0, 59) + "…" : text;
        final String mine = flash;
        main.postDelayed(() -> {
            if (mine.equals(flash)) {
                flash = null;
                flashChat = null;
                changed();
            }
        }, 8000);
    }

    /** After its run a background chat's screen stays this long (for a follow-up, or Show on my screen), then closes. */
    private static final long BACKGROUND_RELEASE_MS = 60_000;

    private void startRun(Sessions.Session ses) {
        foldThought(ses); // (one an earlier run left open, which never said it ended)
        answersOver(ses);
        ses.running = true;
        ses.stepsShown.clear();
        ses.stepsReported.clear();
        ses.phoneToolAt = 0; // (what its earlier run did says nothing about this one)
        ses.cmd = null;
        ses.retry = null;
        ses.streamAt = ses.runFrom = SystemClock.elapsedRealtime();
        ses.open.clear();
        ses.seenSoon.clear();
        ses.phoneStep = false;
        ses.autoSkip = false;
        ses.failedSoon.clear();
        ses.otherToolAt = 0;
        ses.outcome = null;
        ses.gotText = false;
        ses.lastReply = "";
        ses.lastEventAt = SystemClock.elapsedRealtime();
        ses.runId++;
        ses.gaveUp = ses.unreachable = null;
        ses.sendNow = 0;
        ses.asked = null; // (set by who starts it, after this)
        ses.autoRun = ses.autoHold = false; // (set by Auto's own sends, after this)
        ses.runSteps = 0;
        ses.runLog.clear();
        ses.runErrors.clear();
        ses.heldErrors.clear();
        ses.runStartedAt = System.currentTimeMillis();
        Tools.runStarted(ses.id);
        StepLog.runStarted(app, ses);
        Prefs.setBusy(app, ses.id, true);
    }

    /**
     * A chat's run is over (finished, stopped or failed): what was allowed without asking ends with it, and in
     * long-task mode or a scheduled task's run (nobody may be watching) a notification says how it went.
     */
    private void runEnded(Sessions.Session ses) {
        runEnded(ses, false);
    }

    /**
     * handed: Auto hands the message to another route (or waits for one) because this one hit its limit: the run's
     * end isn't the task's, so what was allowed without asking stays, and nothing says it ended.
     */
    private void runEnded(Sessions.Session ses, boolean handed) {
        // (stopped with Send now: the chat works on at once with what the user added, so nothing says that it stopped)
        final boolean goesOn = goesOnWithNotes(ses, handed);
        Prefs.setBusy(app, ses.id, false);
        stepsOver(ses, "stopped".equals(ses.outcome) || "failed".equals(ses.outcome));
        boolean hasStep = false;
        // its last step says how long the run took and how it ended, for the card its steps fold into
        for (int i = ses.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = ses.messages.get(i);
            if (m.madeAt < ses.runFrom) break;
            if (m.kind != Kind.STEP) continue;
            hasStep = true;
            m.ranMs = Math.max(1, SystemClock.elapsedRealtime() - ses.runFrom);
            m.ranEnd = handed || goesOn || ses.outcome == null ? "" : ses.outcome;
            sessions.save(ses);
            break;
        }
        if (!hasStep && "stopped".equals(ses.outcome) && !goesOn) add(ses, Kind.NOTE, app.getString(R.string.hub_stopped));
        SpeechPause.runEnded();
        StepLog.runEnded(app, ses);
        Team.releaseApps(ses.id);
        if (!ses.parent.isEmpty() && ses.member.isEmpty()) { // a sub-agent has one run: its screen closes at once
            Hidden.close(app, ses.id);
        } else if (ses.background) { // (a team's member is told more later, as a chat is)
            Hidden.rest(app, ses.id); // its apps aren't "on screen" between runs
            // and a minute later, unless the chat works again, its screen goes and its apps with it: an app left
            // there isn't on the user's screen either, and the chat kept showing it as if it still worked there
            final int run = ses.runId;
            main.postDelayed(() -> {
                if (!ses.running && ses.runId == run) {
                    Hidden.close(app, ses.id);
                    changed();
                }
            }, BACKGROUND_RELEASE_MS);
        }
        if (ses.schedule == null && !handed) ses.allowed.clear(); // a scheduled chat keeps them for its next scheduled run
        // a team's leader ended its turn while members' answers to it came in: it carries on (see Team.carryOn)
        if (ses.team != null && ses.parent.isEmpty()) Team.carryOnSoon(this, ses);
        if (!handed) CodexLive.agentDone(ses, goesOn ? null : ses.outcome, goesOn || !ses.lastReply.isEmpty());
        if (!handed) switchSoon(ses);
        if (!handed && !goesOn) nameNow(ses);
        // a quiet scheduled run that found nothing new ends without a notification (a failed one always says so)
        boolean quiet = ses.quietRun && ses.quietSaid && ses.outcome == null;
        // nobody is looking: the phone is locked, or the chat worked in the background and isn't the one on screen.
        // Then its end is a notification too, as for a long task's or a scheduled one's
        boolean away = Triggers.locked(app) || (ses.background && !viewing.contains(ses));
        // (a helper's end is its parent's business: no notification)
        // (a scheduled turn of a team's leader whose team isn't done: its end is told when the team is, see Team.carryOn)
        boolean teamGoesOn = ses.scheduledRun && ses.parent.isEmpty() && Team.moreToCome(this, ses);
        ses.carryScheduled = teamGoesOn;
        ses.carryQuiet = teamGoesOn && ses.quietRun;
        ses.carryQuietSaid = teamGoesOn && quiet; // (a quiet run that said "no news": its end isn't told later either)
        // a reply from the chat's notice (ReplyNotices) is answered there, also when the phone is in use. One the run hasn't
        // read is sent as a message once it is over (settleNotes): the answer is that run's
        boolean unread;
        synchronized (ses.notes) {
            unread = goesOn || (!ses.notes.isEmpty() || ses.handId != null) && !"stopped".equals(ses.outcome);
        }
        boolean told = ses.answerNotice && !unread && !handed;
        if (told || (ses.awake || ses.scheduledRun || away || !unread && left(ses)) && !quiet && ses.parent.isEmpty() && !teamGoesOn && !handed && !goesOn
                && !Triggers.get(app).tells(ses)) RunNotices.notifyEnded(app, ses);
        // (a team's leader that has its members' answers to come tells more later)
        if (told && !(ses.parent.isEmpty() && Team.moreToCome(this, ses))) ses.answerNotice = false;
        ses.scheduledRun = false;
        ses.quietRun = false;
        ses.quietSaid = false;
    }

    void add(Sessions.Session ses, Kind kind, String text) {
        add(ses, kind, text, null);
    }

    /**
     * The agent's thinking (see buddy-run): whole, a block of it; else a piece of the block coming now, which its whole
     * block replaces if one comes after (Claude Code, Copilot and Pi send both). It goes into the chat's thinking step,
     * made at its first words, which grows while the agent thinks; the next step or answer folds it (see foldThought).
     * since: the agent's event before this one, when its thinking began. Only a step: never the reply, never spoken,
     * never a notification's text, and no agent gets it back.
     */
    private void think(Sessions.Session ses, String text, boolean whole, long since) {
        if (text == null || text.isEmpty()) return;
        if (whole && known(ses, text.trim())) return;
        Sessions.Msg m = ses.thought;
        boolean made = m == null;
        if (made) {
            if (text.trim().isEmpty()) return; // (a block kept to itself comes empty: no step for it)
            m = new Sessions.Msg(Kind.STEP, "");
            m.thought = "";
            m.thinking = true;
            long now = SystemClock.elapsedRealtime();
            m.thoughtFrom = since > 0 && since <= now ? since : now;
        }
        if (whole) {
            if (!text.trim().isEmpty()) m.thoughtWhole = m.thoughtWhole.isEmpty() ? text.trim() : m.thoughtWhole + "\n\n" + text.trim();
            m.thoughtLive = "";
        } else {
            m.thoughtLive += text;
        }
        // told only now, after the steps it led to show already (OpenCode: see writes): it goes before the first of them
        int before = -1;
        if (made) for (int i = ses.messages.size() - 1; i >= 0; i--) {
            Work w = ses.messages.get(i).work;
            if (w != null && w.live && ses.open.contains(w)) before = i;
        }
        // (the next answer is under way already: this one is from before it)
        final boolean next = ses.answer != null && ses.answer.first != null && !ses.answer.over;
        if (made && before < 0 && next) before = ses.messages.indexOf(ses.answer.first);
        String live = m.thoughtLive.trim();
        m.thought = m.thoughtWhole.isEmpty() ? live : live.isEmpty() ? m.thoughtWhole : m.thoughtWhole + "\n\n" + live;
        if (before >= 0 && !next) m.thoughtTook = Math.max(0, ses.liveAt - ses.liveFrom);
        m.thoughtMs = m.thoughtTook >= 0 ? m.thoughtTook : SystemClock.elapsedRealtime() - m.thoughtFrom;
        boolean goesOn = next; // (its step is at work already: neither the line nor this one says that it thinks)
        for (Work w : ses.open) goesOn |= w.live;
        if (goesOn) m.thinking = false;
        else ses.status = app.getString(R.string.hub_thinking);
        if (!made) return; // (the chat and the bubble draw it again from the message on the change that follows)
        if (m.thought.isEmpty()) return;
        ses.thought = m;
        final Sessions.Msg top = before < 0 ? null : ses.messages.get(before);
        sessions.add(ses, m);
        if (top != null) goesBefore(ses, m, ses.messages.indexOf(top)); // (a full chat has just lost its first)
        for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, m);
    }

    /** The message just added belongs further up: at this place. */
    private static void goesBefore(Sessions.Session ses, Sessions.Msg m, int at) {
        int last = ses.messages.size() - 1;
        if (at < 0 || at >= last || ses.messages.get(last) != m) return;
        ses.messages.remove(last);
        ses.messages.add(at, m);
        ses.removals++; // (drawn again: the views only add at the end)
    }

    /** This message stands above that one. */
    private static void above(Sessions.Session ses, Sessions.Msg m, Sessions.Msg that) {
        int at = ses.messages.indexOf(that), from = ses.messages.indexOf(m);
        if (at < 0 || from < at) return;
        ses.messages.remove(from);
        ses.messages.add(at, m);
        ses.removals++;
    }

    /** The message this step has, or null. */
    private static Sessions.Msg row(Sessions.Session ses, Work w) {
        if (w != null) for (int i = ses.messages.size() - 1; i >= 0; i--) if (ses.messages.get(i).work == w) return ses.messages.get(i);
        return null;
    }

    /** The agent tells of a thought the chat followed already (see thinks): that one is whole now. */
    private boolean known(Sessions.Session ses, String text) {
        // (the same words before nearly the same, and the latest first: one asked again thinks the same again. Not one that
        // still grows: its answer isn't over, so its agent can't have told of it)
        for (int k = 0, n = ses.thoughts.size(); k < 2 * n; k++) {
            Sessions.Msg m = ses.thoughts.get(n - 1 - k % n);
            String has = m.thoughtLive.trim();
            if (m.thinking || !has.equals(text)
                    && (k < n || Math.min(has.length(), text.length()) < 20 || !has.startsWith(text) && !text.startsWith(has))) continue;
            ses.thoughts.remove(m);
            m.thought = m.thoughtWhole = text;
            m.thoughtLive = "";
            m.thinking = false;
            sessions.saveSoon(ses);
            return true;
        }
        return false;
    }

    /** What the model thinks, seen by Buddy itself on its way to the agent (LiveCalls), which tells of it only later. Any thread. */
    void thinks(String chat, String run, Sessions.Answer a, String text) {
        main.post(() -> {
            Sessions.Session ses = follows(chat, run, a);
            if (ses == null) return;
            Sessions.Msg m = a.mind;
            long now = SystemClock.elapsedRealtime();
            boolean made = m == null;
            if (made) {
                if (text.trim().isEmpty()) return;
                foldThought(ses);
                m = new Sessions.Msg(Kind.STEP, "");
                m.thoughtFrom = now;
                a.mind = m;
            }
            m.thinking = true;
            m.thoughtLive += text;
            m.thought = m.thoughtLive.trim();
            m.thoughtMs = now - m.thoughtFrom;
            ses.lastEventAt = ses.streamAt = now;
            ses.status = app.getString(R.string.hub_thinking);
            if (made) {
                ses.thoughts.add(m);
                sessions.add(ses, m);
                if (a.first == null) a.first = m;
                for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, m);
            }
            changed();
        });
    }

    /** It has thought: its answer or a step begins. Any thread. */
    void thought(String chat, String run, Sessions.Answer a) {
        main.post(() -> {
            Sessions.Session ses = follows(chat, run, a);
            if (ses == null || a.mind == null) return;
            a.mind.thinking = false;
            a.mind = null; // (one it has after this is another)
            sessions.saveSoon(ses);
            changed();
        });
    }

    /** That answer has a call with this id. Any thread. */
    void calls(String chat, String run, Sessions.Answer a, String id) {
        main.post(() -> {
            Sessions.Session ses = follows(chat, run, a);
            if (ses == null) return;
            a.calls.add(id);
            ses.answers.put(id, a);
        });
    }

    /** That answer is over. Any thread. */
    void answered(String chat, String run, Sessions.Answer a, boolean known) {
        main.post(() -> {
            a.over = true;
            a.unknown = !known;
        });
    }

    /** The chat of this run, whose latest answer this is from now on; null when the run is over. */
    private Sessions.Session follows(String chat, String run, Sessions.Answer a) {
        Sessions.Session ses = sessions.find(chat);
        if (ses == null || !ses.running || McpServer.over(run)) return null;
        if (ses.answer != a) {
            if (ses.answer != null && !a.placed) ses.answer.next = a;
            a.placed = true;
            ses.answer = a;
        }
        return ses;
    }

    /** The run is over, or another one begins: nothing of an answer is on its way any more. */
    private static void answersOver(Sessions.Session ses) {
        for (Sessions.Msg m : ses.thoughts) {
            m.thinking = false;
            m.thoughtLive = "";
        }
        ses.thoughts.clear();
        ses.answers.clear();
        ses.answer = null;
    }

    /** The agent's thinking is over (a step or its answer came, or the run ended): its step folds to one line. */
    private void foldThought(Sessions.Session ses) {
        Sessions.Msg m = ses.thought;
        if (m == null) return;
        ses.thought = null;
        m.thinking = false;
        m.thoughtLive = "";
        sessions.save(ses);
    }

    /**
     * An error that ended the agent's run (its engine's, or Buddy giving up on it), marked so: what the agent said
     * just before it isn't an answer (see liteHistory). Not other errors, such as a message that couldn't be sent,
     * which come after an answer that stands.
     */
    private void addRunError(Sessions.Session ses, String text) {
        int n = ses.messages.size();
        add(ses, Kind.ERROR, text);
        if (ses.messages.size() <= n) return; // (held back while Auto tries: see add)
        Sessions.Msg m = ses.messages.get(ses.messages.size() - 1);
        if (m.kind != Kind.ERROR) return;
        m.cut = true;
        sessions.save(ses);
    }

    /** A step of the agent's, with what is known of it (see Work); null: its line alone. */
    private void addStep(Sessions.Session ses, String text, Work w) {
        Sessions.Msg m = new Sessions.Msg(Kind.STEP, text);
        m.work = w;
        if (w != null) {
            ses.open.add(w);
            // the details of a long run's earlier steps are in their files; an incognito chat's go (a few are enough)
            ses.recent.add(w);
            while (ses.recent.size() > KEEP_DETAILS) ses.recent.remove(0).drop();
        }
        sessions.add(ses, m);
        if (w != null && ses.answer != null) {
            Sessions.Answer of = ses.answers.get(w.id), next = ses.answer.after(w.id) ? ses.answer : null;
            if (of != null) {
                if (of.first == null) of.first = m;
                for (next = of.next; next != null && next.first == null; ) next = next.next;
            }
            // (its agent tells of it only now, and the model is at its next answer already: that one's rows stay below)
            if (next != null && next.first != null) goesBefore(ses, m, ses.messages.indexOf(next.first));
        }
        for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, m);
    }

    /** How many of a chat's latest steps keep their details in memory. */
    private static final int KEEP_DETAILS = 40;

    /**
     * A step's result came: the model has written all of its message, so a step still being written in it never came
     * whole (its stream was cut and asked again, under another id). It goes, with its line: left open, it said "Writing
     * a.txt" all run, kept the waiting line away, and ended as "Not finished" in a run that went well.
     */
    private void dropDrafts(Sessions.Session ses, String id) {
        boolean any = false;
        for (Work d : new ArrayList<>(ses.open)) {
            // (one Buddy follows itself may be of the next answer already: written says when it is none after all)
            if (!d.draft || d.live || d.id.equals(id)) continue;
            drop(ses, d);
            any = true;
        }
        if (!any) return;
        ses.removals++;
        sessions.saveSoon(ses);
        changed();
    }

    /** A step the model never wrote whole leaves the chat. */
    private static void drop(Sessions.Session ses, Work d) {
        d.running = false; // (ended: what still looks at it, a step on the whole screen, stops)
        ses.open.remove(d);
        ses.recent.remove(d);
        ses.typing.remove(d.id);
        for (int i = ses.messages.size() - 1; i >= 0; i--) {
            if (ses.messages.get(i).work != d) continue;
            ses.messages.remove(i);
            return;
        }
    }

    /** A web search's line, once its words or the page it opened came with its result (Codex). */
    private static void sayWeb(Sessions.Session ses, Work w) {
        if (!"WebSearch".equals(w.tool) || w.web == null) return;
        String line;
        try {
            if (!w.web.open.isEmpty()) line = describeTool("WebFetch", new JSONObject().put("url", w.web.open.get(0)), true);
            else if (w.web.page) line = w.title();
            else if (w.has("query")) line = describeTool("WebSearch", new JSONObject().put("query", w.detail("query")), true);
            else return;
        } catch (org.json.JSONException e) {
            return;
        }
        for (int i = ses.messages.size() - 1; i >= 0; i--) {
            if (ses.messages.get(i).work != w) continue;
            ses.messages.get(i).text = line;
            return;
        }
    }

    /** What a step came to, or (live) its output so far. web: what a web step gave, if the helper says so (see WebFound). */
    private void result(Sessions.Session ses, String id, String text, boolean failed, long ms, String diff, boolean live, JSONObject web) {
        if (id.isEmpty()) return;
        for (Work w : new ArrayList<>(ses.open)) {
            if (!id.equals(w.id)) continue;
            if (live) {
                w.soFar(text);
                return;
            }
            w.done(text, failed, ms, diff, web);
            sayWeb(ses, w);
            ses.open.remove(w);
            StepLog.keep(ses, w);
            if ("Bash".equals(w.tool)) { // (another may still run beside it)
                ses.cmd = null;
                for (Work o : ses.open) if ("Bash".equals(o.tool) && !o.draft && o.has("cmd")) {
                    ses.cmd = o.detail("cmd");
                    ses.cmdAt = o.from;
                }
            }
            if (ses.open.isEmpty() && ses.running) ses.status = app.getString(R.string.hub_thinking); // (its model has the result now)
            else if (!ses.open.isEmpty()) ses.status = ses.open.get(ses.open.size() - 1).now;
            sessions.saveSoon(ses);
            return;
        }
        for (Work w : ses.recent) { // (it was taken for over before its result came)
            if (!id.equals(w.id) || live || w.from < ses.runFrom) continue; // (an earlier run's can have the same id: Codex)
            w.done(text, failed, ms, diff, web);
            sayWeb(ses, w);
            StepLog.keep(ses, w);
            sessions.saveSoon(ses);
            return;
        }
    }

    /** A shell command of its agent's is under way. */
    private static boolean commandRuns(Sessions.Session ses) {
        for (Work w : ses.open) if ("Bash".equals(w.tool) && !w.draft && w.running) return true;
        return false;
    }

    /** The most of a step's input that is followed while it is written (a longer one shows as far as that). */
    private static final int MAX_TYPING = 200_000;

    /** A step's input while the model still writes it: its file grows in the chat from the first line on. */
    private void typing(Sessions.Session ses, String id, String name, String json) {
        if (id.isEmpty()) return;
        Work w = null;
        for (Work x : ses.recent) if (id.equals(x.id) && x.from >= ses.runFrom) w = x;
        if (w != null && !w.draft) return; // (the rest of one that has come whole already)
        // (many unfinished at once: the ones that aren't a step on view go, never one the chat follows now)
        if (ses.typing.size() > 16 && !ses.typing.containsKey(id)) {
            java.util.Set<String> shown = new java.util.HashSet<>();
            for (Work d : ses.open) if (d.draft || d.live) shown.add(d.id);
            ses.typing.keySet().retainAll(shown);
        }
        StringBuilder b = ses.typing.computeIfAbsent(id, k -> new StringBuilder());
        if (b.length() > MAX_TYPING) return;
        b.append(json);
        if (w != null) {
            if (w.draft && w.typed(b.toString())) ses.status = w.now;
            return;
        }
        w = Work.draft(name, id);
        if (w.typed(b.toString())) {
            foldThought(ses);
            addStep(ses, w.now, w);
            ses.status = w.now;
        } else if ("Bash".equals(name)) {
            foldThought(ses);
            ses.status = app.getString(R.string.work_writing_command);
        }
    }

    /** What the model writes for a step of this chat, seen by Buddy itself on its way to the agent (LiveCalls). Any thread. */
    void writes(String chat, String run, Sessions.Answer a, String id, String name, String json) {
        main.post(() -> {
            Sessions.Session ses = follows(chat, run, a);
            if (ses == null) return;
            long now = SystemClock.elapsedRealtime();
            boolean first = true;
            for (Work d : ses.open) if (d.live) first = false;
            if (first && !ses.typing.containsKey(id)) {
                ses.liveFrom = ses.streamAt;
                ses.liveAt = now;
            }
            ses.lastEventAt = ses.streamAt = now;
            typing(ses, id, name, json);
            for (Work d : ses.open) if (d.draft && d.id.equals(id)) d.live = true;
            changed();
        });
    }

    /**
     * That step is written: its agent runs it now, and tells of it once it is over. id "": it was no step after all.
     * Any thread.
     */
    void written(String chat, String run, String id, String name) {
        main.post(() -> {
            Sessions.Session ses = sessions.find(chat);
            if (ses == null || !ses.running || McpServer.over(run)) return;
            if (id.isEmpty()) {
                for (Work d : new ArrayList<>(ses.open)) if (d.draft && d.live && !d.written) drop(ses, d);
                ses.status = ses.open.isEmpty() ? app.getString(R.string.hub_thinking) : ses.open.get(ses.open.size() - 1).now;
                ses.removals++;
                sessions.saveSoon(ses);
                changed();
                return;
            }
            Work shown = null;
            for (Work d : ses.open) if (d.draft && d.id.equals(id)) shown = d;
            if (shown != null) shown.written = true;
            StringBuilder b = ses.typing.get(id);
            String cmd = b == null || !"Bash".equals(name) ? null : WorkText.partial(b.toString()).get("command");
            if (cmd != null && !cmd.trim().isEmpty()) runs(ses, id, cmd, shown);
            changed();
        });
    }

    /** A command the model has written: its agent runs it now. shown: the step the chat has of it already (a file it writes), or null. */
    private void runs(Sessions.Session ses, String id, String cmd, Work shown) {
        try {
            JSONObject in = new JSONObject().put("command", cmd);
            Work w = Work.of("Bash", in, id);
            String line = describeTool("Bash", in, true);
            if (w == null || line == null) return;
            if (shown == null) {
                addStep(ses, line, w);
            } else {
                shown.whole(w);
                w = shown;
                say(ses, w, line);
            }
            w.live = w.written = true;
            ses.cmd = cmd;
            ses.cmdAt = SystemClock.elapsedRealtime();
            ses.status = w.now;
            sessions.saveSoon(ses);
        } catch (org.json.JSONException ignored) { // (only for a number that is none)
        }
    }

    /** The line of the message this step has. */
    private static void say(Sessions.Session ses, Work w, String line) {
        Sessions.Msg m = row(ses, w);
        if (m != null) m.text = line;
    }

    /** The step it wrote comes whole: the one the chat shows already becomes it. Null when there is none. */
    private Work typed(Sessions.Session ses, Work w, String full) {
        if (w == null || ses.typing.remove(w.id) == null) return null;
        for (Work d : ses.open) {
            if (!d.draft && !d.written || !d.id.equals(w.id)) continue;
            d.whole(w);
            d.live = d.written = false;
            say(ses, d, full);
            sessions.saveSoon(ses);
            return d;
        }
        return null;
    }

    /** The run ended: steps whose end nobody told are over. cut: it was stopped or failed. */
    private void stepsOver(Sessions.Session ses, boolean cut) {
        ses.typing.clear();
        answersOver(ses);
        if (ses.open.isEmpty()) return;
        for (Work w : ses.open) {
            w.over(cut);
            StepLog.keep(ses, w);
        }
        ses.open.clear();
        sessions.save(ses);
    }

    /** The agent went on: the steps Buddy showed itself are over (the agent's own are once their results come). */
    private void ownStepsOver(Sessions.Session ses) {
        for (Work w : new ArrayList<>(ses.open)) {
            if (!w.id.isEmpty()) continue;
            w.over(false);
            ses.open.remove(w);
            StepLog.keep(ses, w);
            sessions.saveSoon(ses);
        }
    }

    /** A tool result's text: Claude Code gives a string, or blocks of which some have text. */
    private static String said(Object content) {
        if (content instanceof String) return (String) content;
        StringBuilder b = new StringBuilder();
        JSONArray a = content instanceof JSONArray ? (JSONArray) content : new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && "text".equals(o.optString("type"))) b.append(b.length() > 0 ? "\n" : "").append(o.optString("text"));
        }
        return b.toString();
    }

    /**
     * A call of one of Buddy's tools, as Buddy saw it: what it touched, by its text, and the picture of the screen or the
     * page after it, which comes a moment later. The agent's step it belongs to is found once, when the call ends.
     */
    static final class Seen {
        final String tool;
        final long at = SystemClock.elapsedRealtime();
        /** What it touched; null when that isn't known. */
        volatile String touched;
        private Work work;
        private String picture = "", app = "", url = "";

        Seen(String tool) {
            this.tool = tool;
        }

        private void on(Work w) {
            work = w;
            w.met = true;
            if (touched != null) w.touched(touched);
            if (!picture.isEmpty()) w.picture(picture, app, url);
        }
    }

    /**
     * A call has ended (main thread): it is the first step of that tool its agent has begun and that no call was found
     * for yet; or else the next one the agent reports (some report a call once it's done).
     */
    void stepSeen(String chat, Seen seen) {
        Sessions.Session s = sessions.find(chat);
        if (s == null) return;
        for (Work w : s.open) {
            if (w.met || w.draft || !seen.tool.equals(w.tool)) continue;
            seen.on(w);
            if (seen.touched != null) changed();
            return;
        }
        if (s.running && seen.at >= s.runFrom) s.seenSoon.add(seen);
    }

    /** The picture of a call's end (main thread). */
    void stepPicture(String chat, Seen seen, String path, String app, String url) {
        seen.picture = path;
        seen.app = app;
        seen.url = url;
        Sessions.Session s = sessions.find(chat);
        if (s == null || seen.work == null || s.incognito) return;
        seen.work.picture(path, app, url);
        if (!s.open.contains(seen.work)) StepLog.keep(s, seen.work); // (its page's address came after it was written)
        sessions.saveSoon(s);
        changed();
    }

    private static void seenBefore(Sessions.Session s, Work w) {
        s.seenSoon.removeIf(x -> SystemClock.elapsedRealtime() - x.at > FAILED_SOON_MS);
        for (Seen x : s.seenSoon) {
            if (!x.tool.equals(w.tool)) continue;
            s.seenSoon.remove(x);
            x.on(w);
            return;
        }
    }

    private void add(Sessions.Session ses, Kind kind, String text, List<String> files) {
        if (text == null) return;
        if (kind == Kind.ERROR && ses.autoRun) {
            ses.runErrors.add(text); // (what Auto reads for a limit when the run is over)
            if (ses.autoHold) { // a try while Auto waits: shown only once it is known not to be the limit again
                ses.heldErrors.add(text);
                return;
            }
        }
        // the agent a chat was switched to has answered: the conversation is its own from here on
        if (kind == Kind.BUDDY && ses.handover != null) ses.handover = null;
        if (kind == Kind.BUDDY) ses.reseed = false; // (a fork's agent has the conversation now too)
        sessions.add(ses, kind, text, files);
        if (ses.team != null && ses.parent.isEmpty() && (kind == Kind.USER || kind == Kind.BUDDY)) {
            Sessions.Msg made = ses.messages.get(ses.messages.size() - 1);
            if (kind == Kind.USER) { // (a message added while the chat works: who it went to)
                made.to = sendingTo != null ? sendingTo : app.getString(R.string.team_leader);
                made.toLeader = sendingTo == null || sendingToLeader;
            } else { // the leader's words; the first after a message of the user's come with that message, as a member's do
                made.fromName = app.getString(R.string.team_leader);
                made.fromOn = Account.nameOf(ses.backend) + (ses.model == null || ses.model.isEmpty() ? "" : " · " + Models.label(ses.backend, ses.model));
                for (int i = ses.messages.size() - 2; i >= 0; i--) {
                    Sessions.Msg x = ses.messages.get(i);
                    if ((x.kind == Kind.BUDDY && x.from.isEmpty()) || x.turn) break; // (a turn it began itself answers no message)
                    if (x.kind == Kind.USER && x.toLeader) {
                        made.quote = clip(x.label(), 300);
                        break;
                    }
                }
            }
            sessions.save(ses);
        }
        if (kind == Kind.BUDDY && !viewing.contains(ses) && ses.parent.isEmpty()) ses.unread = true;
        // not during a live voice call: the voice tells the user itself (nor a helper's report, which is for its parent)
        if (kind == Kind.BUDDY && !text.isEmpty() && Prefs.speakReplies(app) && !CodexLive.on() && ses.parent.isEmpty())
            Voice.speak(app, text);
        Sessions.Msg m = ses.messages.get(ses.messages.size() - 1);
        for (Listener l : new ArrayList<>(listeners)) l.onMessage(ses, m);
    }

    /** Files a chat's agent saved to Downloads (save_to_downloads), as attachments: its next reply shows them. */
    private final java.util.Map<String, List<String>> savedFiles = new java.util.concurrent.ConcurrentHashMap<>();

    /** An agent saved a file to Downloads in this chat (any thread): it comes as a chip under the chat's next reply. */
    void fileSaved(String chat, String attachment) {
        savedFiles.computeIfAbsent(chat, k -> java.util.Collections.synchronizedList(new ArrayList<>())).add(attachment);
    }

    /** What a reply shows under it: the pictures it names, and the files saved to Downloads since the last reply. */
    private List<String> replyFiles(Sessions.Session ses, String text) {
        List<String> out = pictures(text);
        List<String> saved = savedFiles.remove(ses.id);
        if (saved == null) return out;
        java.util.Set<String> named = new java.util.HashSet<>(); // (the same file has a new id each copy: by its name)
        for (String id : out) named.add(stem(Attachments.name(id)));
        for (String id : saved) if (named.add(stem(Attachments.name(id)))) out.add(id);
        return out;
    }

    /** "chart.png" → "chart": a photo saved as a copy becomes .jpg, so names are compared without it. */
    private static String stem(String name) {
        return name.replaceAll("\\.[A-Za-z0-9]{1,5}$", "").toLowerCase(java.util.Locale.ROOT);
    }

    /** A picture's path in Buddy's Linux, as agents write it: /root/.buddy/work/chart.png, ~/out/photo.jpg. */
    private static final java.util.regex.Pattern PICTURE = java.util.regex.Pattern.compile(
            "(?<![\\w/.~-])(~|/(?:root|tmp|home|srv|opt|var|mnt|media))(/[^\\s`'\"()\\[\\]<>|*]+?\\.(?i:png|jpe?g|webp|gif))(?![\\w/])");

    /**
     * Pictures a reply names in Buddy's Linux (a chart the agent drew, a photo it edited), copied to the attachments so
     * the chat shows them under it; at most 4. Only files inside Buddy's Linux, never through a link out of it.
     */
    private List<String> pictures(String text) {
        List<String> out = new ArrayList<>();
        java.util.regex.Matcher m = PICTURE.matcher(text);
        if (!m.find() || !Linux.installed(app)) return out;
        java.util.Set<String> seen = new java.util.HashSet<>();
        do {
            String path = ("~".equals(m.group(1)) ? "/root" : m.group(1)) + m.group(2);
            if (!seen.add(path)) continue;
            String file = picture(path);
            if (file != null) out.add(file);
        } while (m.find());
        return out;
    }

    /** A picture inside Buddy's Linux, never through a link out of it, copied to the attachments; null if it can't be. */
    private String picture(String path) {
        try {
            if (!Linux.installed(app)) return null;
            java.io.File root = Linux.root(app).getCanonicalFile(), f = new java.io.File(root, path).getCanonicalFile();
            if (!f.getPath().startsWith(root.getPath() + "/") || !f.isFile() || f.length() > Attachments.MAX_BYTES) return null;
            android.graphics.BitmapFactory.Options b = new android.graphics.BitmapFactory.Options();
            b.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(f.getPath(), b);
            return b.outWidth > 0 ? Attachments.importFile(app, f) : null;
        } catch (Exception ignored) { // not there (yet), or unreadable: the path stays in the text
            return null;
        }
    }

    private boolean wasRunning;
    private long lastRunEndedAt;

    /**
     * An agent's own bookkeeping between phone steps (loading a tool, its to-do list): not work elsewhere, so it doesn't
     * end "Using your phone". Every other step that isn't a phone tool does (a Linux command, a file, another server).
     */
    private static final java.util.Set<String> BOOKKEEPING = new java.util.HashSet<>(java.util.Arrays.asList(
            "ToolSearch", "TodoWrite", "TodoRead", "EnterPlanMode", "ExitPlanMode", "update_plan", "todowrite", "todoread",
            "Task", "Agent", "TaskOutput")); // (a sub-agent may be the one using the phone next)

    /**
     * Every running chat's agent went on to a Linux or file step after since (elapsedRealtime): none of them is using
     * the phone now. False with none running.
     */
    boolean allMovedOn(long since) {
        boolean any = false;
        for (Sessions.Session s : new ArrayList<>(sessions.all)) {
            // only the chats that used the real screen in this run (a background chat works on a screen of its own)
            if (!s.running || s.phoneToolAt == 0 || Hidden.on(app, s.id)) continue;
            if (!movedOn(s, since)) return false;
            any = true;
        }
        return any;
    }

    /** This one's agent went on to a Linux or file step after since (elapsedRealtime), and to no phone tool after that. */
    static boolean movedOn(Sessions.Session s, long since) {
        return s.otherToolAt > since && s.otherToolAt > s.phoneToolAt;
    }

    /** When the last running chat finished (elapsedRealtime). */
    long lastRunEndedAt() {
        return lastRunEndedAt;
    }

    void changed() {
        CodexLive.refresh(); // a live call's status follows the chat (Working on it…)
        boolean now = runningCount() > 0;
        if (Edition.ON_DEMAND_SERVICE && now) CoreService.need(app, CoreService.Why.RUN, "chats", null); // (WorkNotice names them)
        if (Edition.ON_DEMAND_SERVICE && !now) CoreService.release(app, CoreService.Why.RUN, "chats");
        if (!wasRunning && now) BuddyCore.get().keepRunning();
        if (wasRunning && !now) {
            lastRunEndedAt = SystemClock.elapsedRealtime();
            RunControl.runsEnded();
        }
        wasRunning = now;
        ScreenLayer screen = BuddyCore.get().screen();
        if (screen != null) screen.holdScreenChanged(); // a long-task chat started, ended or changed its switch
        for (Listener l : new ArrayList<>(listeners)) l.onChatsChanged();
    }

    /**
     * A team call came in from a chat's agent: its step shows now (main thread). Some agents (OpenCode) report a tool
     * only once it has ended, so "Telling Auditor" came after the Auditor had answered (issue #94).
     */
    /** How long a failed call's step may come after it (an agent that reports a call once it's done). */
    private static final long FAILED_SOON_MS = 30_000;

    /**
     * A phone action of the chat failed or was refused (main thread; t0: when the call came in). Its step is marked as
     * not done: the one the agent reported just before the call (Claude Code says it first), or else the next one with
     * its text, which comes soon (OpenCode says it once it's done).
     */
    void stepFailed(String chat, String tool, JSONObject in, long t0, String reason) {
        Sessions.Session s = chat == null ? null : sessions.find(chat);
        if (s == null) return;
        String label = describeTool(TOOL_PREFIX + tool, in, true);
        if (label == null) return;
        for (int i = s.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = s.messages.get(i);
            if (m.kind == Kind.USER) break;
            if (m.kind != Kind.STEP || m.notDone || !label.equals(m.text)) continue;
            if (m.madeAt < t0 - 2000) break; // (an earlier call's step with the same text: this one comes later)
            m.notDone = true;
            if (m.work != null) m.work.refused(reason);
            sessions.save(s);
            changed();
            return;
        }
        s.failedSoon.add(new Object[]{label, SystemClock.elapsedRealtime(), reason});
    }

    /** A step just added: was its call one that failed already (see stepFailed)? */
    private void failedBefore(Sessions.Session s, Work w, String label) {
        long now = SystemClock.elapsedRealtime();
        for (java.util.Iterator<Object[]> it = s.failedSoon.iterator(); it.hasNext(); ) {
            Object[] f = it.next();
            if (now - (Long) f[1] > FAILED_SOON_MS) {
                it.remove();
                continue;
            }
            if (!label.equals(f[0])) continue;
            Sessions.Msg m = row(s, w); // (not always the last one: see goesBefore)
            if (m == null) return;
            it.remove();
            m.notDone = true;
            w.refused((String) f[2]);
            sessions.save(s);
            return;
        }
    }

    void ownStep(String chat, String tool, JSONObject in) {
        Sessions.Session s = chat == null ? null : sessions.find(chat);
        if (s == null || !s.running) return;
        String full = describeTool(TOOL_PREFIX + tool, in, true);
        if (full == null) return;
        if (s.stepsReported.remove(full)) return; // (the agent said it already)
        addStep(s, full, Work.of(TOOL_PREFIX + tool, in, ""));
        s.status = describeTool(TOOL_PREFIX + tool, in);
        s.stepsShown.add(full);
        changed();
    }

    static String describeTool(String name, JSONObject in) {
        return describeTool(name, in, false);
    }

    /**
     * full: for the chat, where a step is shown whole: what the agent types, sends, asks or gets approved, and the
     * commands and scripts it runs (the user reads there what was done in their name). The short form is for the
     * status line and the steps list.
     */
    static String describeTool(String name, JSONObject in, boolean full) {
        if (in == null) in = new JSONObject();
        String n = name.startsWith(TOOL_PREFIX) ? name.substring(TOOL_PREFIX.length()) : name;
        switch (n) {
            case "read_screen": return BuddyApp.str(R.string.hub_tool_read_screen);
            case "screenshot": return BuddyApp.str(R.string.hub_tool_screenshot);
            case "tap": if (!full) return BuddyApp.str(R.string.work_tapping); // (an element's number says nothing to the user)
                return in.has("element") ? BuddyApp.str(R.string.hub_tool_tap_element, in.optInt("element"))
                    : BuddyApp.str(R.string.hub_tool_tap_point, in.optInt("x"), in.optInt("y"));
            case "long_press": return BuddyApp.str(R.string.hub_tool_long_press);
            case "type_text": return BuddyApp.str(R.string.hub_tool_type, said(full, in.optString("text"), 40));
            case "scroll": {
                String d = in.optString("direction"); // the tool's enum values get whole translated lines
                switch (d) {
                    case "up": return BuddyApp.str(R.string.hub_tool_scroll_up);
                    case "down": return BuddyApp.str(R.string.hub_tool_scroll_down);
                    case "left": return BuddyApp.str(R.string.hub_tool_scroll_left);
                    case "right": return BuddyApp.str(R.string.hub_tool_scroll_right);
                    default: return BuddyApp.str(R.string.hub_tool_scroll, d);
                }
            }
            case "swipe": return BuddyApp.str(R.string.hub_tool_swipe);
            case "press": {
                String b = in.optString("button"); // as for scroll
                switch (b) {
                    case "back": return BuddyApp.str(R.string.hub_tool_press_back);
                    case "home": return BuddyApp.str(R.string.hub_tool_press_home);
                    case "recents": return BuddyApp.str(R.string.hub_tool_press_recents);
                    case "notifications": return BuddyApp.str(R.string.hub_tool_press_notifications);
                    case "quick_settings": return BuddyApp.str(R.string.hub_tool_press_quick_settings);
                    default: return BuddyApp.str(R.string.hub_tool_press, b);
                }
            }
            case "open_app": return BuddyApp.str(R.string.hub_tool_open_app, Triggers.appName(BuddyApp.context(), in.optString("app")));
            case "list_apps": return BuddyApp.str(R.string.hub_tool_list_apps);
            case "open_url": return BuddyApp.str(R.string.hub_tool_open_url, said(full, in.optString("url"), 40));
            case "wait":
            case "ToolSearch":
            case "TodoWrite":
                return null;
            case "confirm": {
                // OpenCode reports a step only once it's done, so its approval step carries the answer (_answer)
                String ans = in.optString("_answer", "");
                if (ans.startsWith("APPROVED")) return BuddyApp.str(R.string.hub_tool_approved, said(full, in.optString("summary"), 80));
                if (ans.startsWith("CHANGES")) {
                    int a = ans.indexOf('“'), b = ans.lastIndexOf('”');
                    return a >= 0 && b > a ? BuddyApp.str(R.string.hub_tool_change_requested_text, said(full, ans.substring(a + 1, b), 80))
                            : BuddyApp.str(R.string.hub_tool_change_requested);
                }
                if (ans.startsWith("DENIED")) return BuddyApp.str(R.string.hub_tool_denied);
                return BuddyApp.str(R.string.hub_tool_asking_approval);
            }
            case "ask": {
                String ans = in.optString("_answer", ""); // OpenCode, as for confirm
                if (ans.startsWith("ANSWER")) {
                    int a = ans.indexOf('“'), b = ans.lastIndexOf('”');
                    return a >= 0 && b > a ? BuddyApp.str(R.string.hub_tool_answered_text, said(full, ans.substring(a + 1, b), 80))
                            : BuddyApp.str(R.string.hub_tool_answered);
                }
                if (ans.startsWith("NO ANSWER")) return BuddyApp.str(R.string.hub_tool_question_skipped);
                return BuddyApp.str(R.string.hub_tool_asking, said(full, in.optString("question"), 80));
            }
            case "point_out": {
                JSONArray marks = in.optJSONArray("marks");
                StringBuilder labels = new StringBuilder();
                for (int i = 0; marks != null && i < marks.length(); i++) {
                    JSONObject m = marks.optJSONObject(i);
                    String l = m == null ? "" : m.optString("label", "").trim();
                    if (!l.isEmpty()) labels.append(labels.length() > 0 ? ", " : "").append(l);
                }
                return labels.length() > 0 ? BuddyApp.str(R.string.hub_tool_point_out, said(full, labels.toString(), 60))
                        : BuddyApp.str(R.string.hub_tool_point_out_any);
            }
            case "notify": return in.optString("text");
            case "delegate": {
                StringBuilder names = new StringBuilder();
                org.json.JSONArray ts = in.optJSONArray("tasks");
                for (int i = 0; ts != null && i < ts.length(); i++) {
                    JSONObject t = ts.optJSONObject(i);
                    String nm = t == null ? ts.optString(i) : t.optString("name", t.optString("task"));
                    names.append(names.length() == 0 ? "" : ", ").append(clip(nm, 28));
                }
                return BuddyApp.str(R.string.hub_tool_delegate, names.toString());
            }
            case "subagents": return BuddyApp.str(R.string.hub_tool_helpers);
            case "team": {
                org.json.JSONArray to = in.optJSONArray("to");
                StringBuilder who = new StringBuilder(to == null ? in.optString("to") : "");
                for (int i = 0; to != null && i < to.length(); i++) who.append(i > 0 ? ", " : "").append(to.optString(i));
                String names = who.toString();
                return in.optString("message").isEmpty() || names.isEmpty() ? BuddyApp.str(R.string.hub_tool_team_wait)
                        : BuddyApp.str(R.string.hub_tool_team, names);
            }
            case "team_change": return BuddyApp.str(R.string.hub_tool_team_change);
            case "team_start": return BuddyApp.str(R.string.hub_tool_team_start);
            case "schedule_message": return BuddyApp.str(R.string.hub_tool_schedule_message, said(full, in.optString("message"), 40));
            case "add_notification_rule": return BuddyApp.str(R.string.hub_tool_add_rule, in.optString("app"));
            case "list_scheduled": return BuddyApp.str(R.string.hub_tool_list_scheduled);
            case "cancel_scheduled": return BuddyApp.str(R.string.hub_tool_cancel_scheduled);
            case "reply_notification": return BuddyApp.str(R.string.hub_tool_reply_notification, said(full, in.optString("text"), 40));
            case "browser_open": return BuddyApp.str(R.string.hub_tool_browser_open, said(full, in.optString("url"), 40));
            case "browser_read": return BuddyApp.str(R.string.hub_tool_browser_read);
            case "browser_click": return BuddyApp.str(R.string.hub_tool_browser_click, in.optInt("ref"));
            case "browser_type": return BuddyApp.str(R.string.hub_tool_browser_type, said(full, in.optString("text"), 40));
            case "browser_scroll": return BuddyApp.str(R.string.hub_tool_browser_scroll);
            case "browser_screenshot": return BuddyApp.str(R.string.hub_tool_browser_screenshot);
            case "browser_back": return BuddyApp.str(R.string.hub_tool_browser_back);
            case "browser_tabs": return BuddyApp.str(R.string.hub_tool_browser_tabs);
            case "clipboard_read": return BuddyApp.str(R.string.hub_tool_clipboard_read);
            case "clipboard_write": return BuddyApp.str(R.string.hub_tool_clipboard_write);
            case "set_alarm": return BuddyApp.str(R.string.hub_tool_set_alarm, in.optString("time"));
            case "set_timer": return BuddyApp.str(R.string.hub_tool_set_timer);
            case "share": return BuddyApp.str(R.string.hub_tool_share);
            case "save_to_downloads": return BuddyApp.str(R.string.hub_tool_save_downloads, said(full, in.optString("path").replaceAll(".*/", ""), 40));
            case "device_status": return BuddyApp.str(R.string.hub_tool_device_status);
            case "take_photo": return BuddyApp.str(R.string.hub_tool_take_photo);
            case "location": return BuddyApp.str(R.string.hub_tool_location);
            case "notifications": return BuddyApp.str(R.string.hub_tool_notifications);
            case "media": return BuddyApp.str(R.string.hub_tool_media);
            case "calendar_events": return BuddyApp.str(R.string.hub_tool_calendar_events);
            case "add_calendar_event": return BuddyApp.str(R.string.hub_tool_add_event, said(full, in.optString("title"), 40));
            case "wait_for": return BuddyApp.str(R.string.hub_tool_wait_for);
            case "do_steps": {
                JSONArray st = in.optJSONArray("steps");
                return BuddyApp.str(R.string.hub_tool_do_steps, st == null ? 0 : st.length());
            }
            case "run_on_computer": return BuddyApp.str(R.string.hub_tool_computer, in.optString("computer"),
                    said(full, in.optString("command"), 60));
            case "routine":
                return "run".equals(in.optString("action")) ? BuddyApp.str(R.string.hub_tool_routine_run, said(full, in.optString("name"), 40))
                        : "save".equals(in.optString("action")) ? BuddyApp.str(R.string.hub_tool_routine_save, said(full, in.optString("name"), 40))
                        : BuddyApp.str(R.string.hub_tool_routine);
            case "collect": return BuddyApp.str(R.string.hub_tool_collect);
            case "find": // (its text can come a moment after the call itself: no “” meanwhile)
                return in.optString("text").trim().isEmpty() ? BuddyApp.str(R.string.hub_tool_read_screen)
                        : BuddyApp.str(R.string.hub_tool_find, said(full, in.optString("text"), 40));
            case "Grep":
            case "Glob": return in.optString("pattern").trim().isEmpty() ? BuddyApp.str(R.string.hub_tool_other, n)
                    : BuddyApp.str(R.string.hub_tool_find, said(full, in.optString("pattern"), 40));
            case "WebSearch": // (Muse Code never says what it searches, Codex only when it is done)
                return in.optString("query").trim().isEmpty() ? BuddyApp.str(R.string.web_searching)
                        : BuddyApp.str(R.string.hub_tool_web_search, said(full, in.optString("query"), 40));
            case "WebFetch": return BuddyApp.str(R.string.hub_tool_web_fetch, said(full, in.optString("url"), 40));
            case "Bash": return in.has("command") ? BuddyApp.str(R.string.hub_tool_command, said(full, in.optString("command"), 40))
                    : BuddyApp.str(R.string.hub_tool_command_any);
            case "Edit":
            case "Write": return in.has("file_path") ? BuddyApp.str(R.string.hub_tool_edit, said(full, in.optString("file_path").replaceAll(".*/", ""), 40))
                    : BuddyApp.str(R.string.hub_tool_edit_any);
            case "Read": return BuddyApp.str(R.string.hub_tool_read_file, said(full, in.optString("file_path").replaceAll(".*/", ""), 40));
            default: {
                String line = Tools.providerStep(n, in, full);
                if (line != null) return line;
                // a tool of one of the user's own MCP servers: which server, which tool, and what was sent to it
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("^mcp__([A-Za-z0-9_-]+?)__(.+)$").matcher(n);
                if (!m.find()) return BuddyApp.str(R.string.hub_tool_other, n);
                return BuddyApp.str(R.string.hub_tool_other, m.group(1) + " · " + m.group(2))
                        + (in.length() == 0 ? "" : " " + said(full, in.toString(), 60));
            }
        }
    }

    /** A step's text (a message, a command, an address): whole for the chat, else clipped to n. */
    static String said(boolean full, String s, int n) {
        return full ? s.trim() : clip(s, n);
    }

    static String clip(String s, int n) {
        s = s.replace('\n', ' ');
        return s.length() > n ? s.substring(0, n - 1) + "…" : s;
    }
}
