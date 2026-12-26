package app.buddy.assistant;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.function.Supplier;

/**
 * One action on the screen that needs a yes before it happens: what it is, and what the rules said of it. The screen
 * layer fills it from what it sees, Approvals.decide judges by it without seeing the screen, which may be another app's
 * to read.
 */
final class Risk {
    /** Which action it is: Approvals words it from this, for the agent and on the user's card. */
    enum Kind { TAP, ENTER, OPEN_URL }

    /** null: one this Buddy doesn't know, which Approvals refuses. */
    Kind kind;
    /** Tells one question of another app's screen layer from the next; null inside one app. */
    String id;
    /** The button's label (null: it has none), and the name of the app the agent works in (null: not known). */
    String label, app;
    /** What else tells what the button does, a line each: the risky word found on it, the name of a switch in Settings. Null: nothing. */
    String about;
    /** The app of what would be touched: whose apps a run rule covers is decided by it. */
    String pkg;
    /** The text in the field, or the link that would open; null: none. */
    String draft;
    /** For the Smart reviewer: the screen as text, the target marked. */
    String reviewScreen;
    /** It only sends or posts a message. */
    boolean send;
    /** A button whose own word pays, buys, deletes…: an approval given for sending doesn't cover it. */
    boolean otherRisk;
    /** The app in front is a payment, bank or crypto app: the card is the phone's only. */
    boolean money;
    /** It asks whatever its label says: a permission dialog, an installer, a switch in Settings. */
    boolean floor;
    /** The chat's run rule may cover it. */
    boolean ruleEligible;
    /** It is Paste: what the user last copied would come onto the screen (PasteOk). Whoever doesn't know this asks about it as floor. */
    boolean paste;
    /** The rules caught nothing in an app set to Smart: the reviewer decides first. */
    boolean review;
    /** Only the chat's own list of apps covers it, not "Routine allowed": Enter on a web page or in a browser. */
    boolean listedOnly;
    /** A pending approval covers it only if it says draft word for word: a message's text, a rule run's link. */
    boolean named;
    /**
     * A tap on a screen that can't be read, so nobody can say what it does; blindApp: a yes is for more of them in that
     * app, for a while (BlindTaps). Never written: Buddy MCP doesn't tap there at all.
     */
    transient boolean blind, blindApp;
    /** An Enter in a search field went ahead earlier in this call: who asks calls Guard.afterSearch() first. */
    boolean searched;
    /**
     * How Approvals came to its yes, one of the BY_ names; null until then. Only in the app that decides: the other one
     * hears of it with the answer.
     */
    transient String by;
    /**
     * What the target says now, read anew from the screen each time: for telling after the answer whether it is still
     * what was asked about (Buddy MCP's RiskHold). Null when it is gone; a part that can't be read throws. Only in the app
     * whose screen layer made this.
     */
    transient Supplier<String> seen;

    /**
     * The user, on a card just now; a confirm they approved just before; the chat's run rule; a notification rule by
     * itself (its countdown or "Don't ask", also when that approved the confirm); the Smart reviewer.
     */
    static final String BY_USER = "user", BY_CONFIRM = "confirm", BY_RULE = "rule", BY_COUNTDOWN = "countdown", BY_REVIEWER = "reviewer";

    Risk(Kind kind) {
        this.kind = kind;
    }

    JSONObject toJson() throws JSONException {
        return new JSONObject() // (a null is left out)
                .put("kind", kind == null ? null : kind.name()).put("id", id).put("label", label).put("about", about).put("app", app).put("pkg", pkg)
                .put("draft", draft).put("reviewScreen", reviewScreen).put("send", send).put("otherRisk", otherRisk)
                .put("money", money).put("floor", floor).put("ruleEligible", ruleEligible).put("review", review)
                .put("listedOnly", listedOnly).put("named", named).put("paste", paste).put("searched", searched);
    }

    /** What another app wrote. A field that is missing reads as the strict answer, the one that asks the user. */
    static Risk fromJson(JSONObject o) {
        Kind kind = null;
        for (Kind k : Kind.values()) if (k.name().equals(o.optString("kind"))) kind = k;
        Risk r = new Risk(kind);
        r.id = o.optString("id", null);
        r.label = o.optString("label", null);
        r.about = o.optString("about", null);
        r.app = o.optString("app", null);
        r.pkg = o.optString("pkg", null);
        r.draft = o.optString("draft", null);
        r.reviewScreen = o.optString("reviewScreen", null);
        r.send = o.optBoolean("send", false);
        r.otherRisk = o.optBoolean("otherRisk", true);
        r.money = o.optBoolean("money", true);
        r.floor = o.optBoolean("floor", true);
        r.ruleEligible = o.optBoolean("ruleEligible", false);
        r.review = o.optBoolean("review", false); // (the reviewer could let it through without the user)
        r.listedOnly = o.optBoolean("listedOnly", true);
        r.named = o.optBoolean("named", true);
        r.paste = o.optBoolean("paste", false); // (from an earlier version, which doesn't tell)
        r.searched = o.optBoolean("searched", true);
        return r;
    }
}
