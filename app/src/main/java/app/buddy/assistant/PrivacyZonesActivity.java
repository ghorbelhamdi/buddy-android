package app.buddy.assistant;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static app.buddy.assistant.Ui.*;

/**
 * Per-app privacy zones: lets the user mark screen rectangles, auto-mask sensitive fields,
 * and add keyword/view-ID filters that Buddy redacts before sending screen content to an agent.
 */
public class PrivacyZonesActivity extends Screen {
    private static final class App {
        String pkg, label;
        Drawable icon;
    }

    private LinearLayout topBar;
    private LinearLayout body;
    private String pkg;
    private String appLabel;

    private PrivacyZones.AppConfig cfg;
    private ZoneCanvasView canvasView;
    private LinearLayout zonesList;
    private Flow keywordsFlow;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        pkg = getIntent().getStringExtra("pkg");
        appLabel = getIntent().getStringExtra("label");

        LinearLayout root = column(this);
        root.setBackgroundColor(BG);

        topBar = row(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        root.addView(topBar, full());

        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 20), dp(this, 4), dp(this, 20), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pkg != null && !pkg.isEmpty()) {
            renderEditor();
        } else {
            renderApps();
        }
    }

    // ------------------------------------------------------------------ app list

    private void buildTopBar(String heading, String subtitle, View trailing) {
        topBar.removeAllViews();
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, "Back");
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        topBar.addView(back);

        LinearLayout titles = column(this);
        titles.setPaddingRelative(dp(this, 6), 0, dp(this, 8), 0);
        titles.addView(single(title(this, heading, 18)));
        if (subtitle != null && !subtitle.isEmpty()) {
            titles.addView(single(monoText(this, subtitle, 11, MUTED)));
        }
        topBar.addView(titles, weight1());
        if (trailing != null) topBar.addView(trailing);
    }

    private void renderApps() {
        buildTopBar("Privacy zones", null, null);
        body.removeAllViews();
        body.addView(text(this,
                "Hide sensitive areas, fields, or keywords in specific apps before Buddy reads the screen.",
                13, MUTED), full());

        final LinearLayout list = column(this);
        body.addView(list, gap(14));
        list.addView(spinner(this, 28), gap(16));

        new Thread(() -> {
            final List<App> apps = loadApps();
            runOnUiThread(() -> {
                if (isFinishing()) return;
                list.removeAllViews();
                fillApps(list, apps);
            });
        }, "privacy-zones-apps").start();
    }

    private List<App> loadApps() {
        PackageManager pm = getPackageManager();
        List<App> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            String p = ri.activityInfo.packageName;
            if (p.equals(getPackageName()) || !seen.add(p)) continue;
            App a = new App();
            a.pkg = p;
            a.label = String.valueOf(ri.loadLabel(pm));
            a.icon = ri.loadIcon(pm);
            out.add(a);
        }
        out.sort((x, y) -> {
            boolean hx = PrivacyZones.hasRules(this, x.pkg);
            boolean hy = PrivacyZones.hasRules(this, y.pkg);
            if (hx != hy) return hx ? -1 : 1;
            return x.label.compareToIgnoreCase(y.label);
        });
        return out;
    }

    private void fillApps(LinearLayout list, List<App> apps) {
        for (final App a : apps) {
            LinearLayout r = row(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(0, dp(this, 8), 0, dp(this, 8));
            r.setBackgroundResource(ripple(this, false));

            ImageView ic = new ImageView(this);
            ic.setImageDrawable(a.icon);
            r.addView(ic, new LinearLayout.LayoutParams(dp(this, 32), dp(this, 32)));

            LinearLayout names = column(this);
            names.addView(single(text(this, a.label, 14, TEXT)));
            String sub = PrivacyZones.summary(this, a.pkg);
            if (sub == null || sub.isEmpty()) sub = a.pkg;
            names.addView(single(text(this, sub, 12, MUTED)));
            LinearLayout.LayoutParams np = weight1();
            np.leftMargin = np.rightMargin = dp(this, 10);
            r.addView(names, np);

            r.setOnClickListener(v -> startActivity(new Intent(this, PrivacyZonesActivity.class)
                    .putExtra("pkg", a.pkg)
                    .putExtra("label", a.label)));
            list.addView(r, full());
        }
    }

    // ------------------------------------------------------------------ zone editor

    private void renderEditor() {
        cfg = PrivacyZones.get(this, pkg);
        String heading = appLabel != null && !appLabel.isEmpty() ? appLabel : resolveLabel(pkg);

        Button clearBtn = button(this, "Clear", false);
        clearBtn.setOnClickListener(v -> {
            cfg.zones.clear();
            cfg.keywords.clear();
            cfg.maskSensitive = false;
            save();
            renderEditor();
        });
        buildTopBar(heading, pkg, clearBtn);

        body.removeAllViews();

        body.addView(switchRow(this, "Auto-mask sensitive fields",
                "Redact password, PIN, OTP, and card fields automatically",
                cfg.maskSensitive, on -> {
                    cfg.maskSensitive = on;
                    save();
                }), full());

        body.addView(title(this, "Screen zones", 15), gap(16));
        body.addView(text(this, "Drag on the screen preview to mask a region, or pick a preset.", 12, MUTED), gap(4));

        canvasView = new ZoneCanvasView();
        LinearLayout.LayoutParams cp = wrap();
        cp.gravity = Gravity.CENTER_HORIZONTAL;
        cp.topMargin = dp(this, 12);
        body.addView(canvasView, cp);

        Flow presets = new Flow(this, 8);
        addPreset(presets, "Top 25%", 0f, 0f, 1f, 0.25f);
        addPreset(presets, "Middle", 0f, 0.25f, 1f, 0.75f);
        addPreset(presets, "Bottom 25%", 0f, 0.75f, 1f, 1f);
        addPreset(presets, "Full screen", 0f, 0f, 1f, 1f);

        Button undoBtn = button(this, "Undo", false);
        undoBtn.setOnClickListener(v -> {
            if (!cfg.zones.isEmpty()) {
                cfg.zones.remove(cfg.zones.size() - 1);
                save();
                refreshZones();
            }
        });
        presets.addView(undoBtn);
        body.addView(presets, gap(12));

        body.addView(title(this, "Active zones", 15), gap(18));
        zonesList = column(this);
        body.addView(zonesList, gap(6));
        refreshZones();

        body.addView(title(this, "Sensitive keywords / view IDs", 15), gap(20));
        body.addView(text(this, "Mask any node whose text, description, or view ID contains these terms.", 12, MUTED), gap(4));

        LinearLayout addRow = row(this);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        final EditText et = new EditText(this);
        caret(et);
        et.setHint("Keyword or view ID");
        et.setHintTextColor(MUTED);
        et.setTextColor(TEXT);
        et.setTextSize(14);
        et.setSingleLine(true);
        et.setBackground(outlined(this, CARD, 10, OUTLINE, 1));
        et.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        addRow.addView(et, weight1());

        Button addBtn = button(this, "Add", true);
        LinearLayout.LayoutParams ap = wrap();
        ap.setMarginStart(dp(this, 8));
        addRow.addView(addBtn, ap);
        addBtn.setOnClickListener(v -> {
            String kw = et.getText().toString().trim();
            if (kw.isEmpty()) return;
            if (!cfg.keywords.contains(kw)) {
                cfg.keywords.add(kw);
                save();
                refreshKeywords();
            }
            et.setText("");
        });
        body.addView(addRow, gap(8));

        keywordsFlow = new Flow(this, 8);
        body.addView(keywordsFlow, gap(10));
        refreshKeywords();
    }

    private void addPreset(Flow flow, String label, final float l, final float t, final float r, final float b) {
        Button btn = button(this, label, false);
        btn.setOnClickListener(v -> {
            cfg.zones.add(new PrivacyZones.Zone(l, t, r, b));
            save();
            refreshZones();
        });
        flow.addView(btn);
    }

    private void refreshZones() {
        if (canvasView != null) canvasView.invalidate();
        if (zonesList == null) return;
        zonesList.removeAllViews();
        if (cfg.zones.isEmpty()) {
            zonesList.addView(text(this, "No active zones.", 13, MUTED), full());
            return;
        }
        for (int i = 0; i < cfg.zones.size(); i++) {
            final int index = i;
            PrivacyZones.Zone z = cfg.zones.get(i);
            LinearLayout r = row(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(this, 12), dp(this, 6), dp(this, 4), dp(this, 6));
            r.setBackground(rounded(this, CARD, 12));

            String desc = String.format(Locale.US, "#%d  ·  %d%%–%d%% × %d%%–%d%%",
                    i + 1,
                    Math.round(z.left * 100), Math.round(z.right * 100),
                    Math.round(z.top * 100), Math.round(z.bottom * 100));
            r.addView(single(monoText(this, desc, 13, TEXT)), weight1());

            ImageButton del = iconButton(this, R.drawable.ms_delete, "Delete zone", MUTED);
            del.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 40), dp(this, 40)));
            del.setOnClickListener(v -> {
                if (index < cfg.zones.size()) {
                    cfg.zones.remove(index);
                    save();
                    refreshZones();
                }
            });
            r.addView(del);

            LinearLayout.LayoutParams lp = full();
            lp.topMargin = dp(this, 6);
            zonesList.addView(r, lp);
        }
    }

    private void refreshKeywords() {
        if (keywordsFlow == null) return;
        keywordsFlow.removeAllViews();
        for (final String kw : cfg.keywords) {
            TextView chip = text(this, kw + "   ✕", 13, TEXT);
            chip.setPaddingRelative(dp(this, 12), dp(this, 8), dp(this, 12), dp(this, 8));
            chip.setBackground(rounded(this, CARD2, 10));
            chip.setOnClickListener(v -> {
                cfg.keywords.remove(kw);
                save();
                refreshKeywords();
            });
            keywordsFlow.addView(chip);
        }
    }

    private void save() {
        PrivacyZones.save(this, pkg, cfg);
    }

    private String resolveLabel(String packageName) {
        try {
            PackageManager pm = getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)));
        } catch (Exception e) {
            return packageName;
        }
    }

    private LinearLayout.LayoutParams gap(int dpv) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, dpv);
        return p;
    }

    // ------------------------------------------------------------------ interactive zone canvas

    private final class ZoneCanvasView extends View {
        private final Paint frameFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint frameStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint zoneFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint zoneStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dragStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        private boolean dragging;
        private float startX, startY, curX, curY;

        ZoneCanvasView() {
            super(PrivacyZonesActivity.this);
            frameFill.setColor(CARD);
            frameFill.setStyle(Paint.Style.FILL);

            frameStroke.setColor(OUTLINE);
            frameStroke.setStyle(Paint.Style.STROKE);
            frameStroke.setStrokeWidth(dp(getContext(), 1));

            gridPaint.setColor(LINE);
            gridPaint.setStyle(Paint.Style.STROKE);
            gridPaint.setStrokeWidth(1f);

            zoneFill.setColor(ACCENT_SOFT);
            zoneFill.setStyle(Paint.Style.FILL);

            zoneStroke.setColor(ACCENT);
            zoneStroke.setStyle(Paint.Style.STROKE);
            zoneStroke.setStrokeWidth(dp(getContext(), 2));

            dragStroke.setColor(ACCENT);
            dragStroke.setStyle(Paint.Style.STROKE);
            dragStroke.setStrokeWidth(dp(getContext(), 2));
            dragStroke.setPathEffect(new DashPathEffect(new float[]{dp(getContext(), 6), dp(getContext(), 4)}, 0));

            labelPaint.setColor(ACCENT);
            labelPaint.setTextSize(dp(getContext(), 12));
            labelPaint.setTypeface(sans(getContext(), 700));
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int maxH = dp(getContext(), 340);
            int availW = MeasureSpec.getSize(widthMeasureSpec);
            int h = maxH;
            int w = h / 2; // 9:18 phone aspect ratio
            if (availW > 0 && w > availW) {
                w = availW;
                h = w * 2;
            }
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            float radius = dp(getContext(), 16);
            rect.set(1, 1, w - 1, h - 1);
            canvas.drawRoundRect(rect, radius, radius, frameFill);

            // Subtle 3x6 grid inside phone frame
            for (int c = 1; c < 3; c++) {
                float x = w * c / 3f;
                canvas.drawLine(x, 0, x, h, gridPaint);
            }
            for (int r = 1; r < 6; r++) {
                float y = h * r / 6f;
                canvas.drawLine(0, y, w, y, gridPaint);
            }

            canvas.drawRoundRect(rect, radius, radius, frameStroke);

            if (cfg != null) {
                float pad = dp(getContext(), 6);
                for (int i = 0; i < cfg.zones.size(); i++) {
                    PrivacyZones.Zone z = cfg.zones.get(i);
                    rect.set(z.left * w, z.top * h, z.right * w, z.bottom * h);
                    canvas.drawRect(rect, zoneFill);
                    canvas.drawRect(rect, zoneStroke);
                    canvas.drawText("#" + (i + 1), rect.left + pad, rect.top + labelPaint.getTextSize() + pad / 2f, labelPaint);
                }
            }

            if (dragging) {
                rect.set(Math.min(startX, curX) * w, Math.min(startY, curY) * h,
                        Math.max(startX, curX) * w, Math.max(startY, curY) * h);
                canvas.drawRect(rect, zoneFill);
                canvas.drawRect(rect, dragStroke);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return false;
            float nx = Math.max(0f, Math.min(1f, e.getX() / w));
            float ny = Math.max(0f, Math.min(1f, e.getY() / h));

            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    startX = curX = nx;
                    startY = curY = ny;
                    dragging = true;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    curX = nx;
                    curY = ny;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    if (dragging) {
                        dragging = false;
                        float l = Math.min(startX, curX), r = Math.max(startX, curX);
                        float t = Math.min(startY, curY), b = Math.max(startY, curY);
                        if (r - l > 0.03f && b - t > 0.03f) {
                            cfg.zones.add(new PrivacyZones.Zone(l, t, r, b));
                            save();
                            refreshZones();
                        } else {
                            invalidate();
                        }
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    dragging = false;
                    invalidate();
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }
    }
}
