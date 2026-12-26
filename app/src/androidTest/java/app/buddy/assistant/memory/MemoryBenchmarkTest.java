package app.buddy.assistant.memory;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import app.buddy.assistant.memory.MemoryDatabase.FtsMode;
import app.buddy.assistant.memory.MemoryModels.Category;
import app.buddy.assistant.memory.MemoryModels.MemoryItem;
import app.buddy.assistant.memory.MemoryModels.MemoryScope;
import app.buddy.assistant.memory.MemoryModels.ScoredMemory;
import app.buddy.assistant.memory.MemoryModels.SourceTrust;
import app.buddy.assistant.memory.MemoryModels.Status;

@RunWith(AndroidJUnit4.class)
public class MemoryBenchmarkTest {

    private static final String TAG = "MemoryBenchmark";
    private static final int SEED_COUNT = 1_000;
    private static final int QUERY_RUNS = 40;

    private Context context;
    private String dbName;
    private MemoryManager manager;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        dbName = "test-bench-" + System.nanoTime() + ".db";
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
    public void benchmarkThousandScopedMemoriesFtsVsLike() {
        String[] topics = {"gradle", "kotlin", "sqlite", "compose", "network", "espresso", "theme", "audio"};
        long tSeedStart = System.nanoTime();
        SQLiteDatabase raw = manager.database().getWritableDatabase();
        raw.beginTransaction();
        try {
            long now = System.currentTimeMillis();
            for (int i = 0; i < SEED_COUNT; i++) {
                String topic = topics[i % topics.length];
                MemoryItem item = new MemoryItem();
                item.uuid = UUID.randomUUID().toString();
                item.category = i % 3 == 0 ? Category.PERSONAL : Category.PROJECT;
                item.projectId = item.category == Category.PROJECT ? ("proj_" + (i % 5)) : null;
                item.agentId = null;
                item.tags = topic + " benchmark note" + (i % 20);
                item.content = "Fact #" + i + " about " + topic + " configuration and runtime tuning on Android";
                item.contentHash = MemoryModels.sha256Hex(MemoryModels.normalizeContent(item.content));
                item.sourceTrust = SourceTrust.USER_DIRECT;
                item.status = Status.ACTIVE;
                item.importance = 0.5 + (i % 5) * 0.1;
                item.confidence = 0.9;
                item.confirmCount = 1;
                item.createdAt = now;
                item.updatedAt = now;
                item.lastConfirmedAt = now;
                manager.repository().insert(item);
            }
            raw.setTransactionSuccessful();
        } finally {
            raw.endTransaction();
        }
        double seedMs = (System.nanoTime() - tSeedStart) / 1_000_000.0;

        // Measure cold reopen.
        manager.close();
        long tOpenStart = System.nanoTime();
        manager = new MemoryManager(context, dbName);
        manager.database().getReadableDatabase();
        double openMs = (System.nanoTime() - tOpenStart) / 1_000_000.0;

        MemoryScope scope = MemoryScope.of("proj_1", null);
        FtsMode actualMode = manager.database().ftsMode();

        double[] ftsLat = new double[QUERY_RUNS];
        for (int i = 0; i < QUERY_RUNS; i++) {
            String q = topics[i % topics.length] + " configuration";
            long t0 = System.nanoTime();
            List<ScoredMemory> hits = manager.retrieve(scope, q);
            ftsLat[i] = (System.nanoTime() - t0) / 1_000_000.0;
            assertFalse(hits.isEmpty());
        }

        double[] likeLat = new double[QUERY_RUNS];
        manager.database().setFtsModeForTest(FtsMode.LIKE);
        try {
            for (int i = 0; i < QUERY_RUNS; i++) {
                String q = topics[i % topics.length] + " configuration";
                long t0 = System.nanoTime();
                List<ScoredMemory> hits = manager.retrieve(scope, q);
                likeLat[i] = (System.nanoTime() - t0) / 1_000_000.0;
                assertFalse(hits.isEmpty());
            }
        } finally {
            manager.database().setFtsModeForTest(actualMode);
        }

        Arrays.sort(ftsLat);
        Arrays.sort(likeLat);
        File dbFile = context.getDatabasePath(dbName);
        long sizeBytes = dbFile.length();

        Log.i(TAG, String.format(
                "rows=%d mode=%s seedMs=%.1f openMs=%.1f dbBytes=%d %s_p50=%.2fms %s_p95=%.2fms LIKE_p50=%.2fms LIKE_p95=%.2fms",
                SEED_COUNT, actualMode.dbValue(), seedMs, openMs, sizeBytes,
                actualMode.displayLabel(), percentile(ftsLat, 50),
                actualMode.displayLabel(), percentile(ftsLat, 95),
                percentile(likeLat, 50), percentile(likeLat, 95)));

        assertTrue("DB file should exist and be non-empty", sizeBytes > 0);
    }

    private static double percentile(double[] sorted, int pct) {
        if (sorted.length == 0) return 0.0;
        int idx = Math.min(sorted.length - 1, (int) Math.ceil((pct / 100.0) * sorted.length) - 1);
        return sorted[Math.max(0, idx)];
    }
}
