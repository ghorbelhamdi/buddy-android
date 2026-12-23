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
    /** With the paragraph on what these models are (the tab says it its own way). */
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
        if (intro) { // what these models are, at a glance (it was a paragraph)
            LinearLayout facts = row(a);
            facts.setGravity(Gravity.TOP);
            int[][] f = {{R.drawable.ms_lock, R.string.onphone_fact_private}, {R.drawable.bd_offline, R.string.onphone_fact_offline},
                    {R.drawable.bd_bolt, R.string.onphone_fact_simple}};
            for (int i = 0; i < f.length; i++) {
                LinearLayout t = column(a);
                t.setGravity(Gravity.CENTER_HORIZONTAL);
                t.setBackground(rounded(a, CARD, 14));
                t.setPaddingRelative(dp(a, 8), dp(a, 12), dp(a, 8), dp(a, 12));
                t.addView(icon(a, f[i][0], OK, 20));
                TextView ft = text(a, a.getString(f[i][1]), 12, TEXT2);
                ft.setGravity(Gravity.CENTER);
                ft.setPaddingRelative(0, dp(a, 8), 0, 0);
                t.addView(ft, full());
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
                if (i > 0) tp.setMarginStart(dp(a, 8));
                facts.addView(t, tp);
            }
            body.addView(facts, full());
            TextView hint = text(a, a.getString(R.string.onphone_pick_hint), 12, MUTED);
            hint.setPaddingRelative(dp(a, 4), dp(a, 10), dp(a, 4), 0);
            body.addView(hint, full());
        }

        boolean sd = Edition.DOWNLOADED_NATIVE && OnPhone.snapdragon();
        String ran = OnPhone.ranOn(a);
        body.addView(header(a.getString(R.string.onphone_runs_on), Edition.DOWNLOADED_NATIVE && !sd || ran.isEmpty() ? null : a.getString(R.string.onphone_ran_on, label(ran))), full());
        // why the NPU and GPU are off: an old graphics driver, an older Snapdragon, or not a Snapdragon
        int why = OnPhone.plainOnly() ? R.string.onphone_old_driver
                : OnPhone.qualcomm() && !OnPhone.i8mm() ? R.string.onphone_old_snapdragon : R.string.onphone_not_snapdragon;
        Object[][] devs = {{"auto", a.getString(R.string.onphone_dev_auto), R.drawable.ms_auto_awesome},
                {"npu", a.getString(R.string.onphone_dev_npu), R.drawable.ms_memory},
                {"gpu", a.getString(R.string.onphone_dev_gpu), R.drawable.bd_gpu}, {"cpu", a.getString(R.string.onphone_dev_cpu), R.drawable.bd_cpu}};
        // Qwen4 runs on Buddy's own engine, which can use the GPU of other phones too: the pick holds for it there
        // (in Buddy Code it is the only engine, so its choices show before Qwen4 is downloaded too, without the NPU)
        OnPhone.Model q = sd ? null : OnPhone.model(BuddyEngine.ID);
        boolean own = !Edition.DOWNLOADED_NATIVE || q != null && OnPhone.downloaded(a, q) && OnPhone.buddyEngine(a, q);
        String picked = sd || own ? OnPhone.device(a) : "cpu";
        LinearLayout box = row(a);
        box.setPaddingRelative(dp(a, 4), dp(a, 4), dp(a, 4), dp(a, 4));
        box.setBackground(rounded(a, CARD, 16));
        for (Object[] o : devs) {
            String id = (String) o[0];
            if (!Edition.DOWNLOADED_NATIVE && "npu".equals(id)) continue;
            boolean on = id.equals(picked), off = !on && !sd && !(own ? !"npu".equals(id) : "cpu".equals(id));
            LinearLayout cell = column(a);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPaddingRelative(dp(a, 2), dp(a, 9), dp(a, 2), dp(a, 8));
            if (on) cell.setBackground(rounded(a, CARD2, 12));
            else cell.setBackgroundResource(ripple(a, false));
            cell.addView(icon(a, (Integer) o[2], on ? ACCENT_TEXT : MUTED, 20));
            TextView dl = single(text(a, (String) o[1], 13, on ? TEXT : MUTED));
            dl.setTypeface(sans(a, on ? 600 : 500));
            dl.setGravity(Gravity.CENTER);
            dl.setPaddingRelative(0, dp(a, 4), 0, 0);
            cell.addView(dl, full());
            if (off) cell.setAlpha(0.38f);
            cell.setContentDescription((String) o[1]);
            cell.setSelected(on);
            cell.setOnClickListener(v -> {
                if (off) android.widget.Toast.makeText(a, why, android.widget.Toast.LENGTH_LONG).show();
                else if (!on) {
                    OnPhone.setDevice(a, id);
                    build();
                }
            });
            box.addView(cell, weight1());
        }
        body.addView(box, full());
        TextView ri = text(a, own ? a.getString(R.string.onphone_runs_on_own) : !sd ? a.getString(why) : a.getString(R.string.onphone_runs_on_info), 12, MUTED);
        ri.setPaddingRelative(dp(a, 4), dp(a, 8), dp(a, 4), 0);
        body.addView(ri, full());

        LinearLayout tg = group(a);
        tg.addView(iconSwitchRow(a, R.drawable.bd_think, EngineUi.AMBER, a.getString(R.string.onphone_think),
                a.getString(R.string.onphone_think_short), OnPhone.think(a), on -> OnPhone.setThink(a, on)), full());
        LinearLayout.LayoutParams tgp = full();
        tgp.topMargin = dp(a, 16);
        body.addView(tg, tgp);

        if (OnPhone.warmable(a)) { // Qwen4 on the GPU: is a new chat ready to start, and how warm the phone may get
            body.addView(header(a.getString(R.string.onphone_qwen_section), null), full());
            ready = new EngineUi.ReadyCard(a, CARD);
            body.addView(ready.view, full());
            heat = new EngineUi.HeatCard(a, CARD);
            heat.update(OnPhone.progress(a));
            LinearLayout.LayoutParams hp = full();
            hp.topMargin = dp(a, 10);
            body.addView(heat.view, hp);
            if (Edition.FULL) body.addView(freeRow(), hp); // (closing other apps takes background mode's helper)
            if (shown) main.postDelayed(live, 1000);
        }

        body.addView(header(a.getString(R.string.onphone_models), a.getString(R.string.onphone_free_space,
                Formatter.formatShortFileSize(a, Linux.root(a).getUsableSpace()))), full());
        boolean first = true;
        for (OnPhone.Model m : OnPhone.MODELS) {
            if (!OnPhone.offered(a, m)) continue;
            LinearLayout.LayoutParams mp = full();
            if (!first) mp.topMargin = dp(a, 10);
            first = false;
            body.addView(modelCard(m), mp);
        }

        TextView src = text(a, downloadNote(a, a.getString(R.string.onphone_source, OnPhone.ENGINE)), 12, MUTED);
        src.setPaddingRelative(dp(a, 4), dp(a, 16), dp(a, 4), 0);
        body.addView(src, full());
    }

    /** A section's label, with a quiet fact at its end (or none). */
    private View header(String label, String fact) {
        LinearLayout h = row(a);
        h.setPaddingRelative(dp(a, 4), dp(a, 20), dp(a, 4), dp(a, 8));
        TextView l = text(a, label, 13, MUTED);
        l.setTypeface(sans(a, 600));
        h.addView(l, weight1());
        if (fact != null) h.addView(single(text(a, fact, 12, MUTED)));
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

    /** A model as a card of its own: what it is, whether it is on the phone, its size and licence. */
    private View modelCard(OnPhone.Model m) {
        LinearLayout r = column(a);
        r.setBackground(rounded(a, CARD, 18));
        r.setPaddingRelative(dp(a, 14), dp(a, 14), dp(a, 14), dp(a, 14));
        boolean have = OnPhone.downloaded(a, m), going = m.id.equals(busy);
        boolean free = busy == null && !Parakeet.busy; // one download at a time, Parakeet's (Settings → Voice) included
        boolean bad = failed.containsKey(m.id) && !have && !going;
        LinearLayout head = row(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(tintTile(a, R.drawable.bd_cube, have ? OK : ACCENT_TEXT));
        LinearLayout names = column(a);
        TextView name = text(a, m.name, 16, TEXT);
        name.setTypeface(sans(a, 600));
        names.addView(name);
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
            sl.addView(text(a, status, 12, bad ? ERR : have ? OK : MUTED), weight1());
            LinearLayout.LayoutParams slp = full();
            slp.topMargin = dp(a, 2);
            names.addView(sl, slp);
        }
        head.addView(names, weight1());
        Button b = going ? outlinedButton(a, a.getString(R.string.onphone_cancel), TEXT)
                : have ? button(a, a.getString(R.string.onphone_delete), false)
                : button(a, a.getString(R.string.onphone_download), free);
        if (have && !going) {
            b.setTextColor(ERR);
            b.setBackground(rounded(a, ERR_SOFT, 12));
        }
        b.setEnabled(going || have || free);
        b.setOnClickListener(v -> {
            if (going) {
                OnPhone.cancel(a);
            } else if (have) {
                confirmSheet(a, a.getString(R.string.onphone_delete_title, m.name), a.getString(R.string.onphone_delete_text),
                        a.getString(R.string.onphone_delete), true, () -> {
                            OnPhone.delete(a, m);
                            build();
                        });
            } else if (OnPhone.untested(a, m) != 0) {
                confirmSheet(a, a.getString(R.string.onphone_untested_title, m.name), a.getString(OnPhone.untested(a, m)),
                        a.getString(R.string.onphone_download), false, () -> start(m));
            } else {
                start(m);
            }
        });
        head.addView(b, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(a, 44)));
        r.addView(head, full());
        TextView note = text(a, a.getString(m.note), 13, TEXT2);
        note.setPaddingRelative(0, dp(a, 10), 0, 0);
        r.addView(note, full());
        int untested = OnPhone.untested(a, m);
        if (untested != 0) {
            TextView warn = text(a, a.getString(untested), 13, EngineUi.AMBER);
            warn.setPaddingRelative(0, dp(a, 8), 0, 0);
            r.addView(warn, full());
        }
        // its size and licence; while it downloads, how far that is (a bar of each model's size beside the largest's
        // stood here: it said nothing the number doesn't)
        if (going) {
            // (the engine comes first when it isn't there yet: that download's progress then, as the line above says)
            float done = (OnPhone.backendReady(a, m) ? pct(OnPhone.progress(a, m), m.size)
                    : pct(OnPhone.engineProgress(a), OnPhone.engineSize())) / 100f;
            EngineUi.SegBar bar = new EngineUi.SegBar(a);
            bar.set(new float[]{done, 1 - done}, new int[]{ACCENT, CARD2});
            LinearLayout.LayoutParams barP = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 6));
            barP.topMargin = dp(a, 12);
            r.addView(bar, barP);
        }
        TextView size = monoText(a, a.getString(R.string.onphone_size_license,
                Formatter.formatShortFileSize(a, m.size), m.license), 12, MUTED);
        size.setPaddingRelative(0, dp(a, 10), 0, 0);
        r.addView(size, full());
        long kept = have || going ? 0 : OnPhone.progress(a, m); // a download that stopped: its files can go too
        if (kept > 0) {
            Button rm = button(a, a.getString(R.string.onphone_delete_part, Formatter.formatShortFileSize(a, kept)), false);
            rm.setTextColor(ERR);
            rm.setBackground(rounded(a, ERR_SOFT, 12));
            rm.setOnClickListener(v -> confirmSheet(a, a.getString(R.string.onphone_delete_title, m.name),
                    a.getString(R.string.onphone_delete_text), a.getString(R.string.onphone_delete), true, () -> {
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
        r.setBackground(rounded(a, CARD, 18));
        r.setPaddingRelative(dp(a, 16), dp(a, 14), dp(a, 12), dp(a, 14));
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
                    Formatter.formatShortFileSize(a, need)), a.getString(R.string.onphone_download), false, () -> go(m));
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
