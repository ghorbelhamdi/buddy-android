package app.buddy.assistant;

import java.io.File;

/**
 * Progress of a backup made for the manual storage review. A phase knows its total only when it copies a file whose
 * size is known; otherwise its growing file (or bytes so far) is shown without a percentage.
 */
final class BackupProgress {
    static final class Phase {
        final int label;
        final File growing;
        final long total;
        volatile long bytes;

        Phase(int label, File growing, long total) {
            this.label = label;
            this.growing = growing;
            this.total = total;
        }

        long bytes() {
            return growing == null ? bytes : growing.length();
        }
    }

    private volatile Phase phase;
    private volatile boolean finished, success;

    void phase(int label, File growing, long total) {
        phase = new Phase(label, growing, total);
    }

    void add(int n) {
        Phase p = phase;
        if (p != null) p.bytes += n;
    }

    void finish(boolean ok) {
        success = ok;
        finished = true;
    }

    Phase phase() {
        return phase;
    }

    boolean finished() {
        return finished;
    }

    boolean success() {
        return success;
    }
}
