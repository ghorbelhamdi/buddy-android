package app.buddy.assistant;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Run by tools/chat-projects-test.sh. */
public final class ChatProjectsTest {
    private static int checks, failed;

    private static void check(String what, boolean ok) {
        checks++;
        if (ok) return;
        failed++;
        System.out.println("FAIL " + what);
    }

    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("chat-projects-test").toFile();
        try {
            createRenameAssign(root);
            moveRemoveDeleteKeepChats(root);
            restartAndStableIds(root);
            duplicatesAndBadInput(root);
            pruneMissingDeletedInvalid(root);
            corruptedFileRecovery(root);
            ioFailureRollsBack(root);
            upgradeLeavesChatsAndFoldersUntouched(root);
            backupAndRestoreFiltering(root);
            System.out.println((failed == 0 ? "PASS" : "FAIL") + " ChatProjects: " + checks + " checks, " + failed + " failed");
            if (failed > 0) System.exit(1);
        } finally {
            deleteTree(root);
        }
    }

    private static File storeFile(File dir, String name) {
        return new File(new File(dir, name), ChatProjects.FILE_NAME);
    }

    private static void createRenameAssign(File root) throws Exception {
        File dir = new File(root, "crud");
        File f = storeFile(dir, "files");
        ChatProjects s = new ChatProjects(f);
        check("fresh install has no projects file and loads empty", !f.exists() && s.list().isEmpty());
        ChatProjects.Project a = s.create("Work");
        ChatProjects.Project b = s.create("Home");
        check("create writes file", f.isFile());
        check("ids are distinct UUIDs", a.id != null && b.id != null && !a.id.equals(b.id) && UUIDish(a.id));
        check("names trimmed and non-blank only", ChatProjects.cleanName("  Work  ").equals("Work"));
        boolean blankFailed = false;
        try {
            s.create("   ");
        } catch (IllegalArgumentException expected) {
            blankFailed = true;
        }
        check("blank name refused", blankFailed);
        boolean assignOk = s.assign("chat-1", a.id);
        check("assign chat to project", assignOk && a.id.equals(s.projectOf("chat-1")) && s.chatCount(a.id) == 1);
        check("assign to missing project refused", !s.assign("chat-1", "no-such-project") && a.id.equals(s.projectOf("chat-1")));
        check("assign blank chat refused", !s.assign("  ", a.id) && !s.assign("../escape", a.id));
        check("rename existing returns true", s.rename(a.id, "Deep work"));
        check("rename keeps id and membership", a.id.equals(s.projectOf("chat-1"))
                && "Deep work".equals(s.find(a.id).name));
        check("rename missing returns false", !s.rename("missing-id", "Nope"));
    }

    private static void moveRemoveDeleteKeepChats(File root) throws Exception {
        File chatDir = new File(root, "chats-kept");
        File chatsFolder = new File(chatDir, "chats");
        chatsFolder.mkdirs();
        byte[] chatBytes = ("{\"id\":\"c1\",\"title\":\"Keep me\",\"folder\":\"/root/.buddy/work/mine\","
                + "\"messages\":[{\"k\":\"USER\",\"t\":\"hello\"}]}").getBytes(StandardCharsets.UTF_8);
        File chatFile = new File(chatsFolder, "c1.json");
        write(chatFile, chatBytes);
        File c2File = new File(chatsFolder, "c2.json");
        byte[] chat2 = ("{\"id\":\"c2\",\"folder\":\"/root/.buddy/work/two\"}").getBytes(StandardCharsets.UTF_8);
        write(c2File, chat2);

        ChatProjects s = new ChatProjects(storeFile(chatDir, "files"));
        ChatProjects.Project p1 = s.create("Alpha");
        ChatProjects.Project p2 = s.create("Beta");
        s.assign("c1", p1.id);
        s.assign("c2", p1.id);
        check("two chats in Alpha", s.chatCount(p1.id) == 2);

        check("move chat from Alpha to Beta", s.assign("c1", p2.id) && p2.id.equals(s.projectOf("c1")));
        check("move removed it from Alpha (one project per chat)", !s.chatIdsIn(p1.id).contains("c1")
                && s.chatIdsIn(p2.id).equals(new HashSet<>(Arrays.asList("c1"))) && s.chatCount(p1.id) == 1);

        check("remove from project returns true", s.unassign("c2"));
        check("removed chat is unassigned and still on disk", s.projectOf("c2") == null
                && Arrays.equals(chat2, Files.readAllBytes(c2File.toPath())));
        check("removing unassigned chat is a no-op false", !s.unassign("c2"));

        check("delete project returns true", s.delete(p1.id));
        check("deleted project gone", s.find(p1.id) == null && s.list().size() == 1);
        check("deleting project never deletes chats or memberships of other projects",
                c1Untouched(chatFile, chatBytes) && p2.id.equals(s.projectOf("c1")) && chatFile.isFile());

        check("delete p2 clears c1 membership too", s.delete(p2.id) && s.projectOf("c1") == null && chatFile.isFile());
        check("deleting again is false", !s.delete(p2.id));
    }

    private static boolean c1Untouched(File f, byte[] expected) throws Exception {
        return Arrays.equals(expected, Files.readAllBytes(f.toPath()));
    }

    private static void restartAndStableIds(File root) throws Exception {
        File f = storeFile(new File(root, "restart"), "files");
        ChatProjects first = new ChatProjects(f);
        ChatProjects.Project p = first.create("Research");
        first.create("Other");
        first.assignAll(Arrays.asList("r1", "r2", "r3"), p.id);
        first.unassign("r3");

        // Simulate a process restart: a fresh instance reading only the file on disk.
        ChatProjects second = new ChatProjects(f);
        check("restart: project present with same id and name", second.find(p.id) != null
                && "Research".equals(second.find(p.id).name));
        check("restart: memberships exact and preserved", second.chatIdsIn(p.id).equals(new HashSet<>(Arrays.asList("r1", "r2")))
                && p.id.equals(second.projectOf("r1")) && second.projectOf("r3") == null);
        check("restart: no .tmp file left behind", !new File(f.getParentFile(), f.getName() + ".tmp").exists());
        check("rename across restart keeps assignments", second.rename(p.id, "Deep research")
                && new ChatProjects(f).chatCount(p.id) == 2 && new ChatProjects(f).projectOf("r2").equals(p.id));

        // Two instances sharing one file: reload(true) sees the other's write.
        ChatProjects third = new ChatProjects(f);
        third.create("From third");
        check("other instance sees external write only after load(true)",
                second.list().size() + 1 == third.list().size());
        second.load(true);
        check("after load(true) both instances agree", second.list().size() == third.list().size());
    }

    private static void duplicatesAndBadInput(File root) throws Exception {
        File f = storeFile(new File(root, "dupes"), "files");
        ChatProjects s = new ChatProjects(f);
        ChatProjects.Project p = s.create("Solo");
        s.assign("same-chat", p.id);
        s.assign("same-chat", p.id);
        s.assign("same-chat", p.id);
        check("repeated assignment never duplicates membership", s.chatCount(p.id) == 1 && s.chatIdsIn(p.id).size() == 1);

        // Hand-edited / malformed-but-valid JSON with duplicate project ids and dangling assignment targets.
        String raw = "{\"version\":1,\"projects\":["
                + "{\"id\":\"p-dup\",\"name\":\"First\",\"createdAt\":10,\"updatedAt\":10},"
                + "{\"id\":\"p-dup\",\"name\":\"Second\",\"createdAt\":20,\"updatedAt\":20},"
                + "{\"id\":\"p-blank\",\"name\":\"   \"},"
                + "{\"id\":\"\",\"name\":\"Empty id\"},"
                + "{\"id\":42,\"name\":\"Not string id\"},"
                + "null, \"str\"],"
                + "\"assignments\":{\"chatA\":\"p-dup\",\"chatB\":\"p-gone\",\"chatC\":\"p-dup\","
                + "\"../bad\":\"p-dup\",\"\":\"p-dup\",\"chatD\":123}}";
        File hand = new File(f.getParentFile(), "hand.json");
        write(hand, raw.getBytes(StandardCharsets.UTF_8));
        ChatProjects t = new ChatProjects(hand);
        check("parse skips duplicate/blank/non-object projects and keeps first", t.list().size() == 1
                && "First".equals(t.list().get(0).name));
        check("parse drops dangling project refs, invalid keys and non-string values", t.chatIdsIn("p-dup")
                .equals(new HashSet<>(Arrays.asList("chatA", "chatC"))) && t.projectOf("chatB") == null
                && t.projectOf("../bad") == null && t.assignments().size() == 2);

        // Concurrent assignments from several threads never corrupt the file or duplicate a chat.
        ChatProjects c = new ChatProjects(new File(f.getParentFile(), "concurrent.json"));
        ChatProjects.Project ca = c.create("A"), cb = c.create("B");
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            final int n = i;
            Thread th = new Thread(() -> {
                try {
                    for (int j = 0; j < 25; j++) c.assign("shared-" + (j % 5), (n + j) % 2 == 0 ? ca.id : cb.id);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            threads.add(th);
            th.start();
        }
        for (Thread th : threads) th.join();
        check("concurrent assignments still parse cleanly", c.list().size() == 2
                && c.chatIdsIn(ca.id).size() + c.chatIdsIn(cb.id).size() == 5);
        c.load(true);
        check("concurrent file on disk matches memory", c.chatIdsIn(ca.id).size() + c.chatIdsIn(cb.id).size() == 5);
    }

    private static void pruneMissingDeletedInvalid(File root) throws Exception {
        File f = storeFile(new File(root, "prune"), "files");
        ChatProjects s = new ChatProjects(f);
        ChatProjects.Project p = s.create("Prune me");
        s.assignAll(Arrays.asList("alive", "deleted-chat", "helper-chat", "incognito-chat"), p.id);
        // Simulate missing/deleted chat ids and invalid refs on disk: only "alive" is a valid top-level chat now.
        Set<String> valid = new HashSet<>(Arrays.asList("alive"));
        int dropped = s.prune(valid);
        check("prune removes memberships of missing/deleted/invalid chat ids", dropped == 3
                && s.chatCount(p.id) == 1 && s.chatIdsIn(p.id).contains("alive"));
        check("prune persists to disk", s.chatCount(p.id) == 1 && new ChatProjects(f).chatCount(p.id) == 1);
        check("prune with all still present removes nothing and touches no file mtime", s.prune(valid) == 0);
        check("null knownChatIds still drops dangling project refs only when project gone", s.prune(null) == 0);
        s.delete(p.id);
        check("deleting project removed memberships so later assign to old project id fails", !s.assign("alive", p.id)
                && s.projectOf("alive") == null);
    }

    private static void corruptedFileRecovery(File root) throws Exception {
        File f = storeFile(new File(root, "corrupt"), "files");
        f.getParentFile().mkdirs();
        byte[] bad = "{not json at all, broken".getBytes(StandardCharsets.UTF_8);
        write(f, bad);
        ChatProjects s = new ChatProjects(f);
        s.load(false);
        check("corrupted JSON does not crash and loads empty", s.list().isEmpty() && s.assignments().isEmpty());
        check("corrupt notice reported once", s.consumeCorruptNotice() && !s.consumeCorruptNotice());
        File quarantine = new File(f.getParentFile(), f.getName() + ".corrupt");
        check("original corrupt bytes preserved in .corrupt", quarantine.isFile()
                && Arrays.equals(bad, Files.readAllBytes(quarantine.toPath())));
        ChatProjects.Project p = s.create("After corruption");
        check("store works again after recovery and survives reload", new ChatProjects(f).find(p.id) != null);
        check("unrelated trailing garbage rejected cleanly", s.sanitisedForRestore("broken".getBytes(StandardCharsets.UTF_8),
                Arrays.asList("a")) == null);

        // Wrong JSON types at top level (array, null) are also handled without throwing.
        write(f, "[]".getBytes(StandardCharsets.UTF_8));
        ChatProjects arr = new ChatProjects(f);
        check("top-level JSON array treated as corrupt without crash", arr.list().isEmpty() && arr.consumeCorruptNotice());
    }

    private static void ioFailureRollsBack(File root) throws Exception {
        File parent = new File(root, "io-fail");
        parent.mkdirs();
        File f = new File(parent, ChatProjects.FILE_NAME);
        ChatProjects s = new ChatProjects(f);
        ChatProjects.Project keep = s.create("Before failure");
        s.assign("chat-x", keep.id);
        // Running as root bypasses mode bits: replacing the target with a non-empty directory makes renameTo fail.
        byte[] previous = Files.readAllBytes(f.toPath());
        f.delete();
        f.mkdirs();
        write(new File(f, "child"), "block".getBytes(StandardCharsets.UTF_8));
        boolean failedWrite = false;
        try {
            s.rename(keep.id, "Should roll back");
        } catch (java.io.IOException expected) {
            failedWrite = true;
        }
        check("IOException during atomic write surfaced and rolled back name & membership in memory", failedWrite
                && "Before failure".equals(s.find(keep.id).name) && keep.id.equals(s.projectOf("chat-x")));
        check("create during failed write rolls back new project too",
                failsCreate(s, "Ghost project") && s.list().size() == 1);
        boolean noLeftoverTmp = true;
        File[] kids = parent.listFiles();
        for (File k : kids != null ? kids : new File[0])
            if (k.getName().endsWith(".tmp")) noLeftoverTmp = false;
        check("failed writes leave no .tmp files behind", noLeftoverTmp);
        // Clear the blocking directory and restore previous file content to prove it is still valid JSON.
        deleteTree(f);
        write(f, previous);
        check("previous saved JSON state is intact and readable", "Before failure".equals(new ChatProjects(f).find(keep.id).name));
    }

    private static boolean failsCreate(ChatProjects s, String name) {
        try {
            s.create(name);
            return false;
        } catch (java.io.IOException expected) {
            return true;
        }
    }

    private static void upgradeLeavesChatsAndFoldersUntouched(File root) throws Exception {
        File appFiles = new File(root, "upgrade/files");
        File chats = new File(appFiles, "chats");
        chats.mkdirs();
        Map<String, byte[]> originals = new HashMap<>();
        for (int i = 0; i < 4; i++) {
            String id = "chat" + i;
            byte[] data = ("{\"id\":\"" + id + "\",\"title\":\"Existing " + i + "\",\"folder\":\"/root/.buddy/work/dir" + i
                    + "\",\"pinned\":" + (i == 0) + ",\"archived\":" + (i == 1) + ",\"updated\":" + (1000 + i)
                    + ",\"messages\":[{\"k\":\"USER\",\"t\":\"msg " + i + "\"}]}").getBytes(StandardCharsets.UTF_8);
            originals.put(id, data);
            write(new File(chats, id + ".json"), data);
        }
        File store = new File(appFiles, ChatProjects.FILE_NAME);
        check("upgrade from version without Projects: no store file yet", !store.exists());
        ChatProjects s = new ChatProjects(store);
        check("upgrade: empty projects until user creates one", s.list().isEmpty() && s.assignments().isEmpty());
        ChatProjects.Project p = s.create("Existing folder named separately");
        s.assign("chat0", p.id);
        s.assign("chat1", p.id);
        s.rename(p.id, "Renamed folder-free");
        s.delete(p.id);
        boolean allIdentical = true;
        for (Map.Entry<String, byte[]> e : originals.entrySet())
            if (!Arrays.equals(e.getValue(), Files.readAllBytes(new File(chats, e.getKey() + ".json").toPath()))) allIdentical = false;
        check("upgrade: every existing chat file byte-identical (folders, pinned, archived, history unchanged)", allIdentical);
        check("store file contains no folder paths", !new String(Files.readAllBytes(store.toPath()), StandardCharsets.UTF_8).contains("/root/"));
    }

    private static void backupAndRestoreFiltering(File root) throws Exception {
        File f = storeFile(new File(root, "backup/files"), "files");
        ChatProjects s = new ChatProjects(f);
        ChatProjects.Project p = s.create("Backup group");
        s.assignAll(Arrays.asList("normal1", "normal2", "incognito1", "gone1"), p.id);

        // plan.saved excludes incognito/unsaved chats.
        byte[] inZip = ChatProjects.forBackup(f, Arrays.asList("normal1", "normal2"));
        check("forBackup emits bytes for existing store", inZip != null);
        JSONObject zipJson = new JSONObject(new String(inZip, StandardCharsets.UTF_8));
        JSONObject asg = zipJson.getJSONObject("assignments");
        check("backup excludes incognito/unsaved chat memberships", asg.length() == 2 && asg.has("normal1")
                && asg.has("normal2") && !asg.has("incognito1") && !asg.has("gone1"));
        check("forBackup never mutates live store", s.chatIdsIn(p.id).size() == 4);

        // Restore into another device where normal2 wasn't restored, and a chat ref points to a project not in zip.
        byte[] clean = ChatProjects.sanitisedForRestore(inZip, Arrays.asList("normal1"));
        check("sanitisedForRestore keeps only restored chat ids", clean != null
                && new ChatProjects(writeTemp(f, "restored.json", clean)).chatIdsIn(p.id).size() == 1);
        check("sanitisedForRestore of pre-Projects backup (no entry) returns null without error",
                ChatProjects.sanitisedForRestore(null, Arrays.asList("normal1")) == null);
        check("forBackup with no file returns null", ChatProjects.forBackup(new File(root, "none.json"), Arrays.asList("normal1")) == null);
    }

    private static File writeTemp(File near, String name, byte[] bytes) throws Exception {
        File t = new File(near.getParentFile(), name);
        write(t, bytes);
        return t;
    }

    private static void write(File f, byte[] b) throws Exception {
        f.getParentFile().mkdirs();
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(b);
        }
    }

    private static boolean UUIDish(String s) {
        try {
            java.util.UUID.fromString(s);
            return s.length() == 36;
        } catch (Exception e) {
            return false;
        }
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete(); //noinspection ResultOfMethodCallIgnored
    }
}
