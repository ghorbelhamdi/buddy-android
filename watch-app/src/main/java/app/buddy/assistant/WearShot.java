package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

/** What the agent sees: pictures of the screen it works on, one after the other, to look at only. */
public class WearShot extends WearScreen {
    private static final String CHAT = "chat";
    /** From one picture to the next question for one. The phone takes none faster itself. */
    private static final int PAUSE_MS = 1200;
    /** The same when the phone had none: there may be one later, as from another app. */
    private static final int LATER_MS = 3000;
    /** How long the display stays on after the last touch. The pictures go on longer than anybody looks at them. */
    private static final int LOOK_MS = 60_000;

    private String chat;
    /** The chat is in no list, as a team's member's: it is opened to hear how it goes. */
    private boolean apart;
    /** The run the Stop button is for, see run(). */
    private String run;
    private ImageView view;
    private Bitmap last;
    private String error = "";
    /** Why there is no picture at the moment. */
    private String note = "";
    private final Runnable next = this::ask;

    static void open(Context c, String chat) {
        c.startActivity(new Intent(c, WearShot.class).putExtra(CHAT, chat));
    }

    /** Reads a picture, on the connection's own thread. One without an alpha channel takes half the memory. */
    static Bitmap read(byte[] jpeg) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        int by = 1;
        while (o.outWidth / (by * 2) >= WearUi.width || o.outHeight / by > 4 * WearUi.width) by *= 2;
        o.inJustDecodeBounds = false;
        o.inSampleSize = by;
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
    }

    @Override
    protected void onStart() {
        chat = getIntent().getStringExtra(CHAT);
        super.onStart();
    }

    @Override
    void front() {
        apart = listed() == null;
        if (apart && !link.opened(this)) link.open(this, chat);
    }

    @Override
    protected void onStop() {
        super.onStop();
        link.close(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        stayOn(LOOK_MS);
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        stayOn(LOOK_MS);
    }

    private WearState.Chat listed() {
        return link.state == null ? null : link.state.chat(chat);
    }

    private WearState.Open opened() {
        return apart && link.open != null && link.open.id.equals(chat) ? link.open : null;
    }

    /** The run that goes on, "" when none does any more, and null when the phone hasn't said. */
    private String run() {
        WearState.Chat x = listed();
        if (x != null) return x.running ? x.run : "";
        WearState.Open o = opened();
        return o == null ? null : o.running ? o.run : "";
    }

    private int color() {
        return listed() != null ? listed().color : opened() != null ? opened().color : WearUi.ORANGE;
    }

    @Override
    void make() {
        run = run();
        boolean works = run != null && !run.isEmpty();
        view = null;
        if (!error.isEmpty()) {
            WearTrouble.page(this, page, R.drawable.wear_face_sad, error, null,
                    WearUi.round(this, R.drawable.wear_again, 50, WearUi.DARK, 100, WearUi.ORANGE, R.string.wear_try_again, () -> {
                        error = "";
                        remake();
                    }));
            return;
        }
        if (last == null) {
            rim(page).arc(color(), -40, 120).turning(true);
            LinearLayout l = middle(page, 110, 60, 14);
            l.addView(WearUi.icon(this, R.drawable.ms_smartphone, 96, WearUi.MUTED));
            l.addView(WearUi.line(this, note.isEmpty() ? getText(R.string.wear_moment) : note, 30, WearUi.TEXT2, 600));
        } else {
            // as wide as the circle; what is below or above scrolls
            LinearLayout l = list(0, 150, 0, 0);
            view = new ImageView(this);
            view.setAdjustViewBounds(true);
            view.setScaleType(ImageView.ScaleType.FIT_CENTER);
            view.setContentDescription(getText(R.string.wear_see_screen));
            view.setImageBitmap(last);
            l.addView(view, WearUi.wide());
            View cap = new View(this);
            cap.setBackgroundColor(WearUi.BLACK);
            page.addView(cap, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, WearUi.px(138), android.view.Gravity.BOTTOM));
            rim(page).track(false).arc(color(), -40, 120).turning(works);
        }
        bar(page, WearUi.low(26, 13), 18, WearUi.round(this, R.drawable.ms_arrow_back, 80, R.string.wear_back, this::finish),
                works ? WearUi.round(this, R.drawable.ic_stop, 60, WearUi.DARK, 100, WearUi.RED, R.string.wear_stop, this::stop) : null,
                WearMic.has(this) ? WearUi.round(this, R.drawable.ms_mic_fill, 80, R.string.wear_add,
                        () -> startActivity(WearTalk.say(this, chat, null).putExtra(WearTalk.BACK, true))) : null);
    }

    @Override
    void seen() {
        ask();
    }

    @Override
    void unseen() {
        link.main.removeCallbacks(next);
    }

    @Override
    void link() {
        super.link();
        if (link.at == WearLink.At.ON) ask();
    }

    @Override
    void state() {
        if (made() && error.isEmpty() && !TextUtils.equals(run, run())) remake();
    }

    @Override
    void chat() {
        state();
    }

    private void ask() {
        link.main.removeCallbacks(next);
        if (!shown || !error.isEmpty() || link.at != WearLink.At.ON) return;
        if ((last != null || !note.isEmpty()) && "".equals(run())) return; // (it's done: the last picture stays)
        link.shot(chat, (answer, why) -> {
            if (isFinishing()) return;
            if (answer == null) { // (lost on the way: once more, now or when the connection is back)
                link.main.postDelayed(next, PAUSE_MS);
                return;
            }
            if (why != null && answer.optBoolean("again")) {
                boolean same = last == null && note.equals(why);
                last = null;
                note = why;
                if (!same) remake();
                link.main.postDelayed(next, LATER_MS);
                return;
            }
            error = why == null ? "" : why;
            last = null;
            remake();
        });
    }

    @Override
    void picture(Bitmap b) {
        if (b != null) {
            boolean first = last == null || view == null;
            last = b;
            note = "";
            if (first) remake();
            else view.setImageBitmap(b);
        }
        link.main.removeCallbacks(next);
        link.main.postDelayed(next, PAUSE_MS);
    }

    private void stop() {
        link.ask(WearLink.json("stop", "chat", chat, "run", run), (answer, why) -> {
            if (why != null) toast(why);
            else finish();
        });
    }
}
