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

import java.util.HashMap;
import java.util.Map;

import static app.buddy.assistant.Ui.*;

/**
 * The models on this phone, with what the user does with them: where a model runs, thinking, download and remove (see
 * OnPhone). One panel for the two places that show it: Add a connection's "This phone" tab, and the screen of its own
 * that a row in Agents and models opens.
 */
final class OnPhonePanel {
    /** The download in progress (one at a time), and how the last one of each model ended; outlive the screen. */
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

    /** The cards that follow the engine while the page shows (Qwen4 on the GPU): readiness, and the temperature. */
    private EngineUi.ReadyCard ready;
    private EngineUi.HeatCard heat;
    private final Runnable live = new Runnable() {
        @Override
        public void run() {
            if (ready != null) ready.update();
            if (heat != null) heat.update(OnPhone.progress(a));
            if (ready != null || heat != null) main.postDelayed(this, 1000);
        }
    };

    void build() {
        body.removeAllViews();
        ready = null;
        heat = null;
        main.removeCallbacks(live);
        if (intro) { // what these models are, in two lines
            TextView lead = text(a, a.getString(R.string.onphone_lead), 15, TEXT2);
            lead.setPaddingRelative(dp(a, 4), 0, dp(a, 4), 0);
            body.addView(lead, full());
        }
        // Without a model, the models come first: there is nothing to run yet. With one, people come back for how it
        // runs, so that is on top, and the models start with the ones that are here.
        boolean any = !OnPhone.downloaded(a).isEmpty();
        if (any) runs();
        if (OnPhone.warmable(a)) { // Qwen4 on the GPU: is a new chat ready to start, and how warm the phone may get
            body.addView(header(a.getString(R.string.onphone_qwen_section), null), full());
            ready = new EngineUi.ReadyCard(a, CARD);
            body.addView(ready.view, full());
            heat = new EngineUi.HeatCard(a, CARD);
            heat.update(OnPhone.progress(a));
            LinearLayout.LayoutParams hp = full();
            hp.topMargin = dp(a, 10);
            body.addView(heat.view, hp);
            if (shown) main.postDelayed(live, 1000);
        }
        models(any);
        if (OnPhone.warmable(a) && Edition.FULL) { // (closing other apps takes background mode's helper)
            LinearLayout.LayoutParams fp = full();
            fp.topMargin = dp(a, 20);
            body.addView(freeRow(), fp);
        }
        if (!any) runs();

        if (intro) quiet(a.getString(R.string.onphone_pick_hint), 16); // where a chat picks one of them
        quiet(downloadNote(a, a.getString(R.string.onphone_source, OnPhone.ENGINE)), intro ? 8 : 16);
        Map<String, StringBuilder> by = new java.util.LinkedHashMap<>(); // who made them, and their licences
        for (OnPhone.Model m : OnPhone.MODELS) {
            if (!OnPhone.offered(a, m)) continue;
            StringBuilder s = by.get(m.license);
            if (s == null) by.put(m.license, new StringBuilder(m.name));
            else s.append(", ").append(m.name);
        }
        for (Map.Entry<String, StringBuilder> l : by.entrySet()) quiet(l.getValue() + ": " + l.getKey(), 8);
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

    /** The models: the one to start with on its own while there is none, else the ones on the phone first. */
    private void models(boolean any) {
        OnPhone.Model start = any ? null : startWith();
        if (start != null) {
            body.addView(header(a.getString(R.string.onphone_start_with), null), full());
            LinearLayout g = rowGroup(a, CARD, 16);
            g.addView(modelRow(start, true), full());
            body.addView(g, full());
        }
        LinearLayout g = rowGroup(a, CARD, 16);
        for (int pass = 0; pass < 2; pass++) {
            for (OnPhone.Model m : OnPhone.MODELS) {
                if (m == start || !OnPhone.offered(a, m) || OnPhone.downloaded(a, m) != (pass == 0)) continue;
                g.addView(modelRow(m, false), full());
            }
        }
        if (g.getChildCount() == 0) return;
        body.addView(header(a.getString(start != null ? R.string.onphone_others : R.string.onphone_models),
                a.getString(R.string.onphone_free_short, Formatter.formatShortFileSize(a, Linux.root(a).getUsableSpace()))), full());
        body.addView(g, full());
    }

    /** "How they run": where (its choices in a sheet), and thinking. */
    private void runs() {
        body.addView(header(a.getString(R.string.onphone_how), null), full());
        LinearLayout g = rowGroup(a, CARD, 16);
        String picked = OnPhone.snapdragon() && Edition.DOWNLOADED_NATIVE || ownEngine() ? OnPhone.device(a) : "cpu";
        String ran = OnPhone.ranOn(a), sub;
        if (!(Edition.DOWNLOADED_NATIVE && OnPhone.snapdragon()) && !ownEngine()) sub = a.getString(whyCpu());
        else if (!ran.isEmpty() && (!Edition.DOWNLOADED_NATIVE || OnPhone.snapdragon())) sub = a.getString(R.string.onphone_ran_on, label(ran));
        else sub = "auto".equals(picked) ? a.getString(R.string.onphone_auto_sub) : null;
        g.addView(linkRow(a, a.getString(R.string.onphone_runs_on), sub, deviceName(picked), v -> deviceSheet(picked)), full());
        g.addView(switchRow(a, a.getString(R.string.onphone_think), a.getString(R.string.onphone_think_short),
                OnPhone.think(a), on -> OnPhone.setThink(a, on)), full());
        body.addView(g, full());
    }

    /** Why the NPU and GPU are off: an old graphics driver, an older Snapdragon, or not a Snapdragon. */
    private static int whyCpu() {
        return OnPhone.plainOnly() ? R.string.onphone_old_driver
                : OnPhone.qualcomm() && !OnPhone.i8mm() ? R.string.onphone_old_snapdragon : R.string.onphone_not_snapdragon;
    }

    /**
     * Qwen4 runs on Buddy's own engine, which can use the GPU of other phones too: the pick holds for it there (in Buddy
     * Code it is the only engine, so its choices show before Qwen4 is downloaded too, without the NPU).
     */
    private boolean ownEngine() {
        if (!Edition.DOWNLOADED_NATIVE) return true;
        OnPhone.Model q = OnPhone.snapdragon() ? null : OnPhone.model(BuddyEngine.ID);
        return q != null && OnPhone.downloaded(a, q) && OnPhone.buddyEngine(a, q);
    }

    private String deviceName(String id) {
        return a.getString("auto".equals(id) ? R.string.onphone_dev_auto : "npu".equals(id) ? R.string.onphone_dev_npu
                : "gpu".equals(id) ? R.string.onphone_dev_gpu : R.string.onphone_dev_cpu);
    }

    /** Where the models run: Auto, NPU, GPU or CPU; one this phone can't use is grey and says why when it's tapped. */
    private void deviceSheet(String picked) {
        boolean sd = Edition.DOWNLOADED_NATIVE && OnPhone.snapdragon(), own = ownEngine();
        LinearLayout c = column(a);
        String info = a.getString(own ? R.string.onphone_runs_on_own : sd ? R.string.onphone_runs_on_info : whyCpu());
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

    /** A model's row: its name and size, its state, its one button, and what it is good for. */
    private View modelRow(OnPhone.Model m, boolean start) {
        LinearLayout r = column(a);
        r.setPaddingRelative(dp(a, 16), dp(a, 14), dp(a, 16), dp(a, 14));
        boolean have = OnPhone.downloaded(a, m), going = m.id.equals(busy);
        boolean free = busy == null && !Parakeet.busy; // one download at a time, Parakeet's (Settings → Voice) included
        boolean bad = failed.containsKey(m.id) && !have && !going;
        LinearLayout head = row(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(tintTile(a, R.drawable.bd_cube, have ? OK : ACCENT_TEXT));
        LinearLayout names = column(a);
        names.setPaddingRelative(0, 0, dp(a, 10), 0);
        names.addView(title(a, m.name, 15));
        TextView size = text(a, Formatter.formatShortFileSize(a, m.size), 13, MUTED);
        size.setPaddingRelative(0, dp(a, 1), 0, 0);
        names.addView(size);
        String status = null;
        if (going) {
            status = OnPhone.backendReady(a, m) ? a.getString(R.string.onphone_downloading, pct(OnPhone.progress(a, m), m.size))
                    : a.getString(R.string.onphone_engine_downloading, pct(OnPhone.engineProgress(a), OnPhone.engineSize()));
        } else if (have) {
            status = a.getString(R.string.onphone_downloaded);
        } else if (bad) {
            status = a.getString(R.string.onphone_failed, failed.get(m.id));
        }
        if (status != null) {
            LinearLayout sl = row(a);
            if (have && !going) {
                android.widget.ImageView ck = icon(a, R.drawable.ms_check, OK, 14);
                ((LinearLayout.LayoutParams) ck.getLayoutParams()).setMarginEnd(dp(a, 4));
                sl.addView(ck);
            }
            sl.addView(text(a, status, 13, bad ? ERR : have ? OK : MUTED), weight1());
            LinearLayout.LayoutParams slp = full();
            slp.topMargin = dp(a, 2);
            names.addView(sl, slp);
        }
        head.addView(names, weight1());
        Button b = going ? outlinedButton(a, a.getString(R.string.onphone_cancel), TEXT)
                : have ? dangerButton(a, a.getString(R.string.onphone_delete))
                : button(a, a.getString(R.string.onphone_get), start && free); // (one orange button on the page)
        b.setMinimumWidth(dp(a, 72));
        b.setContentDescription(b.getText() + ", " + m.name);
        b.setEnabled(going || have || free);
        b.setOnClickListener(v -> {
            if (going) {
                OnPhone.cancel(a);
            } else if (have) {
                confirmSheet(a, a.getString(R.string.onphone_delete_title, m.name), a.getString(R.string.onphone_delete_text),
                        a.getString(R.string.onphone_delete), true, true, () -> {
                            OnPhone.delete(a, m);
                            build();
                        });
            } else if (OnPhone.untested(a, m) != 0) {
                confirmSheet(a, a.getString(R.string.onphone_untested_title, m.name), a.getString(OnPhone.untested(a, m)),
                        a.getString(R.string.onphone_download), false, true, () -> start(m));
            } else {
                start(m);
            }
        });
        head.addView(b, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(a, 44)));
        r.addView(head, full());
        TextView note = text(a, a.getString(m.note), 14, TEXT2);
        note.setPaddingRelative(0, dp(a, 8), 0, 0);
        r.addView(note, full());
        int untested = OnPhone.untested(a, m);
        if (untested != 0) {
            TextView warn = text(a, a.getString(untested), 13, WARN);
            warn.setPaddingRelative(0, dp(a, 8), 0, 0);
            r.addView(warn, full());
        }
        if (going) { // how far the download is
            // (the engine comes first when it isn't there yet: that download's progress then, as the line above says)
            float done = (OnPhone.backendReady(a, m) ? pct(OnPhone.progress(a, m), m.size)
                    : pct(OnPhone.engineProgress(a), OnPhone.engineSize())) / 100f;
            EngineUi.SegBar bar = new EngineUi.SegBar(a);
            bar.set(new float[]{done, 1 - done}, new int[]{ACCENT, CARD2});
            LinearLayout.LayoutParams barP = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 6));
            barP.topMargin = dp(a, 12);
            r.addView(bar, barP);
        }
        long kept = have || going ? 0 : OnPhone.progress(a, m); // a download that stopped: its files can go too
        if (kept > 0) {
            Button rm = dangerButton(a, a.getString(R.string.onphone_delete_part, Formatter.formatShortFileSize(a, kept)));
            rm.setOnClickListener(v -> confirmSheet(a, a.getString(R.string.onphone_delete_title, m.name),
                    a.getString(R.string.onphone_delete_text), a.getString(R.string.onphone_delete), true, true, () -> {
                        if (m.id.equals(busy)) return; // (it went on downloading meanwhile)
                        failed.remove(m.id);
                        OnPhone.delete(a, m);
                        build();
                    }));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(a, 44));
            rp.topMargin = dp(a, 10);
            r.addView(rm, rp);
        }
        return r;
    }

    /** Free memory now, and a button that closes the apps resting in the background (see OnPhone.freeBackground). */
    private View freeRow() {
        LinearLayout r = row(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setBackground(rounded(a, CARD, 20));
        r.setPaddingRelative(dp(a, 16), dp(a, 14), dp(a, 16), dp(a, 14));
        LinearLayout t = column(a);
        t.addView(title(a, a.getString(R.string.onphone_free_title), 15));
        final TextView sub = text(a, "", 13, MUTED);
        t.addView(sub);
        r.addView(t, weight1());
        final Runnable paint = () -> sub.setText(a.getString(R.string.onphone_free_now,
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
        r.addView(b, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(a, 44)));
        return r;
    }

    private static int pct(long done, long all) {
        return all <= 0 ? 0 : (int) Math.min(100, done * 100 / all);
    }

    /** Before a download: enough room, and a word first when it would go over mobile data. */
    private void start(OnPhone.Model m) {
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
                    Formatter.formatShortFileSize(a, need)), a.getString(R.string.onphone_download), false, true, () -> go(m));
            return;
        }
        go(m);
    }

    private void go(OnPhone.Model m) {
        if (!Linux.installed(a)) {
            android.widget.Toast.makeText(a, R.string.helper_linux_missing, android.widget.Toast.LENGTH_LONG).show();
            return;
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
        OnPhone.cancelled = false;
        final android.content.Context app = c.getApplicationContext();
        if (Edition.ON_DEMAND_SERVICE) CoreService.need(app, CoreService.Why.DOWNLOAD, m.id,
                app.getString(R.string.account_downloading, m.name));
        new Thread(() -> {
            try {
                String err = OnPhone.download(app, m);
                if (err != null && !OnPhone.downloaded(app, m) && !OnPhone.cancelled) failed.put(m.id, err);
            } finally {
                busy = null;
                if (Edition.ON_DEMAND_SERVICE) CoreService.release(app, CoreService.Why.DOWNLOAD, m.id);
                app.getMainExecutor().execute(done);
            }
        }, "onphone-download").start();
    }
}
