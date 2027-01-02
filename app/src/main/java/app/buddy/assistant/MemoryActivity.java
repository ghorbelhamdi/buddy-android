package app.buddy.assistant;

import android.app.Dialog;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import static app.buddy.assistant.Ui.*;

/**
 * Settings → Memory: what Buddy may remember between chats besides the Memory skill's notes. The user's Hindsight server
 * (see Hindsight) and Dream (see Dream), each off until it is turned on here.
 */
public class MemoryActivity extends Screen {
    private LinearLayout body;

    /** What its row in the settings says: which of the two are on. */
    static String state(android.content.Context c) {
        boolean server = Hindsight.on(c), dream = Dream.on(c);
        if (server && dream) return c.getString(R.string.hindsight_title) + ", " + c.getString(R.string.dream_title);
        return c.getString(server ? R.string.hindsight_title : dream ? R.string.dream_title : Dream.CAN ? R.string.memory_row : R.string.hindsight_info);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(R.string.memory_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 20), dp(this, 4), dp(this, 20), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame)); // only the user says where their chats' words go
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        if (isFinishing() || isDestroyed()) return;
        body.removeAllViews();
        if (Dream.CAN) body.addView(text(this, getString(R.string.memory_intro), 13, MUTED), full());
        hindsight();
        if (Dream.CAN) dream();
    }

    // ------------------------------------------------------------------ Hindsight

    private void hindsight() {
        LinearLayout g = card();
        boolean on = Hindsight.on(this);
        g.addView(switchRow(this, getString(R.string.hindsight_title), getString(R.string.hindsight_info), on, v -> {
            if (v && Hindsight.url(this).isEmpty()) {
                render(); // (on once there is a server that answers)
                serverSheet();
                return;
            }
            Hindsight.setOn(this, v);
            render();
        }), full());
        if (!Hindsight.url(this).isEmpty()) g.addView(linkRow(this, getString(R.string.hindsight_server),
                Hindsight.url(this) + " · " + Hindsight.bank(this), null, v -> serverSheet()), full());
        if (on) {
            g.addView(switchRow(this, getString(R.string.hindsight_live), getString(R.string.hindsight_live_info), Hindsight.live(this), v -> {
                Hindsight.setLive(this, v);
                render();
            }), full());
            note(g, getString(R.string.hindsight_keeps));
            int n = Hindsight.queued(this);
            if (n > 0) note(g, getResources().getQuantityString(R.plurals.hindsight_waiting, n, n));
        }
        body.addView(g, gap(18));
    }

    /** Where the user's Hindsight is; it is asked before anything is saved, so a wrong address or key says so at once. */
    private void serverSheet() {
        final String was = Hindsight.url(this);
        LinearLayout c = column(this);
        sheetTitle(c, getString(R.string.hindsight_server), getString(R.string.hindsight_server_info));
        final EditText url = field(was, "http://my-server:8888");
        final EditText bank = field(Hindsight.bank(this), "buddy");
        final EditText key = field("", "");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        // a saved key stays with its host only: the field says so for the address as it is typed
        final Runnable hint = () -> key.setHint(getString(Hindsight.hasKey(this) && Hindsight.sameServer(this, url.getText().toString().trim())
                ? R.string.api_keys_key_keep_hint : R.string.api_keys_key_optional_hint));
        hint.run();
        url.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int n) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int n) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                hint.run();
            }
        });
        OtherDevicesActivity.labelled(c, getString(R.string.voice_server_address), url, 14);
        OtherDevicesActivity.labelled(c, getString(R.string.hindsight_bank), bank, 14);
        OtherDevicesActivity.labelled(c, getString(R.string.api_keys_key_hint), key, 14);
        final Button save = button(this, getString(R.string.hindsight_save), true);
        Button remove = dangerButton(this, getString(R.string.setup_remove));
        final Dialog d = footerSheet(this, c, was.isEmpty() ? sheetButtons(this, save) : sheetButtons(this, remove, save), true);
        save.setOnClickListener(v -> {
            final String address = url.getText().toString().trim().replaceAll("/+$", ""), k = key.getText().toString().trim();
            final String to = bank.getText().toString().trim().isEmpty() ? "buddy" : bank.getText().toString().trim();
            if (!SpeechServer.addressOk(address)) {
                url.requestFocus();
                Toast.makeText(this, R.string.signin_api_base_bad, Toast.LENGTH_LONG).show();
                return;
            }
            if (!HindsightWire.bankOk(to)) {
                bank.requestFocus();
                Toast.makeText(this, R.string.hindsight_bank_bad, Toast.LENGTH_LONG).show();
                return;
            }
            save.setEnabled(false);
            save.setText(R.string.hindsight_trying);
            new Thread(() -> {
                final String err = Hindsight.test(getApplicationContext(), address, to, k);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !d.isShowing()) return; // (closed meanwhile: not saved)
                    save.setEnabled(true);
                    save.setText(R.string.hindsight_save);
                    String no = err;
                    if (no == null) try {
                        Hindsight.save(this, address, to, k);
                        d.dismiss();
                        render();
                        return;
                    } catch (Exception e) {
                        no = String.valueOf(e.getMessage());
                    }
                    Toast.makeText(this, getString(R.string.hindsight_failed, no), Toast.LENGTH_LONG).show();
                });
            }, "hindsight-test").start();
        });
        remove.setOnClickListener(v -> confirmSheet(this, getString(R.string.hindsight_remove_title), getString(R.string.hindsight_remove_info),
                getString(R.string.setup_remove), true, true, () -> {
                    Hindsight.remove(this);
                    d.dismiss();
                    render();
                }));
        d.show();
    }

    // ------------------------------------------------------------------ Dream

    private void dream() {
        LinearLayout g = card();
        boolean on = Dream.on(this);
        g.addView(switchRow(this, getString(R.string.dream_title), getString(R.string.dream_info), on, v -> {
            if (!Dream.set(this, v)) Toast.makeText(this, R.string.dream_failed, Toast.LENGTH_LONG).show();
            render();
        }), full());
        body.addView(g, gap(12));
        if (!on) return;
        final List<OnPhone.Model> models = Dream.models(this);
        OnPhone.Model m = Dream.model(this);
        if (m == null) {
            note(g, getString(R.string.dream_no_model));
            return;
        }
        g.addView(linkRow(this, getString(R.string.chat_model), m.name, null, v -> {
            String[][] options = new String[models.size()][];
            for (int i = 0; i < options.length; i++) options[i] = new String[]{models.get(i).id, models.get(i).name};
            PickSheet.show(this, getString(R.string.chat_model), null, options, m.id, null, true, id -> {
                Dream.sp(this).edit().putString("model", id).apply();
                render();
            }, null);
        }), full());
        boolean server = Hindsight.on(this), notes = Dream.notes(this);
        note(g, getString(server && notes ? R.string.dream_to_both : server ? R.string.dream_to_server : notes ? R.string.dream_to_notes
                : R.string.dream_no_place));
        if (!server && !notes) return;
        String last = last();
        if (!last.isEmpty()) note(g, last);
        boolean now = Dream.running();
        Button b = button(this, getString(now ? R.string.dream_running : R.string.dream_now), false);
        b.setEnabled(!now);
        b.setOnClickListener(v -> {
            b.setEnabled(false);
            b.setText(R.string.dream_running);
            Dream.now(this, this::render);
        });
        if (now) b.postDelayed(new Runnable() { // (begun by another one of this page, as before a fold, or by the night)
            @Override
            public void run() {
                if (!b.isAttachedToWindow()) return;
                if (Dream.running()) b.postDelayed(this, 2_000);
                else render();
            }
        }, 2_000);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 48));
        p.setMargins(dp(this, 16), dp(this, 4), dp(this, 16), dp(this, 16));
        g.addView(b, p);
    }

    /** When it last ran and what came of it; "" before the first time. */
    private String last() {
        android.content.SharedPreferences p = Dream.sp(this);
        long at = p.getLong("at", 0);
        if (at == 0) return "";
        String when = DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString();
        String error = p.getString("error", "");
        int n = p.getInt("saved", 0);
        String did = n == 0 ? getString(R.string.dream_last_none, when) : getResources().getQuantityString(R.plurals.dream_last, n, n, when);
        // (what the user can do about a missing model or place stands above it)
        return error.isEmpty() || error.equals(Dream.NO_MODEL) || error.equals(Dream.NO_PLACE) ? did
                : did + "\n" + getString(R.string.dream_error, error);
    }

    // ------------------------------------------------------------------ parts

    private LinearLayout card() {
        LinearLayout c = column(this);
        c.setBackground(rounded(this, CARD, 20));
        c.setClipToOutline(true);
        return c;
    }

    private void note(LinearLayout into, String s) {
        TextView t = text(this, s, 13, MUTED);
        t.setPaddingRelative(dp(this, 16), dp(this, 4), dp(this, 16), dp(this, 12));
        into.addView(t, full());
    }

    private EditText field(String value, String hint) {
        EditText et = new EditText(this);
        caret(et);
        et.setText(value);
        et.setHint(hint);
        et.setHintTextColor(MUTED);
        et.setTextColor(TEXT);
        et.setTypeface(mono(this, 400));
        et.setTextSize(14);
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        et.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        et.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        return et;
    }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, top);
        return p;
    }
}
