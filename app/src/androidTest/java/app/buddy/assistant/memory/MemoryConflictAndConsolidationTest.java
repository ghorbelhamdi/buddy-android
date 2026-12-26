package app.buddy.assistant.memory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Collections;
import java.util.List;

import app.buddy.assistant.memory.MemoryExtractor.Action;
import app.buddy.assistant.memory.MemoryExtractor.Candidate;
import app.buddy.assistant.memory.MemoryExtractor.ExtractionRequest;
import app.buddy.assistant.memory.MemoryExtractor.Turn;
import app.buddy.assistant.memory.MemoryModels.Category;
import app.buddy.assistant.memory.MemoryModels.MemoryDraft;
import app.buddy.assistant.memory.MemoryModels.MemoryItem;
import app.buddy.assistant.memory.MemoryModels.MemoryScope;
import app.buddy.assistant.memory.MemoryModels.SaveOutcome;
import app.buddy.assistant.memory.MemoryModels.SaveResult;
import app.buddy.assistant.memory.MemoryModels.SourceTrust;
import app.buddy.assistant.memory.MemoryModels.Status;

@RunWith(AndroidJUnit4.class)
public class MemoryConflictAndConsolidationTest {

    private Context context;
    private String dbName;
    private MemoryManager manager;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        dbName = "test-conflict-" + System.nanoTime() + ".db";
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
    public void synonymMemoryKeysNormalizeAndSupersedeCleanly() {
        assertEquals("location", MemoryExtractor.normalizeCanonicalKey("city"));
        assertEquals("location", MemoryExtractor.normalizeCanonicalKey("home_city"));
        assertEquals("preferred_language", MemoryExtractor.normalizeCanonicalKey("lang"));
        assertEquals("timezone", MemoryExtractor.normalizeCanonicalKey("tz"));
        assertEquals("build_tool", MemoryExtractor.normalizeCanonicalKey("build"));

        MemoryDraft first = MemoryDraft.personal("User lives in Istanbul");
        first.memoryKey = "city";
        first.sourceTrust = SourceTrust.USER_DIRECT;
        first.confidence = 0.90;
        SaveResult r1 = manager.save(first, 1_000L);
        assertEquals(SaveOutcome.INSERTED, r1.outcome);
        assertEquals("location", r1.item.memoryKey);

        MemoryDraft second = MemoryDraft.personal("User lives in Berlin");
        second.memoryKey = "home_city";
        second.sourceTrust = SourceTrust.USER_DIRECT;
        second.confidence = 0.92;
        SaveResult r2 = manager.save(second, 2_000L);
        assertEquals(SaveOutcome.SUPERSEDED, r2.outcome);
        assertEquals(Long.valueOf(r1.item.id), r2.supersededId);

        List<MemoryItem> active = manager.list(Category.PERSONAL, null, null, Status.ACTIVE, 10);
        assertEquals(1, active.size());
        assertTrue(active.get(0).content.contains("Berlin"));
    }

    @Test
    public void movedFromXToYWithoutMemoryKeySupersedesActiveLocation() {
        MemoryDraft first = MemoryDraft.personal("User lives in Istanbul");
        first.sourceTrust = SourceTrust.USER_DIRECT;
        first.confidence = 0.90;
        SaveResult r1 = manager.save(first, 1_000L);
        assertEquals(SaveOutcome.INSERTED, r1.outcome);

        MemoryDraft second = MemoryDraft.personal("User moved from Istanbul to Berlin");
        second.sourceTrust = SourceTrust.USER_DIRECT;
        second.confidence = 0.95;
        SaveResult r2 = manager.save(second, 2_000L);
        assertEquals(SaveOutcome.SUPERSEDED, r2.outcome);
        assertEquals(Long.valueOf(r1.item.id), r2.supersededId);

        List<MemoryItem> active = manager.list(Category.PERSONAL, null, null, Status.ACTIVE, 10);
        assertEquals(1, active.size());
        assertEquals("User moved from Istanbul to Berlin", active.get(0).content);
    }

    @Test
    public void lowConfidenceChangeCueConflictRoutesToPendingReview() {
        MemoryDraft first = MemoryDraft.project("buddy", "Project uses custom HTTP client for API requests");
        first.sourceTrust = SourceTrust.CONVERSATION_INFERRED;
        first.confidence = 0.80;
        SaveResult r1 = manager.save(first, 1_000L);
        assertEquals(SaveOutcome.INSERTED, r1.outcome);

        MemoryDraft second = MemoryDraft.project("buddy", "Project switched to new HTTP client for API requests");
        second.sourceTrust = SourceTrust.CONVERSATION_INFERRED;
        second.confidence = 0.78;
        SaveResult r2 = manager.save(second, 2_000L);
        assertEquals(SaveOutcome.QUARANTINED, r2.outcome);
        assertNotNull(r2.item.summary);
        assertTrue(r2.item.summary.contains("[Conflict"));
        assertEquals(1, manager.countByStatus(Status.ACTIVE, Category.PROJECT));
        assertEquals(1, manager.countByStatus(Status.PENDING_REVIEW, Category.PROJECT));
    }

    @Test
    public void consolidationMergesNearDuplicateActiveMemories() {
        MemoryDraft a = MemoryDraft.personal("User strongly prefers concise short answers in chat");
        a.tags = "concise";
        a.sourceTrust = SourceTrust.USER_DIRECT;
        a.confidence = 0.9;
        a.pinned = true;
        SaveResult ra = manager.save(a, 1_000L);
        assertEquals(SaveOutcome.INSERTED, ra.outcome);

        // Insert a near-duplicate directly through repository (7/8 shared tokens = 0.875 >= 0.85).
        MemoryItem dup = ra.item.copy();
        dup.id = 0;
        dup.uuid = "dup-uuid-" + System.nanoTime();
        dup.content = "User strongly prefers concise short answers in chat always";
        dup.contentHash = MemoryModels.sha256Hex(MemoryModels.normalizeContent(dup.content));
        dup.tags = "short";
        dup.pinned = false;
        dup.lastConfirmedAt = 2_000L;
        manager.repository().insert(dup);

        assertEquals(2, manager.countByStatus(Status.ACTIVE, Category.PERSONAL));
        int merged = manager.consolidateDuplicates(3_000L);
        assertEquals(1, merged);
        assertEquals(1, manager.countByStatus(Status.ACTIVE, Category.PERSONAL));

        MemoryItem survivor = manager.getById(ra.item.id);
        assertEquals(Status.ACTIVE, survivor.status);
        assertTrue(survivor.pinned);
        assertTrue(survivor.tags.contains("concise"));
        assertTrue(survivor.tags.contains("short"));
    }

    @Test
    public void extractorSalvagesTrailingCommasAndBareArrayAndSingleObject() {
        ExtractionRequest req = new ExtractionRequest(
                "ses-salvage",
                MemoryScope.personal(),
                false,
                Collections.singletonList(new Turn(0, true, false, false, "I prefer concise answers.")),
                0,
                1,
                "h1",
                false,
                0,
                90,
                180
        );

        String trailingComma = "{\"memories\":[{\"category\":\"personal\",\"memory_key\":\"style\","
                + "\"content\":\"User prefers concise answers\",},],}";
        List<Candidate> c1 = MemoryExtractor.parseAndValidate(trailingComma, req, 1_000L);
        assertEquals(1, c1.size());
        assertEquals(Action.ADD, c1.get(0).action);
        assertEquals("response_style", c1.get(0).draft.memoryKey);

        String bareArray = "[{\"category\":\"personal\",\"content\":\"User prefers concise answers\"}]";
        List<Candidate> c2 = MemoryExtractor.parseAndValidate(bareArray, req, 1_000L);
        assertEquals(1, c2.size());
        assertEquals(Action.ADD, c2.get(0).action);

        String singleObj = "{\"action\":\"ADD\",\"category\":\"personal\",\"content\":\"User prefers concise answers\"}";
        List<Candidate> c3 = MemoryExtractor.parseAndValidate(singleObj, req, 1_000L);
        assertEquals(1, c3.size());
        assertEquals(Action.ADD, c3.get(0).action);
    }
}
