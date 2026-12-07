package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static app.buddy.assistant.Ui.*;

/**
 * An OpenCode Go key (OpenCode's $10/month plan), for OpenCode 2.3+. Go's models only work through OpenCode itself,
 * so the key goes to OpenCode, into its own credential store in Buddy's Linux (opencode.db), as a credential of
 * Buddy's (its id is ID, or ID_<time> after a change: ours). That store is the only copy: Buddy keeps none (it would
 * add no protection, OpenCode's is plain text anyway), and its state is whether one of Buddy's is in `opencode auth
 * list` (Account.goBuddy). The key reaches OpenCode on stdin (`opencode auth import`), never in a command line, a
 * shell string or a log; Buddy's backups leave OpenCode's credentials out (Backup). No request is sent to try it: that
 * would use the plan.
 */
final class OpenCodeGo {
    /**
     * Buddy's first credential in OpenCode; a changed key comes in as ID_<time> beside it (import skips an id that's
     * there already, and OpenCode has no way to change a key in place). Ones the user added in the terminal are left
     * in the store, but Buddy's is made the one Go uses.
     */
    static final String ID = "cred_buddy_opencode_go";
    private static final String LABEL = "Buddy";
    /** Every credential of Buddy's in OpenCode's Go list but $keep ($i: its id): for a shell loop. */
    private static final String OURS = "case $i in *[!A-Za-z0-9_-]*) continue;; \"$keep\") continue;; " + ID + "|" + ID + "_*) ";
    /** OpenCode's Go credentials' ids, one a line ($l: `opencode auth list --format json`). */
    private static final String GO_IDS = "printf '%s\\n' \"$l\" | jq -r '.[] | select(.id == \"opencode-go\") | .connections[]"
            + " | select(.type == \"credential\") | .id'";

    private OpenCodeGo() {
    }

    /** Is this one of Buddy's credentials (ID, or ID_<time> after a change)? */
    static boolean ours(String id) {
        return ID.equals(id) || id != null && id.startsWith(ID + "_");
    }

    /** Could this be a key? Something without spaces, not too short (the Console's key format isn't checked). */
    static boolean looksLikeKey(String k) {
        return k != null && k.length() >= 20 && !k.matches("(?s).*\\s.*");
    }

    /**
     * The shell part of give: the key comes in on stdin under a new id ($new) beside Buddy's earlier one, which keeps
     * working until the new one is Go's active key. Only then do Buddy's earlier ones go (a failure there doesn't undo
     * the change). When the import or the switch fails, the new one goes again, so nothing changed. GIVE_ON says the
     * new key is the one Go uses.
     */
    static String giveScript(String newId) {
        return "new=" + newId + "; keep=$new; "
                + "o=$(timeout 60 opencode auth import --standalone 2>&1); rc=$?; printf '%s\\n' \"$o\"; "
                // (cut off, it may have stored it all the same: then it goes again. Skipped, it was never in)
                + "case \"$o\" in *'Imported 1 credential'*) ;; *) [ -n \"$o\" ] || echo \"exit $rc\"; [ $rc = 0 ] || timeout 60 opencode auth logout opencode-go $new"
                + " --standalone </dev/null >/dev/null 2>&1; exit 1;; esac; "
                + "if [ $rc = 0 ] && timeout 60 opencode auth switch opencode-go $new --standalone </dev/null 2>&1; then echo " + GIVE_ON + "; "
                + "else timeout 60 opencode auth logout opencode-go $new --standalone </dev/null >/dev/null 2>&1; exit 1; fi; "
                + "l=$(timeout 60 opencode auth list --standalone --format json 2>/dev/null) || exit 0; "
                + "for i in $(" + GO_IDS + "); do " + OURS
                + "timeout 60 opencode auth logout opencode-go \"$i\" --standalone </dev/null >/dev/null 2>&1;; esac; done; exit 0";
    }

    static final String GIVE_ON = "BUDDY_GO_KEY_ON";

    /**
     * Gives the key to OpenCode and makes it Go's active one (giveScript). null when OpenCode took it, else OpenCode's
     * own words (Buddy's earlier key, if any, is then still there and still Go's). Takes a few private OpenCode runs:
     * not on the main thread.
     */
    static String give(Context c, String key) {
        StringBuilder out = new StringBuilder();
        Process p = null;
        String newId = ID + "_" + System.currentTimeMillis();
        try {
            String json = new org.json.JSONArray().put(new org.json.JSONObject().put("id", newId).put("integrationID", "opencode-go")
                    .put("label", LABEL).put("active", true)
                    .put("value", new org.json.JSONObject().put("type", "key").put("key", key))).toString();
            p = Linux.builder(c, "/bin/sh", "-c", giveScript(newId)).start();
            final Process proc = p;
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                try (InputStream in = proc.getInputStream()) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0) synchronized (bytes) {
                        if (bytes.size() < 100_000) bytes.write(buf, 0, n);
                    }
                } catch (Exception ignored) {
                }
            });
            reader.start();
            try (OutputStream o = p.getOutputStream()) {
                o.write(json.getBytes(StandardCharsets.UTF_8));
            }
            // (import, switch, then a list and a sign-out per earlier key: each one a private OpenCode run)
            boolean done = p.waitFor(420, TimeUnit.SECONDS);
            if (!done) Linux.killTree(p);
            reader.join(2000);
            synchronized (bytes) {
                out.append(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            }
            String plain = Account.stripAnsi(out.toString());
            // the new key is Go's: done, even if an earlier one of Buddy's didn't go (the next change takes it)
            if (plain.contains(GIVE_ON)) return null;
            if (!done) plain += "\n[timed out after 420s]";
            else if (plain.trim().isEmpty()) plain = "exit " + p.exitValue();
            return Account.tail(plain);
        } catch (Exception e) {
            if (p != null) Linux.killTree(p);
            return String.valueOf(e.getMessage());
        }
    }

    /**
     * Takes Buddy's key out of OpenCode (each of Buddy's, after a change that left an earlier one; one the user added
     * in the terminal stays). null, or OpenCode's own words.
     */
    static String remove(Context c) {
        try {
            String out = Linux.exec(c, "keep=; l=$(timeout 60 opencode auth list --standalone --format json 2>/tmp/buddy-oc-list.err)"
                    + " || { cat /tmp/buddy-oc-list.err; rm -f /tmp/buddy-oc-list.err; exit 1; }; rm -f /tmp/buddy-oc-list.err; rc=0; "
                    + "for i in $(" + GO_IDS + "); do " + OURS
                    + "timeout 60 opencode auth logout opencode-go \"$i\" --standalone </dev/null 2>&1 || rc=1;; esac; done; exit $rc", 200);
            return out.contains("[exit 0]") ? null : Account.tail(Account.stripAnsi(out));
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    /**
     * The key's sheet, from OpenCode's screen: paste a key (a new one replaces Buddy's), or remove Buddy's. after
     * runs on the main thread once OpenCode has it or it's gone, and after a failure (so the screen shows what OpenCode
     * has then).
     */
    static void sheet(Activity a, Runnable after) {
        Account acc = Account.OPENCODE;
        LinearLayout c = protect(column(a));
        c.addView(title(a, a.getString(R.string.go_key_title), 18));
        TextView info = text(a, a.getString(R.string.go_key_info), 13, MUTED);
        info.setPaddingRelative(0, dp(a, 6), 0, dp(a, 12));
        c.addView(info);
        if (acc.goBuddy) {
            TextView on = text(a, a.getString(R.string.go_key_on), 14, OK);
            on.setPaddingRelative(0, 0, 0, dp(a, 10));
            c.addView(on);
        }
        final EditText et = new EditText(a);
        Ui.caret(et);
        et.setHint(R.string.go_key_hint);
        et.setHintTextColor(MUTED);
        et.setTextColor(TEXT);
        et.setTextSize(14);
        et.setTypeface(android.graphics.Typeface.MONOSPACE);
        et.setSingleLine(true);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        et.setBackground(outlined(a, CARD, 12, OUTLINE, 1));
        et.setPaddingRelative(dp(a, 12), dp(a, 12), dp(a, 12), dp(a, 12));
        c.addView(et, full());
        final TextView status = text(a, "", 13, ERR);
        status.setPaddingRelative(0, dp(a, 8), 0, 0);
        status.setTextIsSelectable(true);
        status.setVisibility(View.GONE);
        c.addView(status);
        final Button save = button(a, a.getString(R.string.api_keys_save), true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 48));
        sp.topMargin = dp(a, 14);
        c.addView(save, sp);
        final Button remove = acc.goBuddy ? button(a, a.getString(R.string.go_key_remove), false) : null;
        if (remove != null) {
            remove.setBackgroundResource(ripple(a, false));
            remove.setTextColor(ERR);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 48));
            rp.topMargin = dp(a, 4);
            c.addView(remove, rp);
        }
        final Dialog d = bottomSheet(a, c);
        final java.util.function.IntConsumer working = what -> {
            save.setEnabled(false);
            if (remove != null) remove.setEnabled(false);
            et.setEnabled(false);
            status.setTextColor(MUTED);
            status.setText(what);
            status.setVisibility(View.VISIBLE);
        };
        final java.util.function.Consumer<String> failed = why -> {
            save.setEnabled(true);
            if (remove != null) remove.setEnabled(true);
            et.setEnabled(true);
            status.setTextColor(ERR);
            status.setText(why);
            status.setVisibility(View.VISIBLE);
        };
        save.setOnClickListener(v -> {
            final String key = et.getText().toString().trim(); // (the same string is checked and given)
            if (!looksLikeKey(key)) {
                status.setTextColor(ERR);
                status.setText(R.string.go_key_wrong);
                status.setVisibility(View.VISIBLE);
                return;
            }
            working.accept(R.string.go_key_saving);
            final Context app = a.getApplicationContext();
            new Thread(() -> {
                String why = give(app, key);
                a.runOnUiThread(() -> {
                    if (a.isFinishing() || a.isDestroyed()) return;
                    if (why != null) {
                        failed.accept(a.getString(R.string.go_key_failed, why)); // OpenCode's own words
                        if (after != null) after.run(); // (the screen behind shows what OpenCode has now)
                        return;
                    }
                    et.setText("");
                    d.dismiss();
                    Toast.makeText(a, R.string.go_key_saved, Toast.LENGTH_LONG).show();
                    if (after != null) after.run();
                });
            }).start();
        });
        if (remove != null) remove.setOnClickListener(v -> confirmSheet(a, a.getString(R.string.go_key_remove_title),
                a.getString(R.string.go_key_remove_text), a.getString(R.string.go_key_remove), true, () -> {
                    working.accept(R.string.go_key_removing);
                    final Context app = a.getApplicationContext();
                    new Thread(() -> {
                        String why = remove(app);
                        a.runOnUiThread(() -> {
                            if (a.isFinishing() || a.isDestroyed()) return;
                            if (why != null) {
                                failed.accept(a.getString(R.string.go_key_remove_failed, why));
                                if (after != null) after.run();
                                return;
                            }
                            d.dismiss();
                            Toast.makeText(a, R.string.go_key_removed, Toast.LENGTH_SHORT).show();
                            if (after != null) after.run();
                        });
                    }).start();
                }));
        d.show();
    }
}
