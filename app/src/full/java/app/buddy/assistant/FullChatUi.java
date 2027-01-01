package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static app.buddy.assistant.Ui.*;

/**
 * What only the full Buddy adds to the core's own screens: background mode in a chat (FullFeatures.ChatExtras, one of
 * these per open chat screen), the hidden screens in a team's sheets and on the Sessions screen, and Check Buddy's rows
 * on phone control and background mode. Each screen asks for its parts at their places.
 */
final class FullChatUi implements FullFeatures.ChatExtras {
    private final ChatActivity a;
    private final ChatHub hub;
    private final Sessions.Session ses;

    FullChatUi(ChatActivity a, ChatHub hub, Sessions.Session ses) {
        this.a = a;
        this.hub = hub;
        this.ses = ses;
    }

    // ------------------------------------------------------ background mode, from the chat

    private LinearLayout bgChip;

    /** Background mode at a glance: on or off here, a dot when it can't work; a tap connects or sets it up from here. */
    @Override
    public void chip(PillRow pills) {
        bgChip = protect(ChatActivity.headPill(a, R.drawable.ms_layers, false)); // only the user connects, pairs or switches it
        ChatActivity.pillText(bgChip).setText(R.string.chat_bg_pill);
        bgChip.setOnClickListener(v -> backgroundSheet());
        bgChip.setVisibility(Linux.installed(a) ? View.VISIBLE : View.GONE);
        pills.add(bgChip, PillFit.SWITCHES);
    }

    /**
     * -1 not asked yet, 0 not set up, 1 paired but its helper isn't running, 2 connected, 3 set up but Phone control is
     * off or its service isn't running: agents read and tap a hidden screen through it, so a running helper alone isn't
     * "connected" (the chip was green on a phone where no background chat could do anything).
     */
    private volatile int bgState = -1;
    private long bgCheckedAt;
    private Runnable bgSheetUpdate;
    /** Sets the open sheet's switch to what the chat has now (see background). */
    private Runnable switched;
    private boolean bgConnectOnOpen;

    @Override
    public void refresh() {
        paintBackgroundChip();
        checkBackground(false);
    }

    @Override
    public void connect(View from) {
        bgConnectOnOpen = true;
        from.postDelayed(this::backgroundSheet, 250);
    }

    /** Asks the helper (off the main thread) and repaints the chip; at most every 4 s unless now. */
    private void checkBackground(boolean now) {
        long t = SystemClock.elapsedRealtime();
        if (!now && t - bgCheckedAt < 4000) return;
        bgCheckedAt = t;
        new Thread(() -> {
            int st = !Hidden.setUp(a) ? 0 : BuddyCore.get().screen() == null ? 3 : Hidden.alive(a) ? 2 : 1;
            a.runOnUiThread(() -> {
                bgState = st;
                paintBackgroundChip();
                if (bgSheetUpdate != null) bgSheetUpdate.run();
            });
        }).start();
    }

    private int backgroundColor() {
        return bgState == 2 ? OK : bgState == 1 || bgState == 3 ? ERR : MUTED;
    }

    private String backgroundStatus() {
        return a.getString(bgState == 2 ? R.string.chat_bg_connected : bgState == 1 ? R.string.chat_bg_disconnected
                : bgState == 3 ? R.string.chat_bg_needs_control
                : bgState == 0 ? R.string.chat_bg_not_set_up : R.string.chat_bg_checking);
    }

    private void paintBackgroundChip() {
        if (bgChip == null) return;
        ChatActivity.paintPill(a, bgChip, ses.background && bgState != 0);
        bgChip.setForeground(bgState == 1 || bgState == 3 ? ChatActivity.cornerDot(a, ERR) : null); // (it doesn't work now)
        bgChip.setContentDescription(a.getString(R.string.background_title) + ": " + backgroundStatus());
    }

    /** This chat's switch: with its app on the user's screen, on takes that app back along (else the next step makes a screen). */
    private void background(boolean on) {
        if (!on || !ScreenReturn.out(a, ses.id)) hub.setBackground(ses, on);
        else ScreenReturn.start(a, ses.id, went -> {
            if (!went) hub.changed(); // (it stays where it is, and the switch goes back: see switched)
            else if (!ses.background) hub.setBackground(ses, true);
            if (switched != null) switched.run();
        });
    }

    /** Background mode from the chat: its state, this chat's switch, and Connect / Set up / Pair again. */
    private void backgroundSheet() {
        LinearLayout c = protect(column(a));
        c.addView(title(a, a.getString(R.string.background_title), 18));
        LinearLayout st = row(a);
        st.setGravity(Gravity.CENTER_VERTICAL);
        st.setPaddingRelative(0, dp(a, 12), 0, 0);
        final View d = dot(a, MUTED, 10);
        st.addView(d);
        final TextView status = text(a, "", 15, TEXT);
        status.setPaddingRelative(dp(a, 10), 0, 0, 0);
        st.addView(status, weight1());
        c.addView(st, full());
        final TextView info = text(a, "", 13, MUTED);
        info.setPaddingRelative(0, dp(a, 6), 0, 0);
        c.addView(info, full());
        final LinearLayout sw = switchRow(a, a.getString(R.string.chat_background), a.getString(R.string.chat_background_info),
                ses.background, this::background);
        switched = () -> ((Ui.SwitchRow) sw).set(ses.background);
        sw.setPaddingRelative(dp(a, 4), dp(a, 12), dp(a, 4), dp(a, 4));
        c.addView(sw, full());
        final Button act = button(a, "", true);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 48));
        ap.topMargin = dp(a, 14);
        c.addView(act, ap);
        final Button pair = button(a, a.getString(R.string.chat_bg_pair_again), false);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 48));
        pp.topMargin = dp(a, 8);
        pair.setVisibility(View.GONE);
        c.addView(pair, pp);
        final Button more = button(a, a.getString(R.string.chat_bg_more), false);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 48));
        mp.topMargin = dp(a, 8);
        c.addView(more, mp);
        final Dialog sheet = bottomSheet(a, c);
        final boolean[] busy = {false};
        final String[] failed = {null};
        bgSheetUpdate = () -> {
            d.setBackground(oval(backgroundColor()));
            BackgroundMode.Step step = Hidden.step();
            status.setText(!busy[0] ? backgroundStatus() : a.getString(step == BackgroundMode.Step.INSTALLING ? R.string.background_installing
                    : step == BackgroundMode.Step.WAITING ? R.string.background_waiting
                    : step == BackgroundMode.Step.PAIRING ? R.string.background_pairing : R.string.background_starting));
            if (failed[0] != null && bgState != 2) {
                info.setText(a.getString(R.string.background_failed, failed[0]));
                info.setTextColor(ERR);
            } else {
                info.setText(bgState == 2 ? a.getString(R.string.chat_bg_connected_info)
                        : bgState == 1 ? a.getString(R.string.background_asleep)
                        : bgState == 3 ? a.getString(R.string.chat_bg_needs_control_info)
                        : bgState == 0 ? a.getString(R.string.chat_bg_setup_info) + "\n\n" + a.getString(R.string.background_first) : "");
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
            BuddyCore core = BuddyCore.get();
            if (core.screen() != null && !a.hasWindowFocus()) core.runOnMain(() -> core.startActivity(
                    new Intent(core, ChatActivity.class).putExtra("id", ses.id)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                    | Intent.FLAG_ACTIVITY_SINGLE_TOP)));
        };
        Runnable setUp = () -> { // set up or pair again from here: the sheet says the step, and the chat comes back at the end
            if (BuddyCore.get().screen() == null) {
                Toast.makeText(a, R.string.background_needs_service, Toast.LENGTH_LONG).show();
                return;
            }
            busy[0] = true;
            failed[0] = null;
            pair.setVisibility(View.GONE);
            Hidden.listen(() -> a.runOnUiThread(() -> {
                BackgroundMode.Step s = Hidden.step();
                if (a.isDestroyed()) { // the chat was closed meanwhile: the set-up goes on by itself
                    Hidden.listen(null);
                    return;
                }
                if (s == BackgroundMode.Step.READY || s == BackgroundMode.Step.FAILED || s == BackgroundMode.Step.IDLE) {
                    Hidden.listen(null);
                    busy[0] = false;
                    failed[0] = s == BackgroundMode.Step.FAILED ? Hidden.detail() : null;
                    if (s == BackgroundMode.Step.FAILED) pair.setVisibility(View.VISIBLE);
                    toChat.run();
                    checkBackground(true);
                }
                if (bgSheetUpdate != null) bgSheetUpdate.run();
            }));
            Hidden.beginSetup();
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
                final String why = Hidden.start(a, true);
                toChat.run();
                a.runOnUiThread(() -> {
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
            a.startActivity(new Intent(a, BackgroundActivity.class));
        });
        sheet.setOnDismissListener(x -> bgSheetUpdate = null);
        if (bgSheetUpdate != null) bgSheetUpdate.run();
        sheet.show();
        checkBackground(true);
    }

    // ------------------------------------------------------ the chat's rows: Chat options and Schedule

    @Override
    public void backgroundRow(LinearLayout group, Dialog[] sheet) {
        boolean ready = Hidden.setUp(a);
        final LinearLayout sw = switchRow(a, a.getString(R.string.chat_background), a.getString(R.string.chat_background_short),
                ready && ses.background, on -> {
                    if (ready) {
                        background(on);
                        return;
                    }
                    if (sheet[0] != null) sheet[0].dismiss(); // not set up yet: its sheet, with Set up
                    backgroundSheet();
                });
        switched = () -> ((Ui.SwitchRow) sw).set(ses.background);
        group.addView(lead(sw, icon(a, R.drawable.ms_layers, MUTED, 22)), full());
    }

    @Override
    public void commandsRow(LinearLayout group) {
        // phone commands: whether this chat's ask first (issue #101), where it can run them at all
        if (ses.parent.isEmpty() && ses.dev && Prefs.phoneShell(a) && Hidden.setUp(a)) {
            boolean ask = "ask".equals(ses.shellAsk) || (!"never".equals(ses.shellAsk) && Prefs.phoneShellAsk(a));
            group.addView(lead(infoSwitchRow(a, a.getString(R.string.background_shell_ask), a.getString(R.string.chat_shell_ask_line),
                    a.getString(R.string.chat_shell_ask_short), ask, on -> hub.setShellAsk(ses, on)),
                    icon(a, R.drawable.ms_shield_person, MUTED, 22)), full());
        }
    }

    @Override
    public void wakeRow(LinearLayout group, Schedules.Plan p) {
        group.addView(infoSwitchRow(a, a.getString(R.string.schedule_wake), a.getString(R.string.schedule_wake_line),
                a.getString(R.string.schedule_wake_info), p.wake, on -> p.wake = on), full());
    }

    // ------------------------------------------------------ the chat's hidden screen, and its sub-agents'

    private BackgroundPanel backgroundPanel;

    @Override
    public void panel(LinearLayout root) {
        backgroundPanel = new BackgroundPanel(a, ses);
        LinearLayout.LayoutParams bgp = full();
        bgp.leftMargin = bgp.rightMargin = dp(a, 12);
        bgp.topMargin = dp(a, 8);
        root.addView(backgroundPanel, bgp);
    }

    @Override
    public void showPanel(boolean on) {
        if (backgroundPanel != null) backgroundPanel.setShown(on);
    }

    @Override
    public void hidePanel() {
        if (backgroundPanel != null) backgroundPanel.hide();
    }

    /** The sheet from a tap on a running step's picture (it shows the screen live), or null. */
    private Dialog takeOverSheet;

    @Override
    public void openScreen(boolean closes) {
        LinearLayout box = column(a);
        box.addView(title(a, a.getString(R.string.helper_this_chat), 18));
        final BackgroundPanel p = new BackgroundPanel(a, ses);
        p.always();
        LinearLayout.LayoutParams bp = full();
        bp.topMargin = dp(a, 10);
        box.addView(p, bp);
        Dialog d = bottomSheet(a, box);
        d.setOnDismissListener(x -> {
            p.setShown(false);
            if (takeOverSheet == d) takeOverSheet = null;
        });
        if (closes) takeOverSheet = d;
        p.setShown(true);
        d.show();
    }

    @Override
    public void closeScreen() {
        if (takeOverSheet != null) takeOverSheet.dismiss();
    }

    @Override
    public boolean hasScreen(String chat) {
        return Hidden.displayOf(chat) != Display.DEFAULT_DISPLAY;
    }

    /** The app on this chat's own hidden screen (its card shows only then), or null; ownAsked: being looked up. */
    private String ownApp;
    private boolean ownAsked;

    @Override
    public boolean ownCard(boolean helpers) {
        boolean ownScreen = helpers && ses.background && hasScreen(ses.id);
        if (!ownScreen) ownApp = null;
        // this chat's own card only once an app is on its screen: a screen it opened and left empty is a black picture
        return ownScreen && ownApp != null;
    }

    @Override
    public boolean lookForApp(Runnable found) {
        if (ownApp != null || ownAsked || !ses.background || !hasScreen(ses.id)) return false;
        ownAsked = true;
        new Thread(() -> {
            final String pkg = Hidden.appOn(ses.id);
            a.runOnUiThread(() -> {
                ownAsked = false;
                if (pkg != null && ownApp == null) {
                    ownApp = pkg;
                    found.run(); // now with this chat's card
                }
            });
        }).start();
        return true;
    }

    @Override
    public void picture(String chat, boolean first, int width, FullFeatures.ScreenPicture done) {
        // which app is there is asked through the accessibility service the agents read screens with: only
        // until the card has a picture, and for this chat's own card (it names the app), not every second
        final boolean ask = chat.equals(ses.id) || first;
        new Thread(() -> {
            final String pkg = !ask ? "" : Hidden.appOn(chat);
            byte[] jpg = pkg == null ? null : Hidden.frame(a.getApplicationContext(), chat, width, 60);
            final Bitmap b = jpg == null ? null : BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
            String app = null; // this chat's own card says the app on its screen
            try {
                if (pkg != null && !pkg.isEmpty() && chat.equals(ses.id)) app = String.valueOf(a.getPackageManager().getApplicationLabel(
                        a.getPackageManager().getApplicationInfo(pkg, 0)));
            } catch (Exception ignored) {
            }
            final String label = app;
            a.runOnUiThread(() -> done.got(pkg != null, b, label));
        }).start();
    }

    // ------------------------------------------------------ a team: its setup sheet and its panel

    /** The setup sheet's question about the phone's apps (FullFeatures.teamApps). */
    static void teamApps(Activity a, LinearLayout box, Team t, boolean known, Runnable changed) {
        boolean screens = Hidden.setUp(a);
        TeamUi.section(a, box, a.getString(R.string.team_q_apps), known);
        if (!screens) { // (without background mode there is no screen to share)
            t.apps = Team.NONE;
            TextView no = text(a, a.getString(R.string.team_q_apps_no_background), 13, MUTED);
            no.setPaddingRelative(dp(a, 2), 0, 0, 0);
            box.addView(no);
        } else {
            TeamUi.segmented(a, box, new String[][]{{Team.DIFF, a.getString(R.string.team_apps_diff), a.getString(R.string.team_apps_diff_info)},
                    {Team.TURN, a.getString(R.string.team_apps_turn), a.getString(R.string.team_apps_turn_info)},
                    {Team.NONE, a.getString(R.string.team_apps_none), a.getString(R.string.team_apps_none_info)}}, t.apps, v -> {
                t.apps = v;
                changed.run();
            });
        }
    }

    /** Screens | Members: the members' hidden screens live (TeamScreens), or their cards as before. */
    static String teamTabs(Activity a, ChatHub hub, Sessions.Session ses, LinearLayout box, Runnable changed) {
        boolean anyScreen = !Hidden.teamScreens(a, hub, ses).isEmpty();
        String last = Hidden.teamTab(ses.id), tab = last != null ? last : anyScreen ? "screens" : "members";
        LinearLayout tabs = row(a);
        tabs.setBackground(rounded(a, CARD2, 12));
        tabs.setPadding(dp(a, 3), dp(a, 3), dp(a, 3), dp(a, 3));
        for (String[] x : new String[][]{{"screens", a.getString(R.string.team_tab_screens)}, {"members", a.getString(R.string.team_tab_members)}}) {
            boolean on = x[0].equals(tab);
            TextView tb = text(a, x[1], 14, on ? TEXT : MUTED);
            tb.setTypeface(sans(a, on ? 600 : 500));
            tb.setGravity(Gravity.CENTER);
            tb.setBackground(rounded(a, on ? CARD : 0x00000000, 10));
            tb.setOnClickListener(v -> {
                Hidden.setTeamTab(ses.id, x[0]);
                changed.run();
            });
            tabs.addView(tb, new LinearLayout.LayoutParams(0, dp(a, 40), 1));
        }
        LinearLayout.LayoutParams tbp = full();
        tbp.topMargin = dp(a, 12);
        box.addView(tabs, tbp);
        return tab;
    }

    /** Members' last pictures of their hidden screens, shown at once when the panel is drawn again. */
    private static final Map<String, Bitmap> PICTURES = new ConcurrentHashMap<>();
    /** Where each member's picture shows now (the panel is drawn anew), when its last one was asked for, and which load. */
    private static final Map<String, ImageView> PICTURE_VIEWS = new ConcurrentHashMap<>();
    private static final Map<String, Long> PICTURE_AT = new ConcurrentHashMap<>();
    private static final Set<String> LOADING = ConcurrentHashMap.newKeySet();

    /** A member's hidden screen on its card, live, and the way to bring the app to the user's own. */
    static void memberScreen(Context c, String id, LinearLayout card) {
        final ImageView pic = new ImageView(c);
        pic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pic.setBackground(rounded(c, BG, 10));
        pic.setClipToOutline(true);
        pic.setContentDescription(c.getString(R.string.background_preview));
        Bitmap had = PICTURES.get(id);
        if (had != null) pic.setImageBitmap(had);
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int w = dp(c, 72);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(w, Math.round(w * (dm.heightPixels / (float) dm.widthPixels)));
        pp.topMargin = dp(c, 8);
        pp.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(pic, pp);
        final Context app = c.getApplicationContext();
        PICTURE_VIEWS.put(id, pic);
        Long at = PICTURE_AT.get(id);
        long now = SystemClock.elapsedRealtime();
        // one load at a time per member, and not more often than every two seconds; it lands in the panel as it is then
        if ((at == null || now - at > 2000) && LOADING.add(id)) {
            PICTURE_AT.put(id, now);
            new Thread(() -> {
                try {
                    byte[] jpg = Hidden.frame(app, id, w * 2, 70);
                    final Bitmap b = jpg == null ? null : BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
                    if (b == null) return;
                    PICTURES.put(id, b);
                    ImageView into = PICTURE_VIEWS.get(id);
                    if (into != null) into.post(() -> into.setImageBitmap(b));
                } finally {
                    LOADING.remove(id);
                }
            }, "team-screen").start();
        }
        final boolean taken = Hidden.takeOverActive(id);
        Button bring = button(c, c.getString(taken ? R.string.takeover_give_back : R.string.team_take_over), false);
        bring.setMinHeight(dp(c, 36));
        bring.setMinimumHeight(dp(c, 36));
        bring.setOnClickListener(v -> {
            if (BuddyCore.get().screen() == null) return;
            bring.setEnabled(false);
            new Thread(() -> { // (the member waits meanwhile, see TakeOver; no longer works on the real screen from here on)
                String err = taken ? Hidden.giveBack(id, null) : Hidden.takeOver(id);
                new Handler(Looper.getMainLooper()).post(() -> { // (the card may be drawn anew meanwhile)
                    bring.setEnabled(true);
                    if (err != null) Toast.makeText(c, err, Toast.LENGTH_LONG).show();
                });
            }).start();
        });
        LinearLayout.LayoutParams bp = full();
        bp.topMargin = dp(c, 8);
        card.addView(bring, bp);
    }

    /** The team panel closed: its pictures go. */
    static void teamClosed() {
        PICTURES.clear();
        PICTURE_VIEWS.clear();
        PICTURE_AT.clear();
        Hidden.forgetTeamScreens();
    }

    // ------------------------------------------------------ sessions outside Buddy, on the Sessions screen

    /** Their hidden screens in their rows: a picture, and the way to bring the app to the user's own screen. */
    static final class Outside implements FullFeatures.OutsideScreens {
        private final Activity a;
        /** Each session's {picture, Bring to my screen or Back to background}. */
        private final Map<String, View[]> rows = new HashMap<>();
        /** Sessions whose picture is being fetched. */
        private final Set<String> framing = ConcurrentHashMap.newKeySet();
        /** Per session: its last call when its picture was fetched, and when (elapsedRealtime). */
        private final Map<String, long[]> framed = new HashMap<>();

        Outside(Activity a) {
            this.a = a;
        }

        @Override
        public void clear() {
            rows.clear();
            framed.clear(); // new rows start blank
        }

        @Override
        public void row(String key, LinearLayout card, LinearLayout buttons) {
            ImageView pic = new ImageView(a);
            pic.setScaleType(ImageView.ScaleType.FIT_CENTER);
            pic.setAdjustViewBounds(true);
            pic.setBackground(rounded(a, CODE, 12));
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 260));
            pp.topMargin = dp(a, 10);
            card.addView(pic, pp);
            Button bring = button(a, a.getString(R.string.monitor_outside_bring), false);
            bring.setSingleLine(false); // (some languages need two lines)
            bring.setMaxLines(2);
            bring.setPaddingRelative(dp(a, 16), 0, dp(a, 16), 0); // (as high as the others also with two)
            bring.setOnClickListener(v -> {
                bring.setEnabled(false);
                if (!OutsideSessions.outsideHidden(key)) {
                    ScreenReturn.start(a, key, went -> bring.setEnabled(true));
                    return;
                }
                new Thread(() -> {
                    try {
                        Hidden.bringOutsideToScreen(key);
                    } finally {
                        a.runOnUiThread(() -> bring.setEnabled(true));
                    }
                }).start();
            });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1); // (two lines on a small phone)
            buttons.addView(bring, bp);
            rows.put(key, new View[]{pic, bring});
        }

        @Override
        public String refresh(String key, CharSequence when) {
            boolean hidden = OutsideSessions.outsideHidden(key);
            View[] v = rows.get(key);
            if (v != null) {
                v[0].setVisibility(hidden ? View.VISIBLE : View.GONE);
                boolean back = !hidden && ScreenReturn.out(a, key);
                v[1].setVisibility(hidden || back ? View.VISIBLE : View.GONE);
                ((Button) v[1]).setText(back ? R.string.background_back : R.string.monitor_outside_bring);
                if (hidden) picture(key, (ImageView) v[0]);
            }
            return a.getString(hidden ? R.string.monitor_outside_hidden : R.string.monitor_outside_screen, when);
        }

        private void picture(String k, ImageView pic) {
            final Context app = a.getApplicationContext();
            // a new picture every 3 s at most while the session works, every 6 s while it doesn't
            long call = OutsideSessions.outsideLastCall(k), t = SystemClock.elapsedRealtime();
            long[] f = framed.get(k);
            if (f != null && (t - f[1] < 3000 || f[0] == call && t - f[1] < 6000)) return;
            if (!framing.add(k)) return; // the last picture is still on its way
            framed.put(k, new long[]{call, t});
            new Thread(() -> { // what its hidden screen shows now
                try {
                    byte[] jpg = Hidden.frame(app, k, 480, 60);
                    Bitmap b = jpg == null ? null : BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
                    if (b != null) a.runOnUiThread(() -> pic.setImageBitmap(b));
                } finally {
                    framing.remove(k);
                }
            }).start();
        }
    }

    // ------------------------------------------------------ Check Buddy

    /** Check Buddy's rows on phone control and background mode (FullFeatures.checkRows). */
    static boolean checkRows(CheckActivity a, String place, List<CheckActivity.Result> r) {
        switch (place) {
            case "phone control":
                return phoneControlRow(a, r);
            case "background":
                return backgroundRow(a, r);
            default: // a place nothing was written for, rather than rows that are quietly missing
                throw new IllegalArgumentException(place);
        }
    }

    private static boolean phoneControlRow(CheckActivity a, List<CheckActivity.Result> r) {
        if (Prefs.offOutside(a)) { // (not by the user in Buddy: a report without this row looked as if all was well, issue #255)
            r.add(new CheckActivity.Result(a.getString(R.string.check_a11y), false, a.getString(R.string.phone_control_off_outside),
                    a.getString(R.string.check_open_settings), () -> FullUi.openAccessibilitySettings(a, null)));
            return false;
        }
        if (!Prefs.accessWanted(a)) return true;
        // (how long the last one took: an app that looks sooner than Buddy is gone still refuses)
        if (Prefs.asideLast(a) != null) r.add(new CheckActivity.Result(a.getString(R.string.aside_title), true,
                "(" + Prefs.asideLast(a) + ")", null, null));
        if (Aside.away()) { // off for an app the user has open: nothing is wrong (its name isn't for the report)
            r.add(new CheckActivity.Result(a.getString(R.string.check_a11y), true, a.getString(R.string.aside_chat_wait), null, null));
            return true;
        }
        ScreenLayer screen = BuddyCore.get().screen();
        // dropped by Android, and Buddy may switch it back on itself: that first, and a moment for it to connect
        if (screen == null && (Edition.restoreAccess(a) || Edition.accessRestoring())) {
            for (int i = 0; i < 15 && (screen = BuddyCore.get().screen()) == null; i++) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException ignored) {
                }
            }
        }
        String notBack = Edition.notRestored(); // (why Buddy didn't put it back itself: for the report)
        r.add(new CheckActivity.Result(a.getString(R.string.check_a11y), screen != null, screen != null ? null : a.getString(R.string.check_a11y_bad)
                + (notBack == null ? "" : "\n(" + notBack + ")"),
                a.getString(R.string.check_open_settings), () -> FullUi.openAccessibilitySettings(a, null)));
        return screen != null;
    }

    private static boolean backgroundRow(CheckActivity a, List<CheckActivity.Result> r) {
        if (!Hidden.setUp(a)) return true; // (reports said "All checks OK" with background mode not starting: issue #105)
        boolean alive = Hidden.alive(a);
        String problem = alive ? Hidden.problem(a) : null, why = alive ? null : Hidden.keptWhy(a);
        // (the row is in the report and in a bug report's text, which hold versions and results only: the phone's
        // addresses on its networks and the apps Buddy saw in front stay on the Background mode screen)
        if (why != null) why = why.replaceAll("(?m)^\\(Buddy saw [^\\n]*\\n?", "")
                .replaceAll("\\b(?!127\\.0\\.0\\.1\\b)\\d{1,3}(?:\\.\\d{1,3}){3}\\b", "(address)").trim();
        boolean ok = problem == null && why == null;
        String power = alive ? Background.power(a) : null; // (how the hidden screen sleeps and wakes: issue #91)
        r.add(new CheckActivity.Result(a.getString(R.string.background_title), ok, problem != null ? CheckActivity.clip(problem, 600)
                : why != null ? CheckActivity.clip(why, 600) : a.getString(alive ? R.string.background_ready : R.string.background_paired)
                + (power == null ? "" : "\n(hidden screen's power: " + power + ")"),
                a.getString(R.string.check_fix), () -> a.startActivity(new Intent(a, BackgroundActivity.class))));
        return ok;
    }
}
