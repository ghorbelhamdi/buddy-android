package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Bubble conversations. Each has its own brain (claude/codex), history and agent session in Buddy's Linux.
 * Each chat is its own file (files/chats/&lt;id&gt;.json), so a message rewrites only its chat; the list's order and
 * the current chat are in the buddy_sessions settings. There's no limit on how many chats there are: archiving
 * hides one from the list instead.
 */
final class Sessions {
    /**
     * How much of a chat Buddy keeps (the agent has its own record of all of it). It was 150 until 2.2.28, which a long
     * task fills in one go: the start of the conversation was gone from the screen.
     */
    static final int MAX_MESSAGES = 2000;
    /** How many of a chat's latest messages a screen shows at first; "Show earlier messages" adds as many again. */
    static final int PAGE = 150;

    static final class Msg {
        final Kind kind;
        String text;
        /** Attachment ids (see Attachments); empty for most messages. */
        final List<String> files;
        /** Files in the chat's Linux tools this message is about (their paths there): chips, like attachments. */
        List<String> linux = new ArrayList<>();
        /** A user message Buddy sent on its own at a scheduled time (see Schedules): the chat marks it so. */
        boolean scheduled;
        /** A notification rule's run (see Triggers): its line holds someone else's message (lite history leaves it out). */
        boolean rule;
        /** A message the agent had scheduled for itself (schedule_message), not the user's words. Saved. */
        boolean byAgent;
        /** Gone through for what to remember: by Dream, or sent to Hindsight with its answer. A copy of the chat keeps it. */
        boolean dreamt;
        /** Buddy's own line, sent as the user's by a tap (Continue, a team's start): not their words. Saved. */
        boolean byBuddy;
        /**
         * A user's message: when it was written (ms since 1970). Saved. Below 0: not known (it is from before Buddy kept
         * it), but not after -at, when its chat was last used then.
         */
        long at;
        /**
         * An error that ended the agent's run (its engine's, or Buddy giving up on it): what the agent said just before
         * it narrated a step it never got to, not an answer (a lite chat's history leaves it out). Saved.
         */
        boolean cut;
        /** A user message the user edited (issue #44): the chat marks it so. */
        boolean edited;
        /** In a chat with a team (see Team): who a user's message went to, as names ("Leader, Builder"); "" elsewhere. */
        String to = "";
        /** A user's message in a team chat that went to the leader too (or to it alone). */
        boolean toLeader = true;
        /** What a team's member said: its id (""= the chat's own agent or the user), its name, agent and colour then. */
        String from = "", fromName = "", fromOn = "";
        int color;
        /** The message this one answers, in a team chat: who wrote it ("" = the user) and its words (clipped). */
        String quoteFrom = "", quote = "";
        /** A member's answer to the user's own message (the leader wasn't in it, and hears of it with its next turn). */
        boolean direct;
        /** A member's answer the leader has had: from the team tool while it waited, or in its next turn's digest. */
        boolean heard;
        /** Buddy's own line that started a turn of the leader (Team.carryOn): a turn begins here, as at a user's message. Saved. */
        boolean turn;
        /**
         * A message the user added while the agent worked, and the line under it that says so: the user can take it back
         * until the agent has it (see ChatHub.takeBack). Not saved: the notes themselves aren't either.
         */
        transient Msg noteLine;

        /**
         * Can be edited and asked again (issue #44): the user's own message, to the chat's agent alone (in a team chat, a
         * message that went to members too, or only to them, would reach only the leader again).
         */
        boolean editable() {
            return kind == Kind.USER && (to.isEmpty() || toLeader && !to.contains(","));
        }

        /**
         * A step Buddy refused or that failed (no such element, a BLOCKED or DENIED answer, an error): the chat marks it
         * as not done. Saved.
         */
        boolean notDone;
        /** A step of the agent's work: what it is and what came of it (see Work); null: its text alone. Saved. */
        Work work;
        /** On a run's last step: how long the run took (0: not known) and how it ended ("", "stopped", "failed"). Saved. */
        long ranMs;
        String ranEnd = "";
        /** When it was added (elapsedRealtime; not saved): a failed call finds its own step by it (ChatHub.stepFailed). */
        long madeAt = android.os.SystemClock.elapsedRealtime();

        /**
         * Not null: a step that is the agent's thinking, in its words (its text is ""). It grows while the agent thinks
         * and folds to one line ("Thought for 12 s") once a step or the answer comes; a tap opens it. Never an answer:
         * not read aloud, not a reply's notification, never given back to an agent (hand-overs, lite history and team
         * digests take answers only). Saved.
         */
        String thought;
        /** How long it thought, in ms (from the agent's event before it to its last thinking). Saved. */
        long thoughtMs;
        /** Still thinking: more of it may come (not saved: a loaded chat's thinking is over). */
        boolean thinking;
        /**
         * While it thinks (not saved): when it began (elapsedRealtime), its whole blocks so far and the pieces of the
         * block coming now, which its whole block replaces once it comes (see ChatHub.think).
         */
        long thoughtFrom;
        /** How long it took, where that is known otherwise (see ChatHub.think); -1: from thoughtFrom on. */
        long thoughtTook = -1;
        String thoughtWhole = "", thoughtLive = "";

        Msg(Kind kind, String text) {
            this(kind, text, null);
        }

        Msg(Kind kind, String text, List<String> files) {
            this.kind = kind;
            this.text = text;
            this.files = files == null ? new ArrayList<>() : files;
        }

        /** For a chat list row: a reply's words only, without the names of its pictures; empty if it has none. */
        String preview() {
            return kind == Kind.BUDDY ? text : label();
        }

        /** Text for places that can't show attachments (bubble panel). */
        String label() {
            if (files.isEmpty() && linux.isEmpty()) return text;
            int count = files.size() + linux.size();
            String one = !files.isEmpty() ? Attachments.name(files.get(0)) : linux.get(0).substring(linux.get(0).lastIndexOf('/') + 1);
            String n = count == 1 ? "📎 " + one : BuddyApp.plural(R.plurals.attach_count, count, count);
            return text.isEmpty() ? n : kind == Kind.BUDDY ? text + "\n" + n : n + "\n" + text;
        }
    }

    /** What a run was started for: the words its agent got (without the chat before them), the files and the message. */
    static final class Asked {
        final String text;
        final List<String> files;
        /** The first message of the chat it is for: all before it is the chat so far. Null when not known. */
        final Msg msg;

        Asked(String text, List<String> files, Msg msg) {
            this.text = text;
            this.files = files == null ? new ArrayList<>() : new ArrayList<>(files);
            this.msg = msg;
        }
    }

    /** An answer of a model as Buddy sees it pass (LiveCalls), before its agent tells of it. Main thread only. */
    static final class Answer {
        /** Its first row in the chat, a thought or a step, and its thought's; null: none yet. */
        Msg first, mind;
        /** The one after it in this run, once it has begun. */
        Answer next;
        /** The ids of its calls. */
        final java.util.Set<String> calls = new java.util.HashSet<>();
        /** It is over; one of its calls came without an id. */
        boolean over, unknown;
        /** It has its place after the one before it: only once, so that the way from one to the next always ends. */
        boolean placed;

        /** A step with this id came before this answer began. */
        boolean after(String id) {
            return !id.isEmpty() && !calls.contains(id) && (!over || !unknown);
        }
    }

    static final class Session {
        final String id;
        /** The agent that runs this chat; the user can switch it (see ChatHub.switchAgent). */
        volatile String backend;
        /**
         * Set when the chat was switched to another agent that hasn't answered yet: the agent that had the chat
         * ("claude", "codex"…). Until the new one answers, each run starts its conversation fresh and carries the
         * chat so far as text.
         */
        String handover;
        /**
         * Picked while the chat (or its team) worked: the agent the chat goes to once that work is done, and the model
         * and effort picked for it (null: none was, so its defaults). Empty: nothing waits. See ChatHub.switchLater.
         */
        String nextAgent = "";
        String nextModel, nextEffort;
        /**
         * A fork, or a chat whose message the user edited (issue #44): its agent starts a conversation of its own with
         * the chat so far as text, as after a switch (see ChatHub.send), until it has answered.
         */
        boolean reseed;
        /** With handover: the model and effort the chat had with that agent, for a switch straight back to it. */
        String handoverModel = "", handoverEffort = "";
        /** And what the chat showed of that agent's conversation (not kept over a restart: the next run says it anew). */
        String handoverActual = "";
        long handoverCtxUsed, handoverCtxWindow;
        boolean handoverCut;
        String title = "";
        /** Model for this chat ("" = the agent's default), e.g. claude-opus-5-5. */
        String model = "";
        /** Reasoning effort for this chat ("" = the agent's default); see Models.efforts. */
        String effort = "";
        /** The model the agent last reported using (for "Default"), or "" if it doesn't say. */
        String actualModel = "";
        /** How much of the model's context the conversation fills, and its size, in tokens (0: the agent hasn't said). */
        long ctxUsed, ctxWindow;
        /** Android closed Buddy while the agent was working: the chat offers to continue (see ChatHub.resume). */
        boolean interrupted;
        /** Incognito: deleted, with what the agent kept of it, when Buddy starts again (see ChatHub). */
        boolean incognito;
        /** This run may end quietly (a scheduled task's "only tell me when there's news"); quietSaid: it did. Runtime. */
        boolean quietRun, quietSaid;
        /** Linux tools: the agent may run commands and edit files in ~/.buddy/work (buddy-run's dev). Never on Play. */
        boolean dev;
        /** Long-task mode: the screen stays on while this chat works, and its end is a notification (see KeepAwake). */
        boolean awake;
        /**
         * The chat's project folder: where its agent starts and keeps the chat's work, a path inside the workspace
         * ("flappy"; see FilePlaces.validProject). "" is the workspace itself, which chats without one share.
         */
        String folder = "";
        /**
         * The folder is this chat's own: Buddy made it for the chat (work/chats/<name>, see FilePlaces.ownName), no
         * other chat was given it, and it may go with the chat. A project folder the user picked never has this.
         */
        boolean ownFolder;
        /** A new chat that gets a folder of its own with its first message (before that it has no name to give it). */
        boolean wantsOwn;
        /**
         * The copy Buddy keeps of a chat as it was before a message was edited: it doesn't hold the chat's folder. Only
         * while untouched: brought back from the archive, pinned or written in, it is a chat like any (ChatHub).
         */
        boolean editCopy;
        /** Its name was made by a model from its first message, not given by the user (saved): editing that message renews it. */
        boolean autoNamed;
        /** Its first message, while its name is still to be made from it (see ChatHub.nameNow); not saved. */
        String nameFrom;
        /** The own folder Buddy once made for this chat ("" when none): going back to "its own folder" returns there. */
        String madeFolder = "";
        /** Files sent to Linux tools (LinuxFiles) stay, in ~/.buddy/work/incoming, when the chat is deleted. */
        boolean keepFiles = true;
        /** Background mode: the agent works on a display of its own, the user keeps the screen (see Background). */
        boolean background;
        /** Lite mode (see Lite): null = automatic (on for a model on this phone), else the user's pick. */
        Boolean lite;
        /** The tool groups its agent loaded with more_tools in lite mode (kept: a resumed run's history names them). */
        final java.util.Set<String> liteGroups = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());
        /** Chat options → Tools: this chat's own on or off for a tool; the rest follow Settings (see ToolSwitch). */
        final java.util.Map<String, Boolean> tools = new java.util.concurrent.ConcurrentHashMap<>();
        /**
         * Its start may be missing: it had hit the 150 messages Buddy kept until 2.2.28. The chat then offers to load
         * the earlier ones from its agent's own record (see ChatHub.restoreEarlier), once.
         */
        boolean cut;
        /** Pinned to the top of the chat list. */
        boolean pinned;
        /** Archived: out of the chat list (it has an Archived section), the bubble and sharing; its schedules still run. */
        boolean archived;
        /** A helper (see Helpers): the id of the chat whose agent started it; "" for every other chat. */
        String parent = "";
        /** A helper's place among its parent's (0, 1, 2), in the order they were started. */
        int slot;
        /**
         * A helper that works like its chat (delegate's "work"): with the chat's cards, in the chat's project folder; the
         * others only look things up (see Helpers).
         */
        boolean works;
        /** A helper's round: the slot of the first helper its delegate call started (the round's reports go together). */
        int round;
        /** A helper's turn: how many messages the user had sent in the parent chat when it started (a new one clears them). */
        int turn;
        /** The chat's team (see Team), or null: none. Replaced whole when it changes (main thread). */
        volatile Team team;
        /** The team the chat had last, kept when it is turned off: turning it on again starts from it. */
        volatile Team lastTeam;
        /** Not saved: a team the user asked for in the chat (team_start): the chat opens the setup with it. */
        volatile Team.Draft teamDraft;
        /** A team's member's chat: the member's id in its parent's team; "" for every other chat. */
        String member = "";
        /** In a team chat: how many of its messages the leader has had word of (see Team.digest). */
        int teamAt;
        /** How many messages the user has sent in this chat, ever (a helper's turn: see Helpers). */
        int said;
        /** A member's chat: its instructions as it last got them (a hash), to send them again when they change. */
        int briefed;
        /** A member's chat, not saved: who told it what it works on now ("" = the user), and the words. */
        volatile String toldBy = "", told = "";
        /** A team's chat, not saved: how often its leader carried on by itself since the user last wrote (Team.carryOn). */
        int carriedOn;
        /**
         * A team's chat, not saved: its leader's scheduled turn ended while its team wasn't done, so that run's end
         * wasn't told yet; the turn it carries on with is that scheduled run still (quiet: as it was), see Team.carryOn.
         */
        boolean carryScheduled, carryQuiet;
        /** With carryScheduled: that turn was a quiet run's and said there was no news (no notification for its end). */
        boolean carryQuietSaid;
        /** A team's chat, not saved: until when its leader is about to carry on by itself (Team.carryOnSoon); 0: not. */
        long carrySoonUntil;
        /**
         * Not saved, this run's team steps (see ChatHub.ownStep): the ones Buddy showed when the call came in and the
         * agent hasn't reported yet, and the ones the agent reported whose call hasn't come in yet. A step shows once.
         */
        final List<String> stepsShown = new ArrayList<>(), stepsReported = new ArrayList<>();
        /** A member's chat, not saved: where its run's messages start (the message it was told); -1: not known. */
        volatile int toldAt = -1;
        /** The chat's scheduled task (see Schedules), or null. */
        Schedules.Plan schedule;
        /** Messages the agent scheduled for itself in this chat (schedule_message), soonest first. Main thread. */
        final List<Schedules.Later> later = new ArrayList<>();
        long updated = System.currentTimeMillis();
        final List<Msg> messages = new ArrayList<>();
        // runtime only
        boolean running, gotText, unread;
        /** When its agent last started a Linux or file step (elapsedRealtime; not saved). */
        volatile long otherToolAt;
        /** When its agent last started a phone tool in this run (elapsedRealtime; not saved). */
        volatile long phoneToolAt;
        /**
         * The shell command its agent started last in this run, while that is its latest step (null otherwise), and
         * when (elapsedRealtime): the chat's "what is it doing" sheet (issue #81). Not saved.
         */
        volatile String cmd;
        volatile long cmdAt;
        /** The thinking step its agent is on now (see ChatHub.think), or null. Main thread; not saved. */
        Msg thought;
        /**
         * When its agent last sent anything at all in this run (elapsedRealtime; phone tools of other chats don't
         * count, unlike lastEventAt), and whether its latest step is a phone tool: with no shell command and no phone
         * step under way, a quiet agent is waiting for its model's answer. Not saved.
         */
        volatile long streamAt;
        volatile boolean phoneStep;
        /** Claude Code's latest wait before it tries a failed request again, in this run, or null. Not saved. */
        volatile ApiRetry retry;
        /** The service whose server its agent's latest request couldn't connect to (ChatHub.unreachable), or null. Not saved. */
        volatile String unreachable;
        /** The user skipped its agent in this run (Auto: the message goes on to the next route). Not saved. */
        volatile boolean autoSkip;
        /** Steps begun whose end hasn't come, and the latest ones with their details in memory (see ChatHub.addStep). */
        final List<Work> open = new ArrayList<>(), recent = new ArrayList<>();
        /** Calls of Buddy's tools that ended before their agent reported them (ChatHub.stepSeen). */
        final List<ChatHub.Seen> seenSoon = new ArrayList<>();
        /** What the model writes now for a step, by the step's id (see ChatHub.typing). */
        final java.util.Map<String, StringBuilder> typing = new java.util.HashMap<>();
        /**
         * The answer whose steps show while it is written (see ChatHub.writes): when it began and when its first step did
         * (elapsedRealtime). What the model thought before that is told of only later, and took from the one to the other.
         */
        long liveFrom, liveAt;
        /** The latest answer Buddy followed itself, or null; and what was thought in those its agent hasn't told of yet. */
        Answer answer;
        final List<Msg> thoughts = new ArrayList<>();
        /** The answer each call of the run is of, by the call's id. */
        final java.util.Map<String, Answer> answers = new java.util.HashMap<>();
        /** When the run began (elapsedRealtime). */
        long runFrom;
        /** Phone actions that failed before the agent reported them: step text, elapsedRealtime and reason. */
        final java.util.List<Object[]> failedSoon = new java.util.ArrayList<>();
        String status = "";
        String lastReply = "";
        long lastEventAt;
        int runId;
        /** How many times messages left the chat while it is open (ChatHub): its screen then draws it again. Main thread. */
        transient int removals;
        /** What the user added while this chat was working, not yet passed to the agent (guarded by itself). */
        final List<String> notes = new ArrayList<>();
        /** The message in the chat each of notes is (null: one of Buddy's own), for Take back. Guarded by notes. */
        final List<Msg> noteMsgs = new ArrayList<>();
        /**
         * Notes on their way to Claude Code's hook between steps (ChatHub.handNotes): its id, the notes and their
         * messages, until the hook says they were handed over; back into notes if it doesn't. Guarded by notes.
         */
        transient String handId;
        transient List<String> handNotes;
        transient List<Msg> handMsgs;
        /** Why Buddy is stopping this run itself (its agent stopped answering, ChatHub.giveUp), or null. */
        transient String gaveUp;
        /** The run the user stopped to have the waiting notes sent at once (ChatHub.sendNow): its runId, 0 for none. Main thread. */
        transient int sendNow;
        /** What the run is for, null when not known (Buddy started again since) or someone else's message (a rule's). Main thread. */
        transient Asked asked;
        /** The runs of this chat that are over, for what still comes of them. Main thread. */
        final transient RunEnds ends = new RunEnds();
        /** The last hand-over the hook took (notesHanded): taking it again is the same answer. */
        transient String handedId;
        /** Notes the agent never got because the user stopped it: put back into the message box (main thread). */
        String unsent;
        /**
         * "Allowed without asking": apps where this chat's routine approvals go ahead on their own until its run ends
         * (see Guard.runRule). Never saved, so a restart forgets them; except in a chat with a schedule, which keeps
         * them between runs (and saved) for its scheduled runs, until the schedule is removed.
         */
        final java.util.Set<String> allowed = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());
        /**
         * How this chat asks before its agent's actions, until the user changes it (the line under the chat's header):
         * "" as App permissions say; "routine": routine approvals go ahead in every app (what "Allowed without asking"
         * does for chosen apps, see Guard.runRule); "strict": apps on Trust ask like the others.
         */
        volatile String approvals = "";
        /** Phone commands in this chat (issue #101): "" as Settings → Background mode says, "ask" or "never". */
        volatile String shellAsk = "";
        /**
         * The apps this chat's agent has tapped or sent in, in the order it first came to them: shown on the chat's
         * Approvals sheet with each one's setting in App permissions, so the user sees where it acted and can change
         * what applies there.
         */
        final java.util.Set<String> apps = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());
        /** The current run is a scheduled task's: its end is a notification, as in long-task mode. */
        boolean scheduledRun;
        /**
         * The user wrote to this chat from its notice (ReplyNotices): the answer is a notification too, whether or not the
         * phone is in use, as they may be looking at a watch. Runtime, until that answer.
         */
        boolean answerNotice;
        /** How the current run ended so far: null (fine), "stopped" or "failed". */
        String outcome;

        /**
         * Auto (issue #32, see Auto): the chat runs on free agents and moves on by itself when one hits its limit. Then
         * backend and model are the route in use (autoRoute). autoOff: the rows of Auto's agents the user unticked here.
         */
        boolean auto;
        final java.util.Set<String> autoOff = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());
        String autoRoute = "";
        /**
         * The order of Auto's list decides where the next message goes, not the agent that answered last: the user
         * moved a row since the last message, or no agent answered that one. Saved: it holds after a restart too.
         */
        boolean autoAnew;
        /**
         * The user's message Auto carries (saved, for a wait across a restart): what its agent got (before any
         * hand-over), its attachments, where its bubble is, the routes it went to and hit their limit with, and the
         * steps done for it so far, with their outcomes (handed to the next agent so it doesn't redo them).
         */
        String autoPrompt = "", autoSteps = "";
        /** Lite (a small model): what its last run was for, told again on Continue (see ChatHub.liteBefore). Saved. */
        String liteAsk = "";
        /**
         * Lite: the chat in words its last run was given before liteAsk (ChatHub.liteHistory), given again with it on
         * Continue and when the team's leader carries on: the task they go on with isn't one of the earlier, done ones.
         */
        String liteEarlier = "";
        final List<String> autoFiles = new ArrayList<>();
        int autoMsgAt = -1;
        final java.util.Set<String> autoTried = new java.util.LinkedHashSet<>();
        /** Routes whose model wasn't there for this message: no wait brings them back (see ChatHub.autoEnd). */
        final java.util.Set<String> autoGone = new java.util.HashSet<>();
        /** Waiting for a route to come back: when Auto tries again (wall clock; 0: not waiting), and when it last tried. */
        long autoWaitAt, autoTriedAt;
        /** Not saved, this run: Auto watches it; a wait's try (its errors held back until it is known to be a limit). */
        boolean autoRun, autoHold;
        /** Not saved, this run: its steps (shown), its words and steps in order, its errors, when it began (wall clock). */
        int runSteps;
        final List<String> runLog = new ArrayList<>(), runErrors = new ArrayList<>(), heldErrors = new ArrayList<>();
        long runStartedAt;

        Session(String id, String backend) {
            this.id = id;
            this.backend = backend;
        }

        String brainName() {
            return Account.nameOf(backend);
        }

        String label() {
            return title.isEmpty() ? BuddyApp.str(R.string.session_new_chat, brainName()) : title;
        }
    }

    private final Context app;
    private final SharedPreferences sp;
    private final java.io.File dir;
    /** A fingerprint of what each chat's file holds, so a save writes only the chats that changed. */
    private final java.util.Map<String, Long> written = new java.util.HashMap<>();
    /** Chat files are written here, one after the other, off the main thread. */
    private final java.util.concurrent.ExecutorService writer = java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile boolean frozen;
    final List<Session> all = new ArrayList<>(); // most recent first
    Session current;
    /**
     * Every chat was read without trouble: only then may the Linux folders of chats that no longer exist be removed
     * (see ChatHub.pruneLinux), so a chat file that failed to read never takes its agent's session with it.
     */
    boolean complete;

    Sessions(Context c) {
        app = c;
        sp = c.getSharedPreferences("buddy_sessions", Context.MODE_PRIVATE);
        dir = new java.io.File(c.getFilesDir(), "chats");
        final ChatsSwap swap = new ChatsSwap(c.getFilesDir());
        swap.atStart(sp.contains("all")); // (a restore that was cut off: the chats from before it are there again)
        dir.mkdirs();
        boolean older = load(); // chats from before Linux tools were per chat
        if (complete) writer.execute(swap::done); // (and after one that worked, those aren't needed any more)
        if (all.isEmpty()) create(Prefs.backend(c));
        String cur = sp.getString("current", null);
        current = find(cur);
        if (current == null) current = first();
        if (older) save(); // so they keep what Settings said now, whatever it says later
    }

    Session create(String backend) {
        return create(backend, true);
    }

    /** New chats start with Linux tools as Settings says (Prefs.devMode). */
    Session create(String backend, boolean select) {
        return create(backend, select, Prefs.devMode(app));
    }

    /** dev: Linux tools for this chat (a New chat sheet's switch). */
    Session create(String backend, boolean select, boolean dev) {
        Session s = new Session(UUID.randomUUID().toString().replace("-", "").substring(0, 12), backend);
        s.dev = dev;
        s.wantsOwn = true; // (a chat of the user's; a rule's, a team member's and an adopted one have it taken back)
        s.background = Prefs.backgroundPaired(app) && Prefs.backgroundDefault(app);
        all.add(0, s);
        if (select || current == null || !all.contains(current)) current = s;
        save(s);
        return s;
    }

    /** The newest chat that isn't a helper (the bubble never lands on one by itself). */
    private Session first() {
        for (Session s : all) if (s.parent.isEmpty()) return s;
        return all.get(0);
    }

    /**
     * A new chat that is a copy of src with its first count messages (issue #44): same agent, model, effort, Linux
     * tools, project folder, background and incognito; nothing of its schedule, approvals choice, allowed apps, pin or archive.
     * Placed just after src in the list (a fork then moves to the top with its first note, as any chat with a new
     * message does). Its agent starts fresh with the chat so far (reseed).
     */
    Session copy(Session src, int count, String title) {
        try {
            JSONObject o = toJson(src);
            JSONArray msgs = o.getJSONArray("messages"), kept = new JSONArray();
            for (int i = 0; i < Math.min(count, msgs.length()); i++) kept.put(msgs.get(i));
            o.put("messages", kept).put("id", UUID.randomUUID().toString().replace("-", "").substring(0, 12))
                    .put("title", title).put("approvals", "").put("handover", "").put("pinned", false)
                    .put("archived", false).put("interrupted", false).put("parent", "").put("slot", 0)
                    .put("ctx_used", 0).put("updated", System.currentTimeMillis())
                    // (it works in the first chat's folder, as before, but the folder stays that chat's own)
                    .put("own_folder", false).put("wants_own", false).put("made_folder", "").put("edit_copy", false).put("auto_named", false);
            o.remove("schedule");
            o.remove("allowed");
            o.remove("later");
            o.remove("lite_groups"); // its agent starts fresh: it loads what it needs again
            // (Auto stays on, as the chat had it; the message it carried and a wait are the first chat's)
            for (String k : new String[]{"auto_prompt", "auto_steps", "auto_msg_at", "auto_files", "auto_tried",
                    "auto_wait_at", "auto_tried_at"}) o.remove(k);
            o.remove("lite_ask");
            o.remove("lite_earlier");
            // nor a team: its members' memory stays with this chat (the copy's messages keep who said what)
            o.remove("team");
            o.remove("last_team");
            o.remove("team_at");
            o.remove("said");
            o.remove("briefed");
            // files sent to the first chat's Linux tools are in its own folder, which the fork can't reach (and which goes
            // with that chat): their paths stay in the messages as text
            for (int i = 0; i < kept.length(); i++) {
                JSONObject m = kept.optJSONObject(i);
                JSONArray lx = m == null ? null : m.optJSONArray("lx");
                if (lx == null) continue;
                StringBuilder t = new StringBuilder(m.optString("t"));
                for (int k = 0; k < lx.length(); k++) t.append(t.length() > 0 ? "\n" : "").append(lx.optString(k));
                m.put("t", t.toString());
                m.remove("lx");
            }
            Session s = fromJson(o, new boolean[1]);
            s.reseed = true;
            int at = all.indexOf(src);
            all.add(at < 0 ? 0 : at + 1, s);
            save(s);
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    Session find(String id) {
        if (id == null) return null;
        // (tool calls look a chat up from the server's threads while the main thread adds and removes chats: a
        // snapshot of the array, never an iterator over the live list)
        for (Object o : all.toArray()) if (o != null && ((Session) o).id.equals(id)) return (Session) o;
        return null;
    }

    void remove(Session s) {
        all.remove(s);
        ChatActivity.Kept.drop(s.id); // (its unsent text too: an incognito one's leaves nothing)
        synchronized (this) {
            written.remove(s.id);
        }
        final String id = s.id;
        writer.execute(() -> {
            //noinspection ResultOfMethodCallIgnored
            file(id).delete();
        });
        if (all.isEmpty()) create(s.backend);
        if (current == s) current = first();
        saveOrder();
    }

    void select(Session s) {
        current = s;
        s.unread = false;
        saveOrder();
    }

    int runningCount() {
        int n = 0;
        for (Session s : all) if (s.running) n++;
        return n;
    }

    boolean anyUnread() {
        for (Session s : all) if (s.unread) return true;
        return false;
    }

    void add(Session s, Kind kind, String text) {
        add(s, kind, text, null);
    }

    void add(Session s, Kind kind, String text, List<String> files) {
        add(s, new Msg(kind, text, files));
    }

    /** A message made beforehand (a thinking step, see ChatHub.think). */
    void add(Session s, Msg m) {
        final Kind kind = m.kind;
        final String text = m.text;
        final List<String> files = m.files;
        s.messages.add(m);
        while (s.messages.size() > MAX_MESSAGES) {
            s.messages.remove(0);
            if (s.teamAt > 0) s.teamAt--; // (it counts messages from the start, which just lost one)
            if (s.autoMsgAt >= 0) s.autoMsgAt--; // (Auto's message too)
            s.cut = true; // the chat says so, and offers the agent's own record of the start where there is one
        }
        s.updated = System.currentTimeMillis();
        if (kind == Kind.USER) m.at = s.updated;
        if (kind == Kind.USER && s.title.isEmpty()) s.title = autoTitle(text, files);
        // keep most recently used first
        all.remove(s);
        all.add(0, s);
        if (kind == Kind.STEP) saveSoon(s);
        else save(s);
    }

    /** A thinking step's most, as saved: a chat keeps up to MAX_MESSAGES, and a model can think for pages. */
    static final int MAX_THOUGHT = 20_000;

    /** A thinking step's text as saved: at most MAX_THOUGHT characters, its start (where it set out), cut with a mark. */
    static String clipThought(String t) {
        return t.length() <= MAX_THOUGHT ? t : t.substring(0, MAX_THOUGHT - 1) + "…";
    }

    /** A chat's name from its first message: its text, or its first attachment's name; at most 40 characters. */
    static String autoTitle(String text, List<String> files) {
        String t = text.isEmpty() && files != null && !files.isEmpty() ? Attachments.name(files.get(0)) : text;
        return t.length() > 40 ? t.substring(0, 39) + "…" : t;
    }

    /**
     * Stops saving until Buddy restarts: a restore has put the backup's chats and settings in place, and nothing from
     * the chats in memory may write over them. False: it had stopped already.
     */
    boolean freeze() {
        boolean first = !frozen;
        frozen = true;
        return first;
    }

    /** That restore failed, and this phone's chats are in place still: they are saved again, all that changed since. */
    void thaw() {
        frozen = false;
        synchronized (this) {
            written.clear();
        }
        sp.edit().remove("order").commit(); // (so the settings are written anew too, whatever the file holds)
        save();
    }

    /** Saves every chat that changed, and the list's order. */
    void save() {
        for (Session s : new ArrayList<>(all)) write(s);
        saveOrder();
    }

    /** Chats with something to save that can wait a moment (main thread); the latest state of each still to be written. */
    private final java.util.Set<Session> soon = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());
    private final java.util.Map<String, String> waiting = new java.util.concurrent.ConcurrentHashMap<>();
    private final android.os.Handler later = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final long SOON_MS = 1000;

    /**
     * Saves this chat within a second: for what comes with every step (its result, its picture). A run's steps come
     * quickly, and each save writes the whole chat; its end saves at once (see save).
     */
    void saveSoon(Session s) {
        if (soon.isEmpty()) later.postDelayed(() -> {
            List<Session> l;
            synchronized (soon) {
                l = new ArrayList<>(soon);
                soon.clear();
            }
            for (Session x : l) if (all.contains(x)) write(x);
        }, SOON_MS);
        soon.add(s);
    }

    /** Saves this chat (when it changed) and the list's order: what changing one chat needs. */
    void save(Session s) {
        if (all.contains(s)) write(s);
        saveOrder();
    }

    private synchronized void saveOrder() {
        if (frozen) return;
        JSONArray ids = new JSONArray();
        for (Session s : all) ids.put(s.id);
        SharedPreferences.Editor e = sp.edit().putString("order", ids.toString());
        if (complete) e.remove("all"); // the chats from before 2.2.26 are all in files now
        if (current != null) e.putString("current", current.id); // none yet while the chats are first read
        e.apply();
    }

    private java.io.File file(String id) {
        return new java.io.File(dir, id + ".json");
    }

    private static long fingerprint(String json) {
        return ((long) json.hashCode() << 32) ^ json.length();
    }

    /**
     * Writes the chat's file when its contents changed: the JSON is made here (on the caller's thread, which owns the
     * chat), the file is written by the writer thread through a temporary file, so a cut-off write loses nothing.
     */
    private synchronized void write(Session s) {
        soon.remove(s);
        Backup.changed(this, s); // (a backup under way: what an incognito chat has by now stays out of it)
        if (frozen) return;
        final String made;
        try {
            made = toJson(s).toString();
        } catch (Exception e) {
            return; // kept in memory; the next save tries again
        }
        long fp = fingerprint(made);
        Long had = written.get(s.id);
        if (had != null && had == fp) return;
        written.put(s.id, fp);
        final String id = s.id;
        if (waiting.put(id, made) != null) return; // (an older state of it waits for its turn: this one goes instead)
        writer.execute(() -> {
            String json = waiting.remove(id);
            if (frozen || json == null) return;
            java.io.File f = file(id), tmp = new java.io.File(dir, id + ".json.tmp");
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(tmp)) {
                o.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                o.getFD().sync();
            } catch (Exception e) {
                failed(id);
                return;
            }
            if (!tmp.renameTo(f)) failed(id);
        });
    }

    /** A chat's file couldn't be written: the next save of that chat writes it again. */
    private synchronized void failed(String id) {
        written.remove(id);
    }

    /** Waits until the chat files queued so far are written (the move from before 2.2.26 needs to know, and a restore). */
    boolean flush() {
        java.util.concurrent.Future<?> done = writer.submit(() -> {
        });
        try {
            done.get(30, java.util.concurrent.TimeUnit.SECONDS);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** The web search of a turn (its messages in order, answer: the text that ends it, or ""); null when there is none. */
    static WebRun webRun(List<Msg> turn, String answer) {
        List<WebRun.Item> items = new ArrayList<>();
        for (Msg m : turn) if (m.kind == Kind.STEP || m.kind == Kind.BUDDY && m.fromName.isEmpty()) items.add(webItem(m));
        return WebRun.of(items, answer);
    }

    private static WebRun.Item webItem(Msg m) {
        WebRun.Item i = new WebRun.Item();
        i.message = m;
        i.ran = m.ranMs;
        i.said = m.kind == Kind.BUDDY;
        i.thought = m.thought != null;
        i.text = i.thought ? m.thought : m.text;
        Work w = m.work;
        if (i.said || i.thought || w == null || !w.isWeb()) return i;
        i.web = true;
        i.search = w.isSearch();
        i.running = w.running;
        i.failed = w.failed || m.notDone;
        i.unfinished = w.unfinished() && !m.notDone;
        i.error = i.failed ? w.sub : "";
        i.ms = w.running ? -1 : w.ms;
        i.shot = w.shot;
        i.found = w.web;
        if (i.search) {
            i.words = w.words();
            if (w.web != null) return i;
            // (a chat from before 622: what its details still say, if they are there, else the step's own line)
            if (i.words.isEmpty()) i.words = WebRun.between(m.text, BuddyApp.str(R.string.hub_tool_web_search, "\n"));
            i.found = i.running ? null : WebFound.claude(w.detail("out"));
        } else {
            i.url = w.pageUrl();
            // (the browser says which page it is on once it is there)
            i.opened = !w.tool.startsWith("browser_") ? w.web == null || !w.web.unread : w.web != null || w.has("at") || !i.shot.isEmpty();
            if (w.web == null && w.tool.startsWith("browser_")) i.found = WebFound.browser(w.detail("out"));
        }
        return i;
    }

    private static JSONObject toJson(Session s) throws Exception {
        JSONArray msgs = new JSONArray();
        int[] pages = new int[s.messages.size()];
        for (int i = 0; i < pages.length; i++) {
            Work w = s.messages.get(i).work;
            pages[i] = w == null || w.web == null || w.web.pages == null ? 0 : w.web.pages.size();
        }
        pages = WebFound.budget(pages);
        int at = -1;
        for (Msg m : s.messages) {
            at++;
            JSONObject mo = new JSONObject().put("k", m.kind.name()).put("t", m.text);
            if (!m.files.isEmpty()) mo.put("f", new JSONArray(m.files));
            if (!m.linux.isEmpty()) mo.put("lx", new JSONArray(m.linux));
            if (m.scheduled) mo.put("s", true);
            if (m.rule) mo.put("r", true);
            if (m.byAgent) mo.put("ag", true);
            if (m.dreamt) mo.put("dr", true);
            if (m.byBuddy) mo.put("bb", true);
            if (m.at != 0) mo.put("at", m.at);
            if (m.cut) mo.put("ct", true);
            if (m.edited) mo.put("e", true);
            if (m.notDone) mo.put("nd", true);
            if (m.turn) mo.put("tn", true);
            // (an incognito chat's steps are their line alone: what they read and changed stays in memory)
            if (m.work != null && !s.incognito) mo.put("w", m.work.toJson(pages[at]));
            if (m.ranMs > 0) mo.put("rm", m.ranMs).put("ro", m.ranEnd);
            if (!m.to.isEmpty()) mo.put("to", m.to).put("tl", m.toLeader);
            if (!m.fromName.isEmpty()) mo.put("from", m.from).put("fn", m.fromName).put("fo", m.fromOn).put("col", m.color).put("dir", m.direct);
            if (!m.quote.isEmpty()) mo.put("q", m.quote).put("qf", m.quoteFrom);
            if (m.heard) mo.put("hd", true);
            if (m.thought != null) mo.put("th", clipThought(m.thought)).put("tms", m.thoughtMs);
            msgs.put(mo);
        }
        JSONObject o = new JSONObject().put("id", s.id).put("backend", s.backend).put("title", s.title).put("model", s.model)
                .put("effort", s.effort).put("actual_model", s.actualModel).put("ctx_used", s.ctxUsed).put("ctx_window", s.ctxWindow)
                .put("interrupted", s.interrupted).put("incognito", s.incognito).put("dev", s.dev).put("awake", s.awake).put("keep_files", s.keepFiles).put("folder", s.folder).put("own_folder", s.ownFolder).put("wants_own", s.wantsOwn).put("made_folder", s.madeFolder).put("edit_copy", s.editCopy).put("auto_named", s.autoNamed).put("background", s.background).put("approvals", s.approvals).put("shell_ask", s.shellAsk).put("handover", s.handover == null ? "" : s.handover).put("reseed", s.reseed)
                .put("next_agent", s.nextAgent).put("next_model", s.nextModel == null ? JSONObject.NULL : s.nextModel).put("next_effort", s.nextEffort == null ? JSONObject.NULL : s.nextEffort)
                .put("handover_model", s.handoverModel).put("handover_effort", s.handoverEffort)
                .put("pinned", s.pinned).put("archived", s.archived).put("updated", s.updated).put("cut", s.cut).put("parent", s.parent).put("slot", s.slot).put("works", s.works).put("round", s.round).put("turn", s.turn).put("member", s.member).put("team_at", s.teamAt).put("said", s.said).put("briefed", s.briefed).put("messages", msgs);
        if (s.team != null) o.put("team", s.team.json());
        if (s.lastTeam != null) o.put("last_team", s.lastTeam.json());
        synchronized (s.apps) {
            if (!s.apps.isEmpty()) o.put("apps", new JSONArray(s.apps));
        }
        if (s.lite != null) o.put("lite", s.lite.booleanValue());
        if (!s.tools.isEmpty()) o.put("tools", new JSONObject(new java.util.HashMap<String, Object>(s.tools)));
        synchronized (s.liteGroups) {
            if (!s.liteGroups.isEmpty()) o.put("lite_groups", new JSONArray(s.liteGroups));
        }
        if (s.schedule != null) {
            JSONArray ok;
            synchronized (s.allowed) {
                ok = new JSONArray(s.allowed);
            }
            o.put("schedule", s.schedule.toJson()).put("allowed", ok);
        }
        if (!s.later.isEmpty()) {
            JSONArray l = new JSONArray();
            for (Schedules.Later m : s.later) l.put(m.toJson());
            o.put("later", l);
        }
        if (s.auto) o.put("auto", true);
        synchronized (s.autoOff) {
            if (!s.autoOff.isEmpty()) o.put("auto_off", new JSONArray(s.autoOff));
        }
        if (!s.autoRoute.isEmpty()) o.put("auto_route", s.autoRoute);
        if (s.autoAnew) o.put("auto_anew", true);
        if (!s.autoPrompt.isEmpty()) {
            o.put("auto_prompt", s.autoPrompt).put("auto_steps", s.autoSteps).put("auto_msg_at", s.autoMsgAt)
                    .put("auto_files", new JSONArray(s.autoFiles)).put("auto_tried", new JSONArray(s.autoTried));
        }
        if (s.autoWaitAt > 0) o.put("auto_wait_at", s.autoWaitAt).put("auto_tried_at", s.autoTriedAt);
        if (!s.liteAsk.isEmpty()) o.put("lite_ask", s.liteAsk);
        if (!s.liteEarlier.isEmpty()) o.put("lite_earlier", s.liteEarlier);
        return o;
    }

    /** A chat from its saved form; older: it's from before Linux tools were per chat (no "dev"). */
    private Session fromJson(JSONObject o, boolean[] older) throws Exception {
        Session s = new Session(o.getString("id"), o.optString("backend", "claude"));
        s.title = o.optString("title");
        s.model = o.optString("model");
        s.effort = o.optString("effort");
        s.actualModel = o.optString("actual_model");
        s.ctxUsed = o.optLong("ctx_used");
        s.ctxWindow = o.optLong("ctx_window");
        s.interrupted = o.optBoolean("interrupted");
        s.incognito = o.optBoolean("incognito");
        // a chat from before Linux tools were per chat gets what the one switch in Settings gave every chat
        older[0] |= !o.has("dev");
        s.dev = o.optBoolean("dev", Prefs.devMode(app));
        s.awake = o.optBoolean("awake");
        s.keepFiles = o.optBoolean("keep_files", true);
        s.folder = FilePlaces.validProject(o.optString("folder")) ? o.optString("folder") : "";
        s.ownFolder = o.optBoolean("own_folder") && FilePlaces.isOwnPath(s.folder);
        s.wantsOwn = o.optBoolean("wants_own") && s.folder.isEmpty();
        s.editCopy = o.optBoolean("edit_copy");
        s.autoNamed = o.optBoolean("auto_named");
        s.madeFolder = FilePlaces.isOwnPath(o.optString("made_folder")) ? o.optString("made_folder") : s.ownFolder ? s.folder : "";
        s.background = o.optBoolean("background");
        if (o.has("lite")) s.lite = o.optBoolean("lite");
        JSONObject tl = o.optJSONObject("tools");
        if (tl != null) for (java.util.Iterator<String> k = tl.keys(); k.hasNext(); ) {
            String n = k.next();
            s.tools.put(n, tl.optBoolean(n, true));
        }
        JSONArray lg = o.optJSONArray("lite_groups");
        for (int i = 0; lg != null && i < lg.length(); i++) s.liteGroups.add(lg.optString(i));
        s.approvals = o.optString("approvals", "");
        s.shellAsk = o.optString("shell_ask", "");
        s.handover = o.optString("handover", "").isEmpty() ? null : o.optString("handover");
        s.reseed = o.optBoolean("reseed");
        s.handoverModel = o.optString("handover_model", "");
        s.nextAgent = o.optString("next_agent", "");
        s.nextModel = o.isNull("next_model") ? null : o.optString("next_model");
        s.nextEffort = o.isNull("next_effort") ? null : o.optString("next_effort");
        s.handoverEffort = o.optString("handover_effort", "");
        JSONArray apps = o.optJSONArray("apps");
        for (int i = 0; apps != null && i < apps.length(); i++) s.apps.add(apps.optString(i));
        s.pinned = o.optBoolean("pinned");
        s.archived = o.optBoolean("archived");
        s.parent = o.optString("parent");
        s.slot = o.optInt("slot");
        s.works = o.optBoolean("works");
        s.round = o.optInt("round");
        s.turn = o.optInt("turn");
        s.member = o.optString("member");
        s.teamAt = o.optInt("team_at");
        s.said = o.optInt("said");
        s.briefed = o.optInt("briefed");
        s.team = Team.of(o.optJSONObject("team"));
        s.lastTeam = Team.of(o.optJSONObject("last_team"));
        // (2.5.0: the team took over from sub-agents; this chat's own switch for them is the team's now)
        Boolean wasDelegate = s.tools.remove("delegate");
        s.tools.remove("subagents");
        if (wasDelegate != null) for (String t : new String[]{"team", "team_change", "team_start"}) if (!s.tools.containsKey(t)) s.tools.put(t, wasDelegate);
        s.schedule = Schedules.Plan.of(o.optJSONObject("schedule"));
        JSONArray ok = s.schedule == null ? null : o.optJSONArray("allowed"); // kept for its scheduled runs
        if (ok != null) for (int j = 0; j < ok.length(); j++) s.allowed.add(ok.getString(j));
        JSONArray later = o.optJSONArray("later");
        for (int j = 0; later != null && j < later.length(); j++) {
            Schedules.Later m = Schedules.Later.of(later.optJSONObject(j));
            if (m != null) s.later.add(m);
        }
        s.auto = o.optBoolean("auto");
        JSONArray ao = o.optJSONArray("auto_off");
        for (int j = 0; ao != null && j < ao.length(); j++) s.autoOff.add(ao.optString(j));
        s.autoRoute = o.optString("auto_route", "");
        s.autoAnew = o.optBoolean("auto_anew");
        s.autoPrompt = o.optString("auto_prompt", "");
        s.liteAsk = o.optString("lite_ask", "");
        s.liteEarlier = o.optString("lite_earlier", "");
        s.autoSteps = o.optString("auto_steps", "");
        s.autoMsgAt = o.optInt("auto_msg_at", -1);
        JSONArray af = o.optJSONArray("auto_files");
        for (int j = 0; af != null && j < af.length(); j++) s.autoFiles.add(af.optString(j));
        JSONArray at = o.optJSONArray("auto_tried");
        for (int j = 0; at != null && j < at.length(); j++) s.autoTried.add(at.optString(j));
        s.autoWaitAt = o.optLong("auto_wait_at");
        s.autoTriedAt = o.optLong("auto_tried_at");
        s.updated = o.optLong("updated");
        JSONArray msgs = o.optJSONArray("messages");
        // saved before 2.3 and as long as chats got then: older messages were dropped
        s.cut = o.has("cut") ? o.optBoolean("cut") : msgs != null && msgs.length() >= 150;
        if (msgs != null) for (int j = 0; j < msgs.length(); j++) {
            JSONObject m = msgs.getJSONObject(j);
            List<String> files = new ArrayList<>();
            JSONArray f = m.optJSONArray("f");
            if (f != null) for (int k = 0; k < f.length(); k++) files.add(f.getString(k));
            Msg msg = new Msg(Kind.valueOf(m.getString("k")), m.getString("t"), files);
            JSONArray lx = m.optJSONArray("lx");
            if (lx != null) for (int k = 0; k < lx.length(); k++) msg.linux.add(lx.getString(k));
            msg.scheduled = m.optBoolean("s");
            msg.rule = m.optBoolean("r");
            msg.byAgent = m.optBoolean("ag");
            msg.dreamt = m.optBoolean("dr");
            msg.byBuddy = m.optBoolean("bb");
            if (msg.kind == Kind.USER) msg.at = m.optLong("at", -s.updated);
            msg.cut = m.optBoolean("ct");
            msg.edited = m.optBoolean("e");
            msg.notDone = m.optBoolean("nd");
            msg.turn = m.optBoolean("tn");
            if (m.optJSONObject("w") != null) msg.work = Work.fromJson(m.optJSONObject("w"));
            msg.ranMs = m.optLong("rm");
            msg.ranEnd = m.optString("ro");
            msg.to = m.optString("to");
            msg.toLeader = m.optBoolean("tl", true);
            msg.from = m.optString("from");
            msg.fromName = m.optString("fn");
            msg.fromOn = m.optString("fo");
            msg.color = m.optInt("col");
            msg.direct = m.optBoolean("dir");
            msg.quote = m.optString("q");
            msg.quoteFrom = m.optString("qf");
            msg.heard = m.optBoolean("hd");
            if (m.has("th")) { // (a thinking step; chats from before thinking showed have none)
                msg.thought = msg.thoughtWhole = m.optString("th");
                msg.thoughtMs = m.optLong("tms");
            }
            // Older versions saved waiting and stopping as tools. Keep the time on the last real step.
            if (msg.kind == Kind.STEP && msg.work == null && msg.thought == null
                    && (msg.text.equals(app.getString(R.string.hub_still_reading_phone))
                    || msg.text.equals(app.getString(R.string.hub_still_reading_local))
                    || msg.text.equals(app.getString(R.string.hub_still_waiting))
                    || msg.text.equals(app.getString(R.string.hub_stopped)))) {
                if (s.teamAt > s.messages.size()) s.teamAt--;
                if (s.autoMsgAt > s.messages.size()) s.autoMsgAt--;
                if (msg.ranMs > 0) for (int i = s.messages.size() - 1; i >= 0; i--) {
                    Msg before = s.messages.get(i);
                    if (before.kind == Kind.USER || before.ranMs > 0) break;
                    if (before.kind != Kind.STEP) continue;
                    before.ranMs = msg.ranMs;
                    before.ranEnd = msg.ranEnd;
                    break;
                }
                continue;
            }
            s.messages.add(msg);
        }
        return s;
    }

    /**
     * Reads the chats: one file each, in the saved order (a file the order doesn't name yet, from a save cut off
     * between the two, comes after them). Chats from before 2.2.26, all in one "all" setting, move to files first.
     * Returns whether there were chats from before Linux tools were per chat.
     */
    private boolean load() {
        boolean[] older = {false};
        String legacy = sp.getString("all", null), order = sp.getString("order", null);
        // chats in the old "all" setting: from before 2.2.26 (an update, an older backup restored, or 2.2.25 used
        // again after a downgrade); it goes only once every chat is in its file, so a move that failed runs again
        if (legacy != null) {
            Linux.deleteTree(dir);
            dir.mkdirs();
            // the chats as they were, kept as they are in case the move goes wrong (not read again)
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(dir, "before-2.2.26.bak"))) {
                o.write(legacy.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
            try {
                JSONArray arr = new JSONArray(legacy);
                for (int i = 0; i < arr.length(); i++) all.add(fromJson(arr.getJSONObject(i), older));
                for (Session s : all) write(s);
                complete = flush() && written.size() == all.size();
                saveOrder(); // with every file written, the old setting goes
            } catch (Exception e) {
                all.clear();
                written.clear();
                complete = false;
            }
            return older[0];
        }
        boolean ok = true;
        java.util.Set<String> seen = new java.util.HashSet<>();
        try {
            JSONArray ids = new JSONArray(order == null ? "[]" : order);
            for (int i = 0; i < ids.length(); i++) {
                String id = ids.getString(i);
                if (seen.add(id) && !read(id, older)) ok = false;
            }
        } catch (Exception e) {
            ok = false;
        }
        java.io.File[] fs = dir.listFiles();
        if (fs != null) for (java.io.File f : fs) {
            String n = f.getName();
            if (n.endsWith(".json.tmp")) {
                //noinspection ResultOfMethodCallIgnored
                f.delete(); // a write that was cut off: the chat's last complete file is still there
            } else if (n.endsWith(".json") && seen.add(n.substring(0, n.length() - 5)) && !read(n.substring(0, n.length() - 5), older)) {
                ok = false;
            }
        }
        complete = ok;
        return older[0];
    }

    /** Reads one chat's file into the list; false when it's missing or can't be read. */
    private boolean read(String id, boolean[] older) {
        java.io.File f = file(id);
        try {
            String json = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
            Session s = fromJson(new JSONObject(json), older);
            if (!s.id.equals(id)) return false;
            all.add(s);
            written.put(id, fingerprint(json));
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
