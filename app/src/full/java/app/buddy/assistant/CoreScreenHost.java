package app.buddy.assistant;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;

import org.json.JSONObject;

import java.util.List;
import java.util.Set;

/**
 * The full Buddy around its screen layer: the chats, the cards, the teams and background mode are in the same app. Who
 * calls is known here also from McpServer's thread-locals, so a call is asked about on its own thread.
 */
final class CoreScreenHost implements ScreenHost {
    private final BuddyCore core;
    private final Approver approver;
    private final HiddenDisplays displays = new FullBackground();

    CoreScreenHost(BuddyCore core) {
        this.core = core;
        approver = new LocalApprover(core);
    }

    @Override
    public Context context() {
        return core;
    }

    @Override
    public Handler main() {
        return core.mainHandler();
    }

    @Override
    public String approve(Risk r, ScreenCall c) throws InterruptedException {
        return approver.approve(r, c);
    }

    @Override
    public String ask(ScreenCall c, String question, List<String> options) throws InterruptedException {
        return WebDevices.questionOnPhone(core, question, options, false, null);
    }

    @Override
    public boolean cardWaiting(ScreenCall c) {
        return core.cardHolds(c != null && Tools.background());
    }

    @Override
    public boolean locked() {
        return Triggers.locked(core);
    }

    /**
     * A session outside Buddy is stopped by itself (OutsideSessions). A chat's run counts as stopped from the tap on Stop,
     * though its agent takes a few seconds to end, and a call it left behind stops with it.
     */
    @Override
    public String stopped(ScreenCall c) {
        String outside = Tools.stoppedNow();
        if (outside != null) return outside;
        return McpServer.over(McpServer.CALLER_RUN.get())
                ? "STOPPED: the user stopped this run, or it has ended. Don't use the phone tools now; stop here." : null;
    }

    @Override
    public boolean toolOn(ScreenCall c, String tool) {
        return ToolSwitch.onForCaller(core, tool);
    }

    @Override
    public String countStep(ScreenCall c, String tool, JSONObject args) {
        return core.tools.countStep(tool, args);
    }

    @Override
    public String approvals(ScreenCall c) {
        return ChatHub.get(core).approvalsFor(c.chat);
    }

    @Override
    public String takeApp(ScreenCall c, String pkg) throws InterruptedException {
        return Team.takeApp(core, c.chat, pkg);
    }

    @Override
    public void releaseApp(ScreenCall c, String pkg) {
        Team.releaseApp(c.chat, pkg);
    }

    @Override
    public void note(ScreenCall c, String line) {
        core.tools.noteInChat(c.chat, line);
    }

    @Override
    public void appUsed(ScreenCall c, String pkg) {
        ChatHub.get(core).appUsed(c.chat, pkg);
    }

    @Override
    public void searched(ScreenCall c) {
        Guard.afterSearch();
    }

    @Override
    public String tips(ScreenCall c, String app) {
        return Tips.once(core, c.chat, app);
    }

    @Override
    public void showActivity(ScreenCall c, String text) {
        core.showActivity(text, Tools.pictureKey());
    }

    @Override
    public boolean runsActive() {
        return ChatHub.get(core).runningCount() > 0;
    }

    /** A run that thinks between two actions still has the phone; one that went on to Linux commands or files hasn't (#57). */
    @Override
    public boolean phoneLeft(long since) {
        ChatHub hub = ChatHub.get(core);
        if (hub.runningCount() == 0 && hub.lastRunEndedAt() >= since) return true;
        return hub.allMovedOn(since) && !OutsideSessions.outsideWorkingOnRealScreen(); // (a terminal's still may be at it)
    }

    /** The screen is also held for a chat that asked for it, or for listening: not dimmed then, nor right after. */
    private boolean used;

    @Override
    public float heldBrightness() {
        return OnPhone.screenBrightness(core, used);
    }

    @Override
    public boolean holdsLater() {
        return OnPhone.screenWaits();
    }

    @Override
    public void heldTouched() {
        OnPhone.screenTouched();
    }

    @Override
    public boolean holdScreen(boolean locked, boolean atWork) {
        boolean any = false, hidden = false;
        if (atWork) {
            for (Sessions.Session s : ChatHub.get(core).sessions.all) {
                // (or a scheduled run that may wake the phone, and had to: Background.light)
                if (!s.running || !s.awake && !Background.litFor(core, s)) continue;
                any = true;
                hidden |= s.background;
            }
        }
        boolean engine = OnPhone.holdsScreen(core, atWork && !locked);
        used = any || Voice.listening();
        if (!locked) return used || engine; // And while Buddy listens (see Voice.screenHold)
        // a hidden screen that sleeps with this one (issue #91), and this one is on
        return hidden && Prefs.backgroundSharedPower(core) && Hidden.setUp(core) && BuddyCore.screenOn(core);
    }

    @Override
    public Class<? extends Activity> home() {
        return MainActivity.class;
    }

    @Override
    public Class<? extends BroadcastReceiver> noticeReceiver() {
        return HiddenNotice.class;
    }

    /** On the user's own screen, or on the routines' hidden one if they chose that on the Routines page. */
    @Override
    public String runRoutine(String name, JSONObject values) {
        return core.tools.runFromPage(name, values, displays.setUp(core) && Prefs.routinesHidden(core));
    }

    @Override
    public boolean hasChats() {
        return true;
    }

    @Override
    public void finishInChat(Activity a, String draft) {
        Sessions.Session s = ChatHub.get(a).create(Prefs.backend(a));
        a.startActivity(new Intent(a, ChatActivity.class).putExtra("id", s.id).putExtra("draft", draft));
    }

    @Override
    public Set<String> keptOut() {
        return Prefs.asideApps(core);
    }

    @Override
    public HiddenDisplays displays() {
        return displays;
    }
}
