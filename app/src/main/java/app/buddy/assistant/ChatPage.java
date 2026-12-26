package app.buddy.assistant;

import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/**
 * The chat's page, top to bottom. Only the messages take what is left; when even without them the rest is higher than
 * the page, CardRoom says what gives way, from the real heights. What goes has no height for now, so it isn't drawn and
 * can't be tapped, and it is back as soon as there is room (Stop too: only the open keyboard takes the line away).
 */
final class ChatPage extends LinearLayout {
    /** A card's text: it scrolls when it is higher than the third of the screen, or than what the page has for it. */
    static final class CardText extends ScrollView {
        private int room = CardRoom.ANY;

        CardText(Context c) {
            super(c);
        }

        @Override
        protected void onMeasure(int w, int h) {
            int most = room == CardRoom.ANY ? CardRoom.ANY >> 2 : room;
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST));
        }
    }

    /** The parts that can give way, set by the chat: its pills, the line over the message box, and the box with the card. */
    View pills, line;
    ScrollView card;
    /** The text of the card that is there now, or null. */
    CardText text;
    private CardRoom room;

    ChatPage(Context c) {
        super(c);
        setOrientation(VERTICAL);
    }

    @Override
    protected void onMeasure(int w, int h) {
        room = null;
        int most = (int) (getResources().getDisplayMetrics().heightPixels * 0.3f);
        textRoom(most);
        super.onMeasure(w, h);
        if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) return;
        int over = needed() - MeasureSpec.getSize(h);
        if (over <= 0) return;
        android.view.WindowInsets in = getRootWindowInsets();
        boolean typing = in != null && in.isVisible(android.view.WindowInsets.Type.ime());
        int cardHigh = high(card);
        room = new CardRoom(over, text == null ? 0 : text.getMeasuredHeight(), Ui.dp(getContext(), 72), high(pills),
                typing && cardHigh > 0 ? high(line) : 0, cardHigh);
        // (a card that scrolls as a whole has all of its text in it)
        textRoom(room.card != CardRoom.ANY ? CardRoom.ANY : Math.min(most, room.text));
        super.onMeasure(w, h);
    }

    @Override
    protected void measureChildWithMargins(View v, int w, int usedW, int h, int usedH) {
        boolean gone = room != null && (v == pills && room.noPills || v == line && room.noLine);
        if (!gone && (room == null || v != card || room.card == CardRoom.ANY)) {
            super.measureChildWithMargins(v, w, usedW, h, usedH);
            return;
        }
        MarginLayoutParams p = (MarginLayoutParams) v.getLayoutParams();
        int side = getPaddingLeft() + getPaddingRight() + p.leftMargin + p.rightMargin + usedW;
        v.measure(getChildMeasureSpec(w, side, p.width),
                MeasureSpec.makeMeasureSpec(gone ? 0 : room.card, MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        // (cut by hand: a held mic, which grows out of its row, turns the page's own cutting off, see ManualMic)
        cut(pills, room != null && room.noPills);
        cut(line, room != null && room.noLine);
        cut(card, room != null && room.card != CardRoom.ANY);
    }

    private static void cut(View v, boolean on) {
        if (v != null) v.setClipBounds(on ? new Rect(0, 0, v.getWidth(), v.getHeight()) : null);
    }

    private void textRoom(int px) {
        if (text == null || text.room == px) return;
        text.room = px;
        for (View v = text; v != this; ) { // (measured again though nothing else about it changed)
            v.forceLayout();
            ViewParent up = v.getParent();
            if (!(up instanceof ViewGroup)) return;
            v = (View) up;
        }
    }

    /** The height of everything but the messages. */
    private int needed() {
        int sum = getPaddingTop() + getPaddingBottom();
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            LayoutParams p = (LayoutParams) v.getLayoutParams();
            sum += p.topMargin + p.bottomMargin + (p.weight > 0 ? 0 : v.getMeasuredHeight());
        }
        return sum;
    }

    private static int high(View v) {
        return v == null || v.getVisibility() == GONE ? 0 : v.getMeasuredHeight();
    }
}
