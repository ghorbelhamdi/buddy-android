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
                if (!narration.isEmpty()) {
                    wav = new File(scratchDir, "scene_" + i + ".wav");
                    boolean ok = false;
                    if (("elevenlabs".equalsIgnoreCase(sceneVoice) || "eleven".equalsIgnoreCase(sceneVoice)) && ElevenLabs.signedIn(ctx)) {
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
                        } catch (Exception ignored) {}
                    }
                    if (!ok && canUseEdgeTts && !"android".equalsIgnoreCase(sceneVoice)) {
                        ok = synthesizeWithEdgeTts(ctx, narration, preset.edgeVoice, wav);
                    }
                    if (!ok) {
                        if (tts == null) tts = initTts(ctx);
                        applyAndroidVoice(tts, preset);
                        ok = synthesizeToWav(tts, narration, wav, "wb_scene_" + i);
                    }
                    if (ok) {
                        ttsDurMs = readDurationMs(wav);
                    } else {
                        wav = null;
                    }
                }

                long panMs = s.has("camera") && s.optJSONObject("camera") != null
                        ? Math.max(0L, s.optJSONObject("camera").optLong("panMs", 500L))
                        : 500L;
                // Stretch drawing so visuals don't finish long before the voice.
                long endNow = WhiteboardRenderer.elementsEndMs(s, panMs);
                JSONArray els = s.optJSONArray("elements");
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
            if (pcm != null && pcm.length > 0) strokes.add(pcm);
        }
        float[] loop = ambientMusic ? loadAsset(ctx, "whiteboard/music/loop.wav", sampleRate) : null;
        float sfxVolume = (float) Math.max(0, Math.min(2, storyboard.optDouble("sfxVolume", 1.0)));

        // Mixed and encoded block by block (mono), so memory stays flat for long videos.
        mixAndEncode(wavFiles, sceneStartsMs, drawWindowsMs, totalMs, sampleRate, strokes, sfxVolume, loop, outM4a);
        return outM4a.isFile() ? outM4a : null;
    }

    private static boolean hasEdgeTts(Context ctx) {
        try {
            String out = Linux.exec(ctx, "command -v edge-tts >/dev/null 2>&1 && command -v ffmpeg >/dev/null 2>&1 && echo OK", 5);
            return out != null && out.contains("OK");
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean synthesizeWithEdgeTts(Context ctx, String text, String voice, File outWav) {
        try {
            String safeVoice = voice.replaceAll("[^A-Za-z0-9_-]", "");
            if (safeVoice.isEmpty()) safeVoice = "en-US-AndrewNeural";
            File tmpTxt = new File(outWav.getParentFile(), outWav.getName() + ".txt");
            File tmpMp3 = new File(outWav.getParentFile(), outWav.getName() + ".mp3");
            Linux.write(tmpTxt, text);

            // Convert Android path to proot-visible path if inside Linux root, else copy via stdin
            String cmd = "python3 - <<'PY'\n"
                    + "import subprocess, sys\n"
                    + "txt = sys.stdin.read()\n"
                    + "subprocess.run(['edge-tts', '--voice', '" + safeVoice + "', '--text', txt, '--write-media', '/tmp/wb_tts.mp3'], check=True)\n"
                    + "subprocess.run(['ffmpeg', '-y', '-i', '/tmp/wb_tts.mp3', '-ar', '24000', '-ac', '1', '/tmp/wb_tts.wav'], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)\n"
                    + "PY\n";
            // Pass text safely via base64 so quotes/newlines never break shell escaping
            String b64 = android.util.Base64.encodeToString(
                    text.getBytes(java.nio.charset.StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
            String fullCmd = "echo '" + b64 + "' | base64 -d > /tmp/wb_tts.txt"
                    + " && edge-tts --voice " + safeVoice + " --file /tmp/wb_tts.txt --write-media /tmp/wb_tts.mp3"
                    + " && ffmpeg -y -loglevel error -i /tmp/wb_tts.mp3 -ar 24000 -ac 1 /tmp/wb_tts.wav"
                    + " && cat /tmp/wb_tts.wav > '" + outWav.getAbsolutePath().replace("'", "'\\''") + "'"
                    + " && rm -f /tmp/wb_tts.txt /tmp/wb_tts.mp3 /tmp/wb_tts.wav";
            String res = Linux.exec(ctx, fullCmd, 35);
            tmpTxt.delete();
            tmpMp3.delete();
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
            case "female":
            case "woman":
            case "aria":
                base = new VoicePreset("en-US-AriaNeural", "female", Locale.US, 1.08f, 1.0f);
                break;
            case "energetic":
            case "upbeat":
            case "jenny":
                base = new VoicePreset("en-US-JennyNeural", "female", Locale.US, 1.12f, 1.08f);
                break;
            case "british_female":
            case "uk_female":
            case "sonia":
                base = new VoicePreset("en-GB-SoniaNeural", "female", Locale.UK, 1.06f, 1.0f);
                break;
            case "british_male":
            case "uk_male":
            case "ryan":
                base = new VoicePreset("en-GB-RyanNeural", "male", Locale.UK, 0.94f, 1.0f);
                break;
            case "narrator":
            case "documentary":
            case "christopher":
                base = new VoicePreset("en-US-ChristopherNeural", "male", Locale.US, 0.88f, 0.96f);
                break;
            case "storyteller":
            case "warm":
            case "guy":
                base = new VoicePreset("en-US-GuyNeural", "male", Locale.US, 0.96f, 0.98f);
                break;
            case "character":
            case "cartoon":
            case "kid":
            case "playful":
            case "ana":
                base = new VoicePreset("en-US-AnaNeural", "female", Locale.US, 1.32f, 1.08f);
                break;
            case "deep":
            case "trailer":
            case "davis":
                base = new VoicePreset("en-US-DavisNeural", "male", Locale.US, 0.76f, 0.92f);
                break;
            case "robot":
            case "tech":
            case "steffan":
                base = new VoicePreset("en-US-SteffanNeural", "male", Locale.US, 0.84f, 1.06f);
                break;
            case "eric":
            case "conversational":
                base = new VoicePreset("en-US-EricNeural", "male", Locale.US, 0.98f, 1.0f);
                break;
            case "michelle":
            case "business":
                base = new VoicePreset("en-US-MichelleNeural", "female", Locale.US, 1.02f, 1.0f);
                break;
            case "male":
            case "man":
            case "andrew":
            case "":
                base = new VoicePreset("en-US-AndrewNeural", "male", Locale.US, 0.95f, 1.0f);
                break;
            default:
                String hint = key.contains("female") || key.contains("aria") || key.contains("jenny") || key.contains("sonia")
                        ? "female" : "male";
                Locale loc = key.startsWith("en-gb") ? Locale.UK : Locale.US;
                base = new VoicePreset(raw.trim(), hint, loc, 1.0f, 1.0f);
                break;
        }
        float finalPitch = pitchOverride > 0f ? Math.max(0.5f, Math.min(1.8f, pitchOverride)) : base.pitch;
        float finalRate = rateOverride > 0f ? Math.max(0.6f, Math.min(1.6f, rateOverride)) : base.rate;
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

    private static boolean synthesizeToWav(TextToSpeech tts, String text, File outFile, String uttId) throws Exception {
        if (outFile.exists()) outFile.delete();
        CountDownLatch latch = new CountDownLatch(1);
        boolean[] ok = new boolean[]{false};

        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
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
            int rate, List<float[]> strokes, float sfxVolume, float[] loop, File out) throws Exception {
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
                        while (win < windows.size() && done >= windows.get(win)[1] * rate / 1000L) win++;
                        if (!strokes.isEmpty() && win < windows.size() && done >= windows.get(win)[0] * rate / 1000L) {
                            long from = windows.get(win)[0] * rate / 1000L, to = windows.get(win)[1] * rate / 1000L;
                            float[] stroke = strokes.get(win % strokes.size());
                            float fade = Math.min(1f, Math.min(done - from, to - done) / (0.03f * rate));
                            v += stroke[(int) ((done - from) % stroke.length)] * fade * 0.25f * sfxVolume;
                        }
                        if (loop != null && loop.length > 0) {
                            duck = duck * 0.999f + (voice ? 0.06f : 0.17f) * 0.001f;
                            double edge = Math.min(1.0, Math.min(t / 0.8, (total - done) / (1.2 * rate)));
                            v += (float) (loop[(int) (done % loop.length)] * duck * edge);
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
        int ch = 1, src = rate;
        for (int p = 12; p + 8 <= all.length; ) {
            int id = bb.getInt(p), size = bb.getInt(p + 4), rest = all.length - p - 8;
            if (id == 0x20746d66 && rest >= 16) { // "fmt "
                ch = Math.max(1, bb.getShort(p + 10));
                src = Math.max(1, bb.getInt(p + 12));
            } else if (id == 0x61746164) { // "data"
                int frames = (size < 0 || size > rest ? rest : size) / (2 * ch);
                float[] pcm = new float[(int) ((long) frames * rate / src)];
                for (int i = 0; i < pcm.length; i++) {
                    pcm[i] = bb.getShort(p + 8 + (int) ((long) i * src / rate) * 2 * ch) / 32768f;
                }
                return pcm;
            }
            if (size < 0 || size > rest) break;
            p += 8 + size + (size & 1);
        }
        return null;
    }


}
