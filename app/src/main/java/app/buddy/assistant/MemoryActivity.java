package app.buddy.assistant;

import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.buddy.assistant.memory.MemoryManager;
import app.buddy.assistant.memory.MemoryModels.Category;
import app.buddy.assistant.memory.MemoryModels.MemoryDraft;
import app.buddy.assistant.memory.MemoryModels.MemoryItem;
import app.buddy.assistant.memory.MemoryModels.SaveOutcome;
import app.buddy.assistant.memory.MemoryModels.SaveResult;
import app.buddy.assistant.memory.MemoryModels.SourceTrust;
import app.buddy.assistant.memory.MemoryModels.Status;

import static app.buddy.assistant.Ui.*;

/**
 * Settings screen for Buddy's persistent SQLite + FTS5 memory system:
 * list, search, filter by Personal/Project/Agent/Review, approve/reject quarantined items,
 * add, edit, pin, delete, clear shown, and toggle memory & automatic extraction.
 */
public class MemoryActivity extends Screen {
    private static final int LIST_LIMIT = 500;
    private static final int REQ_EXPORT_JSON = 4101;
    private static final int REQ_EXPORT_MD = 4102;
    private static final int REQ_IMPORT = 4103;
    private static final int MAX_IMPORT_BYTES = 4 * 1024 * 1024;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "memory-ui");
        t.setDaemon(true);
        return t;
    });

    private enum Filter { ALL, PERSONAL, PROJECT, AGENT, REVIEW }

    private Filter activeFilter = Filter.ALL;
    private String searchQuery = "";
    private int loadGen;
    private int pendingCount;
    private List<MemoryItem> shown = new ArrayList<>();

    private TextView summaryText;
    private TextView emptyText;
    private Button clearButton;
    private LinearLayout chipsRow;
    private LinearLayout listBox;
    private View autoExtractRow;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);

        LinearLayout root = column(this);
        root.setBackgroundColor(BG);

        // Top bar
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 8), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView heading = title(this, getString(R.string.memory_title), 18);
        heading.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(heading, weight1());
        ImageButton addBtn = iconButton(this, R.drawable.ms_add, getString(R.string.memory_add));
        addBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        addBtn.setOnClickListener(v -> showEditorSheet(null));
        top.addView(addBtn);
        ImageButton moreBtn = iconButton(this, R.drawable.ms_more_vert, getString(R.string.memory_export_import));
        moreBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        moreBtn.setOnClickListener(v -> showExportImportSheet());
        top.addView(moreBtn);
        root.addView(top, full());

        ScrollView sv = new ScrollView(this);
        LinearLayout body = column(this);
        body.setPaddingRelative(dp(this, 16), dp(this, 4), dp(this, 16), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        // Toggles card
        LinearLayout toggles = group(this);
        LinearLayout enabledRow = switchRow(
                this,
                getString(R.string.memory_enabled),
                getString(R.string.memory_enabled_info),
                Prefs.memoryEnabled(this),
                on -> {
                    Prefs.setMemoryEnabled(this, on);
                    updateAutoExtractEnabled(on);
                }
        );
        addToGroup(this, toggles, enabledRow, 16);

        autoExtractRow = switchRow(
                this,
                getString(R.string.memory_auto_extract),
                getString(R.string.memory_auto_extract_info),
                Prefs.memoryAutoExtract(this),
                on -> Prefs.setMemoryAutoExtract(this, on)
        );
        addToGroup(this, toggles, autoExtractRow, 16);
        updateAutoExtractEnabled(Prefs.memoryEnabled(this));
        body.addView(toggles, full());

        // Summary line
        summaryText = text(this, "", 13, MUTED);
        summaryText.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 6));
        body.addView(summaryText, full());

        // Search input
        EditText search = makeInput(getString(R.string.memory_search_hint), false);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                searchQuery = s == null ? "" : s.toString().trim();
                reload();
            }
        });
        LinearLayout.LayoutParams sp = full();
        sp.topMargin = dp(this, 4);
        body.addView(search, sp);

        // Filter chips
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        chipsRow = row(this);
        chipsRow.setPaddingRelative(0, dp(this, 12), 0, dp(this, 8));
        hsv.addView(chipsRow);
        body.addView(hsv, full());

        // List container
        listBox = column(this);
        body.addView(listBox, full());

        emptyText = text(this, "", 14, MUTED);
        emptyText.setGravity(Gravity.CENTER);
        emptyText.setPaddingRelative(dp(this, 16), dp(this, 28), dp(this, 16), dp(this, 28));
        emptyText.setVisibility(View.GONE);
        body.addView(emptyText, full());

        clearButton = outlinedButton(this, getString(R.string.memory_clear), ERR);
        clearButton.setOnClickListener(v -> confirmClearShown());
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 48));
        cp.topMargin = dp(this, 16);
        body.addView(clearButton, cp);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame));

        renderChips();
        reload();
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    private void updateAutoExtractEnabled(boolean memoryOn) {
        if (autoExtractRow != null) {
            autoExtractRow.setAlpha(memoryOn ? 1f : 0.45f);
            autoExtractRow.setEnabled(memoryOn);
            autoExtractRow.setClickable(memoryOn);
        }
    }

    private void renderChips() {
        chipsRow.removeAllViews();
        addChip(Filter.ALL, getString(R.string.memory_filter_all));
        addChip(Filter.PERSONAL, getString(R.string.memory_filter_personal));
        addChip(Filter.PROJECT, getString(R.string.memory_filter_project));
        addChip(Filter.AGENT, getString(R.string.memory_filter_agent));
        addChip(Filter.REVIEW, getString(R.string.memory_filter_review, pendingCount));
    }

    private void addChip(final Filter f, String label) {
        boolean selected = activeFilter == f;
        TextView tv = text(this, label, 13, selected ? ON_ACCENT : TEXT);
        tv.setTypeface(sans(this, 600));
        tv.setPaddingRelative(dp(this, 14), dp(this, 8), dp(this, 14), dp(this, 8));
        tv.setBackground(selected ? rounded(this, ACCENT, 16) : outlined(this, CARD, 16, OUTLINE, 1));
        tv.setOnClickListener(v -> {
            if (activeFilter != f) {
                activeFilter = f;
                renderChips();
                reload();
            }
        });
        LinearLayout.LayoutParams lp = wrap();
        lp.setMarginEnd(dp(this, 8));
        chipsRow.addView(tv, lp);
    }

    private void reload() {
        final int myGen = ++loadGen;
        final Filter filter = activeFilter;
        final String query = searchQuery.toLowerCase(Locale.ROOT);
        IO.execute(() -> {
            MemoryManager mm = MemoryManager.get(getApplicationContext());
            int act = mm.countByStatus(Status.ACTIVE, null);
            int pend = mm.countByStatus(Status.PENDING_REVIEW, null);

            Category cat = null;
            Status st = Status.ACTIVE;
            switch (filter) {
                case PERSONAL:
                    cat = Category.PERSONAL;
                    break;
                case PROJECT:
                    cat = Category.PROJECT;
                    break;
                case AGENT:
                    cat = Category.AGENT;
                    break;
                case REVIEW:
                    st = Status.PENDING_REVIEW;
                    break;
                case ALL:
                default:
                    break;
            }
            List<MemoryItem> rows = mm.list(cat, null, null, st, LIST_LIMIT);
            List<MemoryItem> filtered = new ArrayList<>();
            for (MemoryItem item : rows) {
                if (query.isEmpty() || matches(item, query)) {
                    filtered.add(item);
                }
            }
            final String engineLabel = mm.ftsMode().displayLabel();
            runOnUiThread(() -> {
                if (myGen != loadGen || isFinishing() || isDestroyed()) return;
                pendingCount = pend;
                shown = filtered;
                summaryText.setText(getString(R.string.memory_count_summary_engine,
                        act, pendingCount, engineLabel));
                renderChips();
                renderList();
            });
        });
    }

    private static boolean matches(MemoryItem item, String q) {
        return contains(item.content, q)
                || contains(item.tags, q)
                || contains(item.summary, q)
                || contains(item.memoryKey, q)
                || contains(item.projectId, q)
                || contains(item.agentId, q);
    }

    private static boolean contains(String s, String q) {
        return s != null && s.toLowerCase(Locale.ROOT).contains(q);
    }

    private void renderList() {
        listBox.removeAllViews();
        if (shown.isEmpty()) {
            emptyText.setText(activeFilter == Filter.REVIEW
                    ? R.string.memory_empty_review
                    : R.string.memory_empty);
            emptyText.setVisibility(View.VISIBLE);
            clearButton.setVisibility(View.GONE);
            return;
        }
        emptyText.setVisibility(View.GONE);
        clearButton.setVisibility(View.VISIBLE);

        if (activeFilter == Filter.PROJECT || activeFilter == Filter.AGENT) {
            final boolean isProject = activeFilter == Filter.PROJECT;
            Map<String, List<MemoryItem>> groups = new LinkedHashMap<>();
            for (MemoryItem item : shown) {
                String key = isProject ? item.projectId : item.agentId;
                if (key == null) key = "";
                List<MemoryItem> bucket = groups.get(key);
                if (bucket == null) {
                    bucket = new ArrayList<>();
                    groups.put(key, bucket);
                }
                bucket.add(item);
            }
            for (Map.Entry<String, List<MemoryItem>> entry : groups.entrySet()) {
                listBox.addView(scopeSectionHeader(isProject, entry.getKey(), entry.getValue()), gapTop(12));
                for (MemoryItem item : entry.getValue()) {
                    listBox.addView(memoryCard(item), cardParams());
                }
            }
        } else {
            for (MemoryItem item : shown) {
                listBox.addView(memoryCard(item), cardParams());
            }
        }
    }

    private View scopeSectionHeader(final boolean isProject,
                                    final String scopeKey,
                                    final List<MemoryItem> items) {
        LinearLayout header = row(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 4), dp(this, 2));

        String label = scopeKey.isEmpty() ? categoryLabel(isProject ? Category.PROJECT : Category.AGENT) : scopeKey;
        TextView titleView = monoText(this, label + " (" + items.size() + ")", 12, ACCENT_TEXT);
        header.addView(titleView, weight1());

        if (!scopeKey.isEmpty()) {
            TextView clearScope = text(this,
                    getString(isProject ? R.string.memory_clear_project : R.string.memory_clear_agent),
                    12, ERR);
            clearScope.setTypeface(sans(this, 600));
            clearScope.setPaddingRelative(dp(this, 8), dp(this, 4), dp(this, 8), dp(this, 4));
            clearScope.setOnClickListener(v -> confirmSheet(
                    this,
                    getString(R.string.memory_clear_scope_title, scopeKey),
                    getString(R.string.memory_clear_scope_body, items.size(), scopeKey),
                    getString(R.string.memory_clear),
                    true,
                    true,
                    () -> runDb(() -> {
                        MemoryManager mm = MemoryManager.get(getApplicationContext());
                        if (isProject) {
                            mm.clearScope(Category.PROJECT, scopeKey, null);
                        } else {
                            for (MemoryItem it : items) {
                                mm.clearScope(Category.AGENT, it.projectId, scopeKey);
                            }
                        }
                    })
            ));
            header.addView(clearScope, wrap());
        }
        return header;
    }

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(this, 8);
        return lp;
    }

    private View memoryCard(final MemoryItem item) {
        LinearLayout card = group(this);
        LinearLayout inner = column(this);
        inner.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 10));

        // Meta row
        LinearLayout meta = row(this);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        String scopeLabel = categoryLabel(item.category);
        if (item.projectId != null) scopeLabel += " · " + item.projectId;
        if (item.agentId != null) scopeLabel += " · " + item.agentId;
        TextView badge = monoText(this, scopeLabel, 11, ACCENT_TEXT);
        badge.setPaddingRelative(dp(this, 6), dp(this, 2), dp(this, 6), dp(this, 2));
        badge.setBackground(rounded(this, ACCENT_SOFT, 6));
        meta.addView(badge);

        if (item.pinned) {
            TextView pinTag = monoText(this, getString(R.string.memory_pinned), 11, OK);
            pinTag.setPaddingRelative(dp(this, 6), dp(this, 2), dp(this, 6), dp(this, 2));
            pinTag.setBackground(rounded(this, CARD2, 6));
            LinearLayout.LayoutParams pp = wrap();
            pp.setMarginStart(dp(this, 6));
            meta.addView(pinTag, pp);
        }
        if (item.status == Status.PENDING_REVIEW) {
            TextView pendTag = monoText(this, getString(R.string.memory_pending_badge), 11, ERR);
            pendTag.setPaddingRelative(dp(this, 6), dp(this, 2), dp(this, 6), dp(this, 2));
            pendTag.setBackground(rounded(this, ERR_SOFT, 6));
            LinearLayout.LayoutParams pp = wrap();
            pp.setMarginStart(dp(this, 6));
            meta.addView(pendTag, pp);
        }
        inner.addView(meta, full());

        // Content
        TextView content = text(this, item.content, 14, TEXT);
        content.setPaddingRelative(0, dp(this, 8), 0, 0);
        inner.addView(content, full());

        // Key / tags / summary
        StringBuilder details = new StringBuilder();
        if (item.memoryKey != null) details.append("key: ").append(item.memoryKey);
        if (item.tags != null) {
            if (details.length() > 0) details.append("  ·  ");
            details.append("tags: ").append(item.tags);
        }
        if (item.confirmCount > 1) {
            if (details.length() > 0) details.append("  ·  ");
            details.append("×").append(item.confirmCount);
        }
        if (details.length() > 0) {
            TextView dt = monoText(this, details.toString(), 11, MUTED);
            dt.setPaddingRelative(0, dp(this, 6), 0, 0);
            inner.addView(dt, full());
        }

        // Action row
        LinearLayout actions = row(this);
        actions.setPaddingRelative(0, dp(this, 8), 0, 0);
        if (item.status == Status.PENDING_REVIEW) {
            Button approve = button(this, getString(R.string.memory_approve), true);
            approve.setOnClickListener(v -> runDb(() -> MemoryManager.get(getApplicationContext()).approvePending(item.id)));
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(0, dp(this, 38), 1);
            actions.addView(approve, ap);

            Button reject = outlinedButton(this, getString(R.string.memory_reject), ERR);
            reject.setOnClickListener(v -> runDb(() -> MemoryManager.get(getApplicationContext()).rejectPending(item.id)));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, dp(this, 38), 1);
            rp.setMarginStart(dp(this, 8));
            actions.addView(reject, rp);
        } else {
            Button pinBtn = button(this, getString(item.pinned ? R.string.memory_unpin : R.string.memory_pin), false);
            pinBtn.setOnClickListener(v -> runDb(() -> MemoryManager.get(getApplicationContext()).pin(item.id, !item.pinned)));
            actions.addView(pinBtn, actionParam(false));

            Button editBtn = button(this, getString(R.string.memory_edit), false);
            editBtn.setOnClickListener(v -> showEditorSheet(item));
            actions.addView(editBtn, actionParam(true));

            Button delBtn = outlinedButton(this, getString(R.string.memory_delete), ERR);
            delBtn.setOnClickListener(v -> confirmSheet(
                    this,
                    getString(R.string.memory_delete_title),
                    getString(R.string.memory_delete_body),
                    getString(R.string.memory_delete),
                    true,
                    true,
                    () -> runDb(() -> MemoryManager.get(getApplicationContext()).forget(item.id))
            ));
            actions.addView(delBtn, actionParam(true));
        }
        inner.addView(actions, full());
        card.addView(inner, full());
        return card;
    }

    private LinearLayout.LayoutParams actionParam(boolean gap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(this, 38), 1);
        if (gap) p.setMarginStart(dp(this, 8));
        return p;
    }

    private void confirmClearShown() {
        final List<Long> ids = new ArrayList<>(shown.size());
        for (MemoryItem item : shown) ids.add(item.id);
        if (ids.isEmpty()) return;
        confirmSheet(
                this,
                getString(R.string.memory_clear_title),
                getString(R.string.memory_clear_body, ids.size()),
                getString(R.string.memory_clear),
                true,
                true,
                () -> runDb(() -> {
                    MemoryManager mm = MemoryManager.get(getApplicationContext());
                    for (Long id : ids) mm.forget(id);
                })
        );
    }

    private void showEditorSheet(final MemoryItem editing) {
        final boolean isNew = editing == null;
        LinearLayout box = column(this);
        box.addView(title(this, getString(isNew ? R.string.memory_add : R.string.memory_edit), 18));

        final Category[] chosen = {isNew ? defaultCategory() : editing.category};
        final EditText projectEt = makeInput(getString(R.string.memory_hint_project), false);
        final EditText agentEt = makeInput(getString(R.string.memory_hint_agent), false);
        final EditText keyEt = makeInput(getString(R.string.memory_hint_key), false);

        if (isNew) {
            final LinearLayout catRow = row(this);
            catRow.setPaddingRelative(0, dp(this, 10), 0, dp(this, 4));
            final TextView[] catViews = new TextView[3];
            final Category[] cats = {Category.PERSONAL, Category.PROJECT, Category.AGENT};
            final Runnable paintCats = () -> {
                for (int i = 0; i < cats.length; i++) {
                    boolean sel = chosen[0] == cats[i];
                    catViews[i].setTextColor(sel ? ON_ACCENT : TEXT);
                    catViews[i].setBackground(sel ? rounded(this, ACCENT, 12) : outlined(this, CARD2, 12, OUTLINE, 1));
                }
                projectEt.setVisibility(chosen[0] == Category.PROJECT || chosen[0] == Category.AGENT ? View.VISIBLE : View.GONE);
                agentEt.setVisibility(chosen[0] == Category.AGENT ? View.VISIBLE : View.GONE);
            };
            for (int i = 0; i < cats.length; i++) {
                final Category c = cats[i];
                TextView tv = text(this, categoryLabel(c), 13, TEXT);
                tv.setGravity(Gravity.CENTER);
                tv.setTypeface(sans(this, 600));
                tv.setPaddingRelative(dp(this, 10), dp(this, 8), dp(this, 10), dp(this, 8));
                tv.setOnClickListener(v -> {
                    chosen[0] = c;
                    paintCats.run();
                });
                catViews[i] = tv;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
                if (i > 0) lp.setMarginStart(dp(this, 8));
                catRow.addView(tv, lp);
            }
            box.addView(catRow, full());
            box.addView(projectEt, gapTop(8));
            box.addView(agentEt, gapTop(8));
            box.addView(keyEt, gapTop(8));
            paintCats.run();
        }

        final EditText contentEt = makeInput(getString(R.string.memory_hint_content), true);
        final EditText tagsEt = makeInput(getString(R.string.memory_hint_tags), false);
        final EditText summaryEt = makeInput(getString(R.string.memory_hint_summary), false);
        if (!isNew) {
            contentEt.setText(editing.content);
            if (editing.tags != null) tagsEt.setText(editing.tags);
            if (editing.summary != null) summaryEt.setText(editing.summary);
        }
        box.addView(contentEt, gapTop(8));
        box.addView(tagsEt, gapTop(8));
        box.addView(summaryEt, gapTop(8));

        LinearLayout btns = row(this);
        Button cancel = button(this, getString(android.R.string.cancel), false);
        Button save = button(this, getString(R.string.memory_save), true);
        btns.addView(cancel, new LinearLayout.LayoutParams(0, dp(this, 48), 1));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(this, 48), 1);
        sp.setMarginStart(dp(this, 10));
        btns.addView(save, sp);
        box.addView(btns, gapTop(14));

        final Dialog d = bottomSheet(this, protect(box));
        cancel.setOnClickListener(v -> d.dismiss());
        save.setOnClickListener(v -> {
            final String content = textOf(contentEt);
            final String tags = textOf(tagsEt);
            final String summary = textOf(summaryEt);
            if (isNew) {
                final String proj = textOf(projectEt);
                final String ag = textOf(agentEt);
                final String key = textOf(keyEt);
                final Category cat = chosen[0];
                IO.execute(() -> {
                    MemoryDraft draft = new MemoryDraft();
                    draft.category = cat;
                    draft.projectId = proj.isEmpty() ? null : proj;
                    draft.agentId = ag.isEmpty() ? null : ag;
                    draft.memoryKey = key.isEmpty() ? null : key;
                    draft.tags = tags.isEmpty() ? null : tags;
                    draft.content = content;
                    draft.summary = summary.isEmpty() ? null : summary;
                    draft.sourceTrust = SourceTrust.MANUAL;
                    draft.importance = 0.8;
                    draft.confidence = 1.0;
                    draft.pinned = false;
                    SaveResult res = MemoryManager.get(getApplicationContext()).save(draft);
                    runOnUiThread(() -> {
                        if (res.outcome == SaveOutcome.REJECTED) {
                            Toast.makeText(this, getString(R.string.memory_save_failed,
                                    res.reason == null ? "invalid" : res.reason), Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(this, R.string.memory_saved, Toast.LENGTH_SHORT).show();
                            d.dismiss();
                            reload();
                        }
                    });
                });
            } else {
                IO.execute(() -> {
                    boolean ok = MemoryManager.get(getApplicationContext()).updateContent(
                            editing.id, content, tags, summary);
                    runOnUiThread(() -> {
                        if (!ok) {
                            Toast.makeText(this, getString(R.string.memory_save_failed, "length must be 8–600 chars"),
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(this, R.string.memory_updated, Toast.LENGTH_SHORT).show();
                            d.dismiss();
                            reload();
                        }
                    });
                });
            }
        });
        d.show();
    }

    private Category defaultCategory() {
        if (activeFilter == Filter.PROJECT) return Category.PROJECT;
        if (activeFilter == Filter.AGENT) return Category.AGENT;
        return Category.PERSONAL;
    }

    private String categoryLabel(Category c) {
        if (c == Category.PROJECT) return getString(R.string.memory_filter_project);
        if (c == Category.AGENT) return getString(R.string.memory_filter_agent);
        return getString(R.string.memory_filter_personal);
    }

    private EditText makeInput(String hint, boolean multiline) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(MUTED);
        et.setTextColor(TEXT);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        et.setTypeface(sans(this, 400));
        et.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        et.setBackground(outlined(this, CARD, 12, OUTLINE, 1));
        if (multiline) {
            et.setMinLines(3);
            et.setMaxLines(6);
            et.setGravity(Gravity.TOP | Gravity.START);
        } else {
            et.setSingleLine(true);
        }
        caret(et);
        return et;
    }

    private LinearLayout.LayoutParams gapTop(int topDp) {
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(this, topDp);
        return lp;
    }

    private static String textOf(EditText et) {
        return et.getText() == null ? "" : et.getText().toString().trim();
    }

    private void runDb(Runnable work) {
        IO.execute(() -> {
            work.run();
            runOnUiThread(this::reload);
        });
    }

    private void showExportImportSheet() {
        LinearLayout box = column(this);
        box.addView(title(this, getString(R.string.memory_export_import), 18));

        final Dialog d = bottomSheet(this, protect(box));
        Button jsonBtn = outlinedButton(this, getString(R.string.memory_export_json), TEXT);
        jsonBtn.setOnClickListener(v -> {
            d.dismiss();
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json")
                    .putExtra(Intent.EXTRA_TITLE, "buddy-memories.json");
            startActivityForResult(intent, REQ_EXPORT_JSON);
        });
        box.addView(jsonBtn, gapTop(12));

        Button mdBtn = outlinedButton(this, getString(R.string.memory_export_markdown), TEXT);
        mdBtn.setOnClickListener(v -> {
            d.dismiss();
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/markdown")
                    .putExtra(Intent.EXTRA_TITLE, "buddy-memories.md");
            startActivityForResult(intent, REQ_EXPORT_MD);
        });
        box.addView(mdBtn, gapTop(8));

        Button importBtn = button(this, getString(R.string.memory_import), true);
        importBtn.setOnClickListener(v -> {
            d.dismiss();
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                            "application/json", "text/markdown", "text/plain", "text/x-markdown"});
            startActivityForResult(intent, REQ_IMPORT);
        });
        box.addView(importBtn, gapTop(10));
        d.show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (req == REQ_EXPORT_JSON || req == REQ_EXPORT_MD) {
            final boolean asJson = req == REQ_EXPORT_JSON;
            IO.execute(() -> {
                try {
                    MemoryManager mm = MemoryManager.get(getApplicationContext());
                    String payload = asJson ? mm.exportJson() : mm.exportMarkdown();
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        if (out == null) throw new IllegalStateException("Cannot open output stream");
                        out.write(payload.getBytes(StandardCharsets.UTF_8));
                    }
                    runOnUiThread(() -> Toast.makeText(this, R.string.memory_export_done, Toast.LENGTH_SHORT).show());
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this,
                            getString(R.string.memory_export_failed, e.getMessage()), Toast.LENGTH_LONG).show());
                }
            });
        } else if (req == REQ_IMPORT) {
            IO.execute(() -> {
                try {
                    String raw = readUriText(uri);
                    MemoryManager.ImportResult result = MemoryManager.get(getApplicationContext()).importMemories(raw);
                    runOnUiThread(() -> {
                        reload();
                        Toast.makeText(this,
                                getString(R.string.memory_import_done,
                                        result.imported, result.confirmed, result.rejected),
                                Toast.LENGTH_LONG).show();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this,
                            getString(R.string.memory_import_failed, e.getMessage()), Toast.LENGTH_LONG).show());
                }
            });
        }
    }

    private String readUriText(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("Cannot open input stream");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(chunk)) != -1) {
                total += n;
                if (total > MAX_IMPORT_BYTES) {
                    throw new IllegalArgumentException("File too large (max 4 MB)");
                }
                buf.write(chunk, 0, n);
            }
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
