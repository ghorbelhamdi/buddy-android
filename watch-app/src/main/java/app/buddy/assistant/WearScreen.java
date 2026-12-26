package app.buddy.assistant;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * What all screens of the watch app share. Each is an activity of its own, as a swipe to the right closes one: nothing here
 * takes that swipe or the Back key for itself. A screen makes its views in make(), once its size is known.
 *
 * A locked watch, and one whose display rests, shows only Buddy's face: nothing of the chats, and no phone is asked for any.
 */
abstract class WearScreen extends Activity implements DisplayManager.DisplayListener {
    WearLink link;
    /** Where make() puts its views. */
    FrameLayout page;
    /** The screen can be seen and used: between onResume and onPause, unlocked and lit. */
    boolean shown;
    private WearRound root;
    private FrameLayout cover;
    private ScrollView scroll;
    /** How far the list was scrolled when the display went dark. */
    private int kept;
    /** What a new list shows first, when it isn't its beginning. */
    private View first;
    private boolean made, covered, resumed;
    /** It was made before the phone had said anything, so what depends on that is missing in it. */
    boolean bare;
    private final Runnable dim = this::dim, unlocks = this::unlocks;

    /** Fills page. Called again only if the screen's size changes. */
    abstract void make();

    /** The connection came, went, or is being tried. */
    void link() {
        cover();
    }

    /** The phone sent its state. */
    void state() {
    }

    /** The phone sent the messages of the open chat. */
    void chat() {
    }

    void ended(String chat, String run, String outcome) {
    }

    void heard(int talk, String text, boolean last, String error) {
    }

    void picture(Bitmap b) {
    }

    /** A message went, or didn't. Whoever sent it has its own; words that got lost are brought back here. */
    void sent(WearLink.Outgoing m) {
        if (m.error == null) return;
        // (from Android 10 on, an app that isn't in front can't open a screen, and isn't told so)
        if (link.front) WearTalk.unsent(this, m);
        else link.unsent.add(m);
    }

    /** A new question waits on the phone. */
    void card() {
        WearBuzz.asks(this);
        startActivity(new Intent(this, WearCard.class));
    }

    /** Shows words that didn't go, or a question that no screen has shown yet, now that this one can be seen. */
    void catchUp() {
        if (!shown || isFinishing()) return;
        WearLink.Outgoing m = link.unsent.poll();
        if (m != null) WearTalk.unsent(this, m);
        else if (link.missed && link.at == WearLink.At.ON) startActivity(new Intent(this, WearCard.class));
    }

    /** Whether it makes sense without a connection, so that nothing covers it then. */
    boolean alone() {
        return false;
    }

    // ------------------------------------------------------------ its life

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        link = WearLink.get(this);
        root = new WearRound(this, this::build);
        if (link.demo != null) link.demo.dress(root);
        setContentView(root);
    }

    private void build() {
        root.area.removeAllViews();
        page = new FrameLayout(this);
        root.area.addView(page);
        cover = new FrameLayout(this);
        cover.setBackgroundColor(WearUi.BLACK);
        cover.setClickable(true);
        root.area.addView(cover);
        remake();
    }

    /** Makes the screen anew, where that is simpler than changing it. */
    void remake() {
        if (page == null) return;
        made = false;
        int at = kept > 0 ? kept : scroll == null ? 0 : scroll.getScrollY();
        scroll = null;
        first = null;
        page.removeAllViews();
        if (!shut()) {
            bare = link.state == null;
            make();
            made = true;
            ScrollView now = scroll;
            View to = first;
            if (now != null) {
                now.requestFocus();
                if (to != null || at > 0) now.post(() -> {
                    now.scrollTo(0, to != null ? to.getTop() - WearUi.px(92) : at);
                    if (scroll == now) kept = 0; // (made twice in a row, it is still for the second one)
                });
            }
        }
        cover();
        if (made && shown) seen();
    }

    /** Whether make() has filled the page: before that there is nothing to change. */
    boolean made() {
        return made;
    }

    @Override
    protected void onStart() {
        super.onStart();
        getSystemService(DisplayManager.class).registerDisplayListener(this, null);
        link.hidden(locked(), dark());
        link.shows(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        link.in(this);
        look();
        front();
        // (what came meanwhile went to the screen that was in front)
        if (made) state();
        if (scroll != null) scroll.requestFocus();
    }

    @Override
    protected void onPause() {
        super.onPause();
        link.main.removeCallbacks(unlocks);
        resumed = false;
        shown = false;
    }

    @Override
    protected void onStop() {
        super.onStop();
        getSystemService(DisplayManager.class).unregisterDisplayListener(this);
        link.shows(false);
        unseen();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code == 1 && WearTrouble.allowed(this)) link.again();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        link.gone(this);
        link.main.removeCallbacks(dim);
    }

    /**
     * In front, for the first time or again. What a screen has to look up anew belongs here and not in onStart(): these
     * screens can be swiped away, so what is under one of them stays in sight for Android and is never stopped.
     */
    void front() {
    }

    /** The phone asks its user before it answers what this screen has just asked for. */
    void asking() {
    }

    // ------------------------------------------------------------ what may be seen

    /** Only with a lock set up: without one, a first Moto 360 (Android 6) still says that it's locked, always. */
    private boolean locked() {
        KeyguardManager k = getSystemService(KeyguardManager.class);
        return k != null && k.isDeviceSecure() && k.isDeviceLocked();
    }

    /** The display is off, or on in its resting state, in which newer watches leave the app where it is. */
    private boolean dark() {
        Display d = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        int s = d == null ? Display.STATE_UNKNOWN : d.getState();
        return s == Display.STATE_OFF || s == Display.STATE_DOZE || s == Display.STATE_DOZE_SUSPEND
                || s == Display.STATE_ON_SUSPEND;
    }

    private boolean shut() {
        return locked() || dark();
    }

    @Override
    public void onDisplayChanged(int id) {
        if (id == Display.DEFAULT_DISPLAY) look();
    }

    @Override
    public void onDisplayAdded(int id) {
    }

    @Override
    public void onDisplayRemoved(int id) {
    }

    private void look() {
        boolean before = shown;
        link.hidden(locked(), dark());
        shown = resumed && !shut();
        if (page != null && !made && !shut()) {
            remake();
        } else {
            cover();
            if (shown && !before && made) seen();
        }
        if (before && !shown) unseen();
        if (shown && !before) catchUp();
        // Android brings the app back in front a moment before it says that the watch is unlocked, and tells nobody after
        link.main.removeCallbacks(unlocks);
        if (resumed && !dark() && locked()) link.main.postDelayed(unlocks, 500);
    }

    private void unlocks() {
        if (locked()) link.main.postDelayed(unlocks, 500);
        else look();
    }

    /** The screen is made and can be seen, also again after the watch was locked or dark. */
    void seen() {
    }

    /** It can't be seen any more: another screen is in front for good, or the watch is locked or dark. */
    void unseen() {
    }

    /** Puts Buddy's face, or what is wrong with the connection, over a screen that would show nothing true. */
    private void cover() {
        if (cover == null) return;
        boolean face = shut();
        boolean out = !alone() && (link.at == WearLink.At.OUT || link.at == WearLink.At.NEW);
        covered = face || out;
        cover.removeAllViews();
        if (face) {
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(WearUi.px(130), WearUi.px(130), Gravity.CENTER_HORIZONTAL);
            p.topMargin = WearUi.px(150);
            cover.addView(WearUi.face(this, R.drawable.wear_face, 130), p);
            if (made) {
                if (scroll != null && kept == 0) kept = scroll.getScrollY();
                page.removeAllViews();
                made = false;
                scroll = null;
            }
        } else if (out) {
            WearTrouble.show(this, cover);
        }
        cover.setVisibility(covered ? View.VISIBLE : View.GONE);
        page.setVisibility(covered ? View.INVISIBLE : View.VISIBLE);
        // (a view that was hidden has lost it, and with it the crown)
        if (!covered && scroll != null && !scroll.hasFocus()) scroll.requestFocus();
    }

    /** Keeps the display on for so long. */
    void stayOn(long ms) {
        link.main.removeCallbacks(dim);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        link.main.postDelayed(dim, ms);
    }

    private void dim() {
        // (who listens to an answer doesn't touch the watch, and the voice stops when the display goes dark)
        if (shown && WearSpeak.speaks()) link.main.postDelayed(dim, 3000);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    // ------------------------------------------------------------ the parts of a screen

    /** The ring, behind everything else. */
    WearRim rim(FrameLayout in) {
        WearRim r = new WearRim(this);
        in.addView(r, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return r;
    }

    /** A column in the middle that begins so far down. */
    LinearLayout middle(FrameLayout in, float top, float side, float gap) {
        LinearLayout l = WearUi.column(this, gap);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setPadding(WearUi.px(side), WearUi.px(top), WearUi.px(side), 0);
        in.addView(l, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return l;
    }

    /** How much too high a column is; below is what the buttons at the bottom take. */
    static int over(LinearLayout column, float below) {
        column.measure(View.MeasureSpec.makeMeasureSpec(WearUi.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        return column.getMeasuredHeight() - (WearUi.height - WearUi.px(below));
    }

    /** Takes room from the face when longer texts need it. False: they need all of it, and the face is gone. */
    static boolean fit(LinearLayout column, View face, float below) {
        int over = over(column, below);
        if (over <= 0) return true;
        ViewGroup.LayoutParams p = face.getLayoutParams();
        int size = p.height - over;
        p.width = size;
        p.height = size;
        if (size >= WearUi.px(48)) return true;
        face.setVisibility(View.GONE);
        return false;
    }

    /** Buttons side by side, so far above the end of what can be seen. */
    LinearLayout bar(FrameLayout in, float bottom, float gap, View... buttons) {
        LinearLayout l = WearUi.buttons(this, gap, buttons);
        // (the largest one is where the design has it)
        int more = Integer.MAX_VALUE;
        for (View b : buttons) if (b != null) more = Math.min(more, WearUi.beyond(b));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        // (three of them reach the edge of the circle: where they are further apart than drawn, they go up by as much as keeps
        // the outer ones as far from it)
        int up = l.getChildCount() < 3 ? 0 : Math.round(WearUi.low(0.75f, 0) * WearUi.wider(gap, l.getChildAt(0), l.getChildAt(1)));
        p.bottomMargin = Math.max(0, WearUi.px(bottom) + up - more);
        in.addView(l, p);
        return l;
    }

    /** A list that scrolls. */
    LinearLayout list(float top, float bottom, float side, float gap) {
        LinearLayout l = WearUi.column(this, gap);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setPadding(WearUi.px(side), WearUi.px(top), WearUi.px(side), WearUi.px(bottom));
        scrolls(page, l);
        return l;
    }

    /** Lets a column scroll, also with a crown or a ring, which turn what has the focus. */
    void scrolls(FrameLayout in, LinearLayout column) {
        ScrollView v = new ScrollView(this);
        v.setOverScrollMode(View.OVER_SCROLL_NEVER);
        v.setFocusable(true);
        v.setFocusableInTouchMode(true);
        if (Build.VERSION.SDK_INT >= 26) v.setDefaultFocusHighlightEnabled(false);
        v.addView(column);
        in.addView(v);
        if (in == page) scroll = v;
        else v.post(v::requestFocus); // (what covers the page comes and goes by itself)
    }

    /** The list begins with this one of its views, a little below the top, where the circle is wider. */
    void bring(View v) {
        first = v;
    }

    /** The line at the top of a list that says where one is. */
    TextView head(LinearLayout list, CharSequence text) {
        TextView t = WearUi.clip(WearUi.text(this, text, 26, WearUi.TEXT2, 600), 1);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(WearUi.px(56));
        // (the circle is narrow up there)
        t.setPadding(WearUi.px(60), 0, WearUi.px(60), 0);
        list.addView(t, WearUi.wide());
        return t;
    }

    /** Lets a list end in black under the buttons at the bottom. */
    void fade(float height) {
        View fade = new View(this);
        fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xFF000000, 0xFF000000, 0x00000000}));
        page.addView(fade, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, WearUi.px(height), Gravity.BOTTOM));
    }

    /** The big microphone button at the bottom of a list. */
    void talkButton(int label, Runnable tap) {
        bottomButton(R.drawable.ms_mic_fill, label, tap);
    }

    /** The one button that stays at the bottom while the list scrolls. */
    void bottomButton(int icon, int label, Runnable tap) {
        fade(150);
        View b = WearUi.round(this, icon, 48, WearUi.DARK, 96, WearUi.ORANGE, label, tap);
        b.setOnTouchListener(new Drag());
        bar(page, 14, 0, b);
    }

    /** A swipe that begins on the button at the bottom, where a thumb begins one, scrolls the list behind it. */
    private final class Drag implements View.OnTouchListener {
        private float from;
        private boolean drags;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                from = e.getRawY();
                drags = false;
            } else if (action == MotionEvent.ACTION_MOVE && !drags && scroll != null
                    && Math.abs(e.getRawY() - from) > ViewConfiguration.get(v.getContext()).getScaledTouchSlop()) {
                drags = true;
                pass(v, e, MotionEvent.ACTION_CANCEL, v); // (it's no tap any more)
                pass(v, e, MotionEvent.ACTION_DOWN, scroll);
            }
            if (!drags) return false;
            if (scroll != null) pass(v, e, action, scroll);
            return true;
        }

        private void pass(View v, MotionEvent e, int action, View to) {
            MotionEvent m = MotionEvent.obtain(e);
            m.setAction(action);
            int[] a = new int[2], b = new int[2];
            v.getLocationOnScreen(a);
            to.getLocationOnScreen(b);
            m.offsetLocation(a[0] - b[0], a[1] - b[1]);
            to.onTouchEvent(m);
            m.recycle();
        }
    }

    /** A few words that go away by themselves. */
    void toast(CharSequence s) {
        Toast t = Toast.makeText(this, s, Toast.LENGTH_LONG);
        t.setGravity(Gravity.CENTER, 0, 0);
        t.show();
    }
}
