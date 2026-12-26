package app.buddy.assistant;

import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;

/** The watch app's first screen: Buddy's face, which is the button to talk, and the ways to everything else. */
public class WearHome extends WearScreen {
    private WearRim rim;
    private TextView label;
    private ImageView chats;
    /** What the ring shows now, to leave it alone while that stays the same. */
    private String ring = "";

    @Override
    protected void onCreate(Bundle saved) {
        setTheme(R.style.WearTheme); // (until here it was the one with the icon, which shows while the app starts)
        super.onCreate(saved);
        if (saved == null) assist(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        assist(i);
    }

    /**
     * Opened as the watch's assistant: it listens at once, as the user can see. Any app on the watch can start this, so
     * nothing is read from the intent, and what is heard waits for a tap before it's sent.
     */
    private void assist(Intent i) {
        if (i == null || !Intent.ACTION_ASSIST.equals(i.getAction())) return;
        setIntent(new Intent());
        if (WearSecrets.paired(this)) startActivity(WearTalk.say(this, null, null).putExtra(WearTalk.WAIT, true));
    }

    @Override
    void make() {
        rim = rim(page);
        ring = "";
        TextClock time = new TextClock(this);
        TextView like = WearUi.text(this, "", 27, WearUi.TEXT2, 600);
        time.setTextSize(0, like.getTextSize());
        time.setTypeface(like.getTypeface());
        time.setTextColor(WearUi.TEXT2);
        time.setFormat12Hour("h:mm"); // (the circle is narrow up there)
        time.setGravity(Gravity.CENTER);
        time.setIncludeFontPadding(false);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = WearUi.px(24);
        page.addView(time, p);

        LinearLayout talk = WearUi.column(this, 2);
        talk.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView face = WearUi.face(this, R.drawable.wear_face, WearUi.low(176, 136));
        talk.addView(face);
        label = WearUi.clip(WearUi.line(this, "", 32, WearUi.TEXT, 600), 1);
        label.setPadding(0, WearUi.px(6), 0, WearUi.px(10)); // (sometimes a button of its own)
        talk.addView(label);
        WearUi.tap(talk, this::talk);
        p = new FrameLayout.LayoutParams(WearUi.px(340), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL);
        p.topMargin = WearUi.px(64);
        page.addView(talk, p);

        chats = WearUi.round(this, R.drawable.ms_chat_bubble, 88, R.string.wear_chats, () -> startActivity(new Intent(this, WearChats.class)));
        ImageView controls = WearUi.round(this, R.drawable.ms_tune, 88, R.string.wear_controls, () -> WearList.open(this, WearList.CONTROLS));
        side(chats, Gravity.START);
        side(controls, Gravity.END);
        if (WearType.possible(this)) {
            bar(page, 20, 0, WearUi.round(this, R.drawable.wear_keyboard, 88, R.string.wear_type, () -> WearList.open(this, WearList.QUICK)));
        }
        update();
    }

    private void side(ImageView button, int gravity) {
        int size = button.getLayoutParams().width, more = WearUi.beyond(button);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(size, size, Gravity.BOTTOM | gravity);
        p.setMarginStart(WearUi.px(64) - more);
        p.setMarginEnd(WearUi.px(64) - more);
        p.bottomMargin = WearUi.px(WearUi.low(78, 61)) - more;
        page.addView(button, p);
    }

    private void talk() {
        if (WearMic.has(this) || !WearType.possible(this)) startActivity(WearTalk.say(this, null, null));
        else WearType.open(this, WearTalk.say(this, null, null));
    }

    @Override
    void link() {
        super.link();
        state();
    }

    @Override
    void state() {
        if (made()) update();
    }

    private void update() {
        boolean on = link.at == WearLink.At.ON;
        // (the only way back to a question that was swiped away and belongs to none of the chats)
        boolean asks = on && link.state != null && (link.state.card != null || link.state.phoneCard);
        WearUi.set(label, getText(!on ? R.string.wear_connecting : asks ? R.string.wear_waits
                : WearMic.has(this) ? R.string.wear_tap_talk : R.string.wear_tap_type));
        label.setTextColor(asks ? WearUi.ORANGE : WearUi.TEXT);
        WearUi.tap(label, asks ? () -> startActivity(new Intent(this, WearCard.class)) : null);
        StringBuilder now = new StringBuilder();
        boolean calls = false;
        int n = 0;
        if (link.state != null) for (WearState.Chat x : link.state.chats) {
            calls |= x.waiting || x.unread;
            if (!x.running) continue;
            n++;
            now.append(x.color).append(' ');
        }
        chats.setColorFilter(calls ? WearUi.ORANGE : WearUi.TEXT);
        if (now.toString().equals(ring)) return;
        ring = now.toString();
        rim.clear();
        float step = Math.min(68, 360f / Math.max(1, n)), start = -(n * step - 12) / 2;
        if (link.state != null) for (WearState.Chat x : link.state.chats) {
            if (!x.running) continue;
            rim.arc(x.color, start, step - 12);
            start += step;
        }
        rim.turning(n > 0);
    }
}
