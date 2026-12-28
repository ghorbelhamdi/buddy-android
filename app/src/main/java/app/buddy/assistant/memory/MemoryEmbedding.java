package app.buddy.assistant.memory;

import java.util.Locale;

/**
 * Lightweight, 100% offline, pure-Java text vectorizer and cosine similarity calculator
 * providing local embedding capabilities for semantic memory retrieval.
 */
public final class MemoryEmbedding {
    private static final int DIMENSION = 64;

    private MemoryEmbedding() {}

    /** Generates a normalized 64-dimensional float embedding vector from text using deterministic character n-grams and hashing. */
    public static float[] embed(String text) {
        float[] vec = new float[DIMENSION];
        if (text == null || text.isEmpty()) return vec;
        String clean = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", " ");
        String[] words = clean.split("\\s+");
        for (String w : words) {
            if (w.isEmpty()) continue;
            int h = w.hashCode();
            int idx = Math.abs(h) % DIMENSION;
            vec[idx] += 1.0f;
            for (int i = 0; i < w.length() - 1; i++) {
                int ngHash = (w.charAt(i) * 31 + w.charAt(i + 1));
                int ngIdx = Math.abs(ngHash) % DIMENSION;
                vec[ngIdx] += 0.5f;
            }
        }
        float norm = 0f;
        for (float v : vec) norm += v * v;
        if (norm > 0f) {
            norm = (float) Math.sqrt(norm);
            for (int i = 0; i < DIMENSION; i++) vec[i] /= norm;
        }
        return vec;
    }

    public static String serialize(float[] vec) {
        if (vec == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < vec.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(vec[i]);
        }
        return sb.toString();
    }

    public static float[] deserialize(String s) {
        if (s == null || s.isEmpty()) return new float[DIMENSION];
        String[] parts = s.split(",");
        float[] vec = new float[Math.min(DIMENSION, parts.length)];
        for (int i = 0; i < vec.length; i++) {
            try {
                vec[i] = Float.parseFloat(parts[i]);
            } catch (Exception ignored) {}
        }
        return vec;
    }

    public static double cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) return 0.0;
        double dot = 0.0, normA = 0.0, normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        if (normA <= 0.0 || normB <= 0.0) return 0.0;
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }
}
