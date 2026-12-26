package app.buddy.assistant.memory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import app.buddy.assistant.memory.MemoryModels.Category;
import app.buddy.assistant.memory.MemoryModels.MemoryDraft;
import app.buddy.assistant.memory.MemoryModels.MemoryItem;
import app.buddy.assistant.memory.MemoryModels.SourceTrust;

/**
 * Human-readable JSON and Markdown export/import serializer for Buddy's persistent memory store.
 */
public final class MemoryPort {

    public static final String JSON_FORMAT = "buddy-memory-v1";

    private MemoryPort() {
    }

    public static String exportJson(List<MemoryItem> items, long exportedAtMs) throws JSONException {
        JSONObject root = new JSONObject();
        root.put("format", JSON_FORMAT);
        root.put("exported_at", formatIsoUtc(exportedAtMs));
        root.put("exported_at_ms", exportedAtMs);
        JSONArray arr = new JSONArray();
        if (items != null) {
            for (MemoryItem m : items) {
                if (m == null) continue;
                JSONObject o = new JSONObject();
                o.put("uuid", m.uuid);
                o.put("category", m.category.dbValue());
                if (m.projectId != null) o.put("project_id", m.projectId);
                if (m.agentId != null) o.put("agent_id", m.agentId);
                if (m.memoryKey != null) o.put("memory_key", m.memoryKey);
                if (m.tags != null) o.put("tags", m.tags);
                o.put("content", m.content);
                if (m.summary != null) o.put("summary", m.summary);
                o.put("source_trust", m.sourceTrust.dbValue());
                o.put("status", m.status.dbValue());
                o.put("importance", m.importance);
                o.put("confidence", m.confidence);
                o.put("pinned", m.pinned);
                o.put("confirm_count", m.confirmCount);
                o.put("created_at", m.createdAt);
                o.put("updated_at", m.updatedAt);
                if (m.expiresAt != null) o.put("expires_at", m.expiresAt);
                arr.put(o);
            }
        }
        root.put("count", arr.length());
        root.put("memories", arr);
        return root.toString(2);
    }

    public static String exportMarkdown(List<MemoryItem> items, long exportedAtMs) {
        List<MemoryItem> personal = new ArrayList<>();
        List<MemoryItem> project = new ArrayList<>();
        List<MemoryItem> agent = new ArrayList<>();
        if (items != null) {
            for (MemoryItem m : items) {
                if (m == null) continue;
                if (m.category == Category.PROJECT) project.add(m);
                else if (m.category == Category.AGENT) agent.add(m);
                else personal.add(m);
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("# Buddy Memories\n\n");
        sb.append("Exported: ").append(formatIsoUtc(exportedAtMs)).append('\n');
        sb.append("Total: ").append(personal.size() + project.size() + agent.size()).append("\n\n");

        appendSection(sb, "Personal", personal);
        appendSection(sb, "Project", project);
        appendSection(sb, "Agent", agent);
        return sb.toString();
    }

    private static void appendSection(StringBuilder sb, String title, List<MemoryItem> list) {
        if (list.isEmpty()) return;
        sb.append("## ").append(title).append("\n\n");
        for (MemoryItem m : list) {
            sb.append("- ");
            if (m.pinned) sb.append("[pinned] ");
            sb.append(escapeSingleLine(m.content)).append('\n');

            List<String> scopeParts = new ArrayList<>();
            if (m.projectId != null && !m.projectId.isEmpty()) scopeParts.add("project=" + m.projectId);
            if (m.agentId != null && !m.agentId.isEmpty()) scopeParts.add("agent=" + m.agentId);
            if (m.memoryKey != null && !m.memoryKey.isEmpty()) scopeParts.add("key=" + m.memoryKey);
            if (m.tags != null && !m.tags.isEmpty()) scopeParts.add("tags=" + m.tags);
            if (!scopeParts.isEmpty()) {
                sb.append("  - scope: ").append(joinPipe(scopeParts)).append('\n');
            }
            if (m.summary != null && !m.summary.isEmpty()) {
                sb.append("  - summary: ").append(escapeSingleLine(m.summary)).append('\n');
            }
            sb.append(String.format(Locale.US,
                    "  - meta: status=%s | trust=%s | importance=%.2f | confidence=%.2f\n",
                    m.status.dbValue(), m.sourceTrust.dbValue(), m.importance, m.confidence));
        }
        sb.append('\n');
    }

    public static List<MemoryDraft> parseImport(String raw) throws JSONException {
        if (raw == null) return new ArrayList<>();
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return new ArrayList<>();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return parseJson(trimmed);
        }
        return parseMarkdown(trimmed);
    }

    private static List<MemoryDraft> parseJson(String trimmed) throws JSONException {
        JSONArray arr;
        if (trimmed.startsWith("[")) {
            arr = new JSONArray(trimmed);
        } else {
            JSONObject root = new JSONObject(trimmed);
            if (root.has("memories")) {
                arr = root.getJSONArray("memories");
            } else if (root.has("content")) {
                arr = new JSONArray();
                arr.put(root);
            } else {
                return new ArrayList<>();
            }
        }
        List<MemoryDraft> out = new ArrayList<>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String content = o.optString("content", "").trim();
            if (content.isEmpty()) continue;

            MemoryDraft d = new MemoryDraft();
            d.category = Category.fromDb(o.optString("category", "personal"));
            d.projectId = optNullable(o, "project_id");
            d.agentId = optNullable(o, "agent_id");
            d.memoryKey = optNullable(o, "memory_key");
            d.tags = optNullable(o, "tags");
            d.content = content;
            d.summary = optNullable(o, "summary");
            d.sourceTrust = SourceTrust.MANUAL;
            d.importance = MemoryModels.clamp01(o.optDouble("importance", 0.7));
            d.confidence = MemoryModels.clamp01(o.optDouble("confidence", 1.0));
            d.pinned = o.optBoolean("pinned", false);
            if (o.has("expires_at") && !o.isNull("expires_at")) {
                long exp = o.optLong("expires_at", 0L);
                if (exp > 0L) d.expiresAt = exp;
            }
            out.add(d);
        }
        return out;
    }

    private static List<MemoryDraft> parseMarkdown(String raw) {
        List<MemoryDraft> out = new ArrayList<>();
        Category currentCategory = Category.PERSONAL;
        MemoryDraft current = null;
        String[] lines = raw.split("\\r?\\n");
        for (String line : lines) {
            String t = line.trim();
            if (t.startsWith("## ")) {
                String heading = t.substring(3).trim().toLowerCase(Locale.ROOT);
                if (heading.startsWith("project")) currentCategory = Category.PROJECT;
                else if (heading.startsWith("agent")) currentCategory = Category.AGENT;
                else currentCategory = Category.PERSONAL;
                current = null;
                continue;
            }
            if (line.startsWith("- ")) {
                String body = line.substring(2).trim();
                boolean pinned = false;
                if (body.startsWith("**[pinned]**")) {
                    pinned = true;
                    body = body.substring("**[pinned]**".length()).trim();
                } else if (body.startsWith("[pinned]")) {
                    pinned = true;
                    body = body.substring("[pinned]".length()).trim();
                }
                if (body.isEmpty()) {
                    current = null;
                    continue;
                }
                current = new MemoryDraft();
                current.category = currentCategory;
                current.content = body;
                current.pinned = pinned;
                current.sourceTrust = SourceTrust.MANUAL;
                current.importance = 0.7;
                current.confidence = 1.0;
                out.add(current);
                continue;
            }
            if (current != null && (line.startsWith("  - ") || line.startsWith("\t- "))) {
                String sub = t.substring(2).trim();
                if (sub.startsWith("scope:")) {
                    String[] parts = sub.substring("scope:".length()).split("\\|");
                    for (String p : parts) {
                        int eq = p.indexOf('=');
                        if (eq <= 0) continue;
                        String k = p.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                        String v = p.substring(eq + 1).trim();
                        if (v.isEmpty()) continue;
                        if ("project".equals(k)) current.projectId = v;
                        else if ("agent".equals(k)) current.agentId = v;
                        else if ("key".equals(k)) current.memoryKey = v;
                        else if ("tags".equals(k)) current.tags = v;
                    }
                } else if (sub.startsWith("summary:")) {
                    String s = sub.substring("summary:".length()).trim();
                    if (!s.isEmpty()) current.summary = s;
                } else if (sub.startsWith("meta:")) {
                    String[] parts = sub.substring("meta:".length()).split("\\|");
                    for (String p : parts) {
                        int eq = p.indexOf('=');
                        if (eq <= 0) continue;
                        String k = p.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                        String v = p.substring(eq + 1).trim();
                        try {
                            if ("importance".equals(k)) current.importance = MemoryModels.clamp01(Double.parseDouble(v));
                            else if ("confidence".equals(k)) current.confidence = MemoryModels.clamp01(Double.parseDouble(v));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }
        }
        return out;
    }

    private static String optNullable(JSONObject o, String key) {
        if (!o.has(key) || o.isNull(key)) return null;
        String v = o.optString(key, "").trim();
        return v.isEmpty() ? null : v;
    }

    private static String escapeSingleLine(String s) {
        if (s == null) return "";
        return s.replace('\r', ' ').replace('\n', ' ').trim();
    }

    private static String joinPipe(List<String> parts) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) b.append(" | ");
            b.append(parts.get(i));
        }
        return b.toString();
    }

    private static String formatIsoUtc(long epochMs) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date(epochMs));
    }
}
