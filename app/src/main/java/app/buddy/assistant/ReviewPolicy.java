package app.buddy.assistant;

import java.util.Locale;

/** What the read-only storage review may offer: old files nobody is editing, never sources, keys or records. */
final class ReviewPolicy {
    static final long DAY = 86400000L, MB = 1000000L;
    static final int BUILD = 1, TEST = 2, SPARSE = 3, TEMP = 4, COPY = 5;

    static boolean protectedName(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.startsWith(".") || n.matches(".*(backup|z[aá]loh|keystore|password|secret|token|credential|private|kl[ií][cč]|signature).*")
            || n.matches("(keys?|src|sources?|assets|res|sessions|history|attachments|incoming|chats|projects?|node_modules|node-compile-cache|archiv|archive)")
            || n.matches(".*[.](jks|p12|pfx|pem|key|crt|cer|gpg|kdbx|db|sqlite|java|kt|js|ts|py|c|cpp|h|sh|xml|json|md|txt|properties|gradle|git|env|log|sql)")
            || n.matches(".*[\\p{Cntrl}\\p{Cf}].*");
    }

    static int classify(String path, boolean tmp, long size, long blocks, long age) {
        if (age < 7 * DAY || size <= 0 || blocks < 0) return 0;
        String p = "/" + path.toLowerCase(Locale.ROOT);
        if (size >= 100 * MB && blocks < size / 20 && (p.contains("/fixtures/") || p.contains("/testdata/"))) return SPARSE;
        if (p.matches(".*/(build|build-[^/]+|out|classes|dex|intermediates)/.*") &&
            p.matches(".*(\\.class|\\.dex|\\.flat|/res\\.zip|/resources\\.zip|/(base|aligned|unaligned)\\.apk)")) return BUILD;
        if (p.endsWith(".apk") && p.matches(".*[/._ -](test|preview|debug|testovací|náhled)[/._ -].*")) return TEST;
        if (tmp && size >= 50 * MB && p.matches(".*\\.(tmp|part|cache|bin|zip|tar|gz|xz|7z|bz2|apk|aar|jar|whl)")) return TEMP;
        return 0;
    }
}
