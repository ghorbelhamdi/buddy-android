package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One chat: while its agent works, what it does and a Stop; after that, the messages and the ways to go on. */
public class WearChat extends WearScreen {
    private static final String CHAT = "chat", MEMBER = "member";
    /** How long the display stays on for a new answer. */
    private static final int READ_MS = 30_000;

    private String chat;
    /** What the views show now. */
    private WearState.Open drawn;
    /** The user looks at the messages although the agent works. */
    private boolean reading;
    /** What a tap here sent last, and whether the page says that it is on its way. */
    private WearLink.Outgoing sending;
    private boolean sends;
    private TextView doing, more;
    private LinearLayout middle;
    private ImageView face;
    private String seenRun = "", brought;
    private final Runnable tick = this::far;

    static void open(Context c, String chat) {
        c.startActivity(new Intent(c, WearChat.class).putExtra(CHAT, chat));
    }

    /** The chat of one of a team's members, whose options belong to its team's chat. */
    static void member(Context c, String chat) {
        c.startActivity(new Intent(c, WearChat.class).putExtra(CHAT, chat).putExtra(MEMBER, true));
    }

    @Override
    protected void onStart() {
        chat = getIntent().getStringExtra(CHAT);
        super.onStart();
    }

    @Override
    void front() {
        if (!link.opened(this)) link.open(this, chat);
        else if (made()) chat(); // (what the phone said meanwhile went to the screen that was in front)
    }

    @Override
    protected void onStop() {
        super.onStop();
        link.close(this);
    }

    private boolean working() {
        return drawn != null && drawn.running && !reading;
    }

    @Override
    void make() {
        drawn = link.open != null && link.open.id.equals(chat) ? link.open : null;
        doing = null;
        more = null;
        sends = false;
        if (drawn == null) {
            WearState.Chat x = link.state == null ? null : link.state.chat(chat);
            rim(page).arc(x == null ? WearUi.ORANGE : x.color, -60, 120).turning(true);
            LinearLayout l = middle(page, 46, 62, 10);
            title(l, x == null ? "" : x.title);
        } else if (working()) {
            work();
        } else {
            messages();
        }
    }

    // ------------------------------------------------------------ at work

    private void title(LinearLayout l, String title) {
        TextView t = WearUi.clip(WearUi.line(this, title, 26, WearUi.TEXT2, 600), 1);
        t.setPadding(WearUi.px(46), 0, WearUi.px(46), 0); // (the circle is narrow up there, and the ring runs along it)
        l.addView(t, WearUi.wide());
    }

    private void work() {
        WearRim r = rim(page);
        int running = 0;
        if (drawn.team != null) for (WearState.Member m : drawn.team) if (m.running) running++;
        if (running > 1) {
            float step = 360f / running, from = -step / 2;
            for (WearState.Member m : drawn.team) {
                if (!m.running) continue;
                r.arc(m.color, from + 6, step - 12);
                from += step;
            }
        } else {
            r.arc(drawn.color, -40, 120);
        }
        r.turning(true);
        LinearLayout l = middle = middle(page, 46, 62, 10);
        title(l, drawn.title);
        face = WearUi.face(this, R.drawable.wear_face_work, WearUi.low(118, 88));
        l.addView(face);
        doing = WearUi.clip(WearUi.line(this, "", 34, WearUi.TEXT, 600), 2);
        l.addView(doing);
        more = WearUi.clip(WearUi.line(this, "", 26, WearUi.MUTED, 400), 1);
        l.addView(more);
        WearUi.tap(l, () -> {
            if (asked()) startActivity(new Intent(this, WearCard.class));
            else read(true);
        });
        l.setContentDescription(getText(R.string.wear_messages));
        float bottom = WearUi.low(26, 13);
        bar(page, bottom, 18, link.state != null && link.state.screen
                        ? WearUi.round(this, R.drawable.ms_smartphone, 80, R.string.wear_see_screen, () -> WearShot.open(this, chat)) : null,
                WearUi.round(this, R.drawable.ic_stop, 60, WearUi.DARK, 100, WearUi.RED, R.string.wear_stop, this::stop), talks()
                        ? WearUi.round(this, R.drawable.ms_mic_fill, 80, R.string.wear_add, this::talk) : null);
        status();
    }

    /** What the agent does, in the phone's words, and under it how far it is. */
    private void status() {
        if (doing == null) return;
        String s = asked() ? getString(R.string.wear_waits) : drawn.status;
        CharSequence was = doing.getText();
        WearUi.set(doing, s.isEmpty() ? getString(R.string.wear_working) : s);
        far();
        if (was.toString().contentEquals(doing.getText())) return;
        // (a line more takes its room from the face)
        face.getLayoutParams().width = face.getLayoutParams().height = WearUi.px(WearUi.low(118, 88));
        fit(middle, face, WearUi.low(26, 13) + 108);
        face.requestLayout();
    }

    /** The step and the time since the run began. The phone says only what changes: the seconds are counted here. */
    private void far() {
        link.main.removeCallbacks(tick);
        if (more == null) return;
        boolean counts = !asked() && drawn.step > 0 && drawn.since > 0;
        long s = counts ? (SystemClock.elapsedRealtime() - drawn.since) / 1000 : 0;
        WearUi.set(more, asked() ? getString(R.string.wear_tap_answer) : !counts ? drawn.name : getString(R.string.wear_step, drawn.step,
                s < 60 ? getString(R.string.wear_seconds, s) : DateUtils.formatElapsedTime(s)));
        if (counts && shown) link.main.postDelayed(tick, 1000);
    }

    /** The question that waits is this chat's, or that of a helper of it. */
    private boolean asked() {
        WearState s = link.state;
        return s != null && (s.card != null && s.card.chat.equals(chat) || drawn != null && drawn.waiting && (s.card != null || s.phoneCard));
    }

    /** What was said last stays readable while the phone is out of reach. */
    @Override
    boolean alone() {
        return drawn != null && !drawn.running && link.at == WearLink.At.OUT
                && (link.trouble == WearLink.Trouble.FAR || link.trouble == WearLink.Trouble.BLUETOOTH);
    }

    /** Whether the page says that the phone is out of reach, with a way to try again. */
    private boolean out;

    @Override
    void link() {
        super.link();
        if (made() && drawn != null && !working() && out != (link.at == WearLink.At.OUT)) remake();
    }

    private boolean talks() {
        return WearMic.has(this);
    }

    private void read(boolean yes) {
        reading = yes;
        remake();
    }

    private void stop() {
        link.ask(WearLink.json("stop", "chat", chat, "run", drawn.run), (answer, error) -> {
            if (error != null) toast(error);
            else WearBuzz.tick(this);
        });
    }

    private void talk() {
        startActivity(WearTalk.say(this, chat, null).putExtra(WearTalk.BACK, true));
    }

    // ------------------------------------------------------------ to read

    private void messages() {
        out = link.at == WearLink.At.OUT;
        sends = !drawn.running && sending();
        LinearLayout l = list(30, out || talks() ? 130 : 90, 42, 10);
        head(l, drawn.title);
        View first = null, last = null;
        for (WearState.Message m : drawn.messages) {
            TextView t;
            LinearLayout.LayoutParams p = WearUi.wide();
            if ("user".equals(m.kind)) {
                t = WearUi.text(this, m.text, 26, WearUi.TEXT, 400);
                t.setPadding(WearUi.px(22), WearUi.px(14), WearUi.px(22), WearUi.px(14));
                t.setMaxWidth(WearUi.px(300));
                GradientDrawable b = WearUi.shape(WearUi.MINE, 0);
                float r = WearUi.px(30), end = WearUi.px(8);
                boolean rtl = getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                b.setCornerRadii(new float[]{r, r, r, r, rtl ? r : end, rtl ? r : end, rtl ? end : r, rtl ? end : r});
                t.setBackground(b);
                p.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                p.gravity = Gravity.END;
                first = null;
            } else {
                boolean note = "note".equals(m.kind), error = "error".equals(m.kind);
                t = WearUi.text(this, m.text, note ? 24 : error ? 26 : 31, note ? WearUi.MUTED : error ? WearUi.RED : WearUi.TEXT, 400);
                t.setPadding(WearUi.px(6), WearUi.px(6), WearUi.px(6), WearUi.px(4));
                if (!note && first == null) first = t;
            }
            t.setLineSpacing(0, 1.12f);
            l.addView(t, p);
            last = t;
        }
        if (drawn.agent.isEmpty()) { // (the chat is gone, as that message says: nothing can be done with it)
            l.addView(new WearRow(this, getText(R.string.wear_chats)).icon(R.drawable.ms_chat_bubble, WearUi.ORANGE).to(() -> {
                startActivity(new Intent(this, WearChats.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                finish();
            }));
            return;
        }
        if (drawn.running) {
            l.addView(new WearRow(this, getText(R.string.wear_working)).sub(drawn.status, WearUi.ORANGE).tile(WearUi.letters(drawn.agent), drawn.color)
                    .more().to(() -> read(false)));
        } else if (sends) {
            l.addView(new WearRow(this, getText(R.string.wear_sending)).ink(WearUi.MUTED));
        } else if (out) {
            l.addView(new WearRow(this, getText(R.string.wear_not_connected)).ink(WearUi.MUTED));
        } else {
            // (a Yes that is sent as a message doesn't answer the question that waits)
            if (asked()) l.addView(new WearRow(this, getText(R.string.wear_waits)).fill(WearUi.ORANGE, WearUi.DARK).to(() ->
                    startActivity(new Intent(this, WearCard.class))));
            else for (int words : new int[]{R.string.wear_yes, R.string.wear_go_on}) {
                l.addView(new WearRow(this, getText(words)).icon(words == R.string.wear_yes ? R.drawable.ms_check : R.drawable.ms_redo, WearUi.ORANGE)
                        .to(() -> say(words)));
            }
        }
        if (WearType.possible(this)) {
            l.addView(new WearRow(this, getText(R.string.wear_type)).icon(R.drawable.wear_keyboard, WearUi.ORANGE)
                    .to(() -> WearType.open(this, WearTalk.say(this, chat, null).putExtra(WearTalk.BACK, true))));
        }
        if (drawn.team != null) {
            l.addView(new WearRow(this, getText(R.string.wear_team)).icon(R.drawable.ms_forum, WearUi.ORANGE).to(() -> WearList.open(this, WearList.TEAM, chat)));
        }
        if (!getIntent().getBooleanExtra(MEMBER, false)) {
            l.addView(new WearRow(this, getText(R.string.wear_more)).icon(R.drawable.ms_more_vert, WearUi.ORANGE)
                    .to(() -> WearList.open(this, WearList.OPTIONS, chat)));
        }
        if (out) bottomButton(R.drawable.wear_again, R.string.wear_try_again, link::again);
        else if (talks()) talkButton(R.string.wear_talk, this::talk);
        // a new answer starts at its first line, with the question just above it where there's room
        View to = first != null ? first : last;
        if (to != null && !drawn.run.equals(brought) && !drawn.running) {
            brought = drawn.run;
            bring(to);
        }
    }

    /** Its end may have been told to another screen that was in front then. */
    private boolean sending() {
        return sending != null && sending.went == null && sending.error == null;
    }

    private void say(int words) {
        if (sending()) return; // (a second tap)
        sending = new WearLink.Outgoing(WatchWire.number(), getString(words), chat, null);
        reading = false;
        link.send(sending);
        remake();
    }

    @Override
    void sent(WearLink.Outgoing m) {
        super.sent(m);
        if (made()) remake();
    }

    // ------------------------------------------------------------ what comes in

    @Override
    void chat() {
        WearState.Open now = link.open;
        if (now == null || !made()) return;
        boolean ends = drawn != null && drawn.running && !now.running;
        if (ends) reading = false;
        boolean other = drawn == null || drawn.running != now.running || !working() && !same(drawn, now) || (drawn.team == null) != (now.team == null);
        if (other || working() && !head(drawn).equals(head(now))) {
            if (now.running) sending = null;
            if (other && drawn != null) stayOn(READ_MS);
            remake();
        } else {
            drawn = now;
            state();
        }
        if (!ends || !shown) return;
        WearBuzz.tick(this);
        WearSpeak.say(this, now.answer());
    }

    /** What is drawn once while it works: its title, and a part of the ring for each member that works. */
    private static String head(WearState.Open o) {
        StringBuilder s = new StringBuilder(o.title);
        if (o.team != null) for (WearState.Member m : o.team) if (m.running) s.append('\n').append(m.chat).append(m.color);
        return s.toString();
    }

    private static boolean same(WearState.Open a, WearState.Open b) {
        if (a.messages.size() != b.messages.size() || !a.title.equals(b.title)) return false;
        for (int i = 0; i < a.messages.size(); i++) {
            if (!a.messages.get(i).text.equals(b.messages.get(i).text)) return false;
        }
        return true;
    }

    @Override
    void state() {
        if (!made()) return;
        if (working()) status();
        else if (sends && !sending()) remake();
    }

    /** The end of a run counts as seen when its messages are on a display that is on and unlocked. */
    @Override
    void seen() {
        if (drawn == null || drawn.running || drawn.run.isEmpty() || drawn.run.equals(seenRun)) return;
        if (link.at != WearLink.At.ON) return;
        seenRun = drawn.run;
        link.tell(WearLink.json("seen", "chat", chat, "run", drawn.run));
    }

    @Override
    void unseen() {
        link.main.removeCallbacks(tick);
        WearSpeak.stop();
    }
}
