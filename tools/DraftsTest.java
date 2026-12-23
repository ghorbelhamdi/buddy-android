package app.buddy.assistant;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/** Checks Drafts on a computer, through a stand-in for the bubble's panel that calls it as Bubble does: tools/drafts-test.sh. */
public class DraftsTest {
    static int bad, n;

    static void is(String what, Object got, Object want) {
        n++;
        if (Objects.equals(got, want)) return;
        bad++;
        System.out.println("FAIL " + what + "\n  got  " + got + "\n  want " + want);
    }

    /** The panel: one message box, the chat shown, the card shown. */
    static final class Panel {
        final Set<String> chats = new HashSet<>(Arrays.asList("A", "B", "C", "D", "I")), incognito = new HashSet<>(Arrays.asList("I"));
        final Set<String> cards = new HashSet<>();
        final Drafts drafts = new Drafts(k -> chats.contains(k) || cards.contains(k));
        String shown = "", text = "", quote;
        /** The chat whose question waits (null: none, or a card from outside). */
        String asks;

        Panel(String first) {
            open(first);
        }

        private Drafts.Words box() {
            return new Drafts.Words(text, quote);
        }

        private Panel fill(Drafts.Words w) {
            text = w.text;
            quote = w.quote;
            return this;
        }

        Panel type(String t) {
            text = t;
            return this;
        }

        /** Opened by hand (Bubble.boxTo). */
        Panel open(String chat) {
            String before = shown;
            shown = chat;
            return fill(drafts.show(chat, incognito.contains(before), !before.equals(chat) && before.equals(asks), box()));
        }

        /** Picked in the app while the chats list was over a dictation's bar, and it gets the box now (Bubble.boxTo). */
        Panel underList(String chat) {
            String before = shown;
            shown = chat;
            return fill(drafts.show(chat, incognito.contains(before), true, box()));
        }

        /** Drawn again: nothing may move. */
        Panel redraw() {
            return open(shown);
        }

        /** That chat asks a question (Bubble.present). */
        Panel card(String chat) {
            return card(chat, false);
        }

        Panel card(String chat, boolean mic) {
            asks = chat;
            if (chat.equals(shown)) return this;
            shown = chat;
            return fill(drafts.card(chat, mic, box()));
        }

        /** Another chat was opened in the app meanwhile: the panel goes back to the one that asks (Bubble.showAsker). */
        Panel asker() {
            card(asks);
            return drafts.lent() ? giveBack() : this;
        }

        /** The last card is answered (Bubble.showNext). */
        Panel over() {
            asks = null;
            String home = drafts.home(shown);
            if (home == null) return this;
            shown = home;
            return fill(drafts.back(home, box())).redraw();
        }

        /** A card from outside Buddy uses the box, and is done with it. */
        Panel lend(String key) {
            return fill(drafts.lend(key, box()));
        }

        Panel giveBack() {
            return fill(drafts.giveBack(box()));
        }

        @Override
        public String toString() {
            return shown + ":" + text + (quote == null ? "" : " >" + quote);
        }
    }

    static Panel in(String chat, String text) {
        return new Panel(chat).type(text);
    }

    public static void main(String[] a) {
        // words typed in A, B asks, the answer, back in A
        Panel p = in("A", "hello").card("B");
        is("B asks: the box is empty", p.toString(), "B:");
        is("drawn again", p.redraw().toString(), "B:");
        is("answered: back in A with the words", p.over().toString(), "A:hello");
        is("and that was all of it", p.type("").open("B").open("A").toString(), "A:");

        // a half-typed answer stays with B
        p = in("A", "hello").card("B").type("te").over();
        is("half an answer isn't A's", p.toString(), "A:hello");
        is("words in the box go along, B's wait", p.open("B").toString(), "B:hello");
        is("B's are back once the box is free", p.type("").open("A").open("B").toString(), "B:te");
        p = in("A", "hello").card("B").type("te").over().card("B");
        is("B asks again: its half answer is back", p.toString(), "B:te");
        is("and A's words after it", p.over().toString(), "A:hello");

        // a quote, with words and alone
        p = in("A", "why?");
        p.quote = "said";
        is("a quote waits too", p.card("B").toString(), "B:");
        is("and comes back", p.over().toString(), "A:why? >said");
        p = in("A", "");
        p.quote = "said";
        is("a quote alone waits", p.card("B").toString(), "B:");
        is("and comes back alone", p.over().toString(), "A: >said");
        p.quote = "said";
        is("opened by hand, a quote goes", p.open("C").open("A").toString(), "A:");

        // the mic's bar was up with no words in yet
        is("the mic was on", in("A", "").card("B", true).over().toString(), "A:");
        is("nothing being written: B stays", in("A", "").card("B").over().toString(), "B:");
        is("only spaces: B stays", in("A", "  ").card("B").over().toString(), "B:");

        // several cards
        p = in("A", "hello").card("B").type("b").card("C");
        is("the next card's box is its own", p.toString(), "C:");
        is("after the last one, the first chat", p.over().toString(), "A:hello");
        p = in("A", "hello").card("B").card("A");
        is("A asks as well: its words are there", p.toString(), "A:hello");
        is("and it stays", p.over().toString(), "A:hello");
        is("a card of the same chat changes nothing", in("A", "hello").card("A").over().toString(), "A:hello");
        p = in("A", "").card("B").type("te").card("C").over();
        is("only an answer was being written: back to it", p.toString(), "B:te");

        // A is deleted meanwhile
        p = in("A", "hello").card("B");
        p.chats.remove("A");
        is("nothing to go back to", p.over().toString(), "B:");
        p.open("C");
        p.chats.add("A");
        is("its words are gone", p.open("A").toString(), "A:");

        // the user opened another chat by hand meanwhile
        p = in("A", "hello").card("B").open("C");
        is("the user's choice stays", p.over().toString(), "C:");
        is("A's words wait for A", p.open("A").toString(), "A:hello");
        p = in("A", "hello").card("B").open("D").type("other").card("C");
        is("writing somewhere else by now", p.toString(), "C:");
        is("that chat comes back", p.over().toString(), "D:other");
        is("with A's words waiting still", p.type("").open("A").toString(), "A:hello");
        p = in("A", "hello").card("B");
        is("picked in the app, not drawn yet: it stays", p.drafts.home("D"), null);
        p = in("A", "hello").card("B").type("te").open("A");
        is("A opened by hand while B waits: its words", p.toString(), "A:hello");
        is("and B has its half answer", p.type("").open("B").toString(), "B:te");

        // the panel was folded and C opened in the app, which the panel follows: opened again, it shows B, that asks
        p = in("A", "hello").card("B").open("C").asker();
        is("the box is for the answer", p.toString(), "B:");
        is("answered: B stays, C had no words", p.over().toString(), "B:");
        is("A's still wait for A", p.open("A").toString(), "A:hello");
        p = in("A", "hello").card("B").type("te").open("C").asker();
        is("half an answer is still there", p.toString(), "B:te");
        p = in("A", "").card("B").open("C").type("mine").asker();
        is("C's own words aren't the answer", p.toString(), "B:");
        is("they are back after it", p.over().toString(), "C:mine");
        // the same after Type your own: the half answer went along to C, as the box was the card's there
        p = in("A", "hello").card("B").type("te").lend("B").open("C");
        is("still the answer's box in C", p.toString(), "C:te");
        is("and B's own box again in B", p.asker().toString(), "B:te");
        is("not lent any more", p.drafts.lent(), false);

        // words that wait are never written over
        p = in("A", "one").card("B").open("D").type("two").open("A");
        is("other words came along", p.toString(), "A:two");
        is("both are there after the next card", p.card("B").over().toString(), "A:one\ntwo");

        // by hand, as it always was: words go along, an incognito chat's stay
        is("words go along", in("A", "hello").open("C").toString(), "C:hello");
        p = in("I", "secret").open("C");
        is("an incognito chat's don't", p.toString(), "C:");
        is("they wait there", p.open("I").toString(), "I:secret");
        is("other words are in the box: they wait", p.open("C").type("x").open("I").toString(), "I:x");
        is("and those go on", p.open("C").toString(), "C:x");
        is("then the secret ones are back", p.type("").open("I").toString(), "I:secret");
        p = in("I", "secret").open("C");
        p.chats.remove("I");
        p.open("A");
        p.chats.add("I");
        is("deleted, an incognito chat's words go", p.open("I").toString(), "I:");
        p = in("I", "secret").card("B");
        is("a card over an incognito chat", p.toString(), "B:");
        is("and back", p.over().toString(), "I:secret");
        is("they are still its own", p.open("C").toString(), "C:");
        p = in("A", "hello").open("I").card("B").over();
        is("words that came along are back where they were", p.toString(), "I:hello");
        is("and go on from there", p.open("C").toString(), "C:hello");
        p = in("A", "hello").open("C").card("B").over();
        is("words that came along by hand stay in that chat", p.toString(), "C:hello");

        // words said in A stay with A when C is opened in the app under the chats list, whichever chat's card comes then
        p = in("A", "hello").underList("C");
        is("they aren't C's", p.toString(), "C:");
        is("nor the answer to C's question", p.card("C").toString(), "C:");
        is("they wait for A", p.over().open("A").toString(), "A:hello");
        p = in("A", "hello");
        p.quote = "said";
        is("nor the answer to B's", p.underList("C").card("B").toString(), "B:");
        is("B stays, C had no words", p.over().toString(), "B:");
        is("A has them, with their quote", p.open("A").toString(), "A:hello >said");
        p = in("I", "secret").open("A").type("hello").underList("I");
        is("the other chat's own words come", p.toString(), "I:secret");
        is("and stay with it", p.open("C").toString(), "C:");
        is("A has its own", p.open("A").toString(), "A:hello");

        // a card from outside Buddy, over chat A
        p = in("A", "hello");
        p.quote = "said";
        p.cards.add("card 1");
        is("the box is the card's", p.lend("card 1").toString(), "A:");
        is("drawn again, it stays so", p.type("shorter").redraw().toString(), "A:shorter");
        is("Back: A's words", p.giveBack().toString(), "A:hello >said");
        is("Change again: what was typed for it", p.lend("card 1").toString(), "A:shorter");
        p.cards.clear();
        is("answered: A's words", p.type("").giveBack().toString(), "A:hello >said");
        p.cards.add("card 1");
        p.lend("card 1").type("half").cards.clear();
        p.giveBack();
        p.cards.add("card 1");
        is("a card that's gone keeps nothing", p.lend("card 1").toString(), "A:");
        p = in("A", "hello");
        p.cards.add("card 1");
        p.lend("card 1").type("half").open("D");
        is("another chat opened: still the card's words", p.toString(), "D:half");
        p.cards.clear();
        is("the card over: none of them in D", p.giveBack().toString(), "D:");
        is("A's wait for A", p.open("A").toString(), "A:hello");
        // the same with B's card, answered with Change from chat A
        p = in("A", "hello").card("B").open("A").lend("B").type("half");
        is("Back: B keeps the half of it", p.giveBack().toString(), "A:hello");
        is("B's", p.type("").open("B").toString(), "B:half");
        // with a message of B's quoted over the half answer: the quote is B's own, never over the box of the chat shown
        p = in("A", "").card("B").type("te");
        p.quote = "said";
        is("Type your own from chat A: no quote", p.open("A").lend("B").toString(), "A:te");
        is("Back: none left there", p.giveBack().toString(), "A:");
        is("it waits in B", p.open("B").toString(), "B:te >said");
        // a card from outside waits behind another one, and another chat is opened meanwhile
        p = in("A", "");
        p.cards.add("card 1");
        p.lend("card 1").type("half").giveBack().open("C");
        is("its half answer waits with it", p.lend("card 1").toString(), "C:half");

        System.out.println("drafts: " + n + " cases, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }
}
