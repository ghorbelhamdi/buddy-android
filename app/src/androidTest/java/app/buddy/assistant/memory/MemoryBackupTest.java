package app.buddy.assistant.memory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;

import app.buddy.assistant.memory.MemoryModels.ExtractionState;
import app.buddy.assistant.memory.MemoryModels.MemoryDraft;
import app.buddy.assistant.memory.MemoryModels.MemoryScope;
import app.buddy.assistant.memory.MemoryModels.ScoredMemory;
import app.buddy.assistant.memory.MemoryModels.SourceTrust;
import app.buddy.assistant.memory.MemoryModels.Status;

@RunWith(AndroidJUnit4.class)
public class MemoryBackupTest {

    private Context context;
    private String dbName;
    private File backupFile;
    private MemoryManager manager;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        dbName = "test-backup-" + System.nanoTime() + ".db";
        backupFile = new File(context.getCacheDir(), dbName + ".bak");
        manager = new MemoryManager(context, dbName);
    }

    @After
    public void tearDown() {
        if (manager != null) {
            manager.close();
        }
        context.deleteDatabase(dbName);
        if (backupFile != null && backupFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            backupFile.delete();
        }
    }

    @Test
    public void checkpointCopyWipeRestorePreservesMemoriesStateAndFtsIndex() throws Exception {
        MemoryDraft p = MemoryDraft.personal("User prefers Turkish language explanations");
        p.memoryKey = "preferred_language";
        p.tags = "turkish language";
        p.sourceTrust = SourceTrust.USER_DIRECT;
        p.confidence = 0.95;
        p.pinned = true;
        manager.save(p, 5_000L);

        MemoryDraft pr = MemoryDraft.project("buddy", "Release APKs are signed with release keystore");
        pr.tags = "apk release signing";
        pr.sourceTrust = SourceTrust.USER_DIRECT;
        pr.confidence = 0.9;
        manager.save(pr, 5_000L);

        manager.saveExtractionState(new ExtractionState(
                "ses-backup", 12, "hash-xyz", 6_000L, 4_000L, 0, null));

        // Checkpoint WAL into main database file and copy it out.
        assertTrue(manager.checkpointForBackup());
        manager.close();

        File dbFile = context.getDatabasePath(dbName);
        assertTrue(dbFile.exists());
        copyFile(dbFile, backupFile);

        // Wipe database and sidecars completely.
        context.deleteDatabase(dbName);
        assertFalse(dbFile.exists());

        // Restore backup file and reopen.
        copyFile(backupFile, dbFile);
        manager = new MemoryManager(context, dbName);

        assertEquals(2, manager.countByStatus(Status.ACTIVE, null));
        ExtractionState restored = manager.getExtractionState("ses-backup");
        assertNotNull(restored);
        assertEquals(12, restored.lastMsgIndex);
        assertEquals("hash-xyz", restored.lastMsgHash);

        // Verify FTS index still returns restored rows accurately (pinned personal may sort first).
        List<ScoredMemory> hits = manager.retrieve(MemoryScope.of("buddy", null), "keystore signing");
        assertFalse(hits.isEmpty());
        boolean foundProject = false;
        for (ScoredMemory hit : hits) {
            if (pr.content.equals(hit.item.content)) {
                foundProject = true;
                break;
            }
        }
        assertTrue("Expected restored project memory in FTS hits", foundProject);
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
    }
}
