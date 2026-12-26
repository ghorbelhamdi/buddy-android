package app.buddy.assistant;

import android.app.RemoteInput;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Typing: with the watch's own input screen where it has one, and otherwise with whatever keyboard is installed. What is
 * typed goes on to WearTalk, which sends it.
 */
public class WearType extends WearScreen {
    private static final String KEY = "words";
    private boolean own, asked;
    private String typed = "";

    /** Newer watches always have their own input screen; on an old one a keyboard must have been installed. */
    static boolean possible(Context c) {
        if (Build.VERSION.SDK_INT >= 28) return true;
        InputMethodManager m = c.getSystemService(InputMethodManager.class);
        return m != null && !m.getEnabledInputMethodList().isEmpty();
    }

    /** @param talk what WearTalk would be started with, to know where the words go */
    static void open(Context c, Intent talk) {
        Intent i = new Intent(c, WearType.class);
        if (talk.getExtras() != null) i.putExtras(talk.getExtras());
        c.startActivity(i);
    }

    @Override
    boolean alone() {
        return true;
    }

    /** A question that comes meanwhile vibrates: its buttons would lie where the keys were. The next screen shows it. */
    @Override
    void card() {
        WearBuzz.asks(this);
    }

    @Override
    void catchUp() {
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) {
            asked = saved.getBoolean("asked");
            own = saved.getBoolean("own");
            typed = saved.getString("typed", "");
        }
        if (asked) return;
        asked = true;
        // before Android 7 a watch's own input screen has no keyboard, only Google's speech and drawn emoji
        if (Build.VERSION.SDK_INT < 24) {
            own = true;
            return;
        }
        try {
            // (the names Android's own support library gives them: the screen belongs to the watch, not to Android)
            startActivityForResult(new Intent("android.support.wearable.input.action.REMOTE_INPUT").putExtra(
                    "android.support.wearable.input.extra.REMOTE_INPUTS",
                    new RemoteInput[]{new RemoteInput.Builder(KEY).setLabel(getText(R.string.wear_type)).build()}), 1);
        } catch (ActivityNotFoundException | SecurityException e) {
            own = true;
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle to) {
        super.onSaveInstanceState(to);
        to.putBoolean("asked", asked);
        to.putBoolean("own", own);
        to.putString("typed", typed);
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        Bundle b = data == null ? null : RemoteInput.getResultsFromIntent(data);
        CharSequence s = b == null ? null : b.getCharSequence(KEY);
        if (s == null || s.toString().trim().isEmpty()) finish();
        else send(s.toString());
    }

    private void send(String words) {
        words = words.trim();
        if (words.isEmpty() || isFinishing()) return; // (a second tap on Send)
        Intent i = new Intent(this, WearTalk.class);
        if (getIntent().getExtras() != null) i.putExtras(getIntent().getExtras());
        i.removeExtra(WearTalk.ERROR);
        startActivity(i.putExtra(WearTalk.TEXT, words));
        finish();
    }

    /** Everything is in the upper part: the round edge hides a keyboard's own Send and Delete keys. */
    @Override
    void make() {
        if (!own) return;
        LinearLayout l = middle(page, 34, 84, 6);
        TextView where = WearUi.clip(WearUi.line(this, getText(R.string.wear_type), 22, WearUi.TEXT2, 600), 1);
        l.addView(where);
        EditText e = new EditText(this);
        e.setTextColor(WearUi.TEXT);
        e.setTextSize(WearUi.sp(this, 28));
        e.setSingleLine(true);
        e.setGravity(Gravity.CENTER);
        e.setPadding(WearUi.px(18), WearUi.px(12), WearUi.px(18), WearUi.px(12));
        e.setBackground(WearUi.shape(WearUi.CARD, WearUi.px(30)));
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        e.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        e.setText(typed);
        e.setSelection(e.length());
        e.setOnEditorActionListener((v, action, event) -> {
            send(e.getText().toString());
            return true;
        });
        l.addView(e, WearUi.wide());
        LinearLayout row = WearUi.across(this, 0);
        TextView delete = pill("\u232B", WearUi.BUTTON, WearUi.TEXT), send = pill(getText(R.string.wear_send), WearUi.ORANGE, WearUi.DARK);
        delete.setContentDescription(getText(R.string.wear_delete));
        WearUi.tap(delete, () -> {
            int at = e.length();
            // (a sign that takes two characters goes as one)
            if (at > 0) e.getText().delete(e.getText().toString().offsetByCodePoints(at, -1), at);
        });
        delete.setOnLongClickListener(v -> {
            e.setText("");
            return true;
        });
        WearUi.tap(send, () -> send(e.getText().toString()));
        // (as for the round buttons: what is drawn keeps its size and place)
        int more = WearUi.reach(delete, WearUi.px(74)), high = WearUi.px(74) + 2 * more;
        WearUi.reach(send, WearUi.px(74));
        // (on a small watch Send starts a little later, so its touch area doesn't reach over the delete key)
        int over = Math.max(0, 2 * more - WearUi.px(16));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(WearUi.px(170) + 2 * more - over, high);
        p.setMarginStart(WearUi.px(16) - 2 * more + over);
        row.addView(delete, new LinearLayout.LayoutParams(WearUi.px(96) + 2 * more, high));
        row.addView(send, p);
        p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = -more;
        l.addView(row, p);
        e.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int from, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int from, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                typed = s.toString();
            }
        });
        e.requestFocus();
        // (a moment later: a keyboard isn't shown for a window that isn't in front yet)
        e.postDelayed(() -> getSystemService(InputMethodManager.class).showSoftInput(e, 0), 250);
    }

    private TextView pill(CharSequence s, int back, int ink) {
        TextView t = WearUi.clip(WearUi.text(this, s, 27, ink, 600), 1);
        t.setGravity(Gravity.CENTER);
        t.setBackground(WearUi.press(back, WearUi.px(37), 0));
        return t;
    }
}
