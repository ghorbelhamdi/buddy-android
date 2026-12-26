package app.buddy.assistant;

import static app.buddy.assistant.Ui.*;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Report this reply: Google Play wants an app with AI chats to let people report an answer without leaving the app. The
 * button is under each reply (Edition.replyActions); its sheet asks what is wrong and posts the report to
 * Edition.REPORT_URL. docs/PRIVACY-CODE.md says what is in it.
 */
final class ReportSheet {
    /** What of the reply, and of the user's message, goes with a report (bytes). */
    private static final int EXCERPT = 4096;
    private static final int NOTE = 1000;

    /** Everything about the waiting reports happens here, one thing after the other. */
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static ReportQueue queue;

    private ReportSheet() {
    }

    /** Is there somewhere to send reports to? Without it there is no Report button. */
    static boolean offered() {
        return Edition.REPORT_URL.startsWith("https://");
    }

    // ------------------------------------------------------------------ the waiting reports

    private static synchronized ReportQueue queue(Context c) {
        if (queue == null) {
            // (a file of its own, which Backup doesn't take)
            SharedPreferences sp = c.getApplicationContext().getSharedPreferences("buddy_reports", Context.MODE_PRIVATE);
            queue = new ReportQueue(new ReportQueue.Store() {
                @Override
                public String load() {
                    return sp.getString("waiting", "");
                }

                @Override
                public void save(String lines) {
                    sp.edit().putString("waiting", lines).commit();
                }
            }, report -> ReportQueue.post(Edition.REPORT_URL, report));
        }
        return queue;
    }

    /** Buddy starts: reports that didn't get through are tried again now and whenever the phone is back online. */
    static void start(Context c) {
        if (!offered()) return;
        final Context app = c.getApplicationContext();
        try {
            app.getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                private boolean online;

                @Override
                public void onAvailable(Network network) {
                    online = false;
                    retry(app);
                }

                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities can) {
                    // (a Wi-Fi with a sign-in page is there before the internet is; this also comes with every change of
                    // the signal)
                    boolean now = can.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                    if (now && !online) retry(app);
                    online = now;
                }

                @Override
                public void onBlockedStatusChanged(Network network, boolean blocked) {
                    if (!blocked) retry(app); // (Android had held Buddy's connections back while it was in the background)
                }
            });
        } catch (Exception e) { // (too many callbacks: the next report tries the waiting ones too)
            retry(app);
        }
    }

    private static final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private static Runnable round;

    /** A network that comes back says so several times in a row: one round for all of them, a moment later. */
    private static synchronized void retry(Context app) {
        if (round != null) main.removeCallbacks(round);
        round = () -> worker.execute(() -> queue(app).retry());
        main.postDelayed(round, 3000);
    }

    // ------------------------------------------------------------------ the button and its sheet

    /** The Report button at the end of the row under a reply. m: the reply (null: just added to the open chat). */
    static void addButton(ChatActivity a, Sessions.Session s, Sessions.Msg m, String text, LinearLayout row) {
        if (!offered()) return;
        android.widget.ImageButton b = iconButton(a, R.drawable.ms_flag, a.getString(R.string.report_title), MUTED);
        b.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        b.setPadding(dp(a, 14), dp(a, 14), dp(a, 14), dp(a, 14)); // (as the row's other buttons, Ui.replyAction)
        b.setOnClickListener(v -> show(a, s, m, text));
        row.addView(b, new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44)));
    }

    /** The user's message this reply answers; null when there is none, or when it is a notification a rule passed on. */
    private static String asked(Sessions.Session s, Sessions.Msg m) {
        List<Sessions.Msg> all = s.messages;
        int from = m == null ? -1 : all.indexOf(m);
        for (int i = (from < 0 ? all.size() : from) - 1; i >= 0; i--) {
            Sessions.Msg q = all.get(i);
            if (q.kind == Kind.USER) return q.rule || q.text.trim().isEmpty() ? null : q.text;
        }
        return null;
    }

    private static void show(ChatActivity a, Sessions.Session s, Sessions.Msg m, String text) {
        final String asked = asked(s, m);
        final String[] reason = {""};
        final boolean[] include = {false};

        LinearLayout c = column(a);
        c.addView(title(a, a.getString(R.string.report_title), 18));
        c.addView(text(a, a.getString(R.string.report_intro), 14, MUTED), gap(a, 6));

        EditText note = new EditText(a);
        caret(note);
        note.setHint(R.string.report_note_hint);
        note.setHintTextColor(MUTED);
        note.setTextColor(TEXT);
        note.setTextSize(15);
        note.setTypeface(sans(a, 400));
        note.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        note.setFilters(new InputFilter[]{new InputFilter.LengthFilter(NOTE)});
        note.setMinLines(2);
        note.setMaxLines(5);
        note.setGravity(Gravity.TOP | Gravity.START);
        note.setBackground(outlined(a, BG, 12, OUTLINE, 1));
        note.setPaddingRelative(dp(a, 12), dp(a, 10), dp(a, 12), dp(a, 10));

        Button cancel = button(a, a.getString(android.R.string.cancel), false);
        Button send = button(a, a.getString(R.string.chat_send), true);

        String[][] reasons = {{"offensive", a.getString(R.string.report_offensive)}, {"harmful", a.getString(R.string.report_harmful)},
                {"wrong", a.getString(R.string.report_wrong)}, {"other", a.getString(R.string.report_other)}};
        LinearLayout list = column(a);
        list.setBackground(rounded(a, BG, 18));
        list.setClipToOutline(true);
        for (String[] r : reasons) {
            LinearLayout line = row(a);
            line.setMinimumHeight(dp(a, 48));
            line.setPaddingRelative(dp(a, 14), dp(a, 10), dp(a, 14), dp(a, 10));
            line.setBackgroundResource(ripple(a, false));
            line.addView(text(a, r[1], 15, TEXT), weight1());
            View check = icon(a, R.drawable.ms_check, ACCENT_TEXT, 20);
            check.setVisibility(View.INVISIBLE);
            line.addView(check);
            line.setOnClickListener(v -> {
                reason[0] = r[0];
                for (int i = 0; i < list.getChildCount(); i++) {
                    LinearLayout one = (LinearLayout) list.getChildAt(i);
                    one.getChildAt(1).setVisibility(one == line ? View.VISIBLE : View.INVISIBLE);
                    one.setSelected(one == line); // (what TalkBack says of it)
                }
                enable(send, true);
            });
            list.addView(line, full());
        }
        c.addView(list, gap(a, 14));
        c.addView(note, gap(a, 12));
        if (asked != null) {
            c.addView(switchRow(a, a.getString(R.string.report_include), a.getString(R.string.report_include_info), false,
                    on -> include[0] = on), gap(a, 8));
        }
        TextView policy = text(a, a.getString(R.string.setup_privacy_policy), 14, ACCENT_TEXT);
        policy.setPaddingRelative(0, dp(a, 10), dp(a, 12), dp(a, 10));
        policy.setOnClickListener(v -> openLink(a, Edition.PRIVACY_URL));
        c.addView(policy, wrap());

        LinearLayout buttons = row(a);
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, dp(a, 48), 1));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(a, 48), 1);
        sp.setMarginStart(dp(a, 10));
        buttons.addView(send, sp);
        c.addView(buttons, gap(a, 8));

        enable(send, false); // until a reason is picked
        Dialog d = bottomSheet(a, c);
        cancel.setOnClickListener(v -> d.dismiss());
        send.setOnClickListener(v -> {
            String report;
            try {
                report = report(s, m, reason[0], note.getText().toString(), text, include[0] ? asked : null);
            } catch (JSONException e) { // (never: every value is a text)
                return;
            }
            // the sheet becomes its result; closed before that, the report goes on all the same
            c.removeAllViews();
            TextView said = text(a, a.getString(R.string.report_sending), 15, TEXT);
            said.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            c.addView(title(a, a.getString(R.string.report_title), 18));
            c.addView(said, gap(a, 10));
            Button close = button(a, a.getString(R.string.common_close), false);
            close.setOnClickListener(x -> d.dismiss());
            c.addView(close, gap(a, 18));
            android.view.inputmethod.InputMethodManager keys = a.getSystemService(android.view.inputmethod.InputMethodManager.class);
            keys.hideSoftInputFromWindow(c.getWindowToken(), 0);
            final Context app = a.getApplicationContext();
            final boolean incognito = s.incognito;
            worker.execute(() -> {
                ReportQueue.Result r = queue(app).send(report, incognito);
                int line = r == ReportQueue.Result.SENT ? R.string.report_sent : r == ReportQueue.Result.FULL ? R.string.report_full
                        : incognito ? R.string.report_queued_incognito : R.string.report_queued;
                said.post(() -> said.setText(line));
                if (r == ReportQueue.Result.SENT) queue(app).retry(); // (what waited gets through now too)
            });
        });
        d.show();
    }

    private static void enable(Button b, boolean on) {
        b.setEnabled(on);
        b.setAlpha(on ? 1f : 0.45f);
    }

    private static LinearLayout.LayoutParams gap(Context c, int top) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(c, top);
        return p;
    }

    /**
     * What is sent, and nothing else: no name, account or phone. The agent and model are the chat's as they are now; a
     * team member's reply names its own. A service the user added is left out of the model's name, which it is part of.
     */
    private static String report(Sessions.Session s, Sessions.Msg m, String reason, String note, String reply, String asked)
            throws JSONException {
        String agent = s.brainName(), model = Models.effective(s); // (the chat's pick, or the user's default for the agent)
        if (model == null || model.isEmpty()) model = s.actualModel;
        if (model == null || model.isEmpty()) model = "default"; // (OpenCode doesn't say what its own default is)
        if (Providers.of(model) != null) model = Providers.model(model);
        if (m != null && !m.fromOn.isEmpty()) {
            int dot = m.fromOn.indexOf(" · ");
            agent = dot < 0 ? m.fromOn : m.fromOn.substring(0, dot);
            model = dot < 0 ? "" : m.fromOn.substring(dot + 3);
        }
        String said = ReportQueue.clip(plain(reply), EXCERPT);
        if (said.isEmpty()) said = "(no words, only pictures or files)"; // (a report without a reply isn't taken)
        JSONObject o = new JSONObject().put("app", BuddyApp.context().getPackageName()).put("version", BuildInfo.VERSION)
                .put("agent", agent).put("model", ReportQueue.clip(model, 200)).put("reason", reason)
                .put("note", ReportQueue.clip(plain(note), EXCERPT)).put("reply", said);
        if (asked != null) o.put("message", ReportQueue.clip(plain(asked), EXCERPT));
        return o.toString();
    }

    /** Without control characters, which take six bytes each in JSON: a report always stays under the server's limit. */
    private static String plain(String s) {
        return s.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "").trim();
    }
}
