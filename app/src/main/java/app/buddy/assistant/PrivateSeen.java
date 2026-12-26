package app.buddy.assistant;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/**
 * What became private while a backup runs: incognito chats, their folders and attachments, and their agents' records,
 * named as in BackupPlan. Only added to, so a chat that came and went in the meantime is still known, and one whose
 * clean-up ended changes nothing. Told by Sessions.write (every change of a chat goes through it), by PrivateLeft.begin
 * and by Backup.goes. Keeps nothing while no backup runs. Plain Java: tools/backup-plan-test.sh.
 */
final class PrivateSeen {
    private static final Set<String> added = new HashSet<>();
    private static int backups;

    private PrivateSeen() {
    }

    static synchronized void begin() {
        backups++;
    }

    /** (With two at a time, both see all that was added until the last ends: rather one stopped for nothing.) */
    static synchronized void end() {
        if (--backups == 0) added.clear();
    }

    static synchronized boolean on() {
        return backups > 0;
    }

    static synchronized void add(Collection<String> names) {
        if (backups > 0) added.addAll(names);
    }

    static synchronized Set<String> added() {
        return new HashSet<>(added);
    }
}
