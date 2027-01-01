package app.buddy.assistant;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Free, zero-subscription audio pipeline for Whiteboard Explainer videos:
 * 1. Tries free neural TTS ({@code edge-tts} + {@code ffmpeg} in Buddy's Linux) when available.
 * 2. Automatically falls back to offline Android {@link TextToSpeech}.
 * 3. Mixes subtle procedural marker-scribble SFX during drawing windows and a gentle,
 *    voice-ducked ambient music bed into a single AAC (.m4a) track.
 */
final class WhiteboardAudio {

    private WhiteboardAudio() {
    }

    static File prepareAudio(Context ctx, JSONObject storyboard, File scratchDir, File outM4a) throws Exception {
        JSONArray scenes = storyboard.optJSONArray("scenes");
        if (scenes == null || scenes.length() == 0) return null;
        WhiteboardRenderer.check(ctx, storyboard);

        boolean markerSfx = storyboard.optBoolean("markerSfx", true);
        boolean ambientMusic = storyboard.optBoolean("ambientMusic", false);
        String defaultVoice = storyboard.optString("voice", Prefs.globalWbVoice(ctx)).trim();
        float defaultRate = (float) storyboard.optDouble("speechRate", 1.0);
        float defaultPitch = (float) storyboard.optDouble("speechPitch", 0.0); // 0 = use preset pitch

        boolean hasAnyNarration = false;
        for (int i = 0; i < scenes.length(); i++) {
            JSONObject s = scenes.optJSONObject(i);
            if (s != null && !s.optString("narration", "").trim().isEmpty()) {
                hasAnyNarration = true;
                break;
            }
        }
        if (!hasAnyNarration && !markerSfx && !ambientMusic) return null;

        boolean canUseEdgeTts = hasAnyNarration && !"android".equalsIgnoreCase(defaultVoice) && hasEdgeTts(ctx);

        List<File> wavFiles = new ArrayList<>();
        List<Long> sceneStartsMs = new ArrayList<>();
        List<Long> sceneDurationsMs = new ArrayList<>();
        List<long[]> drawWindowsMs = new ArrayList<>();

        TextToSpeech tts = null;
        try {
            long cursorMs = 0L;
            for (int i = 0; i < scenes.length(); i++) {
                JSONObject s = scenes.optJSONObject(i);
                if (s == null) {
                    wavFiles.add(null);
                    sceneStartsMs.add(cursorMs);
                    sceneDurationsMs.add(0L);
                    continue;
                }

                String narration = s.optString("narration", "").trim();
                String sceneVoice = s.optString("voice", defaultVoice).trim();
                float sceneRate = (float) s.optDouble("speechRate", defaultRate);
                float scenePitch = (float) s.optDouble("speechPitch", defaultPitch);
                VoicePreset preset = resolveVoicePreset(sceneVoice, sceneRate, scenePitch);

                File wav = null;
                long ttsDurMs = 0L;
                List<long[]> wordTimes = new ArrayList<>(); // {index in narration, ms}
                if (!narration.isEmpty()) {
                    wav = new File(scratchDir, "scene_" + i + ".wav");
                    boolean ok = false;
                    boolean elevenLabs = "elevenlabs".equalsIgnoreCase(sceneVoice) || "eleven".equalsIgnoreCase(sceneVoice);
                    String elevenVoiceId = elevenLabs ? Prefs.elevenVoiceId(ctx) : "";
                    String provider = elevenLabs ? "elevenlabs" : "android".equalsIgnoreCase(sceneVoice) ? "android" : "edge";
                    String voiceId = elevenLabs ? (elevenVoiceId.isEmpty() ? "default" : elevenVoiceId) : preset.edgeVoice;
                    File cached = cacheFile(ctx, provider, voiceId, preset.rate, narration);
                    File times = new File(cached.getPath() + ".tsv");
                    // A line cached without word times is made again when a cue needs them.
                    // Only edge-tts saves a times file; expecting one from ElevenLabs would skip its cache.
                    boolean needTimes = hasCue(s.optJSONArray("elements")) && canUseEdgeTts && "edge".equals(provider);
                    if (!"android".equalsIgnoreCase(sceneVoice) && cached.isFile()
                            && (!needTimes || times.isFile())) {
                        java.nio.file.Files.copy(cached.toPath(), wav.toPath(),
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        cached.setLastModified(System.currentTimeMillis());
                        if (times.isFile()) {
                            times.setLastModified(System.currentTimeMillis());
                            readTimes(times, narration, wordTimes);
                        }
                        ok = true;
                    }
                    if (!ok && elevenLabs && ElevenLabs.signedIn(ctx)) {
                        try {
                            byte[] mp3Bytes = ElevenLabs.VOICE.audio(ctx, narration);
                            File mp3File = new File(scratchDir, "scene_" + i + ".mp3");
                            try (FileOutputStream fos = new FileOutputStream(mp3File)) {
                                fos.write(mp3Bytes);
                            }
                            String ffmpegCmd = "ffmpeg -y -i '" + mp3File.getAbsolutePath().replace("'", "'\\''") + "' -ar 24000 -ac 1 '" + wav.getAbsolutePath().replace("'", "'\\''") + "'";
                            String res = Linux.exec(ctx, ffmpegCmd, 30);
                            ok = res != null && res.contains("[exit 0]") && wav.isFile() && wav.length() > 44;
                            mp3File.delete();
                            if (ok) {
                                try {
                                    cached.getParentFile().mkdirs();
                                    java.nio.file.Files.copy(wav.toPath(), cached.toPath(),
                                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                                } catch (java.io.IOException ignored) {}
                            }
                        } catch (Exception ignored) {}
                    }
                    if (!ok && canUseEdgeTts && !"android".equalsIgnoreCase(sceneVoice) && !elevenLabs) {
                        File newTimes = new File(scratchDir, "scene_" + i + ".tsv");
                        ok = synthesizeWithEdgeTts(ctx, narration, preset.edgeVoice, preset.rate, wav, newTimes);
                        if (ok) readTimes(newTimes, narration, wordTimes);
                        if (ok) {
                            try {
                                cached.getParentFile().mkdirs();
                                java.nio.file.Files.copy(wav.toPath(), cached.toPath(),
                                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                                if (newTimes.isFile()) {
                                    java.nio.file.Files.copy(newTimes.toPath(), times.toPath(),
                                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                                }
                            } catch (java.io.IOException e) {
                                cached.delete(); // no room: render without the cache
                            }
                        }
                    }
                    // Offline while re-making word times: the cached line is better than another voice.
                    if (!ok && !"android".equalsIgnoreCase(sceneVoice) && cached.isFile()) {
                        java.nio.file.Files.copy(cached.toPath(), wav.toPath(),
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        ok = true;
                    }
                    if (!ok) {
                        if (tts == null) tts = initTts(ctx);
                        applyAndroidVoice(tts, preset);
                        wordTimes.clear();
                        ok = synthesizeToWav(tts, narration, wav, "wb_scene_" + i, wordTimes);
                    }
                    if (ok) {
                        ttsDurMs = readDurationMs(wav);
                        if (!wordTimes.isEmpty()) {
                            JSONArray wtArr = new JSONArray();
                            for (long[] wt : wordTimes) {
                                wtArr.put(new JSONArray().put(wt[0]).put(wt[1]));
                            }
                            s.put("_wordTimes", wtArr);
                        }
                    } else {
                        wav = null;
                    }
                }

                long panMs = s.optLong("_panMs", 0L); // set by check(), the same way the video decides it
                JSONArray els = s.optJSONArray("elements");
                // Scenes without cues keep their own delayMs, or are stretched to the voice below.
                if (hasCue(els) && ttsDurMs > 0) applyCues(els, narration, ttsDurMs, panMs, wordTimes);
                // Stretch drawing so visuals don't finish long before the voice.
                long endNow = WhiteboardRenderer.elementsEndMs(s, panMs);
                boolean timed = false;
                for (int j = 0; els != null && j < els.length(); j++) {
                    JSONObject e = els.optJSONObject(j);
                    if (e != null && (e.has("delayMs") || e.has("delay_ms"))) timed = true;
                }
                if (!timed && els != null && ttsDurMs > endNow && endNow > panMs) {
                    double factor = Math.min(3.0, (double) (ttsDurMs - panMs) / (endNow - panMs));
                    for (int j = 0; j < els.length(); j++) {
                        JSONObject e = els.optJSONObject(j);
                        if (e != null) e.put("drawMs", (long) (e.optLong("drawMs", e.optLong("draw_ms", 1200L)) * factor));
                    }
                }
                long maxElEnd = WhiteboardRenderer.elementsEndMs(s, panMs);
                long existingDur = s.optLong("durationMs", 0L);
                long finalDur = Math.max(1500L, Math.max(existingDur, Math.max(ttsDurMs + 550L, maxElEnd + 400L)));
                s.put("durationMs", finalDur);
                s.put("voiceMs", ttsDurMs);

                if (markerSfx) {
                    for (long[] w : WhiteboardRenderer.strokeWindows(s, panMs)) {
                        drawWindowsMs.add(new long[]{cursorMs + w[0], cursorMs + w[1]});
                    }
                }

                wavFiles.add(wav);
                sceneStartsMs.add(cursorMs);
                sceneDurationsMs.add(finalDur);
                cursorMs += finalDur;
            }
        } finally {
            if (tts != null) {
                try {
                    tts.stop();
                    tts.shutdown();
                } catch (Exception ignored) {
                }
            }
        }

        int sampleRate = 24000;
        int channels = 1;
        for (File w : wavFiles) {
            if (w != null && w.isFile()) {
                int[] fmt = readWavFormat(w);
                if (fmt != null) {
                    sampleRate = fmt[0];
                    channels = fmt[1];
                    break;
                }
            }
        }

        long totalMs = 0L;
        for (long d : sceneDurationsMs) totalMs += d;
        if (totalMs <= 0L) return null;

        // If the voice came out shorter than asked, share the missing time between scenes.
        long extra = storyboard.optInt("targetSeconds", 0) * 1000L - totalMs;
        if (extra > 0) {
            int n = sceneStartsMs.size();
            for (long[] w : drawWindowsMs) {
                int k = 0;
                while (k + 1 < n && sceneStartsMs.get(k + 1) <= w[0]) k++;
                w[0] += extra * k / n;
                w[1] += extra * k / n;
            }
            for (int k = 0; k < n; k++) {
                long add = extra * (k + 1) / n - extra * k / n;
                sceneStartsMs.set(k, sceneStartsMs.get(k) + extra * k / n);
                sceneDurationsMs.set(k, sceneDurationsMs.get(k) + add);
                JSONObject s = scenes.optJSONObject(k);
                if (s != null) s.put("durationMs", sceneDurationsMs.get(k));
            }
            totalMs += extra;
        }

        java.util.Collections.sort(drawWindowsMs, (a, b) -> Long.compare(a[0], b[0]));
        List<float[]> strokes = new ArrayList<>();
        String[] names = WhiteboardAssets.list(ctx, "whiteboard/sfx");
        for (int i = 0; markerSfx && names != null && i < names.length; i++) {
            float[] pcm = loadAsset(ctx, "whiteboard/sfx/" + names[i], sampleRate);
            if (pcm != null && pcm.length > 0) {
                if (pcm.length < sampleRate / 2) evenOut(pcm, sampleRate);
                if (WhiteboardRenderer.pencil(storyboard)) scratchy(pcm);
                strokes.add(pcm);
            }
        }
        float[] loop = ambientMusic ? loadAsset(ctx, "whiteboard/music/loop.wav", sampleRate) : null;
        float sfxVolume = (float) Math.max(0, Math.min(2, storyboard.optDouble("sfxVolume", 1.0)));
        float voiceVolume = (float) Math.max(0, Math.min(2, storyboard.optDouble("voiceVolume", 1.0)));
        float musicVolume = (float) Math.max(0, Math.min(2, storyboard.optDouble("musicVolume", 1.0)));

        // Mixed and encoded block by block (mono), so memory stays flat for long videos.
        mixAndEncode(wavFiles, sceneStartsMs, drawWindowsMs, totalMs, sampleRate, strokes, sfxVolume, voiceVolume, musicVolume, loop, outM4a);
        return outM4a.isFile() ? outM4a : null;
    }

    private static boolean hasCue(JSONArray els) {
        for (int i = 0; els != null && i < els.length(); i++) {
            JSONObject e = els.optJSONObject(i);
            if (e != null && !e.optString("cue").isEmpty()) return true;
        }
        return false;
    }

    /** Reads "ms TAB word" lines and finds each word's place in the narration. */
    private static void readTimes(File f, String narration, List<long[]> out) {
        if (!f.isFile()) return;
        String said = narration.toLowerCase(Locale.ROOT);
        int from = 0;
        try {
            for (String line : java.nio.file.Files.readAllLines(f.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
                String[] part = line.split("\t", 2);
                if (part.length < 2) continue;
                String word = part[1].trim().toLowerCase(Locale.ROOT);
                int at = said.indexOf(word, from);
                if (word.isEmpty() || at < 0) continue;
                out.add(new long[]{at, Long.parseLong(part[0].trim())});
                from = at + word.length();
            }
        } catch (Exception e) {
            out.clear(); // unreadable: estimate instead
        }
    }

    /** The N-th whole-word match, else N-th match, else first match. */
    private static int findWord(String said, String cue, int occurrence) {
        int occ = occurrence < 1 ? 1 : occurrence;
        int count = 0;
        int firstMatch = -1;
        for (int at = said.indexOf(cue); at >= 0; at = said.indexOf(cue, at + 1)) {
            int end = at + cue.length();
            if ((at == 0 || !Character.isLetterOrDigit(said.charAt(at - 1)))
                    && (end >= said.length() || !Character.isLetterOrDigit(said.charAt(end)))) {
                count++;
                if (count == occ) return at;
            }
            if (firstMatch < 0) firstMatch = at;
        }
        count = 0;
        for (int at = said.indexOf(cue); at >= 0; at = said.indexOf(cue, at + 1)) {
            count++;
            if (count == occ) return at;
        }
        return firstMatch >= 0 ? firstMatch : said.indexOf(cue);
    }

    private static long getFadeMs(JSONObject eo) {
        if (eo == null) return 0L;
        String fill = !eo.isNull("fillColor") ? eo.optString("fillColor", "") : eo.isNull("fill_color") ? "" : eo.optString("fill_color", "");
        boolean autoFill = "icon".equalsIgnoreCase(eo.optString("type")) && !eo.has("fillColor") && !eo.has("fill_color");
        boolean colored = (!fill.isEmpty() || autoFill) && !"text".equalsIgnoreCase(eo.optString("type"))
                && !"highlight".equalsIgnoreCase(eo.optString("type"));
        return colored ? Math.max(0L, eo.optLong("fillFadeMs", eo.optLong("fill_fade_ms", 700L))) : 0L;
    }

    /** Starts each cued element when its word is spoken; fits cued groups and headers before next cue. */
    private static void applyCues(JSONArray els, String narration, long voiceMs, long panMs, List<long[]> wordTimes)
            throws org.json.JSONException {
        if (els == null || els.length() == 0) return;
        String said = narration.toLowerCase(Locale.ROOT);

        class CueTarget {
            final int index;
            final JSONObject element;
            final String cue;
            final int occurrence;
            final long rawCueMs;

            CueTarget(int index, JSONObject element, String cue, int occurrence, long rawCueMs) {
                this.index = index;
                this.element = element;
                this.cue = cue;
                this.occurrence = occurrence;
                this.rawCueMs = rawCueMs;
            }
        }

        List<CueTarget> targets = new ArrayList<>();
        for (int j = 0; j < els.length(); j++) {
            JSONObject e = els.optJSONObject(j);
            if (e == null) continue;
            String cue = e.optString("cue").trim();
            int occurrence = e.optInt("occurrence", 1);
            long rawMs = -1L;
            if (!cue.isEmpty()) {
                int at = findWord(said, cue.toLowerCase(Locale.ROOT), occurrence);
                if (at >= 0) {
                    long ms = voiceMs * at / Math.max(1, said.length());
                    for (long[] t : wordTimes) {
                        if (t[0] > at) break;
                        ms = t[1];
                    }
                    rawMs = Math.max(panMs, ms);
                }
            }
            targets.add(new CueTarget(j, e, cue, occurrence, rawMs));
        }

        class CueGroup {
            long startTime;
            final List<CueTarget> groupElements = new ArrayList<>();

            CueGroup(long startTime) {
                this.startTime = startTime;
            }
        }

        List<CueGroup> groups = new ArrayList<>();
        CueGroup currentGroup = new CueGroup(panMs);
        groups.add(currentGroup);

        String lastCue = null;
        int lastOccurrence = -1;

        for (CueTarget target : targets) {
            if (target.rawCueMs >= 0) {
                boolean isSameCueAndOccurrence = lastCue != null
                        && lastCue.equalsIgnoreCase(target.cue)
                        && lastOccurrence == target.occurrence;

                if (groups.size() == 1 && currentGroup.groupElements.isEmpty()) {
                    currentGroup.startTime = target.rawCueMs;
                    currentGroup.groupElements.add(target);
                    lastCue = target.cue;
                    lastOccurrence = target.occurrence;
                } else if (!isSameCueAndOccurrence && target.rawCueMs > currentGroup.startTime) {
                    currentGroup = new CueGroup(target.rawCueMs);
                    groups.add(currentGroup);
                    currentGroup.groupElements.add(target);
                    lastCue = target.cue;
                    lastOccurrence = target.occurrence;
                } else {
                    currentGroup.groupElements.add(target);
                }
            } else {
                currentGroup.groupElements.add(target);
            }
        }

        for (int i = 0; i < groups.size(); i++) {
            CueGroup g = groups.get(i);
            long groupStart = g.startTime;
            long groupEnd = (i + 1 < groups.size()) ? groups.get(i + 1).startTime : Long.MAX_VALUE;

            int p = g.groupElements.size();
            if (p == 0) continue;

            if (groupEnd != Long.MAX_VALUE && groupEnd > groupStart) {
                long window = groupEnd - groupStart;
                long totalGaps = (p - 1) * 100L;

                long unscaledDrawAndFadeSum = 0L;
                for (CueTarget ct : g.groupElements) {
                    long draw = Math.max(100L, ct.element.optLong("drawMs", ct.element.optLong("draw_ms", 1200L)));
                    long fade = getFadeMs(ct.element);
                    unscaledDrawAndFadeSum += (draw + fade);
                }

                long totalNeeded = unscaledDrawAndFadeSum + totalGaps;
                if (totalNeeded > window) {
                    long targetAvailable = Math.max(100L * p, window - totalGaps);
                    if (unscaledDrawAndFadeSum > 0) {
                        double factor = (double) targetAvailable / unscaledDrawAndFadeSum;
                        for (CueTarget ct : g.groupElements) {
                            long draw = Math.max(100L, ct.element.optLong("drawMs", ct.element.optLong("draw_ms", 1200L)));
                            long fade = getFadeMs(ct.element);
                            long scaledDraw = Math.max(100L, Math.round(draw * factor));
                            ct.element.put("drawMs", scaledDraw);
                            if (fade > 0) {
                                long scaledFade = Math.max(50L, Math.round(fade * factor));
                                ct.element.put("fillFadeMs", scaledFade);
                            }
                        }
                    }
                }
            }

            long cursor = groupStart;
            for (CueTarget ct : g.groupElements) {
                ct.element.put("delayMs", cursor);
                long draw = Math.max(100L, ct.element.optLong("drawMs", ct.element.optLong("draw_ms", 1200L)));
                long fade = getFadeMs(ct.element);
                cursor += draw + fade + 100L;
            }
        }
    }

    /** Where a voice line is kept; lines unused for 30 days are removed. */
    private static File cacheFile(Context ctx, String provider, String voice, float rate, String text) throws Exception {
        File dir = new File(ctx.getFilesDir(), "whiteboard_voice");
        File[] old = dir.listFiles();
        long limit = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000;
        if (old != null) for (File f : old) if (f.lastModified() < limit) f.delete();
        String keyStr = provider + "|" + voice + "|" + String.format(Locale.US, "%.2f", rate) + "|" + text;
        byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                .digest(keyStr.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return new File(dir, new java.math.BigInteger(1, hash).toString(16) + ".wav");
    }

    private static boolean hasEdgeTts(Context ctx) {
        try {
            String out = Linux.exec(ctx, "command -v edge-tts >/dev/null 2>&1 && command -v ffmpeg >/dev/null 2>&1 && echo OK", 5);
            return out != null && out.contains("OK");
        } catch (Exception e) {
            return false;
        }
    }

    /** Like the edge-tts command, but also writes each word's start time. */
    private static final String EDGE_SCRIPT = "import sys, asyncio, edge_tts\n"
            + "async def main():\n"
            + "    text = open(sys.argv[1], encoding='utf-8').read()\n"
            + "    voice = sys.argv[2]\n"
            + "    rate = sys.argv[3]\n"
            + "    try:\n"
            + "        c = edge_tts.Communicate(text, voice, rate=rate, boundary='WordBoundary')\n"
            + "    except TypeError:\n"
            + "        try:\n"
            + "            c = edge_tts.Communicate(text, voice, rate=rate)\n"
            + "        except TypeError:\n"
            + "            c = edge_tts.Communicate(text, voice)\n"
            + "    with open(sys.argv[4], 'wb') as a, open(sys.argv[5], 'w', encoding='utf-8') as t:\n"
            + "        async for x in c.stream():\n"
            + "            if x['type'] == 'audio':\n"
            + "                a.write(x['data'])\n"
            + "            elif x['type'] == 'WordBoundary':\n"
            + "                t.write('%d\\t%s\\n' % (x['offset'] // 10000, x['text']))\n"
            + "asyncio.run(main())\n";

    private static boolean synthesizeWithEdgeTts(Context ctx, String text, String voice, float rate, File outWav, File outTimes) {
        try {
            String safeVoice = voice.replaceAll("[^A-Za-z0-9_-]", "");
            if (safeVoice.isEmpty()) safeVoice = "en-US-AndrewNeural";
            int pct = Math.round((rate - 1.0f) * 100);
            String safeRate = (pct >= 0 ? "+" + pct : String.valueOf(pct)) + "%";

            // Pass text safely via base64 so quotes/newlines never break shell escaping
            String b64 = android.util.Base64.encodeToString(
                    text.getBytes(java.nio.charset.StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
            String script = android.util.Base64.encodeToString(
                    EDGE_SCRIPT.getBytes(java.nio.charset.StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
            // The script runs on edge-tts's own Python; if that fails, the plain command still gives the voice.
            String fullCmd = "rm -f /tmp/wb_tts.tsv; echo '" + b64 + "' | base64 -d > /tmp/wb_tts.txt"
                    + " && echo '" + script + "' | base64 -d > /tmp/wb_tts.py"
                    + " && PY=$(head -n1 \"$(command -v edge-tts)\" | sed 's/^#! *//')"
                    + " && { $PY /tmp/wb_tts.py /tmp/wb_tts.txt " + safeVoice + " '" + safeRate + "' /tmp/wb_tts.mp3 /tmp/wb_tts.tsv"
                    + " || { rm -f /tmp/wb_tts.tsv; edge-tts --voice " + safeVoice + " --rate='" + safeRate + "'"
                    + " --file /tmp/wb_tts.txt --write-media /tmp/wb_tts.mp3; }; }"
                    + " && ffmpeg -y -loglevel error -i /tmp/wb_tts.mp3 -ar 24000 -ac 1 /tmp/wb_tts.wav"
                    + " && cat /tmp/wb_tts.wav > '" + outWav.getAbsolutePath().replace("'", "'\\''") + "'"
                    + " && { [ ! -s /tmp/wb_tts.tsv ] || cat /tmp/wb_tts.tsv > '"
                    + outTimes.getAbsolutePath().replace("'", "'\\''") + "'; }"
                    + " && rm -f /tmp/wb_tts.txt /tmp/wb_tts.py /tmp/wb_tts.mp3 /tmp/wb_tts.wav /tmp/wb_tts.tsv";
            String res = Linux.exec(ctx, fullCmd, 35);
            return res != null && res.contains("[exit 0]") && outWav.isFile() && outWav.length() > 44;
        } catch (Exception e) {
            return false;
        }
    }

    private static final class VoicePreset {
        final String edgeVoice;
        final String genderHint; // "female", "male", "neutral"
        final Locale locale;
        final float pitch;
        final float rate;

        VoicePreset(String edgeVoice, String genderHint, Locale locale, float pitch, float rate) {
            this.edgeVoice = edgeVoice;
            this.genderHint = genderHint;
            this.locale = locale;
            this.pitch = pitch;
            this.rate = rate;
        }
    }

    private static VoicePreset resolveVoicePreset(String raw, float rateOverride, float pitchOverride) {
        String key = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        VoicePreset base;
        switch (key) {
            // Amharic Voices
            case "amharic":
            case "amharic_female":
            case "mekdes":
            case "am-et-mekdesneural":
                base = new VoicePreset("am-ET-MekdesNeural", "female", Locale.forLanguageTag("am-ET"), 1.05f, 1.0f);
                break;
            case "amharic_male":
            case "ameha":
            case "am-et-amehaneural":
                base = new VoicePreset("am-ET-AmehaNeural", "male", Locale.forLanguageTag("am-ET"), 0.96f, 1.0f);
                break;

            // English Female Voices (US, UK, AU, IN, CA, IE, ZA)
            case "female":
            case "woman":
            case "aria":
            case "en-us-arianeural":
                base = new VoicePreset("en-US-AriaNeural", "female", Locale.US, 1.08f, 1.0f);
                break;
            case "energetic":
            case "upbeat":
            case "jenny":
            case "en-us-jennyneural":
                base = new VoicePreset("en-US-JennyNeural", "female", Locale.US, 1.12f, 1.08f);
                break;
            case "ava":
            case "en-us-avaneural":
                base = new VoicePreset("en-US-AvaNeural", "female", Locale.US, 1.06f, 1.0f);
                break;
            case "emma":
            case "en-us-emmaneural":
                base = new VoicePreset("en-US-EmmaNeural", "female", Locale.US, 1.04f, 1.0f);
                break;
            case "michelle":
            case "business":
            case "en-us-michelleneural":
                base = new VoicePreset("en-US-MichelleNeural", "female", Locale.US, 1.02f, 1.0f);
                break;
            case "character":
            case "cartoon":
            case "kid":
            case "playful":
            case "ana":
            case "en-us-ananeural":
                base = new VoicePreset("en-US-AnaNeural", "female", Locale.US, 1.32f, 1.08f);
                break;
            case "british_female":
            case "uk_female":
            case "sonia":
            case "en-gb-sonianeural":
                base = new VoicePreset("en-GB-SoniaNeural", "female", Locale.UK, 1.06f, 1.0f);
                break;
            case "british_child":
            case "maisie":
            case "en-gb-maisieneural":
                base = new VoicePreset("en-GB-MaisieNeural", "female", Locale.UK, 1.25f, 1.05f);
                break;
            case "australian_female":
            case "au_female":
            case "natasha":
            case "en-au-natashaneural":
                base = new VoicePreset("en-AU-NatashaNeural", "female", Locale.forLanguageTag("en-AU"), 1.05f, 1.0f);
                break;
            case "indian_female":
            case "in_female":
            case "neerja":
            case "en-in-neerjaneural":
                base = new VoicePreset("en-IN-NeerjaNeural", "female", Locale.forLanguageTag("en-IN"), 1.04f, 1.0f);
                break;
            case "canadian_female":
            case "ca_female":
            case "clara":
            case "en-ca-claraneural":
                base = new VoicePreset("en-CA-ClaraNeural", "female", Locale.forLanguageTag("en-CA"), 1.05f, 1.0f);
                break;
            case "irish_female":
            case "ie_female":
            case "emily":
            case "en-ie-emilyneural":
                base = new VoicePreset("en-IE-EmilyNeural", "female", Locale.forLanguageTag("en-IE"), 1.05f, 1.0f);
                break;
            case "south_african_female":
            case "za_female":
            case "leah":
            case "en-za-leahneural":
                base = new VoicePreset("en-ZA-LeahNeural", "female", Locale.forLanguageTag("en-ZA"), 1.05f, 1.0f);
                break;

            // English Male Voices (US, UK, AU, IN, CA, IE, ZA)
            case "male":
            case "man":
            case "andrew":
            case "en-us-andrewneural":
            case "":
                base = new VoicePreset("en-US-AndrewNeural", "male", Locale.US, 0.95f, 1.0f);
                break;
            case "storyteller":
            case "warm":
            case "guy":
            case "en-us-guyneural":
                base = new VoicePreset("en-US-GuyNeural", "male", Locale.US, 0.96f, 0.98f);
                break;
            case "narrator":
            case "documentary":
            case "christopher":
            case "en-us-christopherneural":
                base = new VoicePreset("en-US-ChristopherNeural", "male", Locale.US, 0.88f, 0.96f);
                break;
            case "deep":
            case "trailer":
            case "davis":
            case "en-us-davisneural":
                base = new VoicePreset("en-US-DavisNeural", "male", Locale.US, 0.76f, 0.92f);
                break;
            case "eric":
            case "conversational":
            case "en-us-ericneural":
                base = new VoicePreset("en-US-EricNeural", "male", Locale.US, 0.98f, 1.0f);
                break;
            case "friendly":
            case "brian":
            case "en-us-brianneural":
                base = new VoicePreset("en-US-BrianNeural", "male", Locale.US, 0.94f, 1.0f);
                break;
            case "robot":
            case "tech":
            case "steffan":
            case "en-us-steffanneural":
                base = new VoicePreset("en-US-SteffanNeural", "male", Locale.US, 0.84f, 1.06f);
                break;
            case "casual":
            case "roger":
            case "en-us-rogerneural":
                base = new VoicePreset("en-US-RogerNeural", "male", Locale.US, 0.92f, 1.0f);
                break;
            case "british_male":
            case "uk_male":
            case "ryan":
            case "en-gb-ryanneural":
                base = new VoicePreset("en-GB-RyanNeural", "male", Locale.UK, 0.94f, 1.0f);
                break;
            case "british_news":
            case "thomas":
            case "en-gb-thomasneural":
                base = new VoicePreset("en-GB-ThomasNeural", "male", Locale.UK, 0.90f, 0.98f);
                break;
            case "british_warm":
            case "oliver":
            case "en-gb-oliverneural":
                base = new VoicePreset("en-GB-OliverNeural", "male", Locale.UK, 0.93f, 1.0f);
                break;
            case "australian_male":
            case "au_male":
            case "william":
            case "en-au-williamneural":
                base = new VoicePreset("en-AU-WilliamNeural", "male", Locale.forLanguageTag("en-AU"), 0.92f, 1.0f);
                break;
            case "indian_male":
            case "in_male":
            case "prabhat":
            case "en-in-prabhatneural":
                base = new VoicePreset("en-IN-PrabhatNeural", "male", Locale.forLanguageTag("en-IN"), 0.94f, 1.0f);
                break;
            case "canadian_male":
            case "ca_male":
            case "liam":
            case "en-ca-liamneural":
                base = new VoicePreset("en-CA-LiamNeural", "male", Locale.forLanguageTag("en-CA"), 0.94f, 1.0f);
                break;
            case "irish_male":
            case "ie_male":
            case "connor":
            case "en-ie-connorneural":
                base = new VoicePreset("en-IE-ConnorNeural", "male", Locale.forLanguageTag("en-IE"), 0.94f, 1.0f);
                break;
            case "south_african_male":
            case "za_male":
            case "luke":
            case "en-za-lukeneural":
                base = new VoicePreset("en-ZA-LukeNeural", "male", Locale.forLanguageTag("en-ZA"), 0.94f, 1.0f);
                break;

            default:
                String lk = key.toLowerCase(Locale.ROOT);
                String hint = lk.contains("female") || lk.contains("woman") || lk.contains("girl")
                        || lk.contains("aria") || lk.contains("jenny") || lk.contains("sonia")
                        || lk.contains("mekdes") || lk.contains("natasha") || lk.contains("neerja")
                        || lk.contains("ava") || lk.contains("emma") || lk.contains("clara")
                        || lk.contains("maisie") || lk.contains("emily") || lk.contains("leah")
                        ? "female" : "male";
                Locale loc;
                if (lk.startsWith("am") || lk.contains("amharic") || lk.contains("am-et")) loc = Locale.forLanguageTag("am-ET");
                else if (lk.contains("gb") || lk.contains("uk")) loc = Locale.UK;
                else if (lk.contains("au")) loc = Locale.forLanguageTag("en-AU");
                else if (lk.contains("in")) loc = Locale.forLanguageTag("en-IN");
                else if (lk.contains("ca")) loc = Locale.forLanguageTag("en-CA");
                else if (lk.contains("ie")) loc = Locale.forLanguageTag("en-IE");
                else if (lk.contains("za")) loc = Locale.forLanguageTag("en-ZA");
                else loc = Locale.US;
                base = new VoicePreset(raw.trim(), hint, loc, 1.0f, 1.0f);
                break;
        }
        float finalPitch = pitchOverride > 0f ? Math.max(0.5f, Math.min(1.8f, pitchOverride)) : base.pitch;
        float finalRate;
        if (rateOverride > 0f && Math.abs(rateOverride - 1.0f) > 0.001f) {
            finalRate = Math.max(0.6f, Math.min(1.6f, base.rate * rateOverride));
        } else {
            finalRate = base.rate;
        }
        return new VoicePreset(base.edgeVoice, base.genderHint, base.locale, finalPitch, finalRate);
    }

    private static TextToSpeech initTts(Context ctx) throws Exception {
        final TextToSpeech[] holder = new TextToSpeech[1];
        final CountDownLatch latch = new CountDownLatch(1);
        final int[] statusHolder = new int[]{-1};

        holder[0] = new TextToSpeech(ctx.getApplicationContext(), status -> {
            statusHolder[0] = status;
            latch.countDown();
        });
        if (!latch.await(10, TimeUnit.SECONDS) || statusHolder[0] != TextToSpeech.SUCCESS) {
            try { holder[0].shutdown(); } catch (Exception ignored) {}
            throw new IllegalStateException("Android TextToSpeech failed to initialize.");
        }
        return holder[0];
    }

    private static void applyAndroidVoice(TextToSpeech tts, VoicePreset preset) {
        tts.setLanguage(preset.locale);
        tts.setPitch(preset.pitch);
        tts.setSpeechRate(preset.rate);
        try {
            java.util.Set<android.speech.tts.Voice> voices = tts.getVoices();
            if (voices == null) return;
            String lang = preset.locale.getLanguage();
            String country = preset.locale.getCountry();
            android.speech.tts.Voice best = null;
            for (android.speech.tts.Voice v : voices) {
                if (v.getLocale() == null || !lang.equalsIgnoreCase(v.getLocale().getLanguage())) continue;
                String vn = v.getName().toLowerCase(Locale.ROOT);
                boolean matchesGender = "female".equals(preset.genderHint)
                        ? (vn.contains("female") || vn.contains("sfg") || vn.contains("tpf") || vn.contains("iol") || vn.contains("-f-"))
                        : (vn.contains("male") || vn.contains("iom") || vn.contains("tpm") || vn.contains("-m-"));
                if (matchesGender) {
                    best = v;
                    if (country.equalsIgnoreCase(v.getLocale().getCountry())) break;
                }
            }
            if (best != null) tts.setVoice(best);
        } catch (Exception ignored) {
        }
    }

    private static boolean synthesizeToWav(TextToSpeech tts, String text, File outFile, String uttId,
            List<long[]> wordTimes) throws Exception {
        if (outFile.exists()) outFile.delete();
        CountDownLatch latch = new CountDownLatch(1);
        boolean[] ok = new boolean[]{false};

        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            private int sampleRate;

            @Override
            public void onBeginSynthesis(String utteranceId, int rateHz, int audioFormat, int channelCount) {
                sampleRate = rateHz;
            }

            // Only some engines report this; without it the times are estimated.
            @Override
            public void onRangeStart(String utteranceId, int start, int end, int frame) {
                if (uttId.equals(utteranceId) && sampleRate > 0) {
                    wordTimes.add(new long[]{start, frame * 1000L / sampleRate});
                }
            }

            @Override
            public void onStart(String utteranceId) {
            }

            @Override
            public void onDone(String utteranceId) {
                if (uttId.equals(utteranceId)) {
                    ok[0] = true;
                    latch.countDown();
                }
            }

            @Override
            public void onError(String utteranceId) {
                if (uttId.equals(utteranceId)) {
                    ok[0] = false;
                    latch.countDown();
                }
            }
        });

        Bundle params = new Bundle();
        int res = tts.synthesizeToFile(text, params, outFile, uttId);
        if (res != TextToSpeech.SUCCESS) return false;
        latch.await(45, TimeUnit.SECONDS);
        return ok[0] && outFile.isFile() && outFile.length() > 44;
    }

    private static long readDurationMs(File wavFile) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(wavFile.getAbsolutePath());
            String dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return dur != null ? Long.parseLong(dur) : 0L;
        } catch (Exception e) {
            return 0L;
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
    }

    private static int[] readWavFormat(File wavFile) {
        try (FileInputStream in = new FileInputStream(wavFile)) {
            byte[] hdr = new byte[44];
            if (in.read(hdr) < 44) return null;
            ByteBuffer bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN);
            int channels = bb.getShort(22) & 0xFFFF;
            int sampleRate = bb.getInt(24);
            return new int[]{sampleRate > 0 ? sampleRate : 24000, channels > 0 ? channels : 1};
        } catch (Exception e) {
            return null;
        }
    }



    private static void mixAndEncode(List<File> wavs, List<Long> startsMs, List<long[]> windows, long totalMs,
            int rate, List<float[]> strokes, float sfxVolume, float voiceVolume, float musicVolume, float[] loop, File out) throws Exception {
        long total = totalMs * rate / 1000L, done = 0L;
        MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        format.setInteger(MediaFormat.KEY_BIT_RATE, 96_000);
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        codec.start();
        MediaMuxer muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        Random rnd = new Random(1337L);
        float[] clip = null; // only the current scene's narration is in memory
        long clipStart = 0L;
        int next = 0, win = 0, track = -1;
        float duck = 0.08f;
        boolean inputDone = false;
        try {
            while (true) {
                int in = inputDone ? -1 : codec.dequeueInputBuffer(5_000);
                if (in >= 0) {
                    ByteBuffer b = codec.getInputBuffer(in);
                    b.clear();
                    b.order(ByteOrder.LITTLE_ENDIAN);
                    long pts = done * 1_000_000L / rate;
                    int n = (int) Math.min(b.remaining() / 2, total - done);
                    for (int i = 0; i < n; i++, done++) {
                        while (next < wavs.size() && done >= startsMs.get(next) * rate / 1000L) {
                            clipStart = startsMs.get(next) * rate / 1000L;
                            clip = loadClip(wavs.get(next++), rate);
                        }
                        double t = (double) done / rate;
                        long at = done - clipStart;
                        float v = clip != null && at < clip.length ? clip[(int) at] : 0f;
                        boolean voice = Math.abs(v) > 0.015f;
                        v *= voiceVolume;
                        while (win < windows.size() && done >= windows.get(win)[1] * rate / 1000L) win++;
                        if (!strokes.isEmpty() && win < windows.size() && done >= windows.get(win)[0] * rate / 1000L) {
                            long from = windows.get(win)[0] * rate / 1000L, to = windows.get(win)[1] * rate / 1000L;
                            float[] stroke = strokes.get(win % strokes.size());
                            float fade = Math.min(1f, Math.min(done - from, to - done) / (0.03f * rate));
                            v += stroke[(int) ((done - from) % stroke.length)] * fade * 0.08f * sfxVolume;
                        }
                        if (loop != null && loop.length > 0) {
                            duck = duck * 0.999f + (voice ? 0.06f : 0.17f) * 0.001f;
                            double edge = Math.min(1.0, Math.min(t / 0.8, (total - done) / (1.2 * rate)));
                            v += (float) (loop[(int) (done % loop.length)] * duck * edge * musicVolume);
                        }
                        b.putShort((short) (Math.max(-0.98f, Math.min(0.98f, v)) * 32767f));
                    }
                    inputDone = n == 0;
                    codec.queueInputBuffer(in, 0, n * 2, pts, inputDone ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                }
                int o = codec.dequeueOutputBuffer(info, 5_000);
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                } else if (o >= 0) {
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && track >= 0) {
                        muxer.writeSampleData(track, codec.getOutputBuffer(o), info);
                    }
                    codec.releaseOutputBuffer(o, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
        } finally {
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
            try { if (track >= 0) muxer.stop(); } catch (Exception ignored) {}
            try { muxer.release(); } catch (Exception ignored) {}
        }
    }

    /** Takes the low end out and softens it, so a marker stroke sounds like pencil lead. */
    private static void scratchy(float[] pcm) {
        float last = 0f;
        for (int i = 0; i < pcm.length; i++) {
            float now = pcm[i];
            pcm[i] = (now - 0.9f * last) * 0.8f;
            last = now;
        }
    }

    /** A short burst fades away; level it so looping it sounds like one continuous stroke. */
    private static void evenOut(float[] pcm, int rate) {
        int block = Math.max(1, rate / 50);
        float[] gain = new float[(pcm.length + block - 1) / block];
        for (int b = 0; b < gain.length; b++) {
            double sum = 0;
            int end = Math.min(pcm.length, (b + 1) * block);
            for (int i = b * block; i < end; i++) sum += pcm[i] * pcm[i];
            double rms = Math.sqrt(sum / (end - b * block));
            gain[b] = (float) Math.min(20, 0.18 / Math.max(1e-4, rms));
        }
        for (int i = 0; i < pcm.length; i++) {
            float pos = Math.max(0f, (float) i / block - 0.5f);
            int b = Math.min(gain.length - 1, (int) pos);
            float g = gain[b] + (gain[Math.min(gain.length - 1, b + 1)] - gain[b]) * (pos - b);
            pcm[i] = Math.max(-0.9f, Math.min(0.9f, pcm[i] * g));
        }
    }

    private static float[] loadAsset(Context ctx, String path, int rate) {
        try (java.io.InputStream in = WhiteboardAssets.open(ctx, path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return decodeWav(out.toByteArray(), rate);
        } catch (Exception e) {
            return null;
        }
    }

    /** A WAV's first channel at the wanted rate; finds the chunks, as ffmpeg's header isn't always 44 bytes. */
    private static float[] loadClip(File f, int rate) throws Exception {
        if (f == null || !f.isFile()) return null;
        byte[] all = new byte[(int) f.length()];
        try (java.io.DataInputStream in = new java.io.DataInputStream(new FileInputStream(f))) {
            in.readFully(all);
        }
        return decodeWav(all, rate);
    }

    private static float[] decodeWav(byte[] all, int rate) {
        ByteBuffer bb = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
        int ch = 1, src = rate, bits = 16;
        for (int p = 12; p + 8 <= all.length; ) {
            int id = bb.getInt(p), size = bb.getInt(p + 4), rest = all.length - p - 8;
            if (id == 0x20746d66 && rest >= 16) { // "fmt "
                ch = Math.max(1, bb.getShort(p + 10));
                src = Math.max(1, bb.getInt(p + 12));
                bits = bb.getShort(p + 22);
            } else if (id == 0x61746164) { // "data"
                if (bits != 8 && bits != 16) return null;
                int step = ch * bits / 8;
                int frames = (size < 0 || size > rest ? rest : size) / step;
                float[] pcm = new float[(int) ((long) frames * rate / src)];
                for (int i = 0; i < pcm.length; i++) {
                    int at = p + 8 + (int) ((long) i * src / rate) * step;
                    // 8-bit WAV is unsigned, 16-bit is signed
                    pcm[i] = bits == 8 ? ((all[at] & 0xFF) - 128) / 128f : bb.getShort(at) / 32768f;
                }
                return pcm;
            }
            if (size < 0 || size > rest) break;
            p += 8 + size + (size & 1);
        }
        return null;
    }


}
