package app.buddy.assistant;

/**
 * What a tap on the Phone control tile does (PhoneControlTile). Off always works. On never skips what the switch in
 * Buddy's settings asks for: the phone is unlocked first, and without the user's yes to the disclosure (Buddy asks it
 * once, on one of its screens) Buddy's settings open and ask. Plain Java, so tools/tiletap-test.sh runs it on a computer.
 */
final class TileTap {
    enum Do {
        OFF,
        /** Off only for the app in front, which is opened again and refuses beside Buddy: on again by itself (Aside). */
        ASIDE,
        /** The phone's unlock, then this again (see afterUnlock). */
        UNLOCK,
        /** Buddy's settings open, with the disclosure. */
        ASK,
        ON,
        NOTHING
    }

    private TileTap() {
    }

    /**
     * on: agents have the screen now, as the tile shows. consent: the disclosure was agreed to. money: the app in front is
     * a bank's, or one the user picked under "Apps that need Buddy off".
     */
    static Do of(boolean on, boolean consent, boolean locked, boolean money) {
        if (on) return money && !locked ? Do.ASIDE : Do.OFF;
        if (locked) return Do.UNLOCK;
        return consent ? Do.ON : Do.ASK;
    }

    /** The tap was to switch it on: when it came on by itself while the user unlocked the phone, it stays on. */
    static Do afterUnlock(boolean on, boolean consent) {
        return on ? Do.NOTHING : of(false, consent, false, false);
    }
}
