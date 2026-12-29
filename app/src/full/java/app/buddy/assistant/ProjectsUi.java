package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static app.buddy.assistant.Ui.*;

/**
 * Small shared pieces of conversation-organisation Projects: the singleton store and its single background writer
 * thread, the Chats heading-row shortcut, and the Project rows/sheets reached from a chat's existing menu.
 * ProjectsActivity draws the Projects list and detail screens on top of the same store.
 */
final class ProjectsUi {
    static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "chat-projects");
        t.setDaemon(true);
        return t;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static ChatProjects shared;

    private ProjectsUi() {
    }

    /** One store per process (synchronised inside ChatProjects); every app screen and menu uses this instance. */
    static ChatProjects store(Context c) {
        synchronized (ProjectsUi.class) {
            if (shared == null)
                shared = new ChatProjects(new File(c.getApplicationContext().getFilesDir(), ChatProjects.FILE_NAME));
            return shared;
        }
    }

    static void main(Runnable r) {
        MAIN.post(r);
    }

    static void toast(Activity a, String message) {
        if (!a.isFinishing()) Toast.makeText(a, message, Toast.LENGTH_SHORT).show();
    }

    /** Called from FullFeaturesImpl.chatDeleted: forgets only the membership, after the chat was removed. */
    static void chatDeleted(Context c, String chatId) {
        if (c == null || chatId == null) return;
        final ChatProjects s = store(c);
        IO.execute(() -> {
            try {
                s.removeChat(chatId);
            } catch (Exception ignored) {
                // A failed cleanup leaves at worst a stale id that Projects' next prune drops.
            }
        });
    }

    // ------------------------------------------------------------------ homepage shortcut

    /** Compact folder + "Projects" pill (folder icon alone on narrow screens or large fonts), ≥48dp tall. */
    static View shortcut(Activity a) {
        return new Shortcut(a);
    }

    private static final class Shortcut extends LinearLayout {
        private final TextView label;

        Shortcut(Activity a) {
            super(a);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER);
            setMinimumHeight(dp(a, ProjectsLayout.MIN_TOUCH_DP));
            setMinimumWidth(dp(a, ProjectsLayout.MIN_TOUCH_DP));
            setPaddingRelative(dp(a, 11), 0, dp(a, 11), 0);
            // Rounded tint with Buddy's ripple on top: pressed/focused state like the rest of the app, light and dark.
            setBackground(new RippleDrawable(ColorStateList.valueOf(Theme.withAlpha(ACCENT_TEXT, 0x33)),
                    rounded(a, ACCENT_SOFT, 14), null));
            setClickable(true);
            setFocusable(true);
            String words = a.getString(R.string.projects_shortcut);
            setContentDescription(words);
            addView(icon(a, R.drawable.ms_folder, ACCENT_TEXT, ProjectsLayout.ICON_DP));
            label = text(a, words, 14, ACCENT_TEXT);
            label.setTypeface(sans(a, 600));
            label.setPaddingRelative(dp(a, 6), 0, 0, 0);
            label.setSingleLine(true);
            addView(label);
            applyConfig(a.getResources().getConfiguration());
            setOnClickListener(v -> a.startActivity(new Intent(a, ProjectsActivity.class)));
        }

        private void applyConfig(Configuration c) {
            label.setVisibility(ProjectsLayout.shortcutShowsLabel(c.screenWidthDp, c.fontScale) ? View.VISIBLE : View.GONE);
        }

        @Override
        public void onConfigurationChanged(Configuration newConfig) {
            super.onConfigurationChanged(newConfig);
            applyConfig(newConfig);
        }
    }

    // ------------------------------------------------------------------ chat's Project menu row & picker

    /** Adds one row to MainActivity.chatMenu (skipped for helper/member and incognito chats, which can't be grouped). */
    static void projectMenuRow(Activity a, Sessions.Session ses, LinearLayout into, final Dialog[] sheet) {
        if (!ProjectsLayout.canAssign(ses.parent.isEmpty(), ses.incognito)) return;
        LinearLayout r = listRow(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(a, 4), dp(a, 14), dp(a, 4), dp(a, 14));
        r.addView(text(a, a.getString(R.string.projects_menu), 16, TEXT), weight1());
        final TextView cur = single(text(a, "", 13, MUTED));
        cur.setPaddingRelative(dp(a, 8), 0, 0, 0);
        r.addView(cur);
        final ChatProjects s = store(a);
        IO.execute(() -> {
            String name;
            try {
                String pid = s.projectOf(ses.id);
                ChatProjects.Project p = pid == null ? null : s.find(pid);
                name = p != null ? p.name : a.getString(R.string.projects_none);
            } catch (Exception e) {
                name = a.getString(R.string.projects_none);
            }
            final String shown = name;
            main(() -> {
                if (cur.getParent() != null) cur.setText(shown);
            });
        });
        r.setOnClickListener(v -> {
            if (sheet != null && sheet[0] != null) sheet[0].dismiss();
            pickerForChat(a, ses, null);
        });
        into.addView(r, full());
    }

    /** Sheet picking the one project a chat belongs to (or removing it): assign, move, new project, or remove. */
    static void pickerForChat(final Activity a, final Sessions.Session ses, final Runnable after) {
        final LinearLayout c = column(a);
        sheetTitle(c, a.getString(R.string.projects_menu), ses.label());
        final LinearLayout list = sheetGroup(a, c, null, 48);
        TextView loading = text(a, a.getString(R.string.projects_loading), 14, MUTED);
        loading.setPadding(dp(a, 16), dp(a, 14), dp(a, 16), dp(a, 14));
        list.addView(loading, full());
        final Dialog[] d = new Dialog[1];
        d[0] = bottomSheet(a, c);
        d[0].show();

        final ChatProjects s = store(a);
        IO.execute(() -> {
            List<ChatProjects.Project> all;
            String current;
            try {
                all = s.list();
                current = s.projectOf(ses.id);
            } catch (Exception e) {
                all = null;
                current = null;
            }
            final List<ChatProjects.Project> projects = all;
            final String curPid = current;
            main(() -> {
                if (a.isFinishing() || a.isDestroyed() || !d[0].isShowing()) return;
                list.removeAllViews();
                if (projects == null) {
                    TextView err = text(a, a.getString(R.string.projects_error_text), 14, MUTED);
                    err.setPadding(dp(a, 16), dp(a, 14), dp(a, 16), dp(a, 14));
                    list.addView(err, full());
                    return;
                }
                for (ChatProjects.Project p : projects) {
                    final ChatProjects.Project target = p;
                    boolean on = p.id.equals(curPid);
                    LinearLayout r = row(a);
                    r.setGravity(Gravity.CENTER_VERTICAL);
                    r.setPaddingRelative(dp(a, 16), dp(a, 12), dp(a, 16), dp(a, 12));
                    r.setBackgroundResource(ripple(a, false));
                    r.addView(icon(a, R.drawable.ms_folder, on ? ACCENT_TEXT : MUTED, 20));
                    TextView name = single(text(a, p.name, 15, TEXT));
                    name.setPaddingRelative(dp(a, 12), 0, dp(a, 8), 0);
                    r.addView(name, weight1());
                    r.addView(radio(a, on));
                    r.setOnClickListener(v -> {
                        if (on) {
                            d[0].dismiss();
                            return;
                        }
                        d[0].dismiss();
                        assign(a, ses.id, target.id, ok -> {
                            if (ok) toast(a, a.getString(R.string.projects_added_toast, target.name));
                            if (after != null) after.run();
                        });
                    });
                    list.addView(r, full());
                }

                LinearLayout make = row(a);
                make.setGravity(Gravity.CENTER_VERTICAL);
                make.setPaddingRelative(dp(a, 16), dp(a, 12), dp(a, 16), dp(a, 12));
                make.setBackgroundResource(ripple(a, false));
                make.addView(icon(a, R.drawable.ms_create_new_folder, ACCENT_TEXT, 20));
                TextView mt = text(a, a.getString(R.string.projects_new_title), 15, ACCENT_TEXT);
                mt.setPaddingRelative(dp(a, 12), 0, 0, 0);
                make.addView(mt, weight1());
                make.setOnClickListener(v -> {
                    d[0].dismiss();
                    editProjectSheet(a, null, created -> assign(a, ses.id, created.id, ok -> {
                        if (ok) toast(a, a.getString(R.string.projects_added_toast, created.name));
                        if (after != null) after.run();
                    }));
                });
                list.addView(make, full());

                if (curPid != null) {
                    LinearLayout rm = row(a);
                    rm.setGravity(Gravity.CENTER_VERTICAL);
                    rm.setPaddingRelative(dp(a, 16), dp(a, 12), dp(a, 16), dp(a, 12));
                    rm.setBackgroundResource(ripple(a, false));
                    rm.addView(icon(a, R.drawable.ms_close, MUTED, 20));
                    TextView rt = text(a, a.getString(R.string.projects_remove_from), 15, TEXT);
                    rt.setPaddingRelative(dp(a, 12), 0, 0, 0);
                    rm.addView(rt, weight1());
                    rm.setOnClickListener(v -> {
                        d[0].dismiss();
                        unassign(a, ses.id, ok -> {
                            if (ok) toast(a, a.getString(R.string.projects_removed_toast));
                            if (after != null) after.run();
                        });
                    });
                    list.addView(rm, full());
                }
            });
        });
    }

    /**
     * Membership of a chat created inside a project, persisted on the shared store's single writer thread (never
     * a second ChatProjects instance writing over the shared one's file). Safe to call from any thread.
     */
    static void assignInBackground(Context c, String projectId, String chatId) {
        if (c == null || projectId == null || chatId == null) return;
        final ChatProjects s = store(c);
        IO.execute(() -> {
            try {
                s.load(true);
                s.assign(chatId, projectId); // false (and no write) when the project no longer exists
            } catch (Exception ignored) {
                // The new chat is open and unaffected; the user can assign it from its menu.
            }
        });
    }

    static void assign(final Activity a, final String chatId, final String projectId, final Consumer<Boolean> done) {
        final ChatProjects s = store(a);
        IO.execute(() -> {
            boolean ok;
            try {
                s.load(true);
                ok = s.assign(chatId, projectId);
            } catch (Exception e) {
                ok = false;
            }
            final boolean res = ok;
            main(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (!res) toast(a, a.getString(R.string.projects_error_save));
                if (done != null) done.accept(res);
            });
        });
    }

    static void unassign(final Activity a, final String chatId, final Consumer<Boolean> done) {
        final ChatProjects s = store(a);
        IO.execute(() -> {
            boolean ok;
            try {
                s.load(true);
                ok = s.unassign(chatId) || s.projectOf(chatId) == null; // removing an already-unassigned chat is fine
            } catch (Exception e) {
                ok = false;
            }
            final boolean res = ok;
            main(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (!res) toast(a, a.getString(R.string.projects_error_save));
                if (done != null) done.accept(res);
            });
        });
    }

    /** Plain text menu row matching MainActivity.menuRow's padding and type. */
    static View menuSheetRow(Activity a, String label, int color, Runnable onTap) {
        LinearLayout r = listRow(a);
        r.setPaddingRelative(dp(a, 4), dp(a, 14), dp(a, 4), dp(a, 14));
        r.addView(text(a, label, 16, color), weight1());
        r.setOnClickListener(v -> onTap.run());
        return r;
    }

    /** Create (existing == null) or rename a project. Keeps id on rename so memberships stay attached. */
    static void editProjectSheet(final Activity a, final ChatProjects.Project existing, final Consumer<ChatProjects.Project> done) {
        LinearLayout c = column(a);
        c.addView(title(a, a.getString(existing == null ? R.string.projects_new_title : R.string.projects_rename_title), 18));
        final EditText name = new EditText(a);
        Ui.caret(name);
        name.setText(existing != null ? existing.name : "");
        name.setSelectAllOnFocus(true);
        name.setHint(R.string.projects_name_hint);
        name.setHintTextColor(MUTED);
        name.setTextColor(TEXT);
        name.setTextSize(15);
        name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(ChatProjects.MAX_NAME_LENGTH)});
        name.setPaddingRelative(dp(a, 12), dp(a, 12), dp(a, 12), dp(a, 12));
        name.setBackground(outlined(a, BG, 12, OUTLINE, 1));
        LinearLayout.LayoutParams np = full();
        np.topMargin = dp(a, 12);
        c.addView(name, np);

        android.widget.Button cancel = button(a, a.getString(android.R.string.cancel), false);
        android.widget.Button save = button(a, a.getString(existing == null ? R.string.projects_create_action
                : R.string.chat_rename_save), true);
        LinearLayout.LayoutParams sp = full();
        sp.topMargin = dp(a, 14);
        c.addView(sheetButtons(a, cancel, save), sp);

        final Dialog d = bottomSheet(a, c);
        cancel.setOnClickListener(v -> d.dismiss());
        save.setOnClickListener(v -> {
            final String raw = name.getText().toString().trim();
            if (raw.isEmpty()) {
                name.setError(a.getString(R.string.projects_name_required));
                return;
            }
            save.setEnabled(false);
            final ChatProjects s = store(a);
            IO.execute(() -> {
                ChatProjects.Project out;
                try {
                    s.load(true);
                    if (existing == null) out = s.create(raw);
                    else {
                        s.rename(existing.id, raw);
                        out = s.find(existing.id);
                    }
                } catch (Exception e) {
                    out = null;
                }
                final ChatProjects.Project made = out;
                main(() -> {
                    if (a.isFinishing() || a.isDestroyed()) return;
                    if (made == null) {
                        save.setEnabled(true);
                        toast(a, a.getString(R.string.projects_error_save));
                        return;
                    }
                    d.dismiss();
                    if (done != null) done.accept(made);
                });
            });
        });
        name.setOnEditorActionListener((v, id, ev) -> {
            save.performClick();
            return true;
        });
        Window w = d.getWindow();
        if (w != null) w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.show();
        name.requestFocus();
    }
}
