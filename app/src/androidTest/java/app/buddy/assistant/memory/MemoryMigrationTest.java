package app.buddy.assistant.memory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import app.buddy.assistant.memory.MemoryModels.Category;
import app.buddy.assistant.memory.MemoryModels.ExtractionState;
import app.buddy.assistant.memory.MemoryModels.MemoryDraft;
import app.buddy.assistant.memory.MemoryModels.MemoryItem;
import app.buddy.assistant.memory.MemoryModels.MemoryScope;
import app.buddy.assistant.memory.MemoryModels.SaveOutcome;
import app.buddy.assistant.memory.MemoryModels.SaveResult;
import app.buddy.assistant.memory.MemoryModels.ScoredMemory;
import app.buddy.assistant.memory.MemoryModels.SourceTrust;

@RunWith(AndroidJUnit4.class)
public class MemoryMigrationTest {

    private Context context;
    private String dbName;
    private MemoryManager manager;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        dbName = "test-migration-" + System.nanoTime() + ".db";
        manager = new MemoryManager(context, dbName);
    }

    @After
    public void tearDown() {
        if (manager != null) {
            manager.close();
        }
        context.deleteDatabase(dbName);
    }

    @Test
    public void databaseUpgradePreservesExistingMemoriesExtractionStateAndFts5() {
        MemoryDraft personal = MemoryDraft.personal("User drinks espresso every morning");
        personal.tags = "coffee morning habit";
        personal.sourceTrust = SourceTrust.USER_DIRECT;
        personal.confidence = 0.95;
        personal.pinned = true;
        SaveResult pRes = manager.save(personal, 10_000L);
        assertEquals(SaveOutcome.INSERTED, pRes.outcome);

        MemoryDraft project = MemoryDraft.project("buddy", "Buddy uses SQLite FTS5 for memory retrieval");
        project.tags = "sqlite fts5";
        project.sourceTrust = SourceTrust.USER_DIRECT;
        project.confidence = 0.95;
        SaveResult prRes = manager.save(project, 10_000L);
        assertEquals(SaveOutcome.INSERTED, prRes.outcome);

        manager.repository().saveExtractionState(new ExtractionState(
                "ses-migrate", 4, "abc123", 10_000L, 0L, 0, null));

        // Simulate forward-only schema upgrade from v1 -> v2.
        SQLiteDatabase rawDb = manager.database().getWritableDatabase();
        manager.database().onUpgrade(rawDb, 1, 2);

        assertEquals("2", manager.database().getMeta(MemoryDatabase.META_SCHEMA_VERSION, ""));

        MemoryItem pAfter = manager.repository().getById(pRes.item.id);
        assertNotNull(pAfter);
        assertEquals("User drinks espresso every morning", pAfter.content);
        assertTrue(pAfter.pinned);
        assertEquals(Category.PERSONAL, pAfter.category);

        MemoryItem prAfter = manager.repository().getById(prRes.item.id);
        assertNotNull(prAfter);
        assertEquals("buddy", prAfter.projectId);
        assertEquals("sqlite fts5", prAfter.tags);

        ExtractionState stateAfter = manager.repository().getExtractionState("ses-migrate");
        assertNotNull(stateAfter);
        assertEquals(4, stateAfter.lastMsgIndex);
        assertEquals("abc123", stateAfter.lastMsgHash);

        // FTS5 index continues to retrieve pre-existing memories after migration.
        List<ScoredMemory> hits = manager.retrieve(MemoryScope.of("buddy", null), "espresso");
        assertFalse(hits.isEmpty());
        assertEquals(pRes.item.id, hits.get(0).item.id);
    }
}
