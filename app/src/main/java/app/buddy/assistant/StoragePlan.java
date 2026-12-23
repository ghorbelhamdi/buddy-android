package app.buddy.assistant;

/**
 * Buddy's size over the last day, for the notices of Maintenance: a reading is kept as "time,bytes;" and compared with
 * the smallest of the day. Plain Java, tested by tools/maintenance-test.sh.
 */
final class StoragePlan {
    static final long DAY = 86400000L, GB = 1000000000L;

    static final class Reading {
        String series;
        long change, elapsed;
        boolean gap, growth;
    }

    static Reading read(String series, long now, long bytes) {
        Reading r = new Reading();
        long baseline = bytes, at = now, last = 0, prior = 0;
        StringBuilder keep = new StringBuilder();
        for (String row : series.split(";")) {
            int split = row.indexOf(',');
            if (split < 1) continue;
            try {
                long t = Long.parseLong(row.substring(0, split));
                long n = Long.parseLong(row.substring(split + 1));
                if (t <= last || n < 0) continue;
                if (t > now) return read("", now, bytes);
                last = t;
                prior = n;
                if (now - t > DAY) continue;
                if (n < baseline) {
                    baseline = n;
                    at = t;
                }
                if (now - t >= 60000) keep.append(row).append(';');
            } catch (NumberFormatException ignored) {
            }
        }
        r.series = keep.append(now).append(',').append(bytes).toString();
        r.gap = last > 0 && now - last > DAY;
        r.growth = !r.gap && bytes - baseline > GB && at < now;
        if (last > 0) {
            r.change = bytes - (r.growth ? baseline : prior);
            r.elapsed = now - (r.growth ? at : last);
        }
        return r;
    }
}
