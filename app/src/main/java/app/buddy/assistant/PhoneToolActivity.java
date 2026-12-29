package app.buddy.assistant;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * A see-through screen for the phone tools that need Buddy in front: reading the clipboard (Android allows only the
 * app in front), taking a photo with the camera, asking for the calendar or the location permission, reading the
 * location (only an app in front gets it), and starting another app's screen from the user's tap. It does its one
 * thing, hands the result to the waiting tool and closes.
 */
public class PhoneToolActivity extends Activity {
    static final String CLIPBOARD = "clipboard", PHOTO = "photo", LOCATION_PERMISSION = "location permission",
            LOCATION = "location", CALENDAR_PERMISSION = "calendar", START = "start", PICK = "pick";
    private static final int REQ = 7;
    /** Copying a file for the share sheet or finding the location shows what goes on only when it takes longer. */
    private static final long BUSY_MS = 400;

    /** What tool calls want done now, by id: each call has its own, so one that waits doesn't hold up another chat's. */
    private static final Map<String, Job> JOBS = new ConcurrentHashMap<>();

    /** One tool call's job. The screen's intent carries only its id: what it starts stays in memory. */
    static final class Job {
        final String id = java.util.UUID.randomUUID().toString();
        final String kind;
        final TapWait tap = new TapWait();
        /** START: the other app's screen. */
        final Intent start;
        /** START: what has to be there first (the file for the share sheet), done off the main thread; null: nothing. */
        final Callable<?> before;
        /** CLIPBOARD: read only what this tap copied, else the result is false; null: read whatever is there. */
        OwnCopy.Tap own;
        private final CompletableFuture<Object> result = new CompletableFuture<>();
        /** The screen that does it now (main thread). A new one takes over when the phone is turned meanwhile. */
        private PhoneToolActivity screen;
        private CancellationSignal locating;

        Job(String kind, Intent start, Callable<?> before) {
            this.kind = kind;
            this.start = start;
            this.before = before;
            JOBS.put(id, this);
        }

        /** Opens this screen for the job, from a card's button or its notification. */
        Intent screen(Context c) {
            // (the id is the intent's identifier: Android tells two of these apart by it, and opens the second as well)
            return new Intent(c, PhoneToolActivity.class).setIdentifier(id).putExtra("job", kind)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        }

        /** What Buddy starts when it may open screens itself: the other app's at once, without this one between. */
        Intent direct(Context c) {
            return START.equals(kind) ? start : screen(c);
        }

        /** The result, or null when it didn't come in time or the user left. */
        Object await(int seconds) throws InterruptedException {
            try {
                return result.get(seconds, TimeUnit.SECONDS);
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
                return null;
            }
        }

        /** The tool call is done with it, also when it gave up: a tap on its notice does nothing from here on. */
        void end() {
            tap.end();
            JOBS.remove(id);
        }

        /** Main thread. */
        private void done(Object r) {
            result.complete(r);
            if (screen != null) screen.close();
        }
    }

    /**
     * Opens the screen for this job and waits for its result (null when it didn't come in time, or the user left). With
     * Buddy out of sight it opens on the user's tap (Foreground.launch), and the time starts then. what: what the tap
     * does, for the user. NotStarted when it never opened.
     */
    static Object run(Context c, String kind, String what, String chat, int timeoutSeconds) throws Exception {
        return run(c, new Job(kind, null, null), what, chat, timeoutSeconds);
    }

    /** What the agent's own tap copied, or false when the clipboard holds something else (which stays unread). */
    static Object ownCopy(Context c, OwnCopy.Tap own, String what, String chat, int timeoutSeconds) throws Exception {
        Job job = new Job(CLIPBOARD, null, null);
        job.own = own;
        return run(c, job, what, chat, timeoutSeconds);
    }

    /** The folder or file the user picks in Android's own picker (a Uri), else false or null. */
    static Object pick(Context c, Intent picker, String what, String chat, int timeoutSeconds) throws Exception {
        return run(c, new Job(PICK, picker, null), what, chat, timeoutSeconds);
    }

    private static Object run(Context c, Job job, String what, String chat, int timeoutSeconds) throws Exception {
        try {
            String not = Foreground.launch(c, job, what, chat);
            if (not != null) throw new Foreground.NotStarted(not);
            return job.await(timeoutSeconds);
        } finally {
            job.end();
        }
    }

    private Job job;

    private void done(Object result) {
        if (job != null) job.result.complete(result);
        close();
    }

    private void close() {
        finish();
        overridePendingTransition(0, 0);
    }

    private String kind() {
        return getIntent().getStringExtra("job");
    }

    /** Its answer comes back from another screen: the camera, or Android's question. */
    private static boolean asks(String kind) {
        return PHOTO.equals(kind) || PICK.equals(kind) || CALENDAR_PERMISSION.equals(kind) || LOCATION_PERMISSION.equals(kind);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final String id = getIntent().getIdentifier(), kind = kind();
        Job j = id == null ? null : JOBS.get(id);
        if (state != null) { // recreated (the phone was turned): the first one already started its job, which goes on
            if (j != null) {
                (job = j).screen = this;
                if (j.result.isDone()) close();
                else busy();
            } else if (!asks(kind)) close(); // (Android ended Buddy meanwhile: nobody waits for it any more)
            return;
        }
        if (j == null || !j.tap.open()) {
            // a second tap leaves the first one's screen to it; after the call gave up, the user hears that it did
            if (j == null || !j.tap.opened()) Toast.makeText(this, R.string.tools_handoff_over, Toast.LENGTH_LONG).show();
            close();
            return;
        }
        (job = j).screen = this;
        BuddyCore.get().keepRunning(); // (as Screen does: Buddy's service may start now, if Android refused it before)
        if (PHOTO.equals(kind)) {
            Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, FilesProvider.captureUri(id))
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            cam.setClipData(ClipData.newRawUri("photo", FilesProvider.captureUri(id)));
            try {
                startActivityForResult(cam, REQ);
            } catch (Exception e) {
                done(false);
            }
        } else if (PICK.equals(kind)) {
            try {
                startActivityForResult(job.start, REQ);
            } catch (Exception e) {
                done(false);
            }
        } else if (LOCATION.equals(kind) && mayLocate(this)) {
            locate();
        } else if (LOCATION.equals(kind) || LOCATION_PERMISSION.equals(kind)) {
            // with "Only this time" Android stops Buddy's service a minute after the user leaves it, mid-task (issue #170)
            if (checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                android.widget.Toast.makeText(this, R.string.voice_mic_while_using, android.widget.Toast.LENGTH_LONG).show();
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION}, REQ);
        } else if (CALENDAR_PERMISSION.equals(kind)) {
            requestPermissions(new String[]{android.Manifest.permission.READ_CALENDAR}, REQ);
        } else if (START.equals(kind)) {
            begin();
        } else if (!CLIPBOARD.equals(kind)) {
            done(null);
        }
    }

    static boolean mayLocate(Context c) {
        return c.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** Reads the location while this screen is in front. */
    private void locate() {
        busy();
        final Job j = job;
        j.locating = PhoneTools.locate(getApplicationContext(), j::done);
    }

    /** START: gets ready what has to be there, then starts the other app's screen from this one. */
    private void begin() {
        final Job j = job;
        if (j.before == null) {
            startNow(j);
            return;
        }
        busy();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Exception failed = null;
            try {
                j.before.call();
            } catch (Exception e) {
                failed = e;
            }
            final Exception why = failed;
            main.post(() -> {
                if (why != null) j.done(why);
                else startNow(j);
            });
        }, "phone-tool").start();
    }

    /** Main thread. The result is true, or what Android threw. */
    private static void startNow(Job j) {
        // the user closed this screen, or the call gave up, while the file was copied: nothing opens behind their back
        if (j.screen == null || j.screen.isFinishing() || j.tap.over()) {
            j.done(null);
            return;
        }
        try {
            j.screen.startActivity(j.start);
            j.done(true);
        } catch (RuntimeException e) {
            j.done(e);
        }
    }

    /** What goes on, in the middle of the screen, once it takes a moment. */
    private void busy() {
        final int text = LOCATION.equals(kind()) ? R.string.tools_handoff_locating : START.equals(kind()) ? R.string.chat_working : 0;
        if (text == 0) return;
        LinearLayout box = Ui.row(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPaddingRelative(Ui.dp(this, 18), Ui.dp(this, 14), Ui.dp(this, 20), Ui.dp(this, 14));
        box.setBackground(Ui.rounded(this, Ui.CARD, 16));
        ProgressBar turning = new ProgressBar(this);
        turning.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        box.addView(turning, new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24)));
        TextView t = Ui.text(this, getString(text), 14, Ui.TEXT);
        t.setPaddingRelative(Ui.dp(this, 12), 0, 0, 0);
        box.addView(t);
        FrameLayout all = new FrameLayout(this);
        all.addView(box, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        all.setVisibility(View.INVISIBLE);
        all.postDelayed(() -> all.setVisibility(View.VISIBLE), BUSY_MS);
        setContentView(all);
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus || job == null || !CLIPBOARD.equals(kind())) return;
        String text = "";
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (job.own != null && !own(cm.getPrimaryClipDescription(), job.own)) {
                done(false);
                return;
            }
            ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence t = clip.getItemAt(0).coerceToText(this);
                if (t != null) text = t.toString();
            }
        } catch (Exception ignored) {
        }
        done(text);
    }

    private static boolean own(android.content.ClipDescription d, OwnCopy.Tap tap) {
        return d != null && tap.made(d.getTimestamp(), d.getExtras() != null
                && d.getExtras().getBoolean("android.content.extra.IS_SENSITIVE"));
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (PICK.equals(kind())) {
            done(result == RESULT_OK && data != null && data.getData() != null ? data.getData() : Boolean.FALSE);
            return;
        }
        File shot = FilesProvider.captureFile(this, String.valueOf(getIntent().getIdentifier()));
        if (result == RESULT_OK && job != null && !job.tap.over()) {
            done(shot);
            return;
        }
        shot.delete(); // (nobody takes it any more)
        done(false);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        boolean any = false;
        for (int r : results) any |= r == PackageManager.PERMISSION_GRANTED;
        if (any && job != null && !job.tap.over() && LOCATION.equals(kind())) locate();
        else done(any);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (job == null || job.screen != this) return;
        job.screen = null;
        if (!isFinishing()) return;
        job.result.complete(null);
        if (job.locating != null) job.locating.cancel();
    }
}
