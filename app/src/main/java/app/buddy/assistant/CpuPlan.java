package app.buddy.assistant;

import java.util.Arrays;
import java.util.List;

/**
 * Which cores a llama.cpp model on this phone's CPU works on, and with how many threads. By itself llama.cpp starts a thread
 * on every core, and all of them wait for the slowest at each step: on a Pixel 10 (Tensor G5: one Cortex-X4, five A725, two
 * small A520) the two small cores held the other six up. Measured there with Qwen3.5 2B (Q4_0, llama.cpp b12800), in tokens a
 * second, read and written: 156 and 16.6 on all eight (its own choice), 180 and 20.1 with five threads on the six fast cores.
 *
 * Never a thread for every one of those: Android takes the fastest core away from an app that isn't on the screen, and with
 * more threads than cores each step waits for one that has no core. Six threads on five cores: 40 read, 0.4 written.
 *
 * Plain rules, without Android: tools/cpuplan-test.sh runs them.
 */
final class CpuPlan {
    /** A core with less than this part of the fastest one's capacity is left out (a small core has about a fifth of it). */
    private static final double FAST = 0.4;

    final int threads;
    /** The cores as llama.cpp takes them: bit n is core n. */
    final long mask;

    private CpuPlan(int threads, long mask) {
        this.threads = threads;
        this.mask = mask;
    }

    /**
     * capacity: each core's, by its number, as the kernel rates them (cpu_capacity); 0 for one that couldn't be read. Null
     * where llama.cpp's own choice stays: cores that are all fast, a core that isn't known, or fewer than three fast ones.
     */
    static CpuPlan of(long[] capacity) {
        if (capacity.length > 62) return null;
        long most = 0;
        for (long c : capacity) {
            if (c <= 0) return null;
            most = Math.max(most, c);
        }
        int n = 0;
        long mask = 0;
        for (int i = 0; i < capacity.length; i++) {
            if (capacity[i] < most * FAST) continue;
            n++;
            mask |= 1L << i;
        }
        return n < 3 || n == capacity.length ? null : new CpuPlan(n - 1, mask);
    }

    /** What llama-server is started with for it. */
    List<String> args() {
        // (not strict: a thread tied to the one core Android takes away couldn't run on any other)
        return Arrays.asList("-t", String.valueOf(threads), "-C", "0x" + Long.toHexString(mask), "--cpu-strict", "0");
    }
}
