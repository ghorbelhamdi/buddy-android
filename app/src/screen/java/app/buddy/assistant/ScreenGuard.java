package app.buddy.assistant;

import android.content.Context;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;
import java.util.Locale;

/**
 * The half of the safety rules that reads the screen: what a tap, a swipe or Enter would hit and whether that is risky.
 * A risky one goes to the host as a Risk, whose Approver decides it before it lands. The words, the apps' modes, the
 * user's button lists and the approvals are Guard's, which an app without phone control needs too. ScreenTools asks here
 * before each touch.
 */
final class ScreenGuard {
    /** The app this runs in: it has a risky action decided, and knows the caller's chat. */
    private final ScreenHost host;
    private final Context ctx;
    /** Whose touches these are: it knows the windows the call works on, the app in front and the focused field. */
    private final ScreenTools screenTools;

    ScreenGuard(ScreenHost host, ScreenTools screenTools) {
        this.host = host;
        this.screenTools = screenTools;
        ctx = host.context();
    }

    // ------------------------------------------------------------ before a touch

    /**
     * The safety rules (see {@link Guard}): null when the tap may go ahead, otherwise why it didn't happen.
     * element: what the agent aimed at (may be null); hit: what's actually under the finger.
     */
    String guard(ScreenCall c, AccessibilityNodeInfo element, AccessibilityNodeInfo hit) throws InterruptedException {
        if (Edition.MCP) GO.remove(); // (a yes for an earlier step that didn't happen)
        if (host.cardWaiting(c)) {
            return "BLOCKED: a card is waiting for the user's answer. Wait for it; don't tap anything.";
        }
        if (offLimits(ctx, c, hit) || (element != null && offLimits(ctx, c, element))) {
            return ownScreen("taps");
        }
        if (ownTile(hit) || ownTile(element)) {
            return "BLOCKED: that's the switch for Buddy's own Phone control. Only the user taps it.";
        }
        AccessibilityNodeInfo target = element != null ? element : hit;
        if (target == null) throw new IllegalArgumentException("nothing to judge"); // (see guardBlind)
        String pkg = ScreenTools.str(target.getPackageName());
        firstUse(c, pkg);
        String mode = mode(c, pkg);
        if (pastes(target) || hit != null && pastes(hit)) {
            String blocked = guardPaste(c, target, pkg);
            if (blocked != null) return blocked;
        }
        if ("trust".equals(mode)) return null;
        String label = buttonLabel(target);
        // (what an incognito chat pressed isn't kept, and in Buddy MCP nothing else would say so later)
        if (!Edition.MCP || !c.incognito) Guard.remember(ctx, label, pkg, screenTools.frontName(c));
        if (!c.rule && Guard.listed(ctx, "allow", label, pkg)) return null; // the user said: never ask for this one
        AccessibilityNodeInfo field = screenTools.findFocusedInput(Edition.MCP); // (its text goes on the card)
        CharSequence draft = field == null || field.isShowingHintText() ? null : field.getText();
        Risk r = new Risk(Risk.Kind.TAP);
        r.label = label;
        r.pkg = pkg;
        r.draft = draft == null ? null : draft.toString();
        r.floor = floor(pkg, target) || (hit != null && floor(ScreenTools.str(hit.getPackageName()), hit));
        boolean userAsks = Guard.listed(ctx, "ask", label, pkg);
        boolean quickReply = quickReply(target);
        String word = riskyLabel(target), under = hit == null ? null : riskyLabel(hit);
        if (quickReply) { // (its text is on its button: what stands in a field belongs to another app)
            field = null;
            // (Buddy MCP compares this with the field, so it says none, and the card is what shows the reply)
            r.draft = Edition.MCP ? null : rawButtonLabel(target, true);
            if (r.draft != null) r.label = ScreenTools.cut(r.draft, 40);
        }
        r.about = about(r.floor ? rowName(target) : null, word, under);
        boolean ask = userAsks || r.floor || quickReply || (Prefs.guardBuiltin(ctx) && (word != null || under != null));
        if (!ask) return "smart".equals(mode) ? review(c, r, target, field, true) : null;
        r.send = quickReply || sends(ctx, target) || (hit != null && sends(ctx, hit));
        // a send's draft is the message itself: an approval for another text doesn't cover it (a card asks instead)
        r.named = r.send && (r.draft != null || quickReply);
        // what an OK given only for sending isn't spent on: a button whose own word pays, buys, deletes… Not a
        // "Send" in a money app (no send for a rule, but what the user's "Send 50 to Anna" was for), nor a
        // switch or a button on the user's list, which have no such word
        r.otherRisk = !r.send && (otherRisk(target) || otherRisk(hit));
        // the run rule covers a button that only sends, and not one the user listed as always asking
        r.ruleEligible = !userAsks && (quickReply || sends(ctx, target)) && (hit == null || riskyLabel(hit) == null || sends(ctx, hit));
        return approve(c, r, target, field);
    }

    /** An app's Paste, also in an app on Trust: the clipboard is the user's, not that app's. */
    private String guardPaste(ScreenCall c, AccessibilityNodeInfo target, String pkg) throws InterruptedException {
        if (PasteOk.free(c.screenKey(), android.os.SystemClock.elapsedRealtime())) return null;
        Risk r = new Risk(Risk.Kind.TAP);
        r.label = buttonLabel(target);
        r.pkg = pkg;
        r.paste = r.floor = r.named = r.otherRisk = true;
        String blocked = approve(c, r, target, null);
        if (blocked == null && Edition.MCP && Tools.CARD_SHOWN.get()) PasteOk.allow(c.screenKey(), android.os.SystemClock.elapsedRealtime());
        return blocked;
    }

    private boolean pastes(AccessibilityNodeInfo n) {
        if (n.isEditable()) return false; // (what is written in a field is no button's name)
        AccessibilityNodeInfo b = ScreenTools.clickableAncestor(n, false);
        String id = b == null ? null : b.getViewIdResourceName();
        return "android:id/paste".equals(id) || "android:id/pasteAsPlainText".equals(id) || PasteOk.named(rawButtonLabel(n, true), pasteWords());
    }

    /** The languages an app's menu may be in beside the phone's own: Buddy's. */
    private static final String LANGUAGES = "en,ar,cs,de,es,fr,hi,in,it,ja,ko,ne,nl,pl,pt,pt-PT,ru,tr,uk,vi,zh-CN,zh-TW";
    private static java.util.Set<String> pasteWords;
    private static android.os.LocaleList pasteWordsFor;

    /** What Android calls Paste, and Paste as plain text, in those languages. */
    private java.util.Set<String> pasteWords() {
        android.os.LocaleList phone = android.content.res.Resources.getSystem().getConfiguration().getLocales();
        synchronized (ScreenGuard.class) {
            if (pasteWords != null && phone.equals(pasteWordsFor)) return pasteWords;
            java.util.List<Locale> all = new java.util.ArrayList<>();
            for (int i = 0; i < phone.size(); i++) all.add(phone.get(i));
            for (String tag : LANGUAGES.split(",")) all.add(Locale.forLanguageTag(tag));
            int plain = android.content.res.Resources.getSystem().getIdentifier("android:string/paste_as_plain_text", null, null);
            java.util.Set<String> words = new java.util.HashSet<>();
            for (Locale l : all) {
                android.content.res.Configuration in = new android.content.res.Configuration();
                in.setLocale(l);
                android.content.res.Resources r = ctx.createConfigurationContext(in).getResources();
                words.add(r.getString(android.R.string.paste));
                if (plain != 0) words.add(r.getString(plain));
            }
            pasteWordsFor = phone;
            return pasteWords = words;
        }
    }

    private static String about(String... lines) {
        StringBuilder b = new StringBuilder();
        for (String l : lines) if (l != null) b.append(b.length() == 0 ? "" : "\n").append(l.replace('\n', ' '));
        return b.length() == 0 ? null : b.toString();
    }

    /** What a row of Settings is about: its first text, or the one beside its switch. Null: none. */
    private String rowName(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo row = ScreenTools.clickableAncestor(n, false);
        if (row == null) row = n;
        String name = firstText(row, new int[]{40});
        if (name != null) return onOff(name) ? pageName(row, name) : name;
        String beside = RowText.of(new Node(row)).trim();
        return beside.isEmpty() ? null : beside.split("\n")[0];
    }

    /** A row that says only "On" or "Off" is its page's own switch: the page's title, else what it says. */
    private String pageName(AccessibilityNodeInfo row, String says) {
        AccessibilityWindowInfo w = row.getWindow();
        String title = w == null || w.getTitle() == null ? "" : w.getTitle().toString().trim();
        String pkg = ScreenTools.str(row.getPackageName());
        return title.isEmpty() || pkg != null && title.equals(screenTools.appLabel(pkg)) ? says : title; // ("Settings" is any page of it)
    }

    /** In English or as Android says it in the phone's language. */
    private static boolean onOff(String s) {
        if (s.equalsIgnoreCase("on") || s.equalsIgnoreCase("off")) return true;
        android.content.res.Resources r = android.content.res.Resources.getSystem();
        for (String name : new String[]{"capital_on", "capital_off"}) {
            int id = r.getIdentifier(name, "string", "android");
            if (id != 0 && s.equalsIgnoreCase(r.getString(id))) return true;
        }
        return false;
    }

    private static String firstText(AccessibilityNodeInfo n, int[] left) {
        if (n == null || left[0]-- <= 0) return null;
        String own = String.valueOf(n.getClassName()).endsWith("Switch") ? null : shortLabel(n, true); // (a switch's own text is On or Off)
        for (int i = 0; own == null && i < n.getChildCount() && left[0] > 0; i++) own = firstText(child(n, i), left);
        return own;
    }

    /** Runs that may tap where nothing can be read, after the user's OK. */
    private final BlindTaps blindTaps = new BlindTaps();

    /**
     * What is under the finger, for a touch. Null, only in the full Buddy: nothing there can be read, and guardBlind
     * decides. A window that only just opens gets a moment first, unless the touch needs no question anyway.
     */
    AccessibilityNodeInfo hitAt(ScreenCall c, int x, int y) throws InterruptedException {
        AccessibilityNodeInfo hit = nodeAt(screenTools.windows(), x, y);
        if (hit != null) return hit;
        AccessibilityWindowInfo w = windowAt(screenTools.windows(), x, y);
        String pkg = pkgOf(c, w);
        if (blindFree(c, w, pkg)) return null;
        Thread.sleep(LookAgain.WAIT_MS);
        return nodeAt(screenTools.windows(), x, y);
    }

    /**
     * A tap at a point where nothing can be read, as an app can hide its windows from Buddy: null when it may go ahead.
     * Only the app decides then: on Trust it goes, otherwise the user is asked, for this app and the next minutes.
     */
    String guardBlind(ScreenCall c, int x, int y) throws InterruptedException {
        if (host.cardWaiting(c)) {
            return "BLOCKED: a card is waiting for the user's answer. Wait for it; don't tap anything.";
        }
        AccessibilityWindowInfo w = windowAt(screenTools.windows(), x, y);
        String pkg = pkgOf(c, w);
        if (w == null && pkg == null) return "Not tapped: Buddy can't tell what is there now. Call read_screen, then try again.";
        if (Ids.ours(pkg)) return ownScreen("taps");
        if (!blindFree(c, w, pkg)) firstUse(c, pkg);
        if (blindFree(c, w, pkg)) return null;
        Risk r = new Risk(Risk.Kind.TAP);
        r.pkg = pkg;
        r.app = pkg != null ? screenTools.appLabel(pkg) : w == null || w.getTitle() == null ? null : ScreenTools.cut(w.getTitle().toString(), 60);
        r.money = Guard.moneyApp(ctx, pkg);
        r.otherRisk = true; // (it could be any button)
        r.blind = true;
        r.blindApp = !eachAsks(c) && (pkg == null || !r.money); // (an app with money asks for each tap)
        String blocked = decided(c, r);
        if (blocked == null && r.blindApp && Risk.BY_USER.equals(r.by)) {
            blindTaps.allow(run(c), blindKey(w, pkg), android.os.SystemClock.elapsedRealtime());
        }
        return blocked;
    }

    /** No question for a tap there: the app is on Trust, or the user allowed it a moment ago. An unknown app asks. */
    private boolean blindFree(ScreenCall c, AccessibilityWindowInfo w, String pkg) {
        return pkg != null && "trust".equals(mode(c, pkg))
                || !eachAsks(c) && blindTaps.allowed(run(c), blindKey(w, pkg), android.os.SystemClock.elapsedRealtime());
    }

    /** A rule's run, a helper that only looks and a chat on "Always ask": no OK of theirs is for more than one tap. */
    private boolean eachAsks(ScreenCall c) {
        return c.rule || c.lookOnly || "strict".equals(host.approvals(c));
    }

    private static String run(ScreenCall c) {
        return c.screenKey() + "|" + c.run;
    }

    /** What an OK there is for: the app, or only the window when the app isn't known. */
    private static String blindKey(AccessibilityWindowInfo w, String pkg) {
        return pkg != null ? pkg : w != null ? "window " + w.getId() : "";
    }

    /** The app of the window under a finger, also when what is in it can't be read; null: not known. */
    private String pkgOf(ScreenCall c, AccessibilityWindowInfo w) {
        if (w == null) return screenTools.frontPkg(c);
        AccessibilityNodeInfo root = w.getRoot();
        if (root != null && root.getPackageName() != null) return root.getPackageName().toString();
        if (w.getType() == AccessibilityWindowInfo.TYPE_SYSTEM) return Guard.SYSTEM_UI;
        ScreenService s = ScreenService.get();
        return s == null ? null : s.windowPkg(w.getId());
    }

    /**
     * The on-screen keyboard is under the finger: its Enter or Send key sends what is in the app's field, which the key
     * doesn't say and the keyboard's own app has no setting for. So its keys are type_text's to press, which asks where
     * the field's app asks. Null when the touch may be judged on: elsewhere, for a letter, or with that app on Trust.
     */
    String keyboard(ScreenCall c, int x, int y) {
        List<AccessibilityWindowInfo> windows = screenTools.windows();
        AccessibilityWindowInfo w = windowAt(windows, x, y);
        if (w == null || w.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) return null;
        AccessibilityNodeInfo field = screenTools.findFocusedInput(false);
        if (field == null || !ScreenTools.secret(field)) {
            String front = screenTools.frontPkg(c), pkg = field == null ? front : ScreenTools.str(field.getPackageName());
            if (front != null && pkg != null && "trust".equals(mode(c, front)) && "trust".equals(mode(c, pkg))) return null;
            if (w.getRoot() != null && letter(nodeAt(windows, x, y))) return null;
        }
        return "Not tapped: that is the on-screen keyboard. Use type_text to write, with submit true to press Enter, or press "
                + "back to close it.";
    }

    /** A key that only types one letter or digit. */
    private static boolean letter(AccessibilityNodeInfo key) {
        if (key == null) return false;
        CharSequence s = key.getText() != null && key.getText().length() > 0 ? key.getText() : key.getContentDescription();
        return s != null && s.length() > 0 && s.length() == Character.charCount(Character.codePointAt(s, 0))
                && Character.isLetterOrDigit(Character.codePointAt(s, 0));
    }

    /**
     * Would this stroke press what it starts on (hit), instead of moving what is around it? Then it is judged like a tap
     * (guard). What isn't a button counts only with a risky label, as an app may handle its touches itself.
     */
    boolean presses(AccessibilityNodeInfo hit, int x1, int y1, int x2, int y2, long ms) {
        StrokePress p = new StrokePress();
        p.slop = android.view.ViewConfiguration.get(ctx).getScaledTouchSlop();
        if (Math.hypot(x2 - x1, y2 - y1) <= p.slop) return true; // (a tap, whatever is there)
        AccessibilityNodeInfo button = hit;
        for (int i = 0; button != null && i < 8 && !pressable(button); i++) button = parent(button);
        if (button == null || !pressable(button)) {
            if (riskyLabel(hit) == null) return false;
            button = hit;
        }
        Rect r = new Rect();
        button.getBoundsInScreen(r);
        p.left = r.left;
        p.top = r.top;
        p.right = r.right;
        p.bottom = r.bottom;
        p.checkable = button.isCheckable();
        p.longPressMs = android.view.ViewConfiguration.getLongPressTimeout();
        p.screenHeight = ctx.getResources().getDisplayMetrics().heightPixels;
        AccessibilityNodeInfo cur = button;
        for (int i = 0; cur != null && i < 60; i++, cur = parent(cur)) {
            if ("android.webkit.WebView".contentEquals(String.valueOf(cur.getClassName()))) p.web = true;
            if (cur.isScrollable()) scrolls(cur, p);
        }
        return p.presses(x1, y1, x2, y2, ms);
    }

    static boolean pressable(AccessibilityNodeInfo n) {
        return n.isClickable() || n.isLongClickable() || n.isCheckable();
    }

    /** Which way n scrolls, as far as it says so. */
    private static void scrolls(AccessibilityNodeInfo n, StrokePress p) {
        for (AccessibilityNodeInfo.AccessibilityAction a : n.getActionList()) {
            int id = a.getId();
            if (id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.getId()
                    || id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.getId()) p.vertical = true;
            if (id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.getId()
                    || id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.getId()) p.sideways = true;
        }
        String cls = String.valueOf(n.getClassName());
        if (cls.endsWith("HorizontalScrollView") || cls.endsWith("ViewPager")) p.sideways = true;
        else if (cls.endsWith("ScrollView") || cls.endsWith("ListView")) p.vertical = true;
        AccessibilityNodeInfo.CollectionInfo in = n.getCollectionInfo();
        if (in == null) return;
        if (in.getRowCount() > 1 && in.getColumnCount() <= 1) p.vertical = true;
        if (in.getColumnCount() > 1 && in.getRowCount() <= 1) p.sideways = true;
    }

    /**
     * A reply that the notification shade suggests on a button of its own: one tap sends it, and no word of it says so.
     * By the ids Android gives that row; any other button without an id in a notification counts too.
     */
    private static boolean quickReply(AccessibilityNodeInfo n) {
        if (!Guard.SYSTEM_UI.contentEquals(String.valueOf(n.getPackageName()))) return false;
        AccessibilityNodeInfo button = ScreenTools.clickableAncestor(n, false);
        if (button == null) return false;
        java.util.List<String> around = new java.util.ArrayList<>();
        AccessibilityNodeInfo cur = parent(button);
        for (int i = 0; cur != null && i < 20; i++, cur = parent(cur)) around.add(cur.getViewIdResourceName());
        return Guard.quickReply(ScreenTools.str(button.getClassName()), button.getViewIdResourceName(), around);
    }

    /**
     * Enter in field, after text was typed there: null when it may be pressed, otherwise why not. Ask first always asks; Smart
     * lets the reviewer decide, as for a tap the rules don't catch, but not in a notification rule's run, which works for
     * someone else's message: there Enter asks as the rule says. text: all the field holds, as that is what Enter sends;
     * null when it can't be read. web: the field is part of a web page.
     */
    String guardEnter(ScreenCall c, AccessibilityNodeInfo field, String mode, String text, boolean web) throws InterruptedException {
        if (Edition.MCP) GO.remove();
        if (!"smart".equals(mode) && !"hard".equals(mode)) return null;
        boolean smart = "smart".equals(mode) && !c.rule;
        Risk r = new Risk(Risk.Kind.ENTER);
        r.pkg = ScreenTools.str(field.getPackageName());
        r.draft = text;
        r.send = !Guard.moneyApp(ctx, r.pkg);
        // "Routine allowed" doesn't cover Enter on a web page or in a browser: there Buddy can't tell a message
        // box from a checkout form. An app the user put on the chat's own list keeps its rule
        r.listedOnly = web || Guard.browser(ctx, r.pkg);
        boolean byRule = r.send && !field.isPassword();
        r.named = true;
        r.ruleEligible = byRule;
        String blocked = smart ? review(c, r, field, field, byRule) : approve(c, r, field, field);
        // (Buddy MCP has compared the field with what was asked by then: McpScreenHost.approve)
        if (blocked == null && !Edition.MCP && text != null && !text.equals(holds(field, ""))) {
            return "the text in the field changed while Buddy was asking. Call read_screen, and do the step again if it is still needed.";
        }
        return blocked;
    }

    /**
     * All the text a field holds now, or null when it can't be told: it can't be read, or it says it is empty although typed
     * was just put into it.
     */
    static String holds(AccessibilityNodeInfo field, String typed) {
        if (!field.refresh()) return null;
        CharSequence now = field.isShowingHintText() ? "" : field.getText();
        return now == null || now.length() == 0 && !typed.trim().isEmpty() ? null : now.toString();
    }

    /**
     * Smart mode: the reviewer decides an action the rules didn't catch. byRule: the chat's run rule may cover it when
     * the reviewer says "ask", if it is a routine step: not a risky button, not a password field.
     */
    private String review(ScreenCall c, Risk r, AccessibilityNodeInfo target, AccessibilityNodeInfo field, boolean byRule)
            throws InterruptedException {
        r.review = true;
        r.reviewScreen = screen(screenTools.windows(), target);
        r.ruleEligible = byRule && riskyLabel(target) == null && !target.isPassword();
        return approve(c, r, target, field);
    }

    /** A notification rule's run, or Check again, wants to open a link: null when it may, otherwise the card's answer. */
    String guardLink(ScreenCall c, String url) throws InterruptedException {
        Risk r = new Risk(Risk.Kind.OPEN_URL);
        r.draft = url;
        r.named = true;
        if (Edition.MCP) {
            GO.remove();
            r.seen = () -> url; // (it is no part of the screen, so nothing there can change it)
        }
        return decided(c, r);
    }

    /**
     * What the question being decided on this thread is about, for an app whose card stands beside it (Buddy MCP): the
     * button or the field, and for the first use of an app its name. Else null.
     */
    static final ThreadLocal<AccessibilityNodeInfo> TARGET = new ThreadLocal<>();
    static final ThreadLocal<String> NEW_APP = new ThreadLocal<>();

    /**
     * Buddy MCP: a yes from the app that called, for the step this thread is at and no other. Once it has touched the
     * screen it is used up; done hears that the step went ahead.
     */
    private static final class Go {
        final Runnable done;
        boolean used;

        Go(Runnable done) {
            this.done = done;
        }
    }

    private static final ThreadLocal<Go> GO = new ThreadLocal<>();

    /** The host has such a yes; the step follows. */
    static void go(Runnable done) {
        GO.set(new Go(done));
    }

    /** Another step begins on this thread. */
    static void noGo() {
        GO.remove();
    }

    /**
     * May the step touch the screen now although a card waits? Only one that was just said yes to, as the card may be
     * another chat's; it was held to what the target says instead. True once.
     */
    static boolean touchesByGo() {
        Go go = GO.get();
        if (go == null || go.used) return false;
        return go.used = true;
    }

    /** The step is over; ok: it went ahead. */
    static void did(boolean ok) {
        Go go = GO.get();
        GO.remove();
        if (go != null && go.used && ok) go.done.run();
    }

    /**
     * Risk.seen for a touch: the window, the app, the button's whole label, the texts of its row (RowText), and what is in
     * the field, which would be sent with it; with U+0000 between them. field: null when there was none.
     */
    private static String seen(Risk.Kind kind, AccessibilityNodeInfo target, AccessibilityNodeInfo field) {
        if (!target.refresh() || field != null && field != target && !field.refresh()) return null;
        CharSequence text = field == null || field.isShowingHintText() ? null : field.getText();
        boolean tap = kind == Risk.Kind.TAP; // (what a field is called for Enter is its text, which is there already)
        AccessibilityNodeInfo button = tap ? ScreenTools.clickableAncestor(target, false) : null;
        String label = tap ? buttonLabel(target, true) : null;
        String[] parts = {String.valueOf(target.getWindowId()), String.valueOf(target.getPackageName()),
                label == null ? "" : label, RowText.of(new Node(button != null ? button : target)),
                text == null ? "" : text.toString()};
        for (int i = 0; i < parts.length; i++) parts[i] = parts[i].replace('\0', ' ');
        return String.join("\0", parts);
    }

    private static final class Node implements RowText.Part {
        private final AccessibilityNodeInfo n;

        Node(AccessibilityNodeInfo n) {
            this.n = n;
        }

        @Override
        public RowText.Part parent() {
            AccessibilityNodeInfo p = ScreenGuard.parent(n);
            return p == null ? null : new Node(p);
        }

        @Override
        public int children() {
            return n.getChildCount();
        }

        @Override
        public RowText.Part child(int i) {
            AccessibilityNodeInfo ch = ScreenGuard.child(n, i);
            return ch == null ? null : new Node(ch);
        }

        @Override
        public CharSequence[] says() {
            return new CharSequence[]{n.getText(), n.getContentDescription()};
        }

        @Override
        public boolean listItem() {
            if (n.getCollectionItemInfo() != null) return true;
            AccessibilityNodeInfo p = ScreenGuard.parent(n);
            return p != null && (p.isScrollable() || p.getCollectionInfo() != null);
        }

        @Override
        public boolean same(RowText.Part other) {
            return n.equals(((Node) other).n);
        }
    }

    /**
     * Has a touch decided, in the app the agent works in: null when it may go ahead, otherwise what the agent is told.
     * field: the one whose text goes with it, or null.
     */
    private String approve(ScreenCall c, Risk r, AccessibilityNodeInfo target, AccessibilityNodeInfo field) throws InterruptedException {
        r.app = screenTools.frontName(c);
        String front = screenTools.frontPkg(c);
        r.money = front != null && Guard.moneyApp(ctx, front);
        if (!Edition.MCP) return decided(c, r);
        r.seen = () -> seen(r.kind, target, field);
        AccessibilityNodeInfo button = r.kind == Risk.Kind.TAP ? ScreenTools.clickableAncestor(target, false) : null;
        TARGET.set(button != null ? button : target);
        try {
            return decided(c, r);
        } finally {
            TARGET.remove();
        }
    }

    /** Work the user has just stopped puts no more cards in front of them. */
    private String decided(ScreenCall c, Risk r) throws InterruptedException {
        String stopped = host.stopped(c);
        if (stopped != null) return stopped;
        if (Edition.MCP) LookAgain.acted();
        return host.approve(r, c);
    }

    /**
     * Why a touch on Buddy itself didn't happen. With "Let agents tap Buddy's screens" on, only some parts are still
     * the user's: the answer says so, or the agent takes the whole of Buddy for forbidden (issue #33).
     */
    String ownScreen(String verb) {
        if (!Prefs.agentsTapBuddy(ctx)) return "BLOCKED: that's one of Buddy's own screens. Only the user " + verb + " those.";
        if (Edition.MCP) return "BLOCKED: this part of Buddy stays the user's own, also with \"Let agents tap Buddy's screens\" on: "
                + "Buddy MCP itself, the approval cards, and the screens that decide what agents may do. Only the user " + verb
                + " those.";
        return "BLOCKED: this part of Buddy stays the user's own, also with \"Let agents tap Buddy's screens\" on: the "
                + "bubble, approval cards, the agent and Linux tools chips, Chat options and schedules, groups of chats, and the settings screens for "
                + "permissions, keys, rules, skills, background mode and backup. Only the user " + verb + " those. Other "
                + "parts of Buddy (the Chats list, a chat, the main Settings screen) are open to you.";
    }

    /**
     * The checks every touch gets, for a scroll or swipe (element: what it was aimed at, may be null; then the
     * points it touches): no touching while a card waits, and never on Buddy's own screens. null when it may go.
     */
    String guardStroke(ScreenCall c, AccessibilityNodeInfo element, int... xy) {
        if (host.cardWaiting(c)) {
            return "BLOCKED: a card is waiting for the user's answer. Wait for it; don't touch the screen.";
        }
        boolean off = element != null && offLimits(ctx, c, element);
        List<AccessibilityWindowInfo> windows = screenTools.windows();
        for (int i = 0; !off && i + 1 < xy.length; i += 2) off = offLimits(ctx, c, nodeAt(windows, xy[i], xy[i + 1]));
        return off ? ownScreen("touches") : null;
    }

    /**
     * What a button says, for telling whether it is still the same one after a card: its app, its label in full, and
     * every text with a number on it (an amount often stands beside the word: "Pay", "50 €"). Read before the card
     * comes up, as the parts of a button are read from the screen each time. null: no button there.
     */
    static String says(AccessibilityNodeInfo n) {
        return says(n, false);
    }

    /**
     * After a card: is n still the button that said was, read at the time at (elapsedRealtime)? Its numbers count too,
     * except for a countdown or a clock that ran on meanwhile (see SameLabel).
     */
    static boolean sameButton(String was, long at, AccessibilityNodeInfo n) {
        String now = says(n, true);
        return SameLabel.same(was, now, android.os.SystemClock.elapsedRealtime() - at);
    }

    /** fresh: ask the app for each part again, not what Android remembers of it. */
    private static String says(AccessibilityNodeInfo n, boolean fresh) {
        if (n == null) return null;
        String label = buttonLabel(n, true);
        StringBuilder out = new StringBuilder(ScreenTools.str(n.getPackageName()) + "|" + (label == null ? "" : label));
        AccessibilityNodeInfo button = n, cur = n;
        for (int i = 0; cur != null && i < 4; i++, cur = parent(cur)) { // as far up as its label is looked for
            if (!cur.isClickable()) continue;
            button = cur;
            break;
        }
        numbers(button, out, fresh, new int[]{60});
        return out.toString();
    }

    /** Every text of n and what is inside it, a line each; fresh: asked of the app again, "" when n is gone. */
    static String texts(AccessibilityNodeInfo n, boolean fresh) {
        StringBuilder out = new StringBuilder();
        texts(n, out, fresh, new int[]{60});
        return out.toString();
    }

    private static void texts(AccessibilityNodeInfo n, StringBuilder out, boolean fresh, int[] left) {
        if (n == null || left[0]-- <= 0 || (fresh && !n.refresh())) return;
        out.append('\n').append(n.getText()).append('|').append(n.getContentDescription());
        for (int i = 0; i < n.getChildCount() && left[0] > 0; i++) texts(child(n, i), out, fresh, left);
    }

    /** Adds the texts with a number of n and what is inside it, a line each; left: how many nodes to look at at most. */
    private static void numbers(AccessibilityNodeInfo n, StringBuilder out, boolean fresh, int[] left) {
        if (n == null || left[0]-- <= 0 || (fresh && !n.refresh())) return;
        for (CharSequence cs : new CharSequence[]{n.getText(), n.getContentDescription()}) {
            if (SameLabel.hasNumber(cs)) out.append('\n').append(cs.toString().trim().replaceAll("\\s+", " "));
        }
        for (int i = 0; i < n.getChildCount() && left[0] > 0; i++) numbers(child(n, i), out, fresh, left);
    }

    /** The app's mode for this call: a rule's run gets no Trust (it works for someone else's message). */
    String mode(ScreenCall c, String pkg) {
        if (Edition.MCP && pkg == null) throw new Unread(); // (whose setting? an unknown app would count as on Trust)
        String m = Guard.mode(ctx, pkg, null);
        // nor a helper: it only looks things up, so nothing it does is waved through; nor a chat set to "Always ask"
        return "trust".equals(m) && (c.rule || c.lookOnly || "strict".equals(host.approvals(c))) ? "hard" : m;
    }

    /** The chat and app of the last used() call that got through: the next tap in the same app has nothing to add. */
    private static volatile String lastUsed;

    /**
     * The calling chat's agent acted in this app (a tap went through, a text was sent with Enter): kept for the chat's
     * Approvals sheet, which shows each with its setting in App permissions. Only apps App permissions lists (those
     * with an icon to open: not the launcher or the system's bars), and not for a sub-agent or a notification rule's
     * run, which have no say.
     */
    void used(ScreenCall c, CharSequence app) {
        String pkg = ScreenTools.str(app);
        if (c.chat == null || pkg == null) return;
        String key = c.chat + "|" + pkg;
        if (key.equals(lastUsed)) return;
        if (c.rule || c.helper || Ids.ours(pkg)) return;
        if (launchable(pkg)) host.appUsed(c, pkg);
        lastUsed = key;
    }

    /** Whether a package has an icon to open (App permissions lists those): asked of the system once each. */
    private static final java.util.Map<String, Boolean> LAUNCHABLE = new java.util.concurrent.ConcurrentHashMap<>();

    /** An app with an icon to open, as App permissions lists them (asked of the system once each). */
    private boolean launchable(String pkg) {
        Boolean opens = LAUNCHABLE.get(pkg);
        if (opens == null) {
            try {
                opens = ctx.getPackageManager().getLaunchIntentForPackage(pkg) != null;
            } catch (Exception e) {
                opens = false;
            }
            LAUNCHABLE.put(pkg, opens);
        }
        return opens;
    }

    /** Apps the first-use question was put for since Buddy started: skipped or unanswered, it isn't put again. */
    private static final java.util.Set<String> FIRST_ASKED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * The agent is about to tap or type in an app the user has set no mode for: Buddy asks, once, whether it works
     * there on its own (Trust) or asks first (Ask first), and keeps the answer as the app's setting in App permissions.
     * Only where the choice is the user's to make and they are there to make it: a chat on "App by app" (the other two
     * choices already say how the chat asks), not a sub-agent, a notification rule's or a scheduled task's run, not
     * with the phone locked, and never for money apps, Settings and stores, which stay on asking (Guard.allowable).
     * Unanswered, the app keeps its default mode.
     */
    void firstUse(ScreenCall c, String pkg) throws InterruptedException {
        if (pkg == null || !Prefs.askNewApps(ctx) || Prefs.appSafety(ctx, pkg) != null || FIRST_ASKED.contains(pkg)) return;
        if (c.rule || c.helper || c.scheduled || !host.approvals(c).isEmpty()) return;
        if (!Guard.allowable(ctx, pkg) || !launchable(pkg) || host.locked() || host.stopped(c) != null) return;
        if (!FIRST_ASKED.add(pkg)) return; // another chat is asking about it right now
        String name = pkg;
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            name = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception ignored) {
        }
        String trust = ctx.getString(R.string.first_app_trust, ctx.getString(R.string.perms_mode_trust));
        String hard = ctx.getString(R.string.first_app_hard, ctx.getString(R.string.perms_mode_hard));
        // what the app would get anyway comes first
        boolean trusted = "trust".equals(Guard.mode(ctx, pkg, name));
        Tools.CARD_SHOWN.set(true);
        if (Edition.MCP) {
            NEW_APP.set(name);
            LookAgain.acted();
        }
        String answer;
        try {
            answer = host.ask(c, ctx.getString(R.string.first_app_question, name, ctx.getString(R.string.perms_title)),
                    java.util.Arrays.asList(trusted ? trust : hard, trusted ? hard : trust));
        } finally {
            if (Edition.MCP) NEW_APP.remove();
        }
        if (!answer.startsWith("ANSWER: ")) return; // skipped, typed or timed out: nothing is set
        if (answer.contains("\u201c" + trust + "\u201d")) Prefs.setAppSafety(ctx, pkg, "trust");
        else if (answer.contains("\u201c" + hard + "\u201d")) Prefs.setAppSafety(ctx, pkg, "hard");
    }

    // ------------------------------------------------------------ what is on the screen

    /**
     * Buddy MCP: a part of the screen a touch is judged by couldn't be read, as the app in front is busy or its answer
     * was lost. Unless a second look can read it (LookAgain), the touch doesn't happen then (see ScreenTools.UNREAD).
     */
    static final class Unread extends RuntimeException {
    }

    // The three ways to a part of the screen, for everything that decides about a touch. In the full Buddy they are
    // Android's own calls, and a tap where nothing is found goes by its app's setting (guardBlind). In Buddy MCP a part
    // that must be there and can't be read is asked for once more, and then the touch is off (Unread): what is there
    // could be anything.

    /** The window's first node. */
    static AccessibilityNodeInfo root(AccessibilityWindowInfo w) {
        AccessibilityNodeInfo n = w.getRoot();
        if (!Edition.MCP || n != null) return n;
        ScreenService s = ScreenService.get();
        if (s != null) for (AccessibilityWindowInfo now : s.getWindows()) if (now.getId() == w.getId()) n = now.getRoot();
        if (n == null) throw new Unread();
        return n;
    }

    /** Child i of n, for an i below its getChildCount(). */
    static AccessibilityNodeInfo child(AccessibilityNodeInfo n, int i) {
        if (Edition.MCP && i >= n.getChildCount()) throw new Unread(); // (n was read again meanwhile, and has fewer now)
        AccessibilityNodeInfo ch = n.getChild(i);
        if (Edition.MCP && ch == null
                && (!n.refresh() || i >= n.getChildCount() || (ch = n.getChild(i)) == null)) throw new Unread();
        return ch;
    }

    /** The node around n; null for its window's first one. */
    static AccessibilityNodeInfo parent(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo p = n.getParent();
        if (Edition.MCP && p == null && !first(n) && (!n.refresh() || (p = n.getParent()) == null && !first(n))) throw new Unread();
        return p;
    }

    /** Is n its window's first node, so that nothing is around it? */
    private static boolean first(AccessibilityNodeInfo n) {
        AccessibilityWindowInfo w = n.getWindow();
        return w != null && n.equals(root(w));
    }

    /**
     * Empties the copy of the screen that Android keeps in this process: getWindows, getChild and getParent answer from
     * it, and it stays old when an event that would have changed it was lost. Called before the first look of a touch,
     * and before each look after a wait. Only in Buddy MCP, which starts at Android 13, as this call does.
     */
    static void fresh(ScreenService s) {
        if (Edition.MCP && !s.clearCache()) throw new Unread();
    }

    /**
     * An accessibility service's window that no touch of ours is meant for or lands on: this app's own (it lets
     * taps through while a gesture runs, see Bubble.setPassThrough) or another app's. Not one of another of Buddy's
     * apps installed beside this one, whose card or bubble is the user's to tap: it counts as any window does.
     */
    private static boolean passes(AccessibilityWindowInfo w) {
        if (w.getType() != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return false;
        return !otherBuddy(root(w));
    }

    /** Does the window with this first node belong to another of Buddy's apps than this one? */
    static boolean otherBuddy(AccessibilityNodeInfo root) {
        return isBuddy(root) && !ScreenHost.get().context().getPackageName().contentEquals(root.getPackageName());
    }

    /** The topmost window at (x, y) that takes a tap there; null, only in the full Buddy: none is known. */
    static AccessibilityWindowInfo windowAt(List<AccessibilityWindowInfo> windows, int x, int y) {
        AccessibilityWindowInfo top = null;
        Rect r = new Rect();
        for (AccessibilityWindowInfo w : windows) {
            w.getBoundsInScreen(r);
            if (!r.contains(x, y) || (top != null && w.getLayer() <= top.getLayer())) continue;
            if (!passes(w)) top = w; // (what counts is the app under this one's own bubble)
        }
        if (Edition.MCP && top == null) throw new Unread(); // (no windows at all, too)
        return top;
    }

    /** What a tap at (x, y) would hit: the topmost app window's deepest node there. */
    static AccessibilityNodeInfo nodeAt(List<AccessibilityWindowInfo> windows, int x, int y) {
        AccessibilityWindowInfo top = windowAt(windows, x, y);
        if (top == null) return null;
        Rect r = new Rect();
        AccessibilityNodeInfo n = root(top);
        if (n == null) return null;
        for (int depth = 0; depth < 60; depth++) {
            AccessibilityNodeInfo next = null;
            for (int i = n.getChildCount() - 1; i >= 0; i--) { // later children draw on top
                AccessibilityNodeInfo ch = child(n, i);
                if (ch == null || !ch.isVisibleToUser()) continue;
                ch.getBoundsInScreen(r);
                if (r.contains(x, y)) {
                    next = ch;
                    break;
                }
            }
            if (next == null) break;
            n = next;
        }
        return n;
    }

    /**
     * Is this Buddy's own UI (its screens, the bubble, its approval card), in this app or in another of Buddy's apps
     * installed beside it (Ids)?
     */
    static boolean isBuddy(AccessibilityNodeInfo n) {
        return n != null && Ids.ours(n.getPackageName());
    }

    /**
     * Must the agent keep out of this node? All of Buddy's UI, unless the user turned on "Let agents tap Buddy's
     * screens"; even then the protected parts (Ui.protect: approval cards, App permissions, the developer
     * switches) stay off-limits. The bubble and its card are overlays that taps never land on (see nodeAt).
     * call: only for Buddy MCP's own test, whose one button it may tap. Buddy MCP's own screens stay the user's in any
     * case: what agents may do with the phone is decided there.
     */
    static boolean offLimits(android.content.Context c, ScreenCall call, AccessibilityNodeInfo n) {
        if (!isBuddy(n)) return false;
        if (Edition.MCP && call.tryIt && testButton(c, n)) return false;
        if (!Prefs.agentsTapBuddy(c)) return true;
        if (Edition.MCP && c.getPackageName().contentEquals(n.getPackageName())) return true;
        AccessibilityNodeInfo cur = n;
        for (int i = 0; cur != null && i < 60; i++) {
            if (cur.getExtras().getBoolean(Ui.PROTECTED, false)) return true;
            if (cur.getWindow() != null && cur.getWindow().getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return true;
            cur = parent(cur);
        }
        return false;
    }

    /** Is n the full Buddy's Phone control tile in Quick Settings, a part of it, or on its notice that turns it on (OwnTile)? */
    private boolean ownTile(AccessibilityNodeInfo n) {
        if (n == null || !OwnTile.drawnBy(n.getPackageName())) return false;
        java.util.Set<String> names = tileNames();
        return says(n, names, new int[]{1}) || says(ScreenTools.clickableAncestor(n, false), names, new int[]{12})
                || Edition.MCP && says(notice(n), noticeWords(), new int[]{400}); // (the full Buddy has none while its service is on)
    }

    /**
     * The notification n is in, or null. Where the phone's system doesn't name them so, all that n is in: rather too much is
     * refused then.
     */
    private static AccessibilityNodeInfo notice(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo cur = n;
        for (int i = 0; i < 60 && !OwnTile.notice(cur.getViewIdResourceName()); i++) {
            AccessibilityNodeInfo up = parent(cur);
            if (up == null) return cur.findAccessibilityNodeInfosByViewId(OwnTile.ROW).isEmpty() ? cur : null;
            cur = up;
        }
        return cur;
    }

    /** left: how many nodes to look at at most; a tile has fewer. */
    private static boolean says(AccessibilityNodeInfo n, java.util.Set<String> names, int[] left) {
        if (n == null || left[0]-- <= 0) return false;
        if (OwnTile.named(n.getText(), names) || OwnTile.named(n.getContentDescription(), names)) return true;
        for (int i = 0; i < n.getChildCount() && left[0] > 0; i++) if (says(child(n, i), names, left)) return true;
        return false;
    }

    /**
     * That tile's name in all of Buddy's languages: Quick Settings speaks the phone's, and this app may be set to another.
     * Asked each time, as Buddy may be installed after Buddy MCP. Empty: it isn't there, or has no such tile yet.
     */
    private java.util.Set<String> tileNames() {
        try {
            return inAll(ctx.getPackageManager().getServiceInfo(new android.content.ComponentName(OwnTile.APP, OwnTile.SERVICE), 0).labelRes);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return new java.util.HashSet<>();
        }
    }

    /** What only Buddy's notices with such a button say, in all of its languages (see OwnTile.WORDS). */
    private java.util.Set<String> noticeWords() {
        java.util.Set<String> words = new java.util.HashSet<>();
        try {
            android.content.res.Resources buddy = ctx.createPackageContext(OwnTile.APP, 0).getResources();
            for (String name : OwnTile.WORDS) {
                int id = buddy.getIdentifier(name, "string", OwnTile.APP);
                if (id != 0) words.addAll(inAll(id));
            }
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
        }
        return words;
    }

    /** A text of the full Buddy's in all of its languages. */
    private java.util.Set<String> inAll(int text) {
        java.util.Set<String> all = new java.util.HashSet<>();
        try {
            Context buddy = ctx.createPackageContext(OwnTile.APP, 0);
            for (String tag : LANGUAGES.split(",")) {
                android.content.res.Configuration in = new android.content.res.Configuration();
                in.setLocale(Locale.forLanguageTag(tag));
                all.add(buddy.createConfigurationContext(in).getString(text));
            }
        } catch (android.content.pm.PackageManager.NameNotFoundException | android.content.res.Resources.NotFoundException ignored) {
        }
        return all;
    }

    /** Accessibility extra on the button that Buddy MCP's own test taps ("Try it"). */
    static final String TEST_BUTTON = "app.buddy.testButton";

    /** That button, and only in a build for testing. */
    private static boolean testButton(Context c, AccessibilityNodeInfo n) {
        return (c.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
                && c.getPackageName().contentEquals(n.getPackageName()) && n.getExtras().getBoolean(TEST_BUTTON, false);
    }

    /** A short name for what a tap would press. A generic one ("Submit") is replaced by the button's id
     * ("add-to-cart-button" → "add to cart") or the visible text next to it, so the card says what it does. */
    static String buttonLabel(AccessibilityNodeInfo n) {
        return buttonLabel(n, false);
    }

    /** whole: a long label in full, for comparing it (see says), not cut for a card or a status line. */
    private static String buttonLabel(AccessibilityNodeInfo n, boolean whole) {
        if (n == null) return null; // nothing under a tap's point (a screen changing)
        String l = rawButtonLabel(n, whole);
        if (l != null && !Guard.GENERIC.matcher(l.trim()).matches()) return l;
        AccessibilityNodeInfo cur = n;
        for (int i = 0; cur != null && i < 4; i++) {
            String id = cur.getViewIdResourceName();
            if (id != null) {
                String w = id.substring(id.lastIndexOf('/') + 1).replaceAll("[-_.]+", " ")
                        .replaceAll("(?i)\\b(submit|button|btn|input)\\b", " ").trim().replaceAll("\\s+", " ");
                if (w.matches("[\\p{L} ]{3,}") && !w.contains("autoid")) return w; // not generated ids ("a-autoid-3")
            }
            if (cur.isClickable()) break;
            cur = parent(cur);
        }
        AccessibilityNodeInfo p = parent(n); // the visible text beside it (a form button and its label)
        for (int up = 0; p != null && up < 2; up++, p = parent(p)) {
            for (int c = 0; c < Math.min(p.getChildCount(), 8); c++) {
                AccessibilityNodeInfo ch = child(p, c);
                if (ch == null || ch.isClickable() || ch.equals(n)) continue; // another button ("Preview" beside "Submit") isn't its label
                String h = shortLabel(ch, whole);
                if (h != null && !Guard.GENERIC.matcher(h).matches()) return h;
            }
        }
        return l;
    }

    private static String rawButtonLabel(AccessibilityNodeInfo n, boolean whole) {
        AccessibilityNodeInfo cur = n;
        for (int i = 0; cur != null && i < 4; i++) {
            String l = shortLabel(cur, whole);
            if (l != null) return l;
            if (cur.isClickable()) {
                for (int c = 0; c < Math.min(cur.getChildCount(), 6); c++) {
                    AccessibilityNodeInfo ch = child(cur, c);
                    String h = ch == null ? null : shortLabel(ch, whole);
                    if (h != null) return h;
                }
                String id = cur.getViewIdResourceName();
                if (id != null) return id.substring(id.lastIndexOf('/') + 1).replace('_', ' ');
                break;
            }
            cur = parent(cur);
        }
        return null;
    }

    private static String shortLabel(AccessibilityNodeInfo n, boolean whole) {
        for (CharSequence cs : new CharSequence[]{n.getText(), n.getContentDescription()}) {
            if (cs == null) continue;
            String s = SeenText.label(cs.toString()).trim().replaceAll("\\s+", " ");
            if (s.isEmpty()) continue;
            return s.length() > 40 && !whole ? s.substring(0, 40) + "…" : s;
        }
        return null;
    }

    /**
     * The risky label of what would be tapped (the node, the button it belongs to, and that button's own
     * labels), or null when it looks harmless.
     */
    static String riskyLabel(AccessibilityNodeInfo n) {
        final boolean row = row(n);
        AccessibilityNodeInfo cur = n;
        for (int i = 0; cur != null && i < 4; i++) {
            boolean button = button(cur);
            String hit = risky(cur, button, row);
            if (hit != null) return hit;
            if (cur.isClickable()) {
                for (int c = 0; c < Math.min(cur.getChildCount(), 6); c++) { // an icon button's label child
                    AccessibilityNodeInfo ch = child(cur, c);
                    String h = ch == null ? null : risky(ch, button, row);
                    if (h != null) return h;
                }
                break; // the button itself: don't look at its surroundings
            }
            cur = parent(cur);
        }
        return null;
    }

    /** Is n in something to tap that is no button but a row with more to say: several texts, or a box to tick? */
    private static boolean row(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo cur = n;
        for (int i = 0; cur != null && i < 4; i++, cur = parent(cur)) {
            if (cur.isClickable()) return !button(cur) && (RowText.several(new Node(cur)) || hasCheckable(cur, 4));
            if (button(cur)) return false;
        }
        return false;
    }

    /** A real button, by its class. */
    private static boolean button(AccessibilityNodeInfo n) {
        String cls = String.valueOf(n.getClassName());
        return cls.endsWith("Button") && !cls.endsWith("RadioButton") && !cls.endsWith("ToggleButton");
    }

    private static String risky(AccessibilityNodeInfo n, boolean button, boolean row) {
        for (CharSequence cs : new CharSequence[]{n.getText(), n.getContentDescription(), n.getTooltipText()}) {
            if (cs == null) continue;
            // a button label ("Send", "Pay now", "Delete chat"), not a chat preview like "Sarah, the audio call ended"
            String l = SeenText.label(cs.toString()), s = row ? Guard.riskyRow(l) : Guard.riskyText(l, button, true);
            if (s != null) return s;
        }
        String id = n.getViewIdResourceName();
        if (id != null && Guard.RISKY_ID.matcher(id.toLowerCase(Locale.ROOT)).find()) {
            return id.substring(id.lastIndexOf('/') + 1).replace('_', ' ');
        }
        return null;
    }

    /**
     * Does tapping this send or post a message (and nothing more, like paying or deleting)? Never in a payment, bank or
     * crypto app, where "Send" can mean sending money.
     */
    static boolean sends(android.content.Context c, AccessibilityNodeInfo n) {
        String l = n == null ? null : riskyLabel(n);
        if (l == null || Guard.moneyApp(c, n.getPackageName())) return false;
        return Guard.sendLabel(l);
    }

    /**
     * A button whose own word does something other than send (pay, buy, delete…): what an approval given only for
     * sending never covers. The app doesn't matter here: "Send" in a banking app is still the send the user's OK named.
     */
    static boolean otherRisk(AccessibilityNodeInfo n) {
        String l = n == null ? null : riskyLabel(n);
        return l != null && !Guard.sendLabel(l);
    }

    /**
     * A tap that asks whatever its label says, in an app that isn't on Trust: anything in a permission dialog or an
     * installer (their buttons are the decision: Allow, Install), Install in an app store, the yes in a dialog of Android's
     * own or of Google's services, and a switch or checkbox in Settings (accessibility services, unknown sources, a lock).
     * An installer's OK says neither of it, and a switch has no word at all. Moving around in Settings stays free: headings, plain rows.
     */
    static boolean floor(String pkg, AccessibilityNodeInfo n) {
        if (pkg == null || n == null) return false;
        if (Guard.DECISION_APP.matcher(pkg).find()) return true;
        boolean dialogs = Guard.DIALOG_APP.matcher(pkg).find();
        if (dialogs || Guard.STORE_APP.matcher(pkg).find()) {
            AccessibilityNodeInfo b = ScreenTools.clickableAncestor(n, false);
            String l = b == null ? null : rawButtonLabel(b, true);
            return l != null && ButtonWords.grants(l) || dialogs && b != null && "android:id/button1".equals(b.getViewIdResourceName());
        }
        if (!Guard.SETTINGS_APP.matcher(pkg).find()) return false;
        // the row this tap is in: the tapped node or the nearest clickable thing around it (not the list itself)
        AccessibilityNodeInfo row = n;
        for (int i = 0; row != null && i < 8; i++, row = parent(row)) {
            if (row.isCheckable()) return true; // the switch itself, or a row that is one
            if (row.isClickable()) break;
            if (row.isScrollable()) return false; // reached the list: a heading, plain text
        }
        // a row with a switch inside. That also asks for a row that opens a page and has its switch beside it
        // (Wi-Fi): Buddy can't tell from outside which of the two a tap on the row does, and asking is the safe side
        return row != null && row.isClickable() && hasCheckable(row, 4);
    }

    private static boolean hasCheckable(AccessibilityNodeInfo n, int depth) {
        if (n == null) return false;
        if (n.isCheckable()) return true;
        if (depth == 0) return false;
        for (int i = 0; i < n.getChildCount() && i < 12; i++) if (hasCheckable(child(n, i), depth - 1)) return true;
        return false;
    }

    /**
     * A field that searches, so Enter in it looks something up and sends nothing to anyone: no password, and it says
     * so itself, by its class (a search view's field), by "search" as a word of its id, or, for a one-line field, by
     * a hint or name that begins with the word ("Search Amazon", not "Message #job-search"). Only what an app says of
     * its own field counts: the caller leaves out web pages, whose ids and hints are the page's to write, and
     * browsers, whose address bar says "search" and goes anywhere (see ScreenTools.typeText). Kept narrow: a field wrongly
     * taken for a search box loses the card before a message goes out.
     */
    static boolean searchField(android.view.accessibility.AccessibilityNodeInfo n) {
        if (n == null || n.isPassword()) return false;
        String cls = String.valueOf(n.getClassName());
        String raw = n.getViewIdResourceName();
        raw = raw == null ? "" : raw.substring(raw.indexOf('/') + 1);
        String id = raw.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT); // searchBar: search_bar
        if (id.contains("url") || id.contains("address")) return false; // an address bar, whatever else it says
        CharSequence hint = n.getHintText(), desc = n.getContentDescription();
        boolean word = !n.isMultiLine() && (Guard.SEARCH_WORD.matcher(hint == null ? "" : hint.toString().trim()).find()
                || Guard.SEARCH_WORD.matcher(desc == null ? "" : desc.toString().trim()).find());
        boolean search = cls.contains("Search") || Guard.SEARCH_ID.matcher(id).find() || word || (!n.isMultiLine() && searchInside(n));
        // off unless the phone's owner turns it on (adb shell setprop log.tag.BuddyField DEBUG): how a field describes
        // itself, to see why one was or wasn't taken for a search. Never its text, hint or name
        if (android.util.Log.isLoggable("BuddyField", android.util.Log.DEBUG)) {
            android.util.Log.d("BuddyField", "search=" + search + " class=" + cls + " id=" + id + " multiline="
                    + n.isMultiLine() + " word=" + word + " pkg=" + n.getPackageName());
        }
        return search;
    }

    /**
     * A Compose search bar: the field has no id and, once it holds text, no hint; what it is sits on a node inside
     * it that covers the field and is named "Search" (F-Droid's). An icon in a corner of a message box
     * ("Search GIFs") doesn't cover the field, so it doesn't count.
     */
    private static boolean searchInside(android.view.accessibility.AccessibilityNodeInfo n) {
        android.graphics.Rect field = new android.graphics.Rect(), part = new android.graphics.Rect();
        n.getBoundsInScreen(field);
        boolean log = android.util.Log.isLoggable("BuddyField", android.util.Log.DEBUG);
        for (int i = 0; i < n.getChildCount() && i < 8; i++) {
            android.view.accessibility.AccessibilityNodeInfo c = child(n, i);
            if (c == null) continue;
            CharSequence d = c.getContentDescription();
            c.getBoundsInScreen(part);
            // "covers": over the field's middle and most of its width (the field's own padding and its clear button
            // take the rest)
            boolean covers = part.contains(field.centerX(), field.centerY()) && part.width() * 2 >= field.width();
            boolean named = d != null && Guard.SEARCH_WORD.matcher(d.toString().trim()).find();
            if (log) android.util.Log.d("BuddyField", "inside " + i + ": named=" + named + " covers=" + covers
                    + " part=" + part.toShortString() + " field=" + field.toShortString());
            if (named && covers) return true;
        }
        if (log) android.util.Log.d("BuddyField", "inside: none of " + n.getChildCount());
        return false;
    }

    // ------------------------------------------------------------ what the reviewer sees

    /**
     * The screen as text for the reviewer, with the target marked. Separate from read_screen on purpose:
     * that one numbers elements for the agent, and those numbers must not change behind its back.
     */
    static String screen(List<AccessibilityWindowInfo> windows, AccessibilityNodeInfo target) {
        Rect t = new Rect();
        if (target != null) target.getBoundsInScreen(t);
        StringBuilder sb = new StringBuilder();
        int[] count = {0};
        for (AccessibilityWindowInfo w : windows) {
            int type = w.getType();
            if (type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY || type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null) continue;
            sb.append("## ").append(root.getPackageName()).append(w.isActive() ? " (active)" : "").append('\n');
            walk(root, sb, t, count, 0);
        }
        return sb.toString();
    }

    private static void walk(AccessibilityNodeInfo n, StringBuilder sb, Rect target, int[] count, int depth) {
        if (n == null || count[0] > 150 || !n.isVisibleToUser() || depth > 40) return;
        CharSequence text = n.getText(), desc = n.getContentDescription();
        boolean has = (text != null && text.length() > 0) || (desc != null && desc.length() > 0);
        if (has || n.isClickable() || n.isEditable()) {
            count[0]++;
            String cls = n.getClassName() == null ? "View" : n.getClassName().toString();
            sb.append(cls.substring(cls.lastIndexOf('.') + 1));
            if (text != null && text.length() > 0) sb.append(" \"").append(clip(text)).append('"');
            if (desc != null && desc.length() > 0) sb.append(" desc=\"").append(clip(desc)).append('"');
            if (n.isEditable()) sb.append(" (field)");
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (!target.isEmpty() && r.equals(target)) sb.append("   <== TARGET");
            sb.append('\n');
        }
        for (int i = 0; i < n.getChildCount(); i++) walk(n.getChild(i), sb, target, count, depth + 1);
    }

    private static String clip(CharSequence s) {
        String t = s.toString().replace('\n', ' ');
        return t.length() > 120 ? t.substring(0, 120) + "…" : t;
    }
}
