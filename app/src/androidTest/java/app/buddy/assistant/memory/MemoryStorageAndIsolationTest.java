package app.buddy.assistant.memory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.Cursor;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import app.buddy.assistant.memory.MemoryModels.Category;
import app.buddy.assistant.memory.MemoryModels.MemoryDraft;
import app.buddy.assistant.memory.MemoryModels.MemoryItem;
import app.buddy.assistant.memory.MemoryModels.MemoryScope;
import app.buddy.assistant.memory.MemoryModels.SaveOutcome;
import app.buddy.assistant.memory.MemoryModels.SaveResult;
import app.buddy.assistant.memory.MemoryModels.ScoredMemory;
import app.buddy.assistant.memory.MemoryModels.SourceTrust;
import app.buddy.assistant.memory.MemoryModels.Status;

@RunWith(AndroidJUnit4.class)
public class MemoryStorageAndIsolationTest {

    private Context context;
    private String dbName;
    private MemoryManager manager;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        dbName = "test-memory-" + System.nanoTime() + ".db";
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
    public void sqliteSavesPersistsDedupsAndSupersedesCorrectly() {
        MemoryDraft personal = MemoryDraft.personal("User prefers dark mode and compact UI");
        personal.memoryKey = "ui_theme";
        personal.tags = "dark theme appearance";
        personal.summary = "Prefers dark mode";
        personal.sourceTrust = SourceTrust.USER_DIRECT;
        personal.importance = 0.85;
        personal.confidence = 0.95;
        personal.pinned = true;

        SaveResult first = manager.save(personal, 1_000L);
        assertEquals(SaveOutcome.INSERTED, first.outcome);
        assertNotNull(first.item);
        assertEquals(Category.PERSONAL, first.item.category);
        assertEquals(Status.ACTIVE, first.item.status);
        assertTrue(first.item.pinned);
        assertEquals(1, first.item.confirmCount);

        // Exact normalized SHA-256 deduplication reinforces without creating a second row.
        MemoryDraft dup = MemoryDraft.personal("  user prefers   dark mode and compact ui ");
        SaveResult confirmed = manager.save(dup, 2_000L);
        assertEquals(SaveOutcome.CONFIRMED, confirmed.outcome);
        assertEquals(first.item.id, confirmed.item.id);
        assertEquals(2, confirmed.item.confirmCount);

        // Same canonical memory_key atomically supersedes the incumbent.
        MemoryDraft updated = MemoryDraft.personal("User switched to light mode for daytime reading");
        updated.memoryKey = "ui_theme";
        updated.sourceTrust = SourceTrust.USER_DIRECT;
        updated.confidence = 0.98;
        SaveResult superseded = manager.save(updated, 3_000L);
        assertEquals(SaveOutcome.SUPERSEDED, superseded.outcome);
        assertEquals(Long.valueOf(first.item.id), superseded.supersededId);

        MemoryItem oldRow = manager.repository().getById(first.item.id);
        assertEquals(Status.SUPERSEDED, oldRow.status);
        assertEquals(Long.valueOf(superseded.item.id), oldRow.supersededBy);

        // Reopen database to verify restart persistence and WAL checkpointing.
        assertTrue(manager.database().checkpointFull());
        manager.close();
        manager = new MemoryManager(context, dbName);

        List<MemoryItem> active = manager.list(Category.PERSONAL, null, null, Status.ACTIVE, 50);
        assertEquals(1, active.size());
        assertEquals("User switched to light mode for daytime reading", active.get(0).content);

        // Verify FTS5 delete trigger stays in sync on hard delete (when FTS5 is available).
        assertEquals(1, manager.forget(superseded.item.id));
        assertEquals(0, manager.countByStatus(Status.ACTIVE, null));
        if (manager.database().isFts5Enabled()) {
            try (Cursor c = manager.database().getReadableDatabase().rawQuery(
                    "SELECT count(*) FROM memories_fts", null)) {
                assertTrue(c.moveToFirst());
                assertEquals(0, c.getInt(0));
            }
        }
    }

    @Test
    public void fts5RetrievesRightMemoriesAndRespectsStatusAndSyntax() {
        MemoryDraft dark = MemoryDraft.personal("User prefers dark mode in all Android editors");
        dark.tags = "theme appearance night";
        dark.memoryKey = "editor_theme";
        dark.importance = 0.8;
        dark.confidence = 0.9;
        manager.save(dark, 10_000L);

        MemoryDraft gradle = MemoryDraft.project("buddy", "Project builds with Gradle 9 and Java 8 source compatibility");
        gradle.tags = "build toolchain compiler";
        gradle.importance = 0.7;
        gradle.confidence = 0.9;
        manager.save(gradle, 10_000L);

        MemoryDraft pending = MemoryDraft.personal("Unverified tool hint about dark theme");
        pending.sourceTrust = SourceTrust.TOOL_DERIVED;
        pending.confidence = 0.6;
        SaveResult pendingRes = manager.save(pending, 10_000L);
        assertEquals(SaveOutcome.QUARANTINED, pendingRes.outcome);

        // Query using tag/synonym + FTS5 special characters (must not throw SQLiteException).
        MemoryScope scope = MemoryScope.of("buddy", null);
        List<ScoredMemory> themeHits = manager.retrieve(scope, "dark\" OR (theme*): -appearance^");
        assertFalse(themeHits.isEmpty());
        assertEquals("User prefers dark mode in all Android editors", themeHits.get(0).item.content);

        // Pending-review items must never be retrieved.
        for (ScoredMemory hit : themeHits) {
            assertEquals(Status.ACTIVE, hit.item.status);
            assertFalse(hit.item.content.contains("Unverified tool hint"));
        }

        // Build context block and verify framing + content.
        String block = manager.buildContextBlock(scope, "gradle java build");
        assertTrue(block.contains("[Relevant Memory"));
        assertTrue(block.contains("Gradle 9"));
    }

    @Test
    public void retrievalDoesNotLeakBetweenProjectsOrAgents() {
        MemoryDraft personal = MemoryDraft.personal("User lives in Istanbul and speaks English");
        personal.sourceTrust = SourceTrust.USER_DIRECT;
        personal.confidence = 0.95;
        personal.pinned = true;
        manager.save(personal, 10_000L);

        MemoryDraft flappy = MemoryDraft.project("flappy", "Flappy game uses 60fps canvas physics loop");
        flappy.tags = "physics canvas game";
        flappy.sourceTrust = SourceTrust.USER_DIRECT;
        flappy.confidence = 0.95;
        manager.save(flappy, 10_000L);

        MemoryDraft maze = MemoryDraft.project("maze", "Maze solver uses A-star pathfinding on grid");
        maze.tags = "pathfinding grid game";
        maze.sourceTrust = SourceTrust.USER_DIRECT;
        maze.confidence = 0.95;
        manager.save(maze, 10_000L);

        MemoryDraft codex = MemoryDraft.agent("codex", "flappy", "Codex should run unit tests after edits");
        codex.tags = "workflow tests";
        codex.sourceTrust = SourceTrust.USER_DIRECT;
        codex.confidence = 0.95;
        manager.save(codex, 10_000L);

        MemoryDraft claude = MemoryDraft.agent("claude", "flappy", "Claude should summarize architecture diffs first");
        claude.tags = "workflow diffs";
        claude.sourceTrust = SourceTrust.USER_DIRECT;
        claude.confidence = 0.95;
        manager.save(claude, 10_000L);

        MemoryDraft teamM1 = MemoryDraft.agent("team:A:m1", "flappy", "Member m1 owns audio mixer tuning");
        teamM1.sourceTrust = SourceTrust.USER_DIRECT;
        teamM1.confidence = 0.95;
        manager.save(teamM1, 10_000L);

        MemoryDraft teamM2 = MemoryDraft.agent("team:A:m2", "flappy", "Member m2 owns sprite sheet packing");
        teamM2.sourceTrust = SourceTrust.USER_DIRECT;
        teamM2.confidence = 0.95;
        manager.save(teamM2, 10_000L);

        // Project isolation: "flappy" + "codex" must never see "maze", "claude", or team members.
        String flappyCodex = manager.buildContextBlock(
                MemoryScope.of("flappy", "codex"), "game workflow tests physics pathfinding sprite audio");
        assertTrue(flappyCodex.contains("Istanbul"));
        assertTrue(flappyCodex.contains("Flappy game"));
        assertTrue(flappyCodex.contains("Codex should run unit tests"));
        assertFalse(flappyCodex.contains("Maze solver"));
        assertFalse(flappyCodex.contains("Claude should summarize"));
        assertFalse(flappyCodex.contains("Member m1"));
        assertFalse(flappyCodex.contains("Member m2"));

        // Team member isolation: m1 never sees m2 or codex/claude.
        List<ScoredMemory> m1Hits = manager.retrieve(
                MemoryScope.of("flappy", "team:A:m1"), "owns sprite audio workflow");
        assertTrue(containsContent(m1Hits, "Member m1 owns audio mixer tuning"));
        assertFalse(containsContent(m1Hits, "Member m2 owns sprite sheet packing"));
        assertFalse(containsContent(m1Hits, "Codex should run unit tests"));
        assertFalse(containsContent(m1Hits, "Claude should summarize"));

        // Personal-only scope never sees any project or agent memory.
        List<ScoredMemory> personalOnly = manager.retrieve(
                MemoryScope.personal(), "physics pathfinding workflow sprite");
        assertFalse(containsContent(personalOnly, "Flappy game"));
        assertFalse(containsContent(personalOnly, "Maze solver"));
        assertFalse(containsContent(personalOnly, "Codex should run"));

        // Incognito scope returns nothing.
        MemoryScope incognito = new MemoryScope(null, null, true);
        assertTrue(manager.retrieve(incognito, "Istanbul").isEmpty());
        assertEquals("", manager.buildContextBlock(incognito, "Istanbul"));
    }

    private static boolean containsContent(List<ScoredMemory> list, String snippet) {
        for (ScoredMemory sm : list) {
            if (sm.item != null && sm.item.content != null && sm.item.content.contains(snippet)) {
                return true;
            }
        }
        return false;
    }
}
