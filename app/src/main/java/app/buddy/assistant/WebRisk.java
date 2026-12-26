package app.buddy.assistant;

import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Why pressing a button of a web page needs the user's OK, and whether an OK given only for sending covers it: by its
 * words, its title, its ids, and the form it sends. Enter in a one-line field presses its form's button (see
 * BrowserTools). Of Buddy it uses only Guard's words, so tools/button-words-test.sh runs it on a computer.
 */
final class WebRisk {
    /** A generic submit button ("Continue", "Submit") on a checkout or payment page pays. */
    private static final Pattern CHECKOUT = Pattern.compile("(?i)checkout|payment|/pay\\b|purchase|billing|kasse|paiement|pago|pagamento|zahlung|bestell");
    private static final Pattern GENERIC = Pattern.compile("(?i)\\s*(submit|continue|next|ok|go|done|weiter|continuer|suivant|continuar|siguiente|avanti|doorgaan)\\s*");

    /** What to call it: its label, or for a button without one what makes it risky. */
    final String name;
    final boolean risky;
    /** It pays, buys, deletes…: an OK given only for sending doesn't cover it. */
    final boolean other;
    /** It sends a payment form, or one on a checkout page. */
    private final boolean pays;
    /** It pays by its form or its id, whatever its words say: its card is answered on the phone only (WebDevices.money). */
    final boolean money;

    /** What tells what it does, for ApprovalWords. */
    final String[] says;

    private WebRisk(String name, boolean risky, boolean other, boolean pays, boolean money, String... says) {
        this.name = name;
        this.risky = risky;
        this.other = other;
        this.pays = pays;
        this.money = money;
        this.says = says;
    }

    /** What has to be as it was after the user was asked: of a button (browser.js, target), and of a field (typed). */
    static final String[] BUTTON = {"page", "role", "label", "title", "href", "form", "submits", "payForm", "message", "draft"},
            FIELD = {"page", "label", "text", "focused", "button"};

    /** Is this still what the user was asked about, with nothing over it? was and now give what the page says of it, by name. */
    static boolean same(Function<String, String> was, Function<String, String> now, String[] names) {
        if ("true".equals(now.apply("missing"))) return false;
        for (String n : names) if (!was.apply(n).equals(now.apply(n))) return false;
        String covered = now.apply("covered");
        return covered.isEmpty() || covered.equals("null");
    }

    /** role: what the page calls it ("button", "link"…); submits: it sends its form; payForm: that has card fields; where: the page's address and the form's own names. */
    static WebRisk click(String label, String title, String ids, String role, boolean submits, boolean payForm, String where) {
        boolean link = "link".equals(role), button = submits || "button".equals(role);
        boolean plain = label.isEmpty() || GENERIC.matcher(label).matches();
        // an icon button known only by its id or class ("send-button"), as on the phone
        boolean byId = (plain || label.equals(ids.trim())) && !link && Guard.riskyId(ids);
        // a plain "Continue" or "Submit" that sends a payment form, or any form on a checkout page
        boolean pays = submits && (payForm || (plain || Guard.GENERIC.matcher(label).matches()) && CHECKOUT.matcher(where).find());
        boolean risky = Guard.riskyText(label, button, !link) != null || Guard.riskyText(title, false, !link) != null || byId || plain && pays;
        boolean other = Guard.otherRiskText(label, button) || Guard.otherRiskText(title) || byId && Guard.otherRiskId(ids) || pays;
        String name = !label.isEmpty() ? label : Guard.riskyText(title, false, !link) != null ? title.trim() : byId ? ChatHub.clip(ids, 30) : "Submit";
        return new WebRisk(name, risky, other, pays, pays || byId && Guard.moneyId(ids), name, title, byId ? ids : "");
    }

    /** Enter in a one-line field, which sends its form as this button does, also one the page draws itself. search: the field searches. */
    static WebRisk enter(String label, String title, String ids, boolean payForm, String form, String url, boolean search) {
        // a "Log in" button whose hidden value is "submit" only logs in
        if (label.codePoints().anyMatch(Character::isLetter) && Guard.GENERIC.matcher(title.trim()).matches()) title = "";
        WebRisk r = click(label, title, ids, "button", true, payForm, search ? form : url + " " + form);
        // Enter in a search box only searches, also one at the top of a checkout page, unless it is in the payment form
        return search && !r.pays ? new WebRisk(r.name, false, false, false, false) : r;
    }
}
