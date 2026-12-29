package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Conversation-organisation Projects: named groups of chat ids, in files/chat_projects.json.
 *
 * Organisational metadata only: never touches Session.folder, a chat's Linux working folder, or any chat file.
 * A chat belongs to at most one project at a time (moving = assigning to another project), and deleting a project
 * only drops its memberships — its conversations stay. Project ids are UUIDs, never names, so renaming keeps every
 * assignment. A chat with no assignment is simply absent from the map and stays in the normal Chats list.
 *
 * Every mutation writes the whole file atomically before returning (or rolls memory back on IOException), so the
 * file on disk is always current for backups. Plain Java (org.json + java.io) so it runs on the JVM in tools.
 */
final class ChatProjects {
    /** File inside Context.getFilesDir(), and inside a backup zip as "files/" + FILE_NAME. */
    static final String FILE_NAME = "chat_projects.json";
    static final int VERSION = 1;
    static final int MAX_NAME_LENGTH = 80;

    static final class Project {
        final String id;
        String name;
        long createdAt, updatedAt;

        Project(String id, String name, long createdAt, long updatedAt) {
            this.id = id;
            this.name = name;
            this.createdAt = createdAt;
            this.updatedAt = updatedAt;
        }

        Project copy() {
            return new Project(id, name, createdAt, updatedAt);
        }
    }

    private final File file;
    private final LinkedHashMap<String, Project> projects = new LinkedHashMap<>();
    /** chat id -> project id. A map's keys are unique, so a chat can never be twice in one or in two projects. */
    private final LinkedHashMap<String, String> assignments = new LinkedHashMap<>();
    private boolean loaded;
    private boolean recoveredCorrupt;

    ChatProjects(File file) {
        this.file = file;
    }

    File file() {
        return file;
    }

    /** Loads from disk if not loaded yet, or again when reload is true. Safe on any thread. */
    void load(boolean reload) throws IOException {
        synchronized (this) {
            if (loaded && !reload) return;
            LinkedHashMap<String, Project> p = new LinkedHashMap<>();
            LinkedHashMap<String, String> a = new LinkedHashMap<>();
            boolean corrupt = false;
            if (file.isFile()) {
                byte[] raw = readBytes(file);
                try {
                    parseInto(new String(raw, StandardCharsets.UTF_8), p, a);
                } catch (JSONException bad) {
                    // Never overwrite unreadable bytes silently: keep them beside it, start empty, tell the screen.
                    corrupt = true;
                    try {
                        writeAtomic(new File(file.getParentFile(), file.getName() + ".corrupt"), raw);
                    } catch (IOException ignored) {
                    }
                }
            }
            projects.clear();
            projects.putAll(p);
            assignments.clear();
            assignments.putAll(a);
            recoveredCorrupt = corrupt;
            loaded = true;
        }
    }

    /** True once after a corrupt file was set aside and replaced in memory by an empty list. */
    boolean consumeCorruptNotice() {
        synchronized (this) {
            boolean c = recoveredCorrupt;
            recoveredCorrupt = false;
            return c;
        }
    }

    /** All projects, each a copy, in insertion order. */
    synchronized List<Project> list() throws IOException {
        ensureLoaded();
        List<Project> out = new ArrayList<>();
        for (Project p : projects.values()) out.add(p.copy());
        return out;
    }

    synchronized Project find(String projectId) throws IOException {
        ensureLoaded();
        Project p = projectId == null ? null : projects.get(projectId);
        return p == null ? null : p.copy();
    }

    /** Project id a chat is assigned to, or null when it isn't assigned (or its project no longer exists). */
    synchronized String projectOf(String chatId) throws IOException {
        ensureLoaded();
        if (chatId == null) return null;
        String pid = assignments.get(chatId);
        return pid != null && projects.containsKey(pid) ? pid : null;
    }

    /** Copy of all assignments (chat id -> project id), for counts and batch views. */
    synchronized Map<String, String> assignments() throws IOException {
        ensureLoaded();
        return new LinkedHashMap<>(assignments);
    }

    /** Chat ids assigned to this project (set copy; membership in an unknown project is empty). */
    synchronized Set<String> chatIdsIn(String projectId) throws IOException {
        ensureLoaded();
        Set<String> out = new LinkedHashSet<>();
        if (projectId != null && projects.containsKey(projectId)) {
            for (Map.Entry<String, String> e : assignments.entrySet())
                if (projectId.equals(e.getValue())) out.add(e.getKey());
        }
        return out;
    }

    synchronized int chatCount(String projectId) throws IOException {
        return chatIdsIn(projectId).size();
    }

    /** Creates a project with a fresh UUID. Blank names are refused (IllegalArgumentException). */
    Project create(String rawName) throws IOException {
        String name = cleanName(rawName); // throws IllegalArgumentException when blank
        synchronized (this) {
            ensureLoaded();
            Map<String, Project> prevP = copyProjects();
            Map<String, String> prevA = new LinkedHashMap<>(assignments);
            String id;
            do {
                id = UUID.randomUUID().toString();
            } while (projects.containsKey(id));
            long now = System.currentTimeMillis();
            Project made = new Project(id, name, now, now);
            projects.put(id, made);
            try {
                saveLocked();
            } catch (IOException e) {
                restore(prevP, prevA);
                throw e;
            }
            return made.copy();
        }
    }

    /** Renames without touching the id, so memberships stay attached. False: no such project. */
    boolean rename(String projectId, String rawName) throws IOException {
        String name = cleanName(rawName);
        synchronized (this) {
            ensureLoaded();
            Project p = projectId == null ? null : projects.get(projectId);
            if (p == null) return false;
            if (p.name.equals(name)) return true;
            Map<String, Project> prevP = copyProjects();
            Map<String, String> prevA = new LinkedHashMap<>(assignments);
            p.name = name;
            p.updatedAt = System.currentTimeMillis();
            try {
                saveLocked();
            } catch (IOException e) {
                restore(prevP, prevA);
                throw e;
            }
            return true;
        }
    }

    /**
     * Deletes the project and its memberships only. Conversations belong to Sessions, not here, so they are never
     * deleted. False: no such project (nothing changed).
     */
    boolean delete(String projectId) throws IOException {
        synchronized (this) {
            ensureLoaded();
            if (projectId == null || !projects.containsKey(projectId)) return false;
            Map<String, Project> prevP = copyProjects();
            Map<String, String> prevA = new LinkedHashMap<>(assignments);
            projects.remove(projectId);
            assignments.values().removeIf(projectId::equals);
            try {
                saveLocked();
            } catch (IOException e) {
                restore(prevP, prevA);
                throw e;
            }
            return true;
        }
    }

    /**
     * Puts a chat in a project: adds it when unassigned, moves it from its previous project when in another, or
     * changes nothing when already there. Only membership changes — never the chat or its history.
     * False: blank/invalid chat id or no such project.
     */
    boolean assign(String chatId, String projectId) throws IOException {
        String cid = cleanKey(chatId), pid = cleanKey(projectId);
        if (cid == null || pid == null) return false;
        synchronized (this) {
            ensureLoaded();
            if (!projects.containsKey(pid)) return false;
            return assignAll(java.util.Collections.singletonList(cid), pid) >= 0;
        }
    }

    /**
     * Puts several chats in a project in one atomic write. Returns how many memberships were added or moved;
     * 0 when nothing changed, -1 when projectId isn't an existing project.
     */
    int assignAll(Collection<String> chatIds, String projectId) throws IOException {
        synchronized (this) {
            ensureLoaded();
            String pid = cleanKey(projectId);
            if (pid == null || !projects.containsKey(pid) || chatIds == null) return -1;
            Map<String, Project> prevP = copyProjects();
            Map<String, String> prevA = new LinkedHashMap<>(assignments);
            Set<String> touchedOld = new HashSet<>();
            int changed = 0;
            for (String raw : chatIds) {
                String cid = cleanKey(raw);
                if (cid == null || pid.equals(assignments.get(cid))) continue;
                String old = assignments.get(cid);
                assignments.put(cid, pid);
                if (old != null) touchedOld.add(old);
                changed++;
            }
            if (changed == 0) return 0;
            long now = System.currentTimeMillis();
            projects.get(pid).updatedAt = now;
            for (String old : touchedOld)
                if (projects.get(old) != null) projects.get(old).updatedAt = now;
            try {
                saveLocked();
            } catch (IOException e) {
                restore(prevP, prevA);
                throw e;
            }
            return changed;
        }
    }

    /** Takes a chat out of its project (back to unassigned), keeping the chat and its history. */
    boolean unassign(String chatId) throws IOException {
        return unassignAll(chatId == null ? null : java.util.Collections.singletonList(chatId)) > 0;
    }

    /** Takes several chats out of their projects in one atomic write. Returns how many memberships were removed. */
    int unassignAll(Collection<String> chatIds) throws IOException {
        synchronized (this) {
            ensureLoaded();
            if (chatIds == null) return 0;
            Map<String, Project> prevP = copyProjects();
            Map<String, String> prevA = new LinkedHashMap<>(assignments);
            Set<String> touchedOld = new HashSet<>();
            int removed = 0;
            for (String raw : chatIds) {
                String cid = cleanKey(raw);
                if (cid == null) continue;
                String old = assignments.remove(cid);
                if (old != null) {
                    touchedOld.add(old);
                    removed++;
                }
            }
            if (removed == 0) return 0;
            long now = System.currentTimeMillis();
            for (String old : touchedOld)
                if (projects.get(old) != null) projects.get(old).updatedAt = now;
            try {
                saveLocked();
            } catch (IOException e) {
                restore(prevP, prevA);
                throw e;
            }
            return removed;
        }
    }

    /** A chat was deleted: forget only its membership. */
    void removeChat(String chatId) throws IOException {
        unassign(chatId);
    }

    /**
     * Drops memberships pointing at a missing/deleted project or at a chat not in knownChatIds (when non-null).
     * Returns how many stale memberships were removed; writes only when anything changed.
     */
    int prune(Collection<String> knownChatIds) throws IOException {
        synchronized (this) {
            ensureLoaded();
            Set<String> valid = knownChatIds == null ? null : new HashSet<>(knownChatIds);
            List<String> drop = new ArrayList<>();
            for (Map.Entry<String, String> e : assignments.entrySet()) {
                String cid = e.getKey(), pid = e.getValue();
                if (!projects.containsKey(pid) || valid != null && !valid.contains(cid)) drop.add(cid);
            }
            if (drop.isEmpty()) return 0;
            return unassignAll(drop);
        }
    }

    /**
     * JSON for a backup with only these saved chat ids' memberships (so incognito/unsaved chats never leak through
     * project memberships), or null when there is no readable project file. Never touches live state or the file.
     */
    static byte[] forBackup(File file, Collection<String> savedChatIds) throws IOException {
        if (!file.isFile() || savedChatIds == null) return null;
        byte[] raw = readBytes(file);
        try {
            LinkedHashMap<String, Project> p = new LinkedHashMap<>();
            LinkedHashMap<String, String> a = new LinkedHashMap<>();
            parseInto(new String(raw, StandardCharsets.UTF_8), p, a);
            a.keySet().retainAll(new HashSet<>(savedChatIds));
            return jsonOf(p, a).getBytes(StandardCharsets.UTF_8);
        } catch (JSONException bad) {
            return null; // never fail a whole backup over an unreadable project file
        }
    }

    /**
     * Clean JSON for a restore, keeping only memberships of chats that were actually restored (never hidden or
     * missing ones) and deduplicating/dropping dangling project references. Null when unreadable.
     */
    static byte[] sanitisedForRestore(byte[] raw, Collection<String> restoredChatIds) {
        if (raw == null || restoredChatIds == null) return null;
        try {
            LinkedHashMap<String, Project> p = new LinkedHashMap<>();
            LinkedHashMap<String, String> a = new LinkedHashMap<>();
            parseInto(new String(raw, StandardCharsets.UTF_8), p, a);
            a.keySet().retainAll(new HashSet<>(restoredChatIds));
            return jsonOf(p, a).getBytes(StandardCharsets.UTF_8);
        } catch (Exception bad) {
            return null;
        }
    }

    // ------------------------------------------------------------------ inside

    private void ensureLoaded() throws IOException {
        if (!loaded) load(false);
    }

    private Map<String, Project> copyProjects() {
        Map<String, Project> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Project> e : projects.entrySet()) copy.put(e.getKey(), e.getValue().copy());
        return copy;
    }

    private void restore(Map<String, Project> p, Map<String, String> a) {
        projects.clear();
        for (Map.Entry<String, Project> e : p.entrySet()) projects.put(e.getKey(), e.getValue().copy());
        assignments.clear();
        assignments.putAll(a);
    }

    static String cleanName(String raw) {
        String name = raw == null ? "" : raw.replace('\n', ' ').replace('\r', ' ').trim();
        if (name.isEmpty()) throw new IllegalArgumentException("empty project name");
        if (name.length() > MAX_NAME_LENGTH) name = name.substring(0, MAX_NAME_LENGTH).trim();
        if (name.isEmpty()) throw new IllegalArgumentException("empty project name");
        return name;
    }

    private static String cleanKey(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || s.length() > 128) return null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isISOControl(c) || c == '/' || c == '\\') return null;
        }
        return s;
    }

    private void saveLocked() throws IOException {
        writeAtomic(file, jsonOf(projects, assignments).getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] readBytes(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) != -1; ) b.write(buf, 0, n);
            return b.toByteArray();
        }
    }

    /** Unique temp file, fsync, atomic rename over the target: two writers never share a temp file or write half a file. */
    static void writeAtomic(File target, byte[] bytes) throws IOException {
        File parent = target.getParentFile();
        if (parent != null) parent.mkdirs();
        File tmp = File.createTempFile(target.getName() + ".", ".tmp", parent);
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
                out.getFD().sync();
            }
            if (!tmp.renameTo(target)) throw new IOException("rename failed for " + target.getName());
        } finally {
            if (tmp.exists()) tmp.delete(); //noinspection ResultOfMethodCallIgnored
        }
    }

    /** Reads a stored JSON document defensively: unknown/missing ids, duplicates and dangling links are skipped. */
    static void parseInto(String text, Map<String, Project> intoProjects, Map<String, String> intoAssignments)
            throws JSONException {
        JSONObject root = new JSONObject(text == null ? "" : text);
        Map<String, Project> p = new LinkedHashMap<>();
        JSONArray arr = root.optJSONArray("projects");
        long now = System.currentTimeMillis();
        for (int i = 0; arr != null && i < arr.length(); i++) {
            Object el = arr.opt(i);
            if (!(el instanceof JSONObject)) continue;
            JSONObject o = (JSONObject) el;
            Object idObj = o.opt("id"), nameObj = o.opt("name");
            if (!(idObj instanceof String) || !(nameObj instanceof String)) continue;
            String id = cleanKey((String) idObj);
            String name;
            try {
                name = cleanName((String) nameObj);
            } catch (IllegalArgumentException blank) {
                continue;
            }
            if (id == null || p.containsKey(id)) continue; // duplicate project id: keep the first record
            long created = o.optLong("createdAt", now), updated = o.optLong("updatedAt", created);
            if (created < 0) created = now;
            if (updated < 0) updated = created;
            p.put(id, new Project(id, name, created, updated));
        }
        Map<String, String> a = new LinkedHashMap<>();
        JSONObject asg = root.optJSONObject("assignments");
        if (asg != null) {
            List<String> keys = new ArrayList<>();
            for (Iterator<String> it = asg.keys(); it.hasNext(); ) keys.add(it.next());
            for (String key : keys) {
                Object v = asg.opt(key);
                String cid = cleanKey(key);
                if (cid == null || !(v instanceof String)) continue;
                String pid = cleanKey((String) v);
                if (pid == null || !p.containsKey(pid)) continue; // missing project reference: drop
                a.put(cid, pid); // map keys are unique: a later duplicate cannot create two memberships
            }
        }
        intoProjects.clear();
        intoProjects.putAll(p);
        intoAssignments.clear();
        intoAssignments.putAll(a);
    }

    private static String jsonOf(Map<String, Project> p, Map<String, String> a) {
        try {
            JSONObject root = new JSONObject();
            root.put("version", VERSION);
            JSONArray arr = new JSONArray();
            for (Project pr : p.values()) {
                arr.put(new JSONObject().put("id", pr.id).put("name", pr.name)
                        .put("createdAt", pr.createdAt).put("updatedAt", pr.updatedAt));
            }
            JSONObject asg = new JSONObject();
            for (Map.Entry<String, String> e : a.entrySet()) {
                if (p.containsKey(e.getValue())) asg.put(e.getKey(), e.getValue());
            }
            return root.put("projects", arr).put("assignments", asg).toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }
}
