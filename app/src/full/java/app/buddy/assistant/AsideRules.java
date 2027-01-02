package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * The decisions around Buddy stepping aside (Aside): for which app, how it can come back on this phone, what a look at
 * the helper means, Android's list of accessibility services as text, and what is written down of a visit.
 *
 * Plain Java with nothing of Android in it, so tools/aside-test.sh runs it on a computer.
 */
final class AsideRules {
    /** How Buddy comes back: said on the page and in the notice as it is on this phone right now. */
    enum Way {
        /** The helper sees when the user leaves the app, and puts Buddy back. */
        BY_ITSELF,
        /** Nobody sees that, but somebody can put Buddy back: once the screen has been off for a while, or on a tap. */
        WHEN_DARK,
        /** Buddy can switch itself off here, not on: the user does, in Android's settings. */
        BY_HAND
    }

    /** What a look at the helper means while Buddy is away. */
    enum Tick {
        /** All is well, or one more look will tell. */
        FINE,
        /** The helper ended: it won't put Buddy back. */
        GONE,
        /** The helper is done, and yet Buddy isn't back. */
        OVER
    }

    /** From Android 17 on Wireless debugging outlives the Wi-Fi, so the helper can live on it alone (measured there). */
    static final int WIRELESS_STAYS_SDK = 37;

    private AsideRules() {
    }

    // ------------------------------------------------------------------ for which app

    /** The app in sight that Buddy steps aside for, or null. skip: the user has just switched Buddy on over those. */
    static String begins(Collection<String> inSight, Set<String> picked, Set<String> skip) {
        for (String pkg : inSight) if (picked.contains(pkg) && !skip.contains(pkg)) return pkg;
        return null;
    }

    /**
     * Those skipped, by what is in sight now. overruled: the user switched Buddy on over what is there, both halves of a
     * split screen. One that is out of sight counts again when it is opened, but only once another app has its place: under
     * the open notification shade, where the user tapped Turn on now, Android names no app at all.
     */
    static void skips(Set<String> skip, Collection<String> inSight, Set<String> picked, boolean overruled) {
        if (inSight.isEmpty()) return;
        skip.retainAll(inSight);
        if (overruled) for (String pkg : inSight) if (picked.contains(pkg)) skip.add(pkg);
    }

    // ------------------------------------------------------------------ the way back

    /** answer: the helper's to "aside" (see Shell), null without one. self: Buddy can put itself back into Android's list. */
    static Way way(String answer, boolean self) {
        if (answer != null) return answer.startsWith("on") ? Way.BY_ITSELF : Way.WHEN_DARK;
        return self ? Way.WHEN_DARK : Way.BY_HAND;
    }

    /**
     * The app the tile stepped aside for isn't on the list, and nobody can put Buddy back: that tap is the plain Off then.
     * As a visit it would keep chats and tasks waiting until the user finds Android's settings, long after they left the app.
     */
    static boolean plainOff(Way way, boolean picked) {
        return way == Way.BY_HAND && !picked;
    }

    /** misses: how many looks in a row, with this one, were missed. */
    static Tick tick(String answer, int misses, boolean took) {
        if (!missed(answer, took) || misses < 2) return Tick.FINE;
        return answer == null ? Tick.GONE : Tick.OVER;
    }

    /**
     * A look that found the helper gone, or done with it. took: this helper switched Buddy off. One that came up since
     * knows of no visit either, and the user is still in their app: that means nothing.
     */
    static boolean missed(String answer, boolean took) {
        return answer == null || took && !sees(answer);
    }

    /** Is the helper that answered at work on the visit? */
    static boolean sees(String answer) {
        return answer != null && !answer.startsWith("none");
    }

    /** One part of "on <app> <list left at> <opened again at>": a time (0: not yet), or null for an answer without it. */
    static String part(String answer, int i) {
        String[] p = answer == null ? new String[0] : answer.split(" ");
        return i < p.length && !p[i].isEmpty() ? p[i] : null;
    }

    /**
     * For Check Buddy's report, from the helper's answer: how long it took from then on (English, without the app's name).
     * Null while the app isn't open again.
     */
    static String times(String answer, long from) {
        String left = part(answer, 2), opened = part(answer, 3);
        if (left == null || opened == null || opened.equals("0")) return null;
        return (left.equals("0") ? "didn't leave Android's list" : "left Android's list after " + (Long.parseLong(left) - from) + " ms")
                + ", app opened again after " + (Long.parseLong(opened) - from) + " ms";
    }

    /**
     * What the helper puts back of those it is to take out: the ones in Android's list, and always the first, Buddy's own.
     * That one was on when it asked, and has taken itself out by now if the helper was slow (Aside.leave).
     */
    static List<String> taken(String list, List<String> services) {
        List<String> l = new ArrayList<>();
        for (String s : services) if (l.isEmpty() || has(list, s)) l.add(s);
        return l;
    }

    /**
     * Can USB debugging go off with Buddy here? Only where it surely comes on again: Buddy writes Android's settings
     * itself, or the helper does and goes on over Wireless debugging meanwhile.
     */
    static boolean debugging(boolean self, int sdk, boolean helper) {
        return self || helper && sdk >= WIRELESS_STAYS_SDK;
    }

    // ------------------------------------------------------------------ Android's list of accessibility services

    /** "app/.Class" and "app/app.Class" are the same service: Android's list has either. */
    static String full(String service) {
        int slash = service.indexOf('/');
        return slash > 0 && service.startsWith(".", slash + 1)
                ? service.substring(0, slash + 1) + service.substring(0, slash) + service.substring(slash + 1) : service;
    }

    /**
     * Is this the list at all, or what a command said instead of it? What isn't must never be written back in its place: the
     * user's other services would be switched off with it.
     */
    static boolean list(String text) {
        for (String s : split(text)) if (!s.matches("[^\\s/:]+/[^\\s/:]+")) return false;
        return true;
    }

    /** The list as `settings get` prints it: "null" and nothing are the same, an empty one. */
    private static List<String> split(String list) {
        List<String> l = new ArrayList<>();
        if (list != null && !list.trim().equals("null")) for (String s : list.trim().split(":")) if (!s.isEmpty()) l.add(s);
        return l;
    }

    static boolean has(String list, String service) {
        for (String s : split(list)) if (full(s).equals(full(service))) return true;
        return false;
    }

    /** The list without these; all others stay as they are, in their order. */
    static String without(String list, Collection<String> services) {
        List<String> l = split(list);
        for (String gone : services) l.removeIf(s -> full(s).equals(full(gone)));
        return String.join(":", l);
    }

    /** The list with these at its end, but for those that are in it. */
    static String with(String list, Collection<String> services) {
        List<String> l = split(list);
        for (String s : services) if (!has(String.join(":", l), s)) l.add(s);
        return String.join(":", l);
    }

    // ------------------------------------------------------------------ what is written down of a visit

    /** Written before anything else happens, so that a Buddy whose process ended meanwhile still knows it is to come back. */
    static final class Visit {
        /** The app, and its name for the notice. */
        String pkg = "", label = "";
        Way way = Way.BY_ITSELF;
        /** Android's count of the phone's starts, and the time since that one: after a restart nobody puts Buddy back. */
        int boot;
        long at;
        /** The user had paused the agents: they are paused again afterwards. */
        boolean paused;
        /** Buddy itself switched USB debugging off (the helper sees to its own switching). */
        boolean usb;
        /** Buddy can write itself back into Android's list without the helper. */
        boolean self;
        /** Buddy MCP's service is still on: only the helper could have taken it out. */
        boolean mcpOn;
        /** The helper that runs now switched Buddy off, and sees to the way back. */
        boolean took;
        /** Those of Buddy's services that were on: its own first, then Buddy MCP's. */
        List<String> services = new ArrayList<>();

        /** The services to put back. Not one that nobody took out: the user may have switched it off themselves since. */
        List<String> off() {
            return mcpOn ? services.subList(0, 1) : services;
        }

        String save() {
            return String.join("\t", pkg, way.name(), String.valueOf(boot), String.valueOf(at), paused ? "1" : "0", usb ? "1" : "0",
                    self ? "1" : "0", mcpOn ? "1" : "0", took ? "1" : "0", String.join(",", services), label.replaceAll("\\s+", " "));
        }

        /** Null: nothing that save wrote. */
        static Visit read(String saved) {
            String[] f = saved == null ? new String[0] : saved.split("\t", 11);
            if (f.length < 11) return null;
            try {
                Visit v = new Visit();
                v.pkg = f[0];
                v.way = Way.valueOf(f[1]);
                v.boot = Integer.parseInt(f[2]);
                v.at = Long.parseLong(f[3]);
                v.paused = f[4].equals("1");
                v.usb = f[5].equals("1");
                v.self = f[6].equals("1");
                v.mcpOn = f[7].equals("1");
                v.took = f[8].equals("1");
                v.services = new ArrayList<>(Arrays.asList(f[9].split(",")));
                v.label = f[10];
                return v;
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }
}
