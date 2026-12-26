package app.buddy.assistant;

import android.content.Intent;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The question that waits on the phone: a yes or a no, a choice, or the word that only the phone can answer it. What the
 * user tapped shows as done only when the phone says so, as the question may have been answered or have gone meanwhile.
 */
public class WearCard extends WearScreen {
    private static final int RESULT_MS = 900;
    /** A tap this soon after a question came up was on its way to something else. */
    private static final int NOTICE_MS = 1000;

    /** The one on the screen. */
    private WearState.Card card;
    private boolean asking;
    /** The question that can be seen and since when, and the one that was answered here last. */
    private String seen = "", mine = "";
    private long since;
    /** What came of the last answer, shown for a moment. */
    private int result;
    private final Runnable next = () -> {
        result = 0;
        if (gone()) finish();
        else remake();
    };

    private boolean gone() {
        return link.state == null || link.state.card == null && !link.state.phoneCard;
    }

    /** The question isn't there any more, and unless it was answered here, nobody would know why it goes. */
    private void leave() {
        if (isFinishing()) return;
        if (card != null && !card.id.equals(mine)) toast(getText(R.string.wear_card_gone));
        finish();
    }

    private boolean early() {
        return SystemClock.elapsedRealtime() - since < NOTICE_MS;
    }

    @Override
    protected void onResume() {
        boolean told = link.answered; // (in own words, on the screen that was over this one)
        link.answered = false;
        if (told && card != null) mine = card.id;
        if (told) result = R.string.wear_answered;
        super.onResume();
        if (told) answered();
    }

    private void answered() {
        WearBuzz.tick(this);
        remake();
        link.main.postDelayed(next, RESULT_MS);
    }

    @Override
    void card() {
        WearBuzz.asks(this);
        if (made() && result == 0) remake();
    }

    /** (it is the screen that shows them) */
    @Override
    void catchUp() {
    }

    @Override
    void state() {
        if (result != 0 || !made() || link.state == null || isFinishing()) return;
        WearState.Card now = link.state.card;
        if (gone() && !asking) {
            leave();
        } else if (now == null ? card != null && !asking : card == null || !now.id.equals(card.id) || !now.approve.equals(card.approve)
                || (now.ends == 0) != (card.ends == 0)) {
            asking = false;
            remake();
        }
    }

    @Override
    void seen() {
        if (result == 0 && link.at == WearLink.At.ON && gone()) leave();
        String now = result != 0 || asking || card == null ? "" : card.id;
        if (!now.equals(seen)) since = SystemClock.elapsedRealtime();
        seen = now;
        // reading takes longer than a watch keeps its display on by itself
        stayOn(30_000);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        link.main.removeCallbacks(next);
    }

    // ------------------------------------------------------------ answering

    private void answer(int done, Object... what) {
        if (asking || card == null || early() || isFinishing()) return;
        String id = card.id; // (remake takes the phone's card of now)
        mine = id;
        asking = true;
        remake();
        Object[] all = new Object[what.length + 2];
        all[0] = "card";
        all[1] = id;
        System.arraycopy(what, 0, all, 2, what.length);
        link.ask(WearLink.json("card", all), (answer, error) -> {
            asking = false;
            if (isFinishing()) return;
            if (error != null) {
                mine = "";
                toast(error);
                if (gone()) finish();
                else remake();
                return;
            }
            result = done;
            answered();
        });
    }

    /** Stops the time in which the question would answer itself. */
    private void hold() {
        if (card == null || card.ends == 0) return;
        link.ask(WearLink.json("card", "card", card.id, "hold", true), (answer, error) -> {
            if (error != null) toast(error);
        });
    }

    // ------------------------------------------------------------ what it looks like

    @Override
    void make() {
        card = link.state == null ? null : link.state.card;
        if (result == 0 && !asking) link.missed = false;
        if (result != 0) {
            result();
        } else if (asking) {
            rim(page).arc(WearUi.ORANGE, -60, 120).turning(true);
            LinearLayout l = middle(page, 110, 60, 14);
            l.addView(WearUi.face(this, R.drawable.wear_face_work, 128));
            l.addView(WearUi.line(this, getText(R.string.wear_moment), 34, WearUi.TEXT, 600));
        } else if (card == null) {
            if (!gone()) phone();
        } else if (card.options != null) {
            choose();
        } else {
            approve();
        }
    }

    private void result() {
        boolean no = result == R.string.wear_denied;
        rim(page).arc(no ? WearUi.RED : WearUi.OK, 0, 360);
        LinearLayout l = middle(page, 130, 60, 14);
        l.addView(WearUi.icon(this, no ? R.drawable.ms_close : R.drawable.ms_check, 110, no ? WearUi.RED : WearUi.OK));
        l.addView(WearUi.line(this, getText(result), 34, WearUi.TEXT, 700));
    }

    /** Only the phone may answer this one, and the watch isn't told more. */
    private void phone() {
        rim(page).arc(WearUi.ORANGE, 0, 360);
        LinearLayout l = middle(page, 74, 40, 16);
        View icon = WearUi.icon(this, R.drawable.ms_smartphone, 96, WearUi.ORANGE);
        l.addView(icon);
        l.addView(WearUi.line(this, getText(R.string.wear_on_phone), 34, WearUi.TEXT, 700));
        l.addView(WearUi.line(this, getText(R.string.wear_on_phone_sub), 26, WearUi.TEXT2, 400));
        float bottom = WearUi.low(26, 13);
        bar(page, bottom, 28, WearUi.round(this, R.drawable.ms_close, 42, WearUi.TEXT, 84, WearUi.BUTTON, R.string.wear_not_now, this::finish));
        fit(l, icon, bottom + 92);
    }

    /** Who asks: the chat's agent in its colour, or for a team's member and another session the name the phone gives. */
    private TextView who() {
        WearState.Chat x = link.state.chat(card.chat);
        return WearUi.clip(WearUi.line(this, x == null ? card.title : getString(R.string.wear_asks, x.name), 25, x == null ? WearUi.ORANGE : x.color, 600), 2);
    }

    private void choose() {
        LinearLayout l = list(56, 90, 42, 10);
        if (!card.id.equals(seen)) bring(l); // (another one: from its beginning)
        l.addView(who());
        TextView q = WearUi.line(this, card.text, card.text.length() > 80 ? 28 : 33, WearUi.TEXT, card.text.length() > 80 ? 500 : 700);
        q.setPadding(WearUi.px(14), 0, WearUi.px(14), WearUi.px(8));
        l.addView(q);
        if (!card.open) { // (a step on the phone comes first)
            l.addView(WearUi.line(this, getText(R.string.wear_on_phone), 27, WearUi.ORANGE, 600));
            return;
        }
        for (String option : card.options) {
            l.addView(new WearRow(this, option).twoLines().to(() -> answer(R.string.wear_answered, "option", option)));
        }
        Intent own = WearTalk.say(this, card.chat, null).putExtra(WearTalk.CARD, card.id);
        if (WearMic.has(this) && link.state.talk) {
            l.addView(new WearRow(this, getText(R.string.wear_say_else)).icon(R.drawable.ms_mic_fill, WearUi.ORANGE).to(() -> {
                if (!early()) startActivity(own);
            }));
        }
        if (WearType.possible(this)) {
            l.addView(new WearRow(this, getText(R.string.wear_type)).icon(R.drawable.wear_keyboard, WearUi.ORANGE).to(() -> {
                if (!early()) WearType.open(this, own);
            }));
        }
    }

    /**
     * A yes or a no. Nothing can be approved that wasn't there to be read: when the text is longer than the screen, the
     * buttons come after its end.
     */
    private void approve() {
        LinearLayout l = list(card.ends > 0 ? WearUi.low(58, 46) : 58, 0, 58, 12);
        if (!card.id.equals(seen)) bring(l);
        l.addView(who());
        // the first line is the question, and what follows is what it's about
        String text = card.text.trim();
        int cut = text.indexOf('\n');
        String ask = cut < 0 ? text : text.substring(0, cut).trim(), rest = cut < 0 ? "" : text.substring(cut).trim();
        l.addView(WearUi.line(this, ask, ask.length() > 70 ? 27 : 33, WearUi.TEXT, ask.length() > 70 ? 500 : 700));
        if (!rest.isEmpty()) {
            TextView box = WearUi.line(this, rest, 27, WearUi.TEXT, 400);
            box.setPadding(WearUi.px(24), WearUi.px(15), WearUi.px(24), WearUi.px(15));
            box.setBackground(WearUi.shape(WearUi.CARD, WearUi.px(30)));
            l.addView(box);
        }
        boolean yes = !"phone".equals(card.approve), locked = WearState.Card.UNLOCK.equals(card.approve);
        if (!yes || locked) l.addView(WearUi.line(this, getText(yes ? R.string.wear_unlock : R.string.wear_approve_phone), 24, WearUi.ORANGE, 600));
        if (card.ends > 0) {
            TextView t = WearUi.line(this, getText(R.string.wear_by_itself), 24, WearUi.ORANGE, 600);
            t.setGravity(Gravity.CENTER);
            t.setPadding(WearUi.px(8), WearUi.px(8), WearUi.px(8), WearUi.px(8));
            t.setBackground(WearUi.press(WearUi.CARD, WearUi.px(30), 0));
            t.setMinHeight(WearUi.touch(this));
            WearUi.tap(t, this::hold);
            l.addView(t);
        }
        View deny = WearUi.round(this, R.drawable.ms_close, 50, WearUi.RED, 100, WearUi.BUTTON, R.string.wear_deny,
                () -> answer(R.string.wear_denied, "approve", false));
        View ok = !yes ? null : WearUi.round(this, R.drawable.ms_check, 58, WearUi.DARK, 100, locked ? 0xFF3E6B54 : WearUi.OK, R.string.wear_approve,
                () -> answer(R.string.wear_approved, "approve", true));
        float bottom = WearUi.low(26, 13);
        l.measure(View.MeasureSpec.makeMeasureSpec(WearUi.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        if (l.getMeasuredHeight() <= WearUi.height - WearUi.px(bottom + 104)) {
            bar(page, bottom, 34, deny, ok);
        } else {
            LinearLayout row = WearUi.buttons(this, 34, deny, ok);
            row.setPadding(0, WearUi.px(16), 0, WearUi.px(bottom + 30));
            l.addView(row, WearUi.wide());
        }
        WearRim r = rim(page);
        // (behind the text: a list that is longer than the screen has its scroll bar on the ring)
        page.removeView(r);
        page.addView(r, 0);
        if (card.ends > 0) r.clock(WearUi.ORANGE, card.ends - SystemClock.elapsedRealtime(), card.lasts);
        else r.arc(WearUi.ORANGE, 0, 360);
    }
}
