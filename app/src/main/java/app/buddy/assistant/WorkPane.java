package app.buddy.assistant;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;

/** One chat's picture of what its agent works on now: live where there is a live one, else its latest step's. */
final class WorkPane {
    final String chat;
    private final ChatHub hub;
    private WorkView view;
    private final Runnable first;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** How long after its step has ended a picture still comes (keep): the screen as the step left it. */
    private static final long LINGER_MS = 3000;
    /** Something is drawn; has: or would be, were it on view. */
    boolean any, has;
    private String watching;
    /** The page's frames come to this, made for each watch (one for an earlier one is dropped). */
    private Browser.Frames watcher;
    /** The step lookAt draws (its frames and pictures stop once it has ended), or null (a team's tile). */
    private Work target;
    private boolean loading, screen, seen;
    private long run = -1;
    /** The running card's pane (keep): its last picture stays. last, lastAt: the step it is of, when it last ran. */
    private boolean keeps;
    private Work last;
    private long lastAt, loadedAt;
    private int kind = -1;

    /** first: told when there is something to see, and when it is of another kind; null for a tile, always on view. */
    WorkPane(ChatHub hub, String chat, WorkView view, Runnable first) {
        this.hub = hub;
        this.chat = chat;
        this.view = view;
        this.first = first;
    }

    /** Draws into another view from now on (the running step's text, or the full-screen one): from fresh. */
    void into(WorkView v) {
        if (v == view) return;
        close();
        view = v;
        any = false;
        kind = -1;
        gen++;
    }

    /**
     * Draws nowhere any more (its step's panel closed, the whole-screen view gone): nothing watched or fetched, and
     * no view or picture held. A frame or picture on its way is dropped (gen).
     */
    void detach() {
        close();
        view = null;
        target = null;
        any = false;
        kind = -1;
        gen++;
    }

    /** Each target (into, detach) a number: a frame or picture that comes for an earlier one is dropped. */
    private int gen;

    WorkView view() {
        return view;
    }

    boolean web() {
        return watching != null;
    }

    /** Its view showed something else meanwhile: drawn again at the next look. */
    void reset() {
        any = false;
    }

    /**
     * One step's picture (the chat's running step, or the step on the whole screen): live from its own source only (the
     * phone's hidden screen for a phone step, the browser's page for a browser step), else the step as it is. No other
     * step's work is drawn.
     */
    void lookAt(Work w) {
        Sessions.Session s = hub.sessions.find(chat);
        if (s == null || w == null || view == null) return;
        if (s.runFrom != run) {
            run = s.runFrom;
            any = seen = has = false;
        }
        if (w != target) any = false; // (another step: what is drawn is the one before's until it has its own)
        target = w;
        boolean live = w.running && (w.kind == Work.PHONE || w.kind == Work.WEB && w.tool.startsWith("browser_"));
        paint(s, live ? w : null, WorkView.has(w) ? w : null, true);
    }

    /**
     * The running card's picture (LiveCard): w is the step at work on the hidden screen or a page, null while the agent
     * does something else. It comes live while such a step runs and a moment longer; the last one stays until the run
     * ends (forget), also when its screen is gone. Nothing of another run's is ever left.
     */
    void keep(Work w) {
        Sessions.Session s = hub.sessions.find(chat);
        if (s == null || view == null) return;
        if (s.runFrom != run) {
            forget();
            run = s.runFrom;
        }
        keeps = true;
        long now = android.os.SystemClock.elapsedRealtime();
        if (w != null) {
            last = w;
            lastAt = now;
        } else if (now - lastAt > LINGER_MS) {
            last = null;
        }
        paint(s, last, null, true);
    }

    /** It has a picture, of the run that began then. */
    boolean of(long runFrom) {
        return any && run == runFrom;
    }

    /** The run is over: its picture goes, and one still on its way is dropped. */
    void forget() {
        if (run == -1) return;
        close();
        gen++;
        run = -1;
        last = null;
        loadedAt = 0;
        kind = -1;
        any = seen = has = false;
        if (view != null) view.clear();
    }

    /** pictures: with the live one; without, only what its steps have (nobody sees it now). For a team's tiles. */
    void look(boolean pictures) {
        Sessions.Session s = hub.sessions.find(chat);
        if (s == null || view == null) return;
        target = null;
        if (s.runFrom != run) { // another run: its picture isn't the last one's
            run = s.runFrom;
            any = seen = has = false;
            // (taken down too: it stood under the new run's words until that run had a step to draw)
            close();
            gen++;
            kind = -1;
            view.clear();
        }
        Work live = null, drawn = null;
        int n = 0;
        for (int i = s.messages.size() - 1; i >= 0 && n < 60; i--, n++) {
            Sessions.Msg m = s.messages.get(i);
            if (m.madeAt < s.runFrom) break;
            Work w = m.work;
            if (w == null) continue;
            if (live == null && drawn == null && (w.kind == Work.PHONE || w.kind == Work.WEB && w.tool.startsWith("browser_"))) live = w;
            if (w.worth()) {
                drawn = w;
                break;
            }
        }
        paint(s, live, drawn, pictures);
    }

    private void paint(Sessions.Session s, Work live, Work drawn, boolean pictures) {
        String key = Browser.key(chat);
        boolean page = live != null && live.kind == Work.WEB && Browser.running() && Browser.hasTab(key);
        screen = live != null && live.kind == Work.PHONE && Hidden.displayOf(chat) != Display.DEFAULT_DISPLAY;
        has = page || screen || drawn != null;
        if (!pictures) page = screen = false;
        if (page && watching == null) {
            watching = key;
            final int g = gen;
            watcher = (b, fw, fh) -> main.post(() -> {
                if (g != gen || watching == null || b == null || view == null || ended()) return;
                String[] p = Browser.page(watching);
                view.frame(b, true, p == null ? "" : p[0]);
                got();
            });
            Browser.watch(view.getContext().getApplicationContext(), key, watcher);
        } else if (!page && watching != null) {
            unwatch();
        }
        if (screen) load();
        if ((page || screen) && view.livePicture()) return;
        Work on = view.shown();
        if (drawn == null && any && on != null && on.from >= s.runFrom) drawn = on; // (it ended since: as it is now)
        if (drawn == null || (page || screen) && any) return;
        view.show(drawn);
        got();
    }

    private void got() {
        int k = view.shown() == null ? -2 : view.shown().kind;
        if (any && k == kind) return;
        kind = k;
        any = true;
        if (first != null) first.run();
    }

    /** Its step has ended: nothing live is drawn over it any more. */
    private boolean ended() {
        return target != null && !target.running;
    }

    /** The app on its hidden screen, as it is now. */
    private void load() {
        // (the running card is painted several times a second while a model on this phone works: one a second will do)
        if (loading || keeps && android.os.SystemClock.elapsedRealtime() - loadedAt < 900) return;
        loading = true;
        loadedAt = android.os.SystemClock.elapsedRealtime();
        final boolean ask = !seen; // (which app is there: asked until it is known that one is, not every second)
        final int width = Math.max(keeps ? 320 : 480, view.getWidth()), g = gen;
        new Thread(() -> {
            boolean app = !ask || Hidden.appOn(chat) != null;
            byte[] jpg = app ? Hidden.frame(BuddyApp.context(), chat, Math.min(width, 720), 70) : null;
            final Bitmap b = jpg == null ? null : BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
            main.post(() -> {
                loading = false;
                if (b == null || !screen && !keeps || g != gen || view == null || ended()) return;
                seen = true;
                view.frame(b, false, null);
                got();
            });
        }, "work-pane").start();
    }

    private void unwatch() {
        if (watching != null && watcher != null) Browser.unwatch(watching, watcher);
        watching = null;
        watcher = null;
    }

    void close() {
        unwatch();
        screen = false;
    }
}
