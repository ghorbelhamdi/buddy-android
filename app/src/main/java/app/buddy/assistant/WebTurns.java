package app.buddy.assistant;

import android.content.Context;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** The chat's rows for the page. A detail file is read only when that step opens. */
final class WebTurns {
    private WebTurns() {
    }

    static void rows(Context c, Sessions.Session s, int first, JSONArray rows) throws Exception {
        List<Sessions.Msg> all = s.messages;
        int start = first, limit = first + rows.length(), repeatedUntil = first;
        for (int i = first; i < limit; ) {
            Sessions.Msg m = all.get(i);
            if (m.kind == Kind.USER || m.turn) {
                if (start < i) turn(c, s, rows, first, start, i);
                start = m.kind == Kind.USER ? i + 1 : i;
            }
            if (m.kind != Kind.STEP) {
                i++;
                continue;
            }
            JSONObject row = rows.getJSONObject(i - first);
            if (m.thought != null) {
                row.put("k", "thought").put("title", ThoughtRow.label(c, m)).put("t", m.thought).put("thinking", m.thinking)
                        .put("open", Prefs.thinkingOpen(c));
                i++;
                continue;
            }
            Work w = m.work;
            boolean failed = m.notDone || w != null && w.failed;
            String sub = w == null ? "" : w.sub;
            if (w != null && w.running) sub = w.draft && w.added > 0
                    ? c.getResources().getQuantityString(R.plurals.work_lines, w.added, w.added) : c.getString(R.string.work_now);
            else if (failed && sub.isEmpty()) sub = c.getString(R.string.work_failed);
            row.put("title", WorkUi.bare(w == null ? m.text.trim() : w.title())).put("sub", sub)
                    .put("kind", w == null ? Work.OTHER : w.kind).put("failed", failed)
                    .put("time", w == null || w.running ? "" : WorkUi.time(c, w.ms))
                    .put("live", WorkUi.live(s, m)).put("version", w == null ? 0 : w.version)
                    .put("picture", w != null && w.kind == Work.PHONE && Prefs.webScreens(c) && available(s.id, w));
            if (i < repeatedUntil) { i++; continue; }
            int end = i + 1;
            while (end < limit && !all.get(end).turn && WorkUi.same(m, all.get(end))) end++;
            repeatedUntil = end;
            if (end > i + 1)
                row.put("repeat", WorkUi.repeat(c, m, end - i)).put("count", end - i);
            i++;
        }
        if (start < limit) turn(c, s, rows, first, start, limit);
        for (int i = 0; i < rows.length(); i++) {
            int startOfRound = i;
            while (i < rows.length()) {
                JSONObject r = rows.getJSONObject(i);
                if (!"buddy".equals(r.optString("k")) || !r.has("c") || r.has("dr") || r.has("f") || r.has("lx")) break;
                i++;
            }
            int n = i - startOfRound;
            if (n > 1) rows.getJSONObject(startOfRound).put("round", c.getResources().getQuantityString(R.plurals.team_round, n, n));
        }
    }

    private static void turn(Context c, Sessions.Session s, JSONArray rows, int first, int start, int end) throws Exception {
        List<Sessions.Msg> steps = new ArrayList<>();
        int acted = -1, last = -1, top = -1;
        boolean live = false, ended = false;
        for (int i = start; i < end; i++) {
            Sessions.Msg m = s.messages.get(i);
            if (m.kind == Kind.STEP) {
                if (top >= 0 && (ended && (m.work != null || m.thought != null) || !live && s.running && m.madeAt >= s.runFrom)) {
                    turn(c, s, rows, first, start, i);
                    turn(c, s, rows, first, i, end);
                    return;
                }
                steps.add(m);
                if (m.thought == null) acted = i;
                ended = m.ranMs > 0;
            } else if (m.kind == Kind.BUDDY && m.fromName.isEmpty()) last = i;
            else continue;
            if (top < 0) {
                top = i;
                live = s.running && m.madeAt >= s.runFrom;
            }
        }
        if (live || acted < 0) return;
        WorkUi.Summary done = new WorkUi.Summary(c, steps);
        rows.getJSONObject(top - first).put("done", new JSONObject().put("title", done.head).put("many", done.many)
                .put("known", done.known).put("bad", done.bad).put("stopped", done.stopped).put("kinds", new JSONArray(done.kinds)));
        for (int i = top; i < end; i++) {
            Sessions.Msg m = s.messages.get(i);
            if (m.kind == Kind.STEP || m.kind == Kind.BUDDY && m.fromName.isEmpty()
                    && i < acted && i != last && Turns.folds(m)) rows.getJSONObject(i - first).put("fold", top);
        }
    }

    static JSONObject activity(Context c, Sessions.Session s) throws Exception {
        JSONObject o = new JSONObject();
        ChatHub hub = ChatHub.get(c);
        Sessions.Session busy = WorkLine.busyMember(hub, s);
        if (!s.running && busy == null) return o;
        List<Sessions.Session> crew = WorkLine.crew(hub, s);
        boolean next = WorkLine.showsNext(s, busy);
        o.put("line", WorkLine.words(c, hub, s, WorkLine.line(c, s, busy), WorkLine.timed(s, busy), crew))
                .put("stop", c.getString(WorkLine.stopLabel(crew))).put("next", next);
        OnPhone.Progress p = EngineUi.ChatCard.reads(s, busy) ? OnPhone.progress(c) : null;
        if (EngineUi.ChatCard.live(s, p, next)) {
            EngineUi.Status status = new EngineUi.Status(c, p);
            boolean reading = "reading".equals(p.phase), loading = "loading".equals(p.phase);
            int total = Math.max(1, p.total), saved = Math.min(p.done, p.reused);
            int left = p.tps > 0 ? (int) Math.round((total - p.done) / p.tps) : 0;
            String time = Rules.Rule.duration(c, Math.max(1, (int) p.seconds));
            JSONObject e = new JSONObject().put("summary", status.line).put("note", status.note)
                    .put("title", c.getString(loading ? R.string.engine_title_loading : reading ? R.string.engine_title_reading : R.string.engine_title_writing))
                    .put("phase", p.phase).put("percent", (int) Math.floor(100.0 * p.done / total))
                    .put("rate", EngineUi.num(p.tps, 1) + " " + c.getString(R.string.engine_unit_tps))
                    .put("speeds", new JSONArray(p.speeds)).put("elapsed", c.getString(R.string.engine_so_far, time))
                    .put("eta", left > 0 ? Rules.Rule.duration(c, left) : "…")
                    .put("saved", c.getString(R.string.engine_saved, EngineUi.whole(saved)))
                    .put("read", c.getString(R.string.engine_read, EngineUi.whole(p.done - saved)))
                    .put("left", c.getString(R.string.engine_left, EngineUi.whole(total - p.done)))
                    .put("written", c.getString(R.string.engine_tokens_in, EngineUi.whole(p.done), time));
            if (!Double.isNaN(p.skin)) e.put("temp", EngineUi.num(p.skin, 1) + " °C").put("skin", p.skin);
            if (p.limit > 0) e.put("limit", p.limit); // (an engine that goes by it)
            o.put("engine", e);
        }
        return o;
    }

    static JSONObject detail(Context c, Sessions.Msg m) throws Exception {
        Work w = m.work;
        JSONObject o = new JSONObject();
        if (w != null && w.buddysPhone()) return o.put("text", w.noPicture());
        String cmd = w == null ? "" : w.detail("cmd");
        StringBuilder text = new StringBuilder(cmd.isEmpty() ? WorkUi.bare(m.text.trim()) : "$ " + cmd);
        if (w != null) {
            if (w.kind == Work.EDIT) for (WorkText.Line l : w.change()) text.append('\n').append(l.sign).append(' ').append(l.text);
            String out = w.detail("out").trim();
            if (!out.isEmpty()) text.append("\n\n").append(out);
            else if (!w.running && w.kind != Work.EDIT) text.append("\n\n").append(c.getString(R.string.work_nothing_back));
        }
        int n = WorkText.count(text.toString());
        if (n > 8) o.put("more", c.getResources().getQuantityString(R.plurals.work_all_lines, n, n));
        return o.put("text", text.toString());
    }

    private static boolean available(String chat, Work w) {
        if (w == null || w.kind != Work.PHONE || !w.shot.startsWith(chat + "/")) return false;
        File f = w.pictureFile();
        return f != null && f.isFile() && new File(f + ".web").isFile();
    }

    static byte[] picture(Context c, String chat, Work w) throws Exception {
        if (!Prefs.webScreens(c) || !available(chat, w)) return null;
        File f = w.pictureFile();
        if (f == null || f.length() > Attachments.MAX_BYTES || !new File(f + ".web").isFile()) return null;
        return java.nio.file.Files.readAllBytes(f.toPath());
    }
}
