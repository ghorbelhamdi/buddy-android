package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What one backup saves and what it leaves out, decided once from one look at the chats (on the main thread, see Backup)
 * and not changed after: a second look could find a chat that is neither saved nor left out. Plain Java:
 * tools/backup-plan-test.sh.
 */
final class BackupPlan {
    /** In the workspace, the folder of the helpers' own folders (Helpers.folder). */
    private static final String HELPERS = "sub-agents/";
    /** And how the folder is called that a chat without one gets for its team (Team.folder). */
    private static final String TEAM = "team-";

    /** A chat as the plan needs it. */
    static final class Chat {
        final String id, parent, folder, madeFolder;
        final boolean incognito, ownFolder;
        final List<String> files;

        Chat(String id, String parent, boolean incognito, String folder, boolean ownFolder, String madeFolder, Collection<String> files) {
            this.id = id;
            this.parent = parent;
            this.incognito = incognito;
            this.folder = folder;
            this.ownFolder = ownFolder;
            this.madeFolder = madeFolder;
            this.files = new ArrayList<>(files);
        }
    }

    /** The chats whose files are saved, in the list's order. */
    final List<String> saved;
    /** The incognito chats, their members and helpers, and the deleted ones whose removal isn't confirmed (PrivateLeft). */
    final Set<String> hidden;
    /** Their folders, relative to the workspace. */
    final Set<String> folders;
    /** All that is left out, as PrivateSeen names it. */
    private final Set<String> leftOut;

    /** left: what PrivateLeft lists, folders by chat id. */
    BackupPlan(List<Chat> chats, Map<String, List<String>> left) {
        Map<String, Chat> byId = new HashMap<>();
        for (Chat c : chats) byId.put(c.id, c);
        List<String> in = new ArrayList<>();
        Set<String> out = new HashSet<>(), dirs = new HashSet<>(), names = new HashSet<>();
        for (Chat c : chats) {
            if (!hidden(c, byId)) {
                in.add(c.id);
                continue;
            }
            out.add(c.id);
            dirs.addAll(folders(c));
            names.addAll(names(c));
        }
        for (Map.Entry<String, List<String>> e : left.entrySet()) {
            out.add(e.getKey());
            dirs.add(helperFolder(e.getKey()));
            dirs.add(teamFolder(e.getKey()));
            dirs.addAll(e.getValue());
            names.addAll(names(e.getKey(), e.getValue()));
        }
        saved = Collections.unmodifiableList(in);
        hidden = Collections.unmodifiableSet(out);
        folders = Collections.unmodifiableSet(dirs);
        leftOut = Collections.unmodifiableSet(names);
    }

    /** Is the chat incognito, or a member or helper of one that is? */
    private static boolean hidden(Chat c, Map<String, Chat> byId) {
        for (int i = 0; c != null && i < 9; i++) {
            if (c.incognito) return true;
            c = c.parent.isEmpty() ? null : byId.get(c.parent);
        }
        return false;
    }

    /**
     * The folders that are this chat's alone: the one it has, the one it made before it moved to a project, a
     * helper's or a look-up member's (which is in no chat's folder), and its team's. Named whether they are there or not.
     * Never a project's.
     */
    private static List<String> folders(Chat c) {
        List<String> l = new ArrayList<>();
        l.add(helperFolder(c.id));
        l.add(teamFolder(c.id));
        if (c.ownFolder && !c.folder.isEmpty()) l.add(c.folder);
        if (!c.madeFolder.isEmpty()) l.add(c.madeFolder);
        return l;
    }

    /** All a private chat has, as PrivateSeen names it: itself, its folders, its attachments. */
    static List<String> names(Chat c) {
        List<String> l = names(c.id, folders(c));
        for (String f : c.files) l.add("file:" + f);
        return l;
    }

    static List<String> names(String chat, List<String> folders) {
        List<String> l = new ArrayList<>();
        l.add("chat:" + chat);
        l.add("folder:" + helperFolder(chat));
        l.add("folder:" + teamFolder(chat));
        for (String f : folders) l.add("folder:" + f);
        return l;
    }

    /** Did something become private that this backup doesn't leave out? records: the agents' record ids it left out. */
    boolean missed(Collection<String> added, Set<String> records) {
        for (String a : added) if (!leftOut.contains(a) && !records.contains(a)) return true;
        return false;
    }

    /** All that is left out, for the last look: what is private then and wasn't at the start counts as added. */
    Set<String> leftOut() {
        return leftOut;
    }

    static String helperFolder(String chat) {
        return HELPERS + chat;
    }

    /** Where the members of a chat without a folder of its own work, each in one below it. */
    static String teamFolder(String chat) {
        return TEAM + chat;
    }

    /** Is this exactly such a folder ("team-" and one chat id)? It may be removed with all it holds, as a helper's. */
    static boolean isTeamFolder(String rel) {
        return rel != null && rel.matches(TEAM + "[0-9a-f]{12}");
    }

    /**
     * Is this exactly a helper's own folder: "sub-agents/" and one chat id as Buddy makes them? It may be removed with
     * all it holds, so nothing else passes (FilePlaces.isOwnPath stays the test for the chats' folders).
     */
    static boolean isHelperFolder(String rel) {
        return rel != null && rel.matches(HELPERS + "[0-9a-f]{12}");
    }

    /**
     * An entry of PrivateLeft (a chat's id, its folders, "#" and the parts that are done, a line each) without this
     * folder and the ones it is in; null when nothing of it is left to do.
     */
    static String keep(String entry, String folder) {
        StringBuilder b = new StringBuilder();
        boolean had = false, left = false;
        for (String l : entry.split("\n")) {
            boolean dir = b.length() > 0 && !l.isEmpty() && !l.startsWith("#");
            if (dir && (folder.equals(l) || folder.startsWith(l + "/"))) {
                had = true;
                continue;
            }
            left |= dir;
            b.append(b.length() > 0 ? "\n" : "").append(l);
        }
        if (!had) return entry;
        if (left) return b.toString();
        return entry.contains("\n#forget") ? null : b + "\n#folders";
    }

    /**
     * Shell for a restore, before the backup unpacked in <from> goes into place at <to>. What this phone has under the
     * names of the memory skill and isn't in the backup isn't written over: a skill of the user's own called memory stays
     * (Buddy's from the backup is dropped), and notes that differ from the backup's are copied to a folder beside them
     * first. Fails when they couldn't be copied.
     */
    static String keepMemory(String from, String to) {
        String skill = "/root/.agents/skills/memory", notes = "/root/.buddy/work/buddy-memory", mark = " '^# buddy:memory' ";
        return "{ k=" + to + skill + "; l=" + from + skill + "; m=" + to + notes + "; n=" + from + notes + "; "
                + "if [ -n \"$(grep -L" + mark + "$k/SKILL.md $k/SKILL.md.off 2>/dev/null)\" ] "
                + "&& grep -q" + mark + "$l/SKILL.md $l/SKILL.md.off 2>/dev/null; then rm -rf $l; fi; "
                // (an empty main note, which each phone has before the first one is saved, is none)
                + "for q in $m $n; do [ -s $q/main.md ] || rm -f $q/main.md; rmdir $q 2>/dev/null; done; "
                + "[ ! -d $m ] || [ -L $m ] || [ ! -d $n ] || diff -rq $m $n >/dev/null 2>&1 "
                + "|| cp -a $m $m-before-restore-$(date +%Y%m%d-%H%M%S); }";
    }
}
