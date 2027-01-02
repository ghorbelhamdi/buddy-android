package app.buddy.assistant;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static app.buddy.assistant.Ui.*;

/**
 * The models on this phone, with what the user does with them: where a model runs, thinking, download and remove (see
 * OnPhone). One panel for the two places that show it: Add a connection's "This phone" tab, and the screen of its own
 * that a row in Agents and models opens.
 */
final class OnPhonePanel {
    /** The download or copy in progress (one at a time), and how the last one of each model ended; outlive the screen. */
    static volatile String busy;
    private static final Map<String, String> failed = new java.util.concurrent.ConcurrentHashMap<>();

    private final android.app.Activity a;
    private final LinearLayout body;
    /** With the lines on what these models are and where a chat picks one (the tab says it its own way). */
    private final boolean intro;
    private final Handler main = new Handler(Looper.getMainLooper());
    /**
     * Every second while a download goes on: this screen's, or Parakeet's (Settings → Voice), which only greys out
     * Download here, so the screen is built once more when it ends and not meanwhile.
     */
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            boolean pk = Parakeet.busy; // (read once: it may end in between)
            if (busy != null || !pk) build(); // (once more after it ended: this screen may not be the one that started it)
            if (busy != null || pk) main.postDelayed(this, 1000);
        }
    };

    OnPhonePanel(android.app.Activity a, LinearLayout body, boolean intro) {
        this.a = a;
        this.body = body;
        this.intro = intro;
        // (only then is it known where a row is; and the page may be built anew before that)
        body.addOnLayoutChangeListener((v, l, t, r, b, wasL, wasT, wasR, wasB) -> {
            View row = ownRow;
            if (!toOwn || row == null) return;
            toOwn = false;
            // (with room under it for the row after it, and for the reason that comes there when the file isn't taken)
            row.requestRectangleOnScreen(new android.graphics.Rect(0, 0, row.getWidth(), row.getHeight() + dp(a, 240)), true);
        });
    }

    /** The row for a model of the user's own, or the one of the file on its way in: near the end of a long page. */
    private View ownRow;
    /** Brought into view when the page is laid out next: once, then it stays where the user puts it. */
    private boolean toOwn;

    void showOwn() {
        toOwn = true;
    }

    /** The page is on screen: only then does it follow the engine, and is it built again when a download ends. */
    private boolean shown;

    void resume() {
        shown = true;
        build();
        main.removeCallbacks(tick);
        if (busy != null || Parakeet.busy) main.postDelayed(tick, 1000);
    }

    void pause() {
        shown = false;
        main.removeCallbacks(tick);
        main.removeCallbacks(live);
    }

    /** What follows the engine while the page shows: the models' Preload buttons, what the open one has, the temperature. */
    private final List<EngineUi.ReadyDot> ready = new ArrayList<>();
    private final List<EngineUi.WorkRow> work = new ArrayList<>();
    private EngineUi.ReadyRows readyRows;
    private EngineUi.HeatRow heat;
    /** The model whose row is open ("": none). */
    private String open = "";
    private final Runnable live = new Runnable() {
        @Override
        public void run() {
            for (EngineUi.ReadyDot r : ready) r.update();
            if (readyRows != null) readyRows.update();
            OnPhone.Progress p = OnPhone.progress(a);
            if (heat != null) heat.update(p);
            boolean ended = false;
            for (EngineUi.WorkRow r : work) {
                boolean was = r.working();
                r.update(p);
                ended |= was && !r.working();
            }
            if (ended) { // (its last speeds are others now)
                build();
                return;
            }
            if (!ready.isEmpty() || heat != null || !work.isEmpty()) main.postDelayed(this, 1000);
        }
    };

    /** The models on the phone, how they run, and the ones to download: names and values, a model's words in its open row. */
    void build() {
        body.removeAllViews();
        ready.clear();
        work.clear();
        readyRows = null;
        heat = null;
        main.removeCallbacks(live);
        boolean any = !OnPhone.downloaded(a).isEmpty();
        if (intro && !any) { // what these models are, for who has none yet
            TextView lead = text(a, a.getString(R.string.onphone_lead), 15, TEXT2);
            lead.setPaddingRelative(dp(a, 4), 0, dp(a, 4), 0);
            body.addView(lead, full());
        }
        models(true);
        if (any) settings();
        models(false);
        if (!any) settings();
        if (shown && (heat != null || !ready.isEmpty() || !work.isEmpty())) main.postDelayed(live, 1000);
        quiet(downloadNote(a, Mirrors.source(a, withTpu(a, a.getString(R.string.onphone_source, OnPhone.engine(a).tag)))), 16);
    }

    private void quiet(String s, int top) {
        TextView t = text(a, s, 12, MUTED);
        t.setPaddingRelative(dp(a, 4), dp(a, top), dp(a, 4), 0);
        body.addView(t, full());
    }

    /** The model to start with, the one trained for the phone; null where it isn't offered or wasn't tried. */
    private OnPhone.Model startWith() {
        OnPhone.Model m = OnPhone.model("gemma-4-e2b-buddy");
        return m != null && OnPhone.offered(a, m) && OnPhone.untested(a, m) == 0 ? m : null;
    }

    /** The models that are here, or those to download (the one trained for the phone first, while there is none). */
    private void models(boolean here) {
        LinearLayout g = rowGroup(a, CARD, 66);
        OnPhone.Model start = here || !OnPhone.downloaded(a).isEmpty() ? null : startWith();
        if (!here) ownRow = null;
        if (start != null) g.addView(modelRow(start), full());
        for (OnPhone.Model m : OnPhone.all()) {
            if (m == start || !OnPhone.offered(a, m) || OnPhone.downloaded(a, m) != here) continue;
            View row = modelRow(m);
            if (m.own && m.id.equals(busy)) ownRow = row;
            g.addView(row, full());
        }
        if (!here && Edition.DOWNLOADED_NATIVE) {
            View add = addRow();
            if (ownRow == null) ownRow = add;
            g.addView(add, full());
        }
        if (g.getChildCount() == 0) return;
        String space = a.getString(R.string.onphone_free_short, Formatter.formatShortFileSize(a, Linux.root(a).getUsableSpace()));
        body.addView(header(a.getString(here ? R.string.onphone_downloaded : R.string.onphone_more),
                here || OnPhone.downloaded(a).isEmpty() ? space : null), full());
        body.addView(g, full());
    }

    /** "Add your own model", at the end of the list, and under it why the last file wasn't taken. */
    private View addRow() {
        boolean free = busy == null && !Parakeet.busy; // (one at a time, as for Get)
        String err = failed.get(OwnModels.NEW);
        ListRow r = lead(linkRow(a, a.getString(R.string.onphone_add), null, null, v -> addOwn()),
                tintTile(a, R.drawable.ms_add, free ? ACCENT_TEXT : MUTED));
        r.setEnabled(free);
        r.setAlpha(free ? 1 : 0.5f);
        if (err == null) return r;
        LinearLayout both = column(a);
        both.addView(r, full());
        TextView t = text(a, err, 13, ERR);
        t.setPaddingRelative(dp(a, 64), 0, dp(a, 16), dp(a, 14));
        both.addView(t, full());
        return both;
    }

    /** The two ways in: a link, or Android's file picker, which answers OnPhoneActivity: the tab opens that screen for both. */
    void addOwn() {
        if (!(a instanceof OnPhoneActivity)) {
            a.startActivity(new android.content.Intent(a, OnPhoneActivity.class).putExtra(OnPhoneActivity.ADD, true));
            return;
        }
        if (busy != null || Parakeet.busy) return;
        if (!Linux.installed(a)) {
            android.widget.Toast.makeText(a, R.string.helper_linux_missing, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout c = column(a);
        sheetTitle(c, a.getString(R.string.onphone_add), a.getString(R.string.onphone_add_text));
        final android.widget.EditText link = new android.widget.EditText(a);
        caret(link);
        link.setHint("huggingface.co/owner/model-GGUF");
        link.setHintTextColor(MUTED);
        link.setTextColor(TEXT);
        link.setTextSize(14);
        link.setSingleLine(true);
        link.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        link.setPaddingRelative(dp(a, 12), dp(a, 12), dp(a, 12), dp(a, 12));
        link.setBackground(outlined(a, BG, 12, OUTLINE, 1));
        OtherDevicesActivity.labelled(c, a.getString(R.string.onphone_link), link, 14);
        // (the answer to the link stays in sight with the button, over an open keyboard too)
        LinearLayout foot = column(a);
        final TextView said = OtherDevicesActivity.said(a);
        said.setPaddingRelative(0, 0, 0, dp(a, 10));
        foot.addView(said, full());
        final Button file = button(a, a.getString(R.string.onphone_add_pick), false), show = button(a, a.getString(R.string.onphone_link_show), true);
        foot.addView(sheetButtons(a, file, show), full());
        final android.app.Dialog d = footerSheet(a, c, foot, true); // (only the user says what runs here)
        final Runnable pick = ((OnPhoneActivity) a)::pick;
        file.setOnClickListener(v -> {
            d.dismiss();
            if (OnPhone.engineReady(a)) pick.run();
            else askMetered(a, a.getString(R.string.onphone_metered_text, "llama.cpp", // (the engine comes with the first model)
                    Formatter.formatShortFileSize(a, OnPhone.engineSize())), a.getString(R.string.onphone_download), pick);
        });
        show.setOnClickListener(v -> {
            final HfLink l = HfLink.of(link.getText().toString());
            said.setText(l == null ? R.string.onphone_link_bad : R.string.transcript_loading);
            said.setTextColor(l == null ? ERR : MUTED);
            said.setVisibility(View.VISIBLE);
            if (l == null) return;
            show.setEnabled(false);
            new Thread(() -> {
                HfLink.Found found = null;
                String err = null;
                try {
                    found = l.find();
                } catch (HfLink.Refused e) {
                    err = OwnModels.said(a, e);
                } catch (Exception e) { // (no internet, say: in the system's words)
                    err = a.getString(R.string.onphone_failed, FilePlaces.why(e));
                }
                final HfLink.Found got = found;
                final String why = err;
                main.post(() -> {
                    // (closed meanwhile; or the phone was turned: the old screen is gone, and its sheet still says it shows)
                    if (!d.isShowing() || a.isFinishing() || a.isDestroyed()) return;
                    show.setEnabled(true);
                    said.setText(why);
                    said.setTextColor(ERR);
                    if (got == null) return;
                    d.dismiss();
                    files(got);
                });
            }, "own-model-link").start();
        });
        d.show();
    }

    /** What a link leads to: its files with their sizes, and the licence; a tap on one downloads it. */
    private void files(HfLink.Found found) {
        LinearLayout c = column(a);
        sheetTitle(c, found.repo, found.license.isEmpty() ? a.getString(R.string.onphone_link_no_license)
                : a.getString(R.string.onphone_link_license, found.license));
        c.addView(new View(a), new LinearLayout.LayoutParams(1, dp(a, 12)));
        final android.app.Dialog[] d = new android.app.Dialog[1];
        Rows rows = new Rows(a, c, found.files.size(), 0);
        for (HfLink.Entry e : found.files) {
            String name = Gguf.title(e.file), size = Formatter.formatShortFileSize(a, e.size);
            rows.add((e.folder + " " + name).toLowerCase(java.util.Locale.ROOT), false, () -> {
                OnPhone.Model same = OwnModels.same(a, e);
                String where = e.folder.isEmpty() ? size : a.getString(R.string.onphone_size_license, size, e.folder);
                LinearLayout r = column(a);
                r.setPaddingRelative(dp(a, 4), dp(a, 10), dp(a, 4), dp(a, 10));
                r.setMinimumHeight(dp(a, 56));
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.addView(title(a, name, 15), full());
                r.addView(text(a, same == null ? where : where + "\n" + a.getString(R.string.onphone_link_same, same.name), 13, MUTED), full());
                if (same != null) return r; // (that one's row is where it is downloaded, or here already)
                r.setBackgroundResource(ripple(a, false));
                r.setOnClickListener(v -> {
                    if (busy != null || Parakeet.busy) d[0].dismiss(); // (one the paired web page began meanwhile: the list shows it)
                    else start(OwnModels.of(a, found, e), d[0]);
                });
                return r;
            });
        }
        rows.done();
        d[0] = bottomSheet(a, protect(c));
        d[0].show();
    }

    /** The file that was picked: its copy goes on when the user leaves this screen. */
    void add(android.net.Uri u) {
        if (busy != null || Parakeet.busy) return; // (a download the paired web page started meanwhile: the list shows it)
        failed.remove(OwnModels.NEW);
        OnPhone.cancelled = false;
        OwnModels.expect();
        busy = OwnModels.NEW;
        showOwn();
        final android.content.Context app = a.getApplicationContext();
        new Thread(() -> {
            try {
                String err = OwnModels.add(app, u);
                if (err != null && !OnPhone.CANCELLED.equals(err)) failed.put(OwnModels.NEW, err);
            } finally {
                busy = null;
                main.post(() -> {
                    if (shown && !a.isFinishing()) build();
                });
            }
        }, "onphone-add").start();
    }

    /** How they run, a line each: how warm the phone may get, what they run on, thinking, the screen, memory, llama.cpp. */
    private void settings() {
        body.addView(header(a.getString(R.string.onphone_settings), null), full());
        LinearLayout g = rowGroup(a, CARD, 50);
        boolean own = !OnPhone.ownModels(a).isEmpty();
        if (OnPhone.warmable(a, BuddyEngine.ID) || OnPhone.warmable(a, BuddyEngine.MINICPM)) {
            heat = new EngineUi.HeatRow(a);
            heat.update(OnPhone.progress(a));
            g.addView(heat.view, full());
            g.addView(lead(linkRow(a, a.getString(R.string.onphone_experts), null, expertsName(OnPhone.expertMemory(a)), v -> expertsSheet()),
                    icon(a, R.drawable.ms_memory, TEXT2, 22)), full());
        }
        String picked = OnPhone.snapdragon() && Edition.DOWNLOADED_NATIVE || ownEngine() ? OnPhone.device(a) : "cpu";
        // (a line under it only where there is something to know: why this phone has the CPU only)
        String sub = !(Edition.DOWNLOADED_NATIVE && OnPhone.snapdragon()) && !ownEngine() ? a.getString(whyCpu()) : null;
        g.addView(lead(linkRow(a, a.getString(R.string.onphone_runs_on), sub, deviceName(picked), v -> deviceSheet(picked)),
                icon(a, R.drawable.bd_gpu, TEXT2, 22)), full());
        g.addView(lead(switchRow(a, a.getString(R.string.onphone_think), null, OnPhone.think(a), on -> OnPhone.setThink(a, on)),
                icon(a, R.drawable.ms_auto_awesome, TEXT2, 22)), full());
        if (!OnPhone.downloaded(a).isEmpty()) g.addView(lead(protect(switchRow(a, a.getString(R.string.onphone_keep_on), null, OnPhone.keepsScreen(a),
                on -> OnPhone.setKeepsScreen(a, on))), icon(a, R.drawable.ms_smartphone, TEXT2, 22)), full());
        if (own && Edition.FULL) g.addView(freeRow(), full()); // (closing other apps takes background mode's helper)
        if (Edition.DOWNLOADED_NATIVE) g.addView(llamaRow(), full());
        body.addView(g, full());
    }

    // ---- which llama.cpp

    /** busy, while GitHub is asked for another llama.cpp (asking) or that is fetched. No model is called so. */
    private static final String LLAMA = "llama.cpp";
    private static volatile boolean asking;
    /** The size of the one that is fetched. */
    private static volatile long coming;
    /** Why the last pick wasn't taken, or "". */
    private static volatile String llamaError = "";

    private View llamaRow() {
        EngineVersion v = OnPhone.engine(a);
        boolean going = LLAMA.equals(busy), free = busy == null && !Parakeet.busy;
        String sub = !going ? null : asking ? a.getString(R.string.onphone_llama_asking)
                : a.getString(R.string.onphone_engine_downloading, pct(OnPhone.engineProgress(a), coming));
        ListRow r = lead(linkRow(a, "llama.cpp", sub, going ? a.getString(R.string.onphone_cancel)
                : OnPhone.tested(v) ? a.getString(R.string.onphone_llama_tested) : v.tag, x -> {
            if (going) OnPhone.cancel(a);
            else llamaSheet();
        }), icon(a, R.drawable.ms_terminal, TEXT2, 22));
        r.setEnabled(free || going);
        r.setAlpha(free || going ? 1 : 0.5f);
        String err = llamaError.isEmpty() ? OnPhone.wentBack(a) : llamaError;
        if (err.isEmpty() || going) return r;
        LinearLayout both = column(a);
        both.addView(r, full());
        TextView t = text(a, err, 13, ERR);
        t.setPaddingRelative(dp(a, 16), 0, dp(a, 16), dp(a, 14));
        both.addView(t, full());
        return both;
    }

    /** The tested one, the newest, or one by its name. A new model may need a newer one than Buddy was tested with. */
    private void llamaSheet() {
        final EngineVersion v = OnPhone.engine(a);
        final boolean tested = OnPhone.tested(v), newest = OnPhone.newestPicked(a);
        LinearLayout c = column(a);
        sheetTitle(c, a.getString(R.string.onphone_llama), withTpu(a, a.getString(R.string.onphone_llama_info)));
        LinearLayout g = sheetGroup(a, c, null, 16);
        final android.app.Dialog[] d = new android.app.Dialog[1];
        g.addView(llamaChoice(a.getString(R.string.onphone_llama_tested), a.getString(R.string.onphone_llama_tested_sub, OnPhone.TESTED.tag), tested, () -> {
            d[0].dismiss();
            llamaError = "";
            OnPhone.setEngine(a, OnPhone.TESTED, false);
            OnPhone.maybeGetEngine(a);
            build();
        }), full());
        g.addView(llamaChoice(a.getString(R.string.onphone_llama_newest), newest ? a.getString(R.string.onphone_llama_newest_now, v.tag, day(v))
                : a.getString(R.string.onphone_llama_newest_sub), newest, () -> {
            d[0].dismiss();
            llama(null);
        }), full());
        g.addView(llamaChoice(a.getString(R.string.onphone_llama_other), tested || newest ? a.getString(R.string.onphone_llama_other_sub) : v.tag,
                !tested && !newest, () -> {
            d[0].dismiss();
            llamaName();
        }), full());
        d[0] = bottomSheet(a, protect(c)); // (a program that Buddy runs: only the user says which)
        d[0].show();
    }

    private static String day(EngineVersion v) {
        return v.day.isEmpty() ? "" : java.time.LocalDate.parse(v.day).format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM));
    }

    private String expertsName(int mib) {
        if (mib <= 0) return a.getString(R.string.onphone_dev_auto);
        java.text.NumberFormat f = java.text.NumberFormat.getInstance();
        f.setMaximumFractionDigits(1);
        return f.format(Math.round(mib / 512.0) / 2.0) + " GB";
    }

    /** How much memory the experts of MiniCPM5 and Qwen4 get: Auto, or an amount. */
    private void expertsSheet() {
        final int now = OnPhone.expertMemory(a);
        LinearLayout c = column(a);
        sheetTitle(c, a.getString(R.string.onphone_experts), a.getString(R.string.onphone_experts_info));
        LinearLayout g = sheetGroup(a, c, null, 16);
        final android.app.Dialog[] d = new android.app.Dialog[1];
        int[] all = new int[BuddyEngine.EXPERTS.length + 1]; // (the first: Auto)
        System.arraycopy(BuddyEngine.EXPERTS, 0, all, 1, BuddyEngine.EXPERTS.length);
        for (int mib : all) {
            String sub = mib == 0 ? a.getString(R.string.onphone_experts_auto) : mib == all[all.length - 1] ? a.getString(R.string.onphone_experts_all) : null;
            g.addView(llamaChoice(expertsName(mib), sub, mib == now, () -> {
                d[0].dismiss();
                OnPhone.setExpertMemory(a, mib);
                build();
            }), full());
        }
        d[0] = bottomSheet(a, protect(c)); // (it can take memory from other apps: only the user says how much)
        d[0].show();
    }

    private View llamaChoice(String name, String sub, boolean on, Runnable pick) {
        LinearLayout r = row(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(a, 16), dp(a, 12), dp(a, 16), dp(a, 12));
        r.setBackgroundResource(ripple(a, false));
        LinearLayout t = column(a);
        t.setPaddingRelative(0, 0, dp(a, 12), 0);
        t.addView(title(a, name, 15));
        if (sub != null) t.addView(text(a, sub, 13, MUTED));
        r.addView(t, weight1());
        r.addView(radio(a, on));
        r.setContentDescription(sub == null ? name : name + ", " + sub);
        r.setSelected(on);
        r.setOnClickListener(v -> pick.run());
        return r;
    }

    private void llamaName() {
        LinearLayout c = column(a);
        sheetTitle(c, a.getString(R.string.onphone_llama_other), EngineVersion.PAGE);
        final android.widget.EditText name = new android.widget.EditText(a);
        caret(name);
        name.setHint("b12847");
        name.setHintTextColor(MUTED);
        name.setTextColor(TEXT);
        name.setTextSize(14);
        name.setSingleLine(true);
        name.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        name.setPaddingRelative(dp(a, 12), dp(a, 12), dp(a, 12), dp(a, 12));
        name.setBackground(outlined(a, BG, 12, OUTLINE, 1));
        OtherDevicesActivity.labelled(c, a.getString(R.string.onphone_llama), name, 14);
        LinearLayout foot = column(a);
        final TextView said = OtherDevicesActivity.said(a);
        said.setPaddingRelative(0, 0, 0, dp(a, 10));
        foot.addView(said, full());
        Button get = button(a, a.getString(R.string.onphone_download), true);
        foot.addView(sheetButtons(a, get), full());
        final android.app.Dialog d = footerSheet(a, c, foot, true);
        get.setOnClickListener(v -> {
            String n = EngineVersion.name(name.getText().toString());
            if (n == null) {
                said.setText(R.string.onphone_llama_bad);
                said.setTextColor(ERR);
                said.setVisibility(View.VISIBLE);
                return;
            }
            d.dismiss();
            llama(n);
        });
        d.show();
    }

    /** Asks GitHub for this version (null: the newest), fetches it and takes it; else the one before stays. */
    private void llama(final String name) {
        if (busy != null || Parakeet.busy) return;
        if (!Linux.installed(a)) {
            android.widget.Toast.makeText(a, R.string.helper_linux_missing, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (Linux.root(a).getUsableSpace() < 800L << 20) {
            android.widget.Toast.makeText(a, a.getString(R.string.onphone_no_space, Formatter.formatShortFileSize(a, 800L << 20),
                    Formatter.formatShortFileSize(a, Linux.root(a).getUsableSpace())), android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        askMetered(a, a.getString(R.string.onphone_metered_text, "llama.cpp", Formatter.formatShortFileSize(a, OnPhone.engineSize())),
                a.getString(R.string.onphone_download), () -> {
            if (busy != null) return;
            busy = LLAMA;
            asking = true;
            llamaError = "";
            OnPhone.cancelled = false;
            final android.content.Context app = a.getApplicationContext();
            new Thread(() -> {
                String err;
                try {
                    EngineVersion v = EngineVersion.find(name);
                    if (v != null) coming = OnPhone.engineSize(app, v);
                    asking = false;
                    err = v == null ? app.getString(R.string.onphone_llama_none, name == null ? "llama.cpp" : name)
                            : OnPhone.takeVersion(app, v, name == null);
                } catch (Exception e) { // (no internet, say: in the system's words)
                    err = FilePlaces.why(e);
                }
                llamaError = err == null || OnPhone.cancelled ? "" : app.getString(R.string.onphone_failed, err);
                asking = false;
                busy = null;
                main.post(() -> {
                    if (shown && !a.isFinishing()) build();
                });
            }, "onphone-llama").start();
            build();
            main.removeCallbacks(tick);
            main.postDelayed(tick, 1000);
        });
    }

    /** Why the NPU and GPU are off: a Pixel (only one model is made for its chip), an old graphics driver, an older Snapdragon, or not a Snapdragon. */
    private static int whyCpu() {
        return TpuEngine.chip() ? R.string.onphone_tensor : OnPhone.plainOnly() ? R.string.onphone_old_driver
                : OnPhone.qualcomm() && !OnPhone.i8mm() ? R.string.onphone_old_snapdragon : R.string.onphone_not_snapdragon;
    }

    /** What is said of the other models' engine, and on a Pixel with the chip for it that one model has another. */
    static String withTpu(android.content.Context c, String said) {
        return TpuEngine.chip() ? said + " " + c.getString(R.string.onphone_tensor_engine) : said;
    }

    /**
     * Qwen4 runs on Buddy's own engine, which can use the GPU of other phones too: the pick holds for it there (in Buddy
     * Code it is the only engine, so its choices show before Qwen4 is downloaded too, without the NPU).
     */
    private boolean ownEngine() {
        if (!Edition.DOWNLOADED_NATIVE) return true;
        return !OnPhone.snapdragon() && OnPhone.hasQwen4(a); // (MiniCPM5 runs on the GPU whatever is picked)
    }

    private String deviceName(String id) {
        return a.getString("auto".equals(id) ? R.string.onphone_dev_auto : "npu".equals(id) ? R.string.onphone_dev_npu
                : "gpu".equals(id) ? R.string.onphone_dev_gpu : R.string.onphone_dev_cpu);
    }

    /** Where the models run: Auto, NPU, GPU or CPU; one this phone can't use is grey and says why when it's tapped. */
    private void deviceSheet(String picked) {
        boolean sd = Edition.DOWNLOADED_NATIVE && OnPhone.snapdragon(), own = ownEngine();
        LinearLayout c = column(a);
        String info = own ? withTpu(a, a.getString(R.string.onphone_runs_on_own)) : a.getString(sd ? R.string.onphone_runs_on_info : whyCpu());
        sheetTitle(c, a.getString(R.string.onphone_runs_on), info);
        LinearLayout g = sheetGroup(a, c, null, 50);
        final android.app.Dialog[] d = new android.app.Dialog[1];
        for (String id : OnPhone.DEVICES) {
            if (!Edition.DOWNLOADED_NATIVE && "npu".equals(id)) continue;
            boolean on = id.equals(picked), off = !on && !sd && !(own ? !"npu".equals(id) : "cpu".equals(id));
            LinearLayout r = row(a);
            r.setPaddingRelative(dp(a, 16), 0, dp(a, 16), 0);
            r.setMinimumHeight(dp(a, 56));
            r.setBackgroundResource(ripple(a, false));
            r.addView(icon(a, "auto".equals(id) ? R.drawable.ms_auto_awesome : "npu".equals(id) ? R.drawable.ms_memory
                    : "gpu".equals(id) ? R.drawable.bd_gpu : R.drawable.bd_cpu, on ? ACCENT_TEXT : MUTED, 22));
            TextView t = title(a, deviceName(id), 15);
            t.setPaddingRelative(dp(a, 12), 0, dp(a, 12), 0);
            r.addView(t, weight1());
            if (off) t.setTextColor(MUTED); // (no radio: it can't be picked; readable, as a tap says why)
            else r.addView(radio(a, on));
            r.setContentDescription(deviceName(id));
            r.setSelected(on);
            r.setOnClickListener(v -> {
                if (off) {
                    android.widget.Toast.makeText(a, whyCpu(), android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                d[0].dismiss();
                if (on) return;
                OnPhone.setDevice(a, id);
                build();
            });
            g.addView(r, full());
        }
        d[0] = bottomSheet(a, protect(c)); // (the page is the user's own too)
        d[0].show();
    }

    /** A section's label, with a quiet fact at its end (or none). */
    private View header(String label, String fact) {
        LinearLayout h = sectionLabel(a, label, text(a, fact == null ? "" : fact, 13, MUTED));
        h.setPaddingRelative(dp(a, 4), dp(a, 20), dp(a, 4), dp(a, 8)); // (the page has its own 16dp)
        return h;
    }

    private String label(String dev) {
        switch (dev) {
            case "adaptive": return label("hybrid") + " + " + label("npu");
            case "cpu_npu": return label("cpu") + " + " + label("npu");
            case "hybrid": return label("cpu") + " + " + label("gpu");
            case "npu": return a.getString(R.string.onphone_dev_npu);
            case "gpu": return a.getString(R.string.onphone_dev_gpu);
            default: return a.getString(R.string.onphone_dev_cpu);
        }
    }

    /** A model's row: its name and size and one round button; a tap on the row opens what else there is, in its place. */
    private View modelRow(OnPhone.Model m) {
        LinearLayout r = column(a);
        final boolean have = OnPhone.downloaded(a, m), going = m.id.equals(busy), opened = m.id.equals(open);
        boolean free = busy == null && !Parakeet.busy; // one download at a time, Parakeet's (Settings → Voice) included
        boolean copying = going && m == OwnModels.coming;
        boolean bad = failed.containsKey(m.id) && !have && !going;
        LinearLayout head = row(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(dp(a, 64));
        head.setPaddingRelative(dp(a, 14), dp(a, 8), dp(a, 12), dp(a, 8));
        head.setBackgroundResource(ripple(a, false));
        TextView tile = title(a, m.name.isEmpty() ? "?" : m.name.substring(0, m.name.offsetByCodePoints(0, 1)).toUpperCase(java.util.Locale.ROOT), 16);
        tile.setGravity(Gravity.CENTER);
        tile.setTextColor(TEXT2);
        tile.setBackground(rounded(a, CARD2, 12));
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(a, 40), dp(a, 40));
        tp.setMarginEnd(dp(a, 12));
        head.addView(tile, tp);
        LinearLayout names = column(a);
        names.addView(title(a, m.name, 15));
        // (of a file on its way in the size may not be known yet)
        String line = copying && m.size <= 0 ? "" : Formatter.formatShortFileSize(a, m.size);
        float done = 0;
        if (going) {
            // (the engine comes first when it isn't there yet: that download's progress then)
            boolean engine = !copying && !OnPhone.backendReady(a, m);
            int part = engine ? pct(OnPhone.engineProgress(a, m), OnPhone.engineSize(m)) : pct(OnPhone.progress(a, m), m.size);
            done = part / 100f;
            line = a.getString(copying ? R.string.onphone_copying : engine ? R.string.onphone_engine_downloading : R.string.onphone_downloading, part);
        } else if (bad) line = a.getString(R.string.onphone_failed, failed.get(m.id));
        TextView sub = text(a, line, 13, bad ? ERR : MUTED);
        sub.setPaddingRelative(0, dp(a, 1), dp(a, 8), 0);
        names.addView(sub);
        head.addView(names, weight1());
        LinearLayout.LayoutParams dot = new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44));
        final EngineUi.WorkRow[] at = new EngineUi.WorkRow[1];
        final View[] last = new View[1]; // (its last speeds, in the open row)
        if (going) {
            EngineUi.Dot d = new EngineUi.Dot(a);
            d.part(done);
            d.setContentDescription(a.getString(R.string.onphone_cancel) + ", " + m.name);
            d.setOnClickListener(v -> OnPhone.cancel(a));
            head.addView(d, dot);
        } else if (have) {
            final EngineUi.ReadyDot d = OnPhone.warmable(a, m.id) ? new EngineUi.ReadyDot(a, m, () -> open(m)) : null;
            if (d != null) {
                ready.add(d);
                head.addView(d.view, dot);
            }
            at[0] = new EngineUi.WorkRow(a, m, sub, () -> {
                if (d != null) d.view.setVisibility(at[0] != null && at[0].stop.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
                if (last[0] != null) last[0].setVisibility(at[0] != null && at[0].working() ? View.GONE : View.VISIBLE);
            });
            head.addView(at[0].stop);
            work.add(at[0]);
        } else if (!have) {
            EngineUi.Dot d = new EngineUi.Dot(a);
            d.icon(R.drawable.ms_download, free ? TEXT : MUTED, CARD2);
            d.setContentDescription(a.getString(R.string.onphone_get) + ", " + m.name);
            d.setEnabled(free);
            d.setOnClickListener(v -> {
                if (OnPhone.untested(a, m) == 0) start(m, null);
                else confirmSheet(a, a.getString(R.string.onphone_untested_title, m.name), a.getString(OnPhone.untested(a, m)),
                        a.getString(R.string.onphone_download), false, true, () -> start(m, null));
            });
            head.addView(d, dot);
        }
        head.setOnClickListener(v -> open(m));
        if (!have) head.setContentDescription(m.name + ", " + line); // (else its words, as they change)
        head.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View v, android.view.accessibility.AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(v, i);
                i.addAction(opened ? android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE
                        : android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND);
            }

            @Override
            public boolean performAccessibilityAction(View v, int action, android.os.Bundle args) {
                if (action != android.view.accessibility.AccessibilityNodeInfo.ACTION_COLLAPSE
                        && action != android.view.accessibility.AccessibilityNodeInfo.ACTION_EXPAND) return super.performAccessibilityAction(v, action, args);
                open(m);
                return true;
            }
        });
        r.addView(head, full());
        if (at[0] != null) r.addView(at[0].view, full());
        if (opened) r.addView(details(m, have, going, last), full());
        if (at[0] != null) at[0].settle();
        return r;
    }

    /** Opens the model's row, or closes it. */
    private void open(OnPhone.Model m) {
        open = m.id.equals(open) ? "" : m.id;
        build();
    }

    /** An open row: what the model is good for (before it is here), who made it, its two preloads, Remove. */
    private View details(OnPhone.Model m, boolean have, boolean going, View[] last) {
        LinearLayout d = column(a);
        d.setPaddingRelative(dp(a, 66), 0, dp(a, 14), dp(a, 8));
        if (!have) d.addView(text(a, OnPhone.note(a, m), 14, TEXT2), full());
        int untested = OnPhone.untested(a, m);
        if (untested != 0) {
            TextView warn = text(a, a.getString(untested), 13, WARN);
            warn.setPaddingRelative(0, dp(a, 6), 0, 0);
            d.addView(warn, full());
        }
        // (the context of one that was never here whole isn't known)
        String about = m.ready ? a.getString(R.string.models_context, Models.tokens(OnPhone.window(a, m))) : "";
        if (!m.license.isEmpty()) about += (about.isEmpty() ? "" : " · ") + m.license;
        TextView facts = text(a, about, 13, MUTED);
        facts.setPaddingRelative(0, have ? 0 : dp(a, 6), 0, dp(a, 10));
        if (have && (last[0] = EngineUi.lastSpeeds(a, OnPhone.lastSpeed(a, m.id))) != null) d.addView(last[0], full());
        if (!about.isEmpty()) d.addView(facts, full());
        if (have && OnPhone.warmable(a, m.id)) {
            readyRows = new EngineUi.ReadyRows(a, m.id);
            d.addView(readyRows.view, full());
        }
        long kept = have || going ? 0 : OnPhone.progress(a, m); // a download that stopped: its files can go too
        if (!going && (have || kept > 0 || m.own)) { // (one of the user's own leaves the list with them)
            d.addView(EngineUi.line(a));
            TextView rm = title(a, kept > 0 ? a.getString(R.string.onphone_delete_part, Formatter.formatShortFileSize(a, kept))
                    : a.getString(R.string.onphone_delete), 14);
            rm.setTextColor(ERR);
            rm.setGravity(Gravity.CENTER_VERTICAL);
            rm.setMinHeight(dp(a, 48));
            rm.setBackgroundResource(ripple(a, false));
            rm.setContentDescription(rm.getText() + ", " + m.name);
            rm.setOnClickListener(v -> confirmSheet(a, a.getString(R.string.onphone_delete_title, m.name),
                    a.getString(deleteText(m)), a.getString(R.string.onphone_delete), true, true, () -> {
                        if (m.id.equals(busy)) return; // (it went on downloading meanwhile)
                        failed.remove(m.id);
                        OnPhone.delete(a, m);
                        build();
                    }));
            d.addView(rm, full());
        }
        return d;
    }

    static int deleteText(OnPhone.Model m) {
        return !m.own ? R.string.onphone_delete_text : m.url.isEmpty() ? R.string.onphone_own_delete : R.string.onphone_link_delete;
    }

    /** Free memory now, and a button that closes the apps resting in the background (see OnPhone.freeBackground). */
    private View freeRow() {
        LinearLayout r = row(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(a, 56));
        r.setPaddingRelative(dp(a, 16), dp(a, 6), dp(a, 12), dp(a, 6));
        r.addView(title(a, a.getString(R.string.onphone_memory), 15));
        final TextView now = text(a, "", 13, MUTED);
        now.setGravity(Gravity.END);
        now.setPaddingRelative(dp(a, 10), 0, dp(a, 10), 0);
        r.addView(now, weight1());
        final Runnable paint = () -> now.setText(a.getString(R.string.onphone_memory_free,
                Formatter.formatShortFileSize(a, OnPhone.freeMemory(a)), Formatter.formatShortFileSize(a, OnPhone.ram(a))));
        paint.run();
        final Button b = button(a, a.getString(R.string.onphone_free_button), false);
        b.setOnClickListener(v -> {
            b.setEnabled(false);
            final android.content.Context app = a.getApplicationContext();
            new Thread(() -> {
                String[] why = new String[1];
                long[] got = OnPhone.freeBackground(app, why);
                main.post(() -> {
                    b.setEnabled(true);
                    paint.run();
                    String msg = got == null ? why[0] : a.getString(R.string.onphone_free_done,
                            Formatter.formatShortFileSize(a, Math.max(0, got[1] - got[0])), Formatter.formatShortFileSize(a, got[1]));
                    android.widget.Toast.makeText(a, msg, android.widget.Toast.LENGTH_LONG).show();
                });
            }, "free-memory").start();
        });
        r.addView(b, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(a, 40)));
        return lead(r, icon(a, R.drawable.ms_memory, TEXT2, 22));
    }

    static int pct(long done, long all) {
        return all <= 0 ? 0 : (int) Math.min(100, done * 100 / all);
    }

    /**
     * Before a download: enough room, and a word first when it would go over mobile data. from: the sheet it was picked in
     * (null: none), which closes only once the download begins, so another file can be picked there when it doesn't.
     */
    private void start(OnPhone.Model m, android.app.Dialog from) {
        // (only what is still to come: a model in parts may have some of them already, as after a failed download)
        long need = Math.max(0, m.size - OnPhone.progress(a, m)) + (OnPhone.backendReady(a, m) ? 0 : 300L * 1024 * 1024);
        long free = Linux.root(a).getUsableSpace();
        if (free < need + 500L * 1024 * 1024) {
            android.widget.Toast.makeText(a, a.getString(R.string.onphone_no_space, Formatter.formatShortFileSize(a, need),
                    Formatter.formatShortFileSize(a, free)), android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        android.net.ConnectivityManager cm = a.getSystemService(android.net.ConnectivityManager.class);
        if (cm != null && cm.isActiveNetworkMetered()) {
            confirmSheet(a, a.getString(R.string.onphone_metered_title), a.getString(R.string.onphone_metered_text, m.name,
                    Formatter.formatShortFileSize(a, need)), a.getString(R.string.onphone_download), false, true, () -> go(m, from));
            return;
        }
        go(m, from);
    }

    private void go(OnPhone.Model m, android.app.Dialog from) {
        if (!Linux.installed(a)) {
            android.widget.Toast.makeText(a, R.string.helper_linux_missing, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (from != null) from.dismiss();
        // (new: from here on it is in the list, whatever comes of the download; not when another one began meanwhile)
        if (m.own && busy == null && OnPhone.model(m.id) == null) {
            OwnModels.keep(a, m);
            showOwn();
        }
        begin(a, m, () -> {
            if (shown && !a.isFinishing()) build();
        });
        build();
        main.postDelayed(tick, 1000);
    }

    static void begin(android.content.Context c, OnPhone.Model m, Runnable done) {
        if (busy != null) return;
        busy = m.id;
        failed.remove(m.id);
        if (m.own) failed.remove(OwnModels.NEW);
        OnPhone.cancelled = false;
        final android.content.Context app = c.getApplicationContext();
        if (Edition.ON_DEMAND_SERVICE) CoreService.need(app, CoreService.Why.DOWNLOAD, m.id,
                app.getString(R.string.account_downloading, m.name));
        new Thread(() -> {
            try {
                String err = OnPhone.download(app, m);
                if (err != null && !OnPhone.downloaded(app, m) && !OnPhone.cancelled) {
                    if (OnPhone.model(m.id) != null) failed.put(m.id, err);
                    else failed.put(OwnModels.NEW, m.name + "\n" + err); // (not a model to chat with: it left the list)
                }
            } finally {
                busy = null;
                if (Edition.ON_DEMAND_SERVICE) CoreService.release(app, CoreService.Why.DOWNLOAD, m.id);
                app.getMainExecutor().execute(done);
            }
        }, "onphone-download").start();
    }
}
