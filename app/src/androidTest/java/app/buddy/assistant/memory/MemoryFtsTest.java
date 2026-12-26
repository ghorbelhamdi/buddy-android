package app.buddy.assistant.memory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import app.buddy.assistant.memory.MemoryDatabase.FtsMode;
import app.buddy.assistant.memory.MemoryModels.MemoryDraft;
import app.buddy.assistant.memory.MemoryModels.MemoryScope;
import app.buddy.assistant.memory.MemoryModels.SaveOutcome;
import app.buddy.assistant.memory.MemoryModels.SaveResult;
import app.buddy.assistant.memory.MemoryModels.ScoredMemory;
import app.buddy.assistant.memory.MemoryModels.SourceTrust;

@RunWith(AndroidJUnit4.class)
public class MemoryFtsTest {

    private Context context;
    private String dbName;
    private MemoryManager manager;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        dbName = "test-fts-" + System.nanoTime() + ".db";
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
    public void ftsModeResolvesToIndexedEngineAndPersistsMeta() {
        FtsMode mode = manager.database().ftsMode();
        assertNotEquals("Expected FTS4 or FTS5 instead of LIKE fallback", FtsMode.LIKE, mode);
        assertTrue(manager.database().isFtsIndexed());
        assertEquals(mode.dbValue(), manager.database().getMeta(MemoryDatabase.META_FTS_MODE, ""));
    }

    @Test
    public void ftsIndexStaysSyncedAcrossInsertUpdateSupersedeAndDelete() {
        FtsMode mode = manager.database().ftsMode();
        assertTrue(mode == FtsMode.FTS4 || mode == FtsMode.FTS5);

        MemoryDraft d1 = MemoryDraft.personal("User enjoys espresso coffee in the morning");
        d1.memoryKey = "morning_drink";
        d1.tags = "coffee espresso";
        d1.sourceTrust = SourceTrust.USER_DIRECT;
        d1.confidence = 0.95;
        SaveResult r1 = manager.save(d1, 1_000L);
        assertEquals(SaveOutcome.INSERTED, r1.outcome);
        assertEquals(1, countFtsRows(mode));

        // Update content and verify old term disappears and new term matches.
        assertTrue(manager.updateContent(r1.item.id, "User enjoys matcha tea in the morning", "tea matcha", "Morning drink"));
        assertEquals(1, countFtsRows(mode));
        MemoryScope scope = MemoryScope.personal();
        assertTrue(manager.retrieve(scope, "espresso").isEmpty());
        assertFalse(manager.retrieve(scope, "matcha").isEmpty());

        // Supersede via same memory_key adds a new row (old row marked superseded, still in table).
        MemoryDraft d2 = MemoryDraft.personal("User switched to cold brew in the morning");
        d2.memoryKey = "morning_drink";
        d2.tags = "coffee coldbrew";
        d2.sourceTrust = SourceTrust.USER_DIRECT;
        d2.confidence = 0.98;
        SaveResult r2 = manager.save(d2, 2_000L);
        assertEquals(SaveOutcome.SUPERSEDED, r2.outcome);
        assertEquals(2, countFtsRows(mode));

        // Hard delete removes from FTS index immediately via trigger.
        assertEquals(1, manager.forget(r1.item.id));
        assertEquals(1, countFtsRows(mode));
        assertEquals(1, manager.forget(r2.item.id));
        assertEquals(0, countFtsRows(mode));
    }

    @Test
    public void indexedAndLikeFallbackReturnConsistentResultsAndHandlePunctuation() {
        MemoryDraft a = MemoryDraft.project("buddy", "Gradle build uses Java 8 source compatibility");
        a.tags = "gradle java build";
        a.sourceTrust = SourceTrust.USER_DIRECT;
        a.confidence = 0.95;
        manager.save(a, 1_000L);

        MemoryDraft b = MemoryDraft.project("buddy", "Dark theme is preferred for reading docs");
        b.tags = "theme dark ui";
        b.sourceTrust = SourceTrust.USER_DIRECT;
        b.confidence = 0.95;
        manager.save(b, 1_000L);

        MemoryScope scope = MemoryScope.of("buddy", null);
        FtsMode originalMode = manager.database().ftsMode();

        String trickyQuery = "gradle\" AND (java*): -build^ OR 'test' [foo]";
        List<ScoredMemory> ftsHits = manager.retrieve(scope, trickyQuery);
        assertFalse(ftsHits.isEmpty());
        assertEquals(a.content, ftsHits.get(0).item.content);

        // Force LIKE fallback mode and verify parity.
        manager.database().setFtsModeForTest(FtsMode.LIKE);
        try {
            List<ScoredMemory> likeHits = manager.retrieve(scope, trickyQuery);
            assertFalse(likeHits.isEmpty());
            assertEquals(a.content, likeHits.get(0).item.content);
        } finally {
            manager.database().setFtsModeForTest(originalMode);
        }
    }

    @Test
    public void legacyDbWithoutFtsModeUpgradesToIndexedSearchOnReopen() {
        MemoryDraft d = MemoryDraft.personal("User writes concise Kotlin documentation");
        d.tags = "kotlin docs";
        d.sourceTrust = SourceTrust.USER_DIRECT;
        d.confidence = 0.95;
        manager.save(d, 1_000L);

        // Simulate legacy v1 DB created before META_FTS_MODE existed.
        SQLiteDatabase raw = manager.database().getWritableDatabase();
        raw.delete("memory_meta", "key = ?", new String[]{MemoryDatabase.META_FTS_MODE});
        manager.database().setMeta(MemoryDatabase.META_FTS5_ENABLED, "0");
        manager.close();

        manager = new MemoryManager(context, dbName);
        assertNotEquals(FtsMode.LIKE, manager.database().ftsMode());
        List<ScoredMemory> hits = manager.retrieve(MemoryScope.personal(), "kotlin");
        assertFalse(hits.isEmpty());
        assertEquals(d.content, hits.get(0).item.content);
    }

    private int countFtsRows(FtsMode mode) {
        String table = mode == FtsMode.FTS5 ? "memories_fts" : "memories_fts4";
        try (Cursor c = manager.database().getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM " + table, null)) {
            assertTrue(c.moveToFirst());
            return c.getInt(0);
        }
    }
}
