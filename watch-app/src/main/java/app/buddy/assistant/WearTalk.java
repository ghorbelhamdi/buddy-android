package app.buddy.assistant;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Talking to Buddy: it listens until Done, the phone turns the sound into words, the words show, and then they go, by
 * themselves after two seconds or by a tap. Typed words come here too, on their way out.
 */
public class WearTalk extends WearScreen implements WearMic.Ear {
    /** What it is told by the app's own screens; no other app can open this one. */
    static final String CHAT = "chat", FRESH = "fresh", CARD = "card", FIND = "find", WORDS = "words", HEAD = "head", TEXT = "text",
            ERROR = "error", WAIT = "wait", BACK = "back", AGENT = "agent", NUMBER = "number";
    private static final int COUNT_MS = 2000, WORDS_MS = 60_000;
    /** How long the display stays on for the words, or for what went wrong. */
    private static final int SHOW_MS = 30_000;

    private enum Stage { START, LISTEN, THINK, HEARD, SENDING, NO }

    private Stage stage = Stage.START;
    private String text = "", note = "";
    /** The number these words go under, also when they are sent again (WearLink.Outgoing). */
    private String n = WatchWire.number();
    /** The words were typed, or their time to go by themselves is over: only a tap sends them. */
    private boolean waits, noMic, confirm;
    /** The user tried again: the phone is asked anew whether it can hear, as they may have changed that there. */
    private boolean retried;
    private WearMic mic;
    private int talk;
    private TextView title;
    private final Runnable send = this::send, giveUp = () -> no(getString(R.string.wear_no_answer));

    /** Words for this chat, or for a new one when it's null, which fresh describes. */
    static Intent say(Context c, String chat, JSONObject fresh) {
        Intent i = new Intent(c, WearTalk.class).putExtra(CHAT, chat);
        return fresh == null ? i : i.putExtra(FRESH, fresh.toString());
    }

    /** A message that didn't go: its words, to be sent with a tap. */
    static void unsent(Context c, WearLink.Outgoing m) {
        c.startActivity(say(c, m.chat, m.fresh).putExtra(TEXT, m.text).putExtra(NUMBER, m.n).putExtra(ERROR, m.error));
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        waits = getIntent().getBooleanExtra(WAIT, false);
        // (when Android makes the screen anew, the words are the ones it showed last)
        Bundle from = saved != null && saved.containsKey(TEXT) ? saved : getIntent().getExtras();
        String typed = from == null ? null : from.getString(TEXT);
        if (typed == null) {
            if (saved != null) finish(); // (whoever wanted to talk back then taps again)
            return;
        }
        text = typed;
        n = from.getString(NUMBER, n);
        note = from.getString(ERROR, "");
        stage = Stage.HEARD;
        waits = true;
        // only words that were typed this very moment go by themselves
        if (saved == null && note.isEmpty()) send();
    }

    @Override
    protected void onSaveInstanceState(Bundle to) {
        super.onSaveInstanceState(to);
        if (stage != Stage.HEARD && stage != Stage.SENDING) return;
        to.putString(TEXT, text);
        to.putString(NUMBER, n);
        to.putString(ERROR, stage == Stage.SENDING ? getString(R.string.wear_not_sent) : note);
    }

    @Override
    boolean alone() {
        return stage == Stage.HEARD || stage == Stage.SENDING || stage == Stage.NO;
    }

    private void to(Stage s) {
        stage = s;
        remake();
    }

    // ------------------------------------------------------------ listening

    @Override
    void link() {
        super.link();
        if (stage == Stage.START) begin();
        else if ((stage == Stage.LISTEN || stage == Stage.THINK) && link.at != WearLink.At.ON) {
            // what was said until now is lost with the connection: the phone had it only in part
            drop();
            no(getString(R.string.wear_not_connected));
        }
    }

    @Override
    void state() {
        if (stage == Stage.START) begin();
    }

    @Override
    void seen() {
        if (stage == Stage.START) begin();
        // (the microphone was allowed in the watch's settings meanwhile)
        else if (stage == Stage.NO && noMic && allowed()) again();
    }

    private boolean allowed() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == 0;
    }

    private void begin() {
        if (!shown || mic != null || link.at != WearLink.At.ON || link.state == null) return;
        if (!link.state.talk && !retried) {
            no(link.state.talkWhy.isEmpty() ? getString(R.string.wear_no_words) : link.state.talkWhy);
        } else if (!WearMic.has(this)) {
            no(getString(R.string.wear_no_mic));
        } else if (!allowed()) {
            if (!noMic) requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 2);
            noMic = true;
        } else {
            noMic = false;
            stayOn(WatchWire.TALK_MAX_BYTES / (WatchWire.AUDIO_HZ * 2) * 1000L + WORDS_MS);
            WearSpeak.stop();
            talk = link.talk();
            mic = new WearMic(link, this);
            mic.start();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != 2) return;
        if (allowed()) begin();
        else no(getString(R.string.wear_mic_no));
    }

    @Override
    public void open() {
        WearBuzz.tick(this);
        to(Stage.LISTEN);
    }

    private void done() {
        if (mic != null) mic.done();
        to(Stage.THINK);
    }

    @Override
    public void over(WearMic.End why, int bytes) {
        mic = null;
        if (why == WearMic.End.SILENT || why == WearMic.End.FAILED) {
            link.tell(WearLink.json("talkCancel", "t", talk));
            no(getString(why == WearMic.End.SILENT ? R.string.wear_mic_silent : R.string.wear_mic_failed));
            return;
        }
        if (why == WearMic.End.FULL) waits = true; // (its time was up: the user hasn't said that this was all)
        link.tell(WearLink.json("talkEnd", "t", talk, "bytes", bytes));
        if (stage != Stage.THINK) to(Stage.THINK);
        link.main.removeCallbacks(giveUp);
        link.main.postDelayed(giveUp, WORDS_MS);
    }

    @Override
    void heard(int t, String words, boolean last, String error) {
        if (t != talk || stage != Stage.LISTEN && stage != Stage.THINK && stage != Stage.START) return;
        if (!error.isEmpty()) {
            drop();
            if (!last || words.trim().isEmpty() || getIntent().getBooleanExtra(FIND, false)) {
                no(error);
            } else { // (it ended before the user did: what was heard until then waits for a tap)
                text = words.trim();
                back(error);
            }
        } else if (!last) {
            if (words.isEmpty() || title == null || stage != Stage.LISTEN) return;
            // (the last words are the ones that count)
            WearUi.set(title, TextUtils.ellipsize(words, title.getPaint(), title.getWidth(), TextUtils.TruncateAt.START));
        } else {
            drop();
            words = words.trim();
            if (words.isEmpty()) no(getString(R.string.wear_nothing_heard));
            else have(words);
        }
    }

    private void have(String words) {
        if (getIntent().getBooleanExtra(FIND, false)) {
            setResult(Activity.RESULT_OK, new Intent().putExtra(WORDS, words));
            finish();
            return;
        }
        text = words;
        note = "";
        // (nobody saw them, or they came before Done: they wait)
        if (!shown || stage != Stage.THINK || !WearSecrets.on(this, WearSecrets.AUTO)) waits = true;
        to(Stage.HEARD);
        stayOn(SHOW_MS);
        if (!waits) link.main.postDelayed(send, COUNT_MS);
    }

    /** Ends the microphone and the wait for words. */
    private void drop() {
        link.main.removeCallbacks(giveUp);
        if (mic != null) {
            mic.cancel();
            mic = null;
        }
    }

    private void no(String why) {
        drop();
        note = why;
        stayOn(SHOW_MS);
        to(Stage.NO);
        catchUp();
    }

    private void again() {
        link.main.removeCallbacks(send);
        drop();
        text = "";
        n = WatchWire.number();
        note = "";
        noMic = false;
        retried = true;
        waits = getIntent().getBooleanExtra(WAIT, false);
        to(Stage.START);
        begin();
    }

    /** Another app's screen may cover this one without stopping it, and that is told by this alone. */
    @Override
    protected void onPause() {
        super.onPause();
        if (mic != null || stage == Stage.LISTEN || stage == Stage.HEARD) unseen(); // (mic: also while it gets ready)
    }

    @Override
    void unseen() {
        link.main.removeCallbacks(send);
        if (stage == Stage.HEARD && !waits) {
            waits = true;
            if (made()) remake(); // (without the ring that runs out)
        }
        // (Android's own question for the microphone is in front)
        if (stage != Stage.LISTEN && (stage != Stage.START || noMic)) return;
        // it never listens where nobody sees that it does, nor later because of an old tap
        if (mic != null) link.tell(WearLink.json("talkCancel", "t", talk));
        drop();
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (mic != null || stage == Stage.THINK) link.tell(WearLink.json("talkCancel", "t", talk));
        drop();
        link.main.removeCallbacks(send);
    }

    /** A question that comes meanwhile vibrates, and shows once this is over: here, or on the next screen. */
    @Override
    void card() {
        if (stage == Stage.NO) super.card();
        else WearBuzz.asks(this);
    }

    @Override
    void catchUp() {
        if (stage == Stage.NO) super.catchUp();
    }

    // ------------------------------------------------------------ sending

    private void send() {
        link.main.removeCallbacks(send);
        if (stage != Stage.HEARD) return;
        note = "";
        String card = getIntent().getStringExtra(CARD);
        if (card != null) {
            to(Stage.SENDING);
            if (link.at == WearLink.At.OUT) link.again(); // (so that a later tap finds the phone)
            link.ask(WearLink.json("card", "card", card, "words", text), (answer, error) -> {
                if (isFinishing()) return;
                if (error != null) {
                    back(error);
                    return;
                }
                link.answered = true;
                finish();
            });
            return;
        }
        int head = getIntent().getIntExtra(HEAD, 0);
        // some buttons start a task that words alone wouldn't: "New routine" says so to the agent
        String full = head == R.string.wear_new_routine ? getString(R.string.wear_routine_ask, text)
                : head == R.string.wear_make_team ? getString(R.string.wear_team_ask, text) : text;
        WearLink.Outgoing m;
        try {
            String fresh = getIntent().getStringExtra(FRESH);
            m = new WearLink.Outgoing(n, full, getIntent().getStringExtra(CHAT), fresh == null ? null : new JSONObject(fresh));
        } catch (JSONException e) {
            throw new IllegalStateException(e); // (the app wrote it itself)
        }
        confirm = false;
        to(Stage.SENDING);
        link.send(m);
    }

    @Override
    void sent(WearLink.Outgoing m) {
        if (stage != Stage.SENDING) {
            super.sent(m);
        } else if (m.error != null) {
            n = m.n;
            back(m.error);
        } else {
            WearBuzz.tick(this);
            if (!getIntent().getBooleanExtra(BACK, false) && m.went != null) WearChat.open(this, m.went);
            finish();
        }
    }

    /** A new chat that may do more than others needs a yes on the phone. */
    @Override
    void asking() {
        if (stage != Stage.SENDING) return;
        confirm = true;
        remake();
        stayOn(60_000);
    }

    /** It didn't go: the words stay, with what the phone said. */
    private void back(String error) {
        note = error;
        waits = true;
        to(Stage.HEARD);
        stayOn(SHOW_MS);
    }

    // ------------------------------------------------------------ what it looks like

    @Override
    void make() {
        title = null;
        float bottom = WearUi.low(26, 13);
        View cancel = WearUi.round(this, R.drawable.ms_close, 42, WearUi.TEXT, 84, WearUi.BUTTON, R.string.wear_cancel, this::finish);
        if (stage == Stage.START || stage == Stage.THINK) {
            rim(page).arc(WearUi.ORANGE, -60, 120).turning(true);
            LinearLayout l = middle(page, 58, 60, 10);
            l.addView(WearUi.face(this, stage == Stage.START ? R.drawable.wear_face : R.drawable.wear_face_work, 128));
            boolean on = link.at == WearLink.At.ON;
            l.addView(WearUi.line(this, getText(stage == Stage.THINK ? R.string.wear_moment : on ? R.string.wear_starting : R.string.wear_connecting),
                    36, WearUi.TEXT, 600));
            bar(page, bottom, 28, cancel);
        } else if (stage == Stage.LISTEN) {
            WearRim r = rim(page).arc(WearUi.ORANGE, 0, 360);
            LinearLayout l = middle(page, 58, 50, 10);
            l.addView(WearUi.face(this, R.drawable.wear_face_listen, WearUi.low(128, 104)));
            title = WearUi.line(this, getText(R.string.wear_listening), 36, WearUi.TEXT, 600);
            title.setMaxLines(1);
            l.addView(title);
            l.addView(new Bars(this, r), new LinearLayout.LayoutParams(WearUi.px(172), WearUi.px(60)));
            bar(page, bottom, 28, cancel,
                    WearUi.round(this, R.drawable.ms_check, 52, WearUi.DARK, 100, WearUi.ORANGE, R.string.wear_done, this::done));
        } else if (stage == Stage.NO) {
            boolean type = WearType.possible(this) && !getIntent().getBooleanExtra(FIND, false);
            boolean asked = noMic && !allowed();
            WearTrouble.page(this, page, R.drawable.wear_face_sad, note, null,
                    type ? WearUi.round(this, R.drawable.wear_keyboard, 84, R.string.wear_type, () -> {
                        WearType.open(this, new Intent(getIntent()));
                        finish();
                    }) : cancel,
                    WearUi.round(this, asked ? R.drawable.ms_tune : R.drawable.wear_again, 50, WearUi.DARK, 100, WearUi.ORANGE,
                            asked ? R.string.wear_allow : R.string.wear_try_again, () -> {
                                // (after two refusals Android doesn't ask any more, and then only its settings help)
                                if (!asked || shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) again();
                                else WearTrouble.settings(this);
                            }));
        } else {
            words(bottom);
        }
    }

    private void words(float bottom) {
        boolean goes = stage == Stage.HEARD && !waits;
        String chat = getIntent().getStringExtra(CHAT), with = getIntent().getStringExtra(AGENT);
        int head = getIntent().getIntExtra(HEAD, 0);
        WearState.Chat x = chat == null || link.state == null ? null : link.state.chat(chat);
        CharSequence where = stage == Stage.SENDING ? getText(confirm ? R.string.wear_confirm : R.string.wear_sending) : !note.isEmpty() ? note
                : head != 0 ? getText(head) : getIntent().hasExtra(CARD) ? getText(R.string.wear_answer)
                : x != null ? x.title : chat != null ? "" : with == null ? getText(R.string.wear_new_chat) : getString(R.string.wear_new_with, with);
        LinearLayout l = list(74, 150, 54, 14);
        l.addView(WearUi.clip(WearUi.line(this, where, 24, note.isEmpty() ? x != null ? x.color : WearUi.ORANGE : WearUi.RED, 600), 3));
        // long words get smaller, so that more of them can be seen before they go
        l.addView(WearUi.line(this, text, text.length() > 90 ? 27 : 34, WearUi.TEXT, 600));
        fade(170);
        WearRim r = rim(page);
        if (stage == Stage.SENDING) {
            r.arc(WearUi.ORANGE, -60, 120).turning(true);
            return;
        }
        if (goes) r.clock(WearUi.ORANGE, COUNT_MS, COUNT_MS);
        bar(page, bottom, 28, WearMic.has(this) && !getIntent().hasExtra(TEXT)
                        ? WearUi.round(this, R.drawable.wear_again, 42, WearUi.TEXT, 84, WearUi.BUTTON, R.string.wear_say_again, this::again)
                        : WearUi.round(this, R.drawable.ms_close, 42, WearUi.TEXT, 84, WearUi.BUTTON, R.string.wear_cancel, this::finish),
                WearUi.round(this, R.drawable.ms_arrow_upward, 52, WearUi.DARK, 100, WearUi.ORANGE, R.string.wear_send, this::send));
    }

    /** Ten bars that show that the microphone hears something. */
    private final class Bars extends View implements Runnable {
        private final float[] high = {18, 34, 52, 28, 60, 40, 54, 24, 38, 16};
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final WearRim rim;
        private float now;

        Bars(Context c, WearRim rim) {
            super(c);
            this.rim = rim;
            paint.setColor(WearUi.ORANGE);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            post(this);
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            removeCallbacks(this);
        }

        @Override
        public void run() {
            WearMic m = mic;
            float level = m == null ? 0 : m.level;
            now = Math.max(level, now * 0.7f); // (up at once, down slowly)
            rim.loud(now);
            invalidate();
            if (shown) postDelayed(this, 80);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float unit = getWidth() / 172f, r = 5 * unit, middle = getHeight() / 2f;
            for (int i = 0; i < high.length; i++) {
                // each bar moves a little differently, by itself and not by chance
                float part = 0.25f + 0.75f * now * (0.7f + 0.3f * (float) Math.sin(i * 1.7f + now * 9));
                float h = Math.max(10, high[i] * part) * unit / 2, x = i * 18 * unit;
                canvas.drawRoundRect(x, middle - h, x + 10 * unit, middle + h, r, r, paint);
            }
        }
    }
}
