package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.widget.LinearLayout;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The full Buddy's background mode, for the core and for the screen layer: the helper and the hidden screens (Background), the app the user has
 * taken over (TakeOver), a team's Screens tab (TeamScreens), the quiet of the hidden screens' apps (HiddenMute) and
 * Wireless debugging kept on (DebugLock).
 */
final class FullBackground implements BackgroundMode, HiddenDisplays {
    /** `cmd wifi status` (WifiShellCommand): "Wifi is connected to \"name\"". */
    private static final Pattern HELPER_SSID = Pattern.compile("Wifi is connected to \"([^\"]+)\"");

    @Override
    public boolean setUp(Context c) {
        return Background.setUp(c);
    }

    @Override
    public boolean on(Context c, String chat) {
        return Background.on(c, chat);
    }

    @Override
    public boolean onFor(Context c, String key) {
        return Background.onFor(c, key);
    }

    @Override
    public int displayOf(String chat) {
        return Background.displayOf(chat);
    }

    @Override
    public int display(Context c, String key) throws HiddenDisplays.Unavailable {
        try {
            return Background.display(c, key);
        } catch (Background.Unavailable e) {
            throw new HiddenDisplays.Unavailable(e.getMessage());
        }
    }

    @Override
    public String hold(String key, BooleanSupplier gone) throws InterruptedException {
        String held = TakeOver.hold(key, gone);
        return held != null ? held : ScreenTurn.tell(key) ? ScreenTurn.MOVED : null;
    }

    @Override
    public boolean gesture(Context c, String key, List<float[]> points, long ms) {
        return Background.gesture(c, key, points, ms);
    }

    @Override
    public String call(Context c, String command) throws IOException {
        return Background.call(c, command);
    }

    @Override
    public List<String> hiddenChats() {
        return Background.hiddenChats();
    }

    @Override
    public boolean hasApp(String chat) {
        return Background.hasApp(chat);
    }

    @Override
    public String appOn(String chat) {
        return Background.appOn(chat);
    }

    @Override
    public byte[] frame(Context c, String chat, int maxWidth, int quality) {
        return Background.frame(c, chat, maxWidth, quality);
    }

    @Override
    public void close(Context c, String chat) {
        Background.close(c, chat);
    }

    @Override
    public void rest(Context c, String chat) {
        Background.rest(c, chat);
    }

    @Override
    public String bringOutsideToScreen(String key) {
        return Background.bringOutsideToScreen(key);
    }

    @Override
    public void worked(String key, boolean opened) {
        ScreenReturn.worked(key, opened);
    }

    @Override
    public String bringToScreen(String chat) throws HiddenDisplays.Unavailable {
        BuddyService svc = BuddyService.get();
        Sessions.Session ses = svc == null ? null : ChatHub.get(svc).sessions.find(chat);
        if (ses == null) throw new HiddenDisplays.Unavailable("the chat is gone");
        return Background.bringToScreen(svc, ses);
    }

    @Override
    public void startOnUserScreen(Context c, Intent i) {
        Background.startOnUserScreen(c, i);
    }

    @Override
    public String[] exec(Context c, String command, int seconds) throws Hidden.Unavailable {
        try {
            return Background.exec(c, command, seconds);
        } catch (Background.Unavailable e) {
            throw new Hidden.Unavailable(e.getMessage());
        }
    }

    @Override
    public void closeResting(Context c) throws Hidden.Unavailable {
        exec(c, "am kill-all", 30); // (background processes only: not the app on screen, nor one with a notification)
    }

    @Override
    public String wifiName(Context c) {
        String[] r = Background.execIfRunning(c, "cmd wifi status", 5);
        String name = null;
        if (r != null && "0".equals(r[0].trim())) {
            Matcher m = HELPER_SSID.matcher(r[1]);
            if (m.find()) name = m.group(1);
        }
        return name;
    }

    @Override
    public boolean alive(Context c) {
        return Background.alive(c);
    }

    @Override
    public String problem(Context c) {
        return Background.problem(c);
    }

    @Override
    public String keptWhy(Context c) {
        return Background.keptWhy(c);
    }

    @Override
    public Step step() {
        return Step.valueOf(Background.step().name()); // (the two have the same names)
    }

    @Override
    public String detail() {
        return Background.detail();
    }

    @Override
    public void listen(Runnable r) {
        Background.listen(r);
    }

    @Override
    public boolean beginSetup() {
        return Background.beginSetup();
    }

    @Override
    public String start(Context c, boolean asked) {
        return Background.start(c, asked);
    }

    @Override
    public void remove(Context c) {
        Background.remove(c);
    }

    @Override
    public boolean canSwitchWireless(Context c) {
        return Background.canSwitchWireless(c);
    }

    @Override
    public void setRestart(Context c, boolean on) {
        Background.setRestart(c, on);
    }

    @Override
    public void setFixedPort(Context c, boolean on) {
        Background.setFixedPort(c, on, null);
    }

    @Override
    public void muteCheck(Context c) {
        HiddenMute.check(c);
    }

    @Override
    public void debugLockChanged() {
        DebugLock.changed();
    }

    @Override
    public boolean takeOverActive(String chat) {
        return TakeOver.active(chat);
    }

    @Override
    public String takeOver(String chat) {
        return TakeOver.take(chat);
    }

    @Override
    public String giveBack(String chat, String note) {
        return TakeOver.giveBack(chat, note);
    }

    @Override
    public List<String> teamScreens(Context c, ChatHub hub, Sessions.Session ses) {
        List<String> chats = new ArrayList<>();
        for (TeamScreens.One o : TeamScreens.withScreens(c, hub, ses)) chats.add(o.h.id);
        return chats;
    }

    @Override
    public String teamTab(String chat) {
        return TeamScreens.TAB.get(chat);
    }

    @Override
    public void setTeamTab(String chat, String tab) {
        TeamScreens.TAB.put(chat, tab);
    }

    @Override
    public boolean buildTeamScreens(Activity a, ChatHub hub, Sessions.Session ses, LinearLayout box,
                                    Consumer<Sessions.Session> open, Runnable redraw) {
        return TeamScreens.build(a, hub, ses, box, open, redraw);
    }

    @Override
    public void forgetTeamScreens() {
        TeamScreens.forget();
    }
}
