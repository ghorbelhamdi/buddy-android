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

        boolean markerSfx = storyboard.optBoolean("markerSfx", true);
        boolean ambientMusic = storyboard.optBoolean("ambientMusic", true);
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
                long maxElEnd = estimateElementsEndMs(s, panMs);
                long existingDur = s.optLong("durationMs", 0L);
                long finalDur = Math.max(1500L, Math.max(existingDur, Math.max(ttsDurMs + 550L, maxElEnd + 400L)));
                s.put("durationMs", finalDur);

                if (markerSfx && maxElEnd > panMs) {
                    drawWindowsMs.add(new long[]{cursorMs + panMs, cursorMs + maxElEnd});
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

        byte[] timelinePcm = buildMixedTimelinePcm(
                wavFiles, sceneStartsMs, drawWindowsMs, totalMs, sampleRate, channels, markerSfx, ambientMusic);
        encodePcmToAac(timelinePcm, sampleRate, channels, outM4a);
        return outM4a.isFile() ? outM4a : null;
    }

    private static long estimateElementsEndMs(JSONObject scene, long panMs) {
        JSONArray els = scene.optJSONArray("elements");
        if (els == null) return panMs;
        long cursor = panMs;
        long maxEnd = panMs;
        for (int j = 0; j < els.length(); j++) {
            JSONObject eo = els.optJSONObject(j);
            if (eo == null) continue;
            long drawMs = Math.max(100L, eo.optLong("drawMs", 1200L));
            long fillMs = eo.has("fillColor") && !eo.isNull("fillColor")
                    ? Math.max(0L, eo.optLong("fillFadeMs", 300L)) : 0L;
            long start = eo.has("delayMs") ? Math.max(0L, eo.optLong("delayMs")) : cursor;
            long end = start + drawMs + fillMs;
            cursor = end + 120L;
            if (end > maxEnd) maxEnd = end;
        }
        return maxEnd;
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
            String fullCmd = "echo '" + b64 + "' | base64 -d | " + cmd
                    + " && cat /tmp/wb_tts.wav > '" + outWav.getAbsolutePath().replace("'", "'\\''") + "'"
                    + " && rm -f /tmp/wb_tts.mp3 /tmp/wb_tts.wav";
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

    private static byte[] readWavPcm(File wavFile) {
        try (FileInputStream in = new FileInputStream(wavFile)) {
            byte[] hdr = new byte[44];
            if (in.read(hdr) < 44) return new byte[0];
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (Exception e) {
            return new byte[0];
        }
    }

    private static byte[] buildMixedTimelinePcm(
            List<File> wavFiles, List<Long> startsMs, List<long[]> drawWindowsMs,
            long totalMs, int sampleRate, int channels, boolean markerSfx, boolean ambientMusic) {

        int totalSamples = (int) ((totalMs * sampleRate) / 1000L);
        float[] mix = new float[totalSamples * channels];
        boolean[] voiceActive = new boolean[totalSamples];

        // 1. Place narration clips
        for (int i = 0; i < wavFiles.size(); i++) {
            File w = wavFiles.get(i);
            if (w == null || !w.isFile()) continue;
            byte[] pcm = readWavPcm(w);
            int sampleOffset = (int) ((startsMs.get(i) * sampleRate) / 1000L);
            int numSamples = Math.min(pcm.length / (2 * channels), totalSamples - sampleOffset);
            ByteBuffer bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
            for (int s = 0; s < numSamples; s++) {
                float peak = 0f;
                for (int c = 0; c < channels; c++) {
                    short val = bb.getShort();
                    float f = val / 32768f;
                    mix[(sampleOffset + s) * channels + c] += f;
                    peak = Math.max(peak, Math.abs(f));
                }
                if (peak > 0.015f) voiceActive[sampleOffset + s] = true;
            }
        }

        // 2. Mix subtle procedural marker-scribble SFX during drawing windows
        if (markerSfx && !drawWindowsMs.isEmpty()) {
            Random rnd = new Random(1337L);
            float lp = 0f;
            for (long[] win : drawWindowsMs) {
                int s0 = Math.max(0, (int) ((win[0] * sampleRate) / 1000L));
                int s1 = Math.min(totalSamples, (int) ((win[1] * sampleRate) / 1000L));
                for (int s = s0; s < s1; s++) {
                    float tSec = (float) s / sampleRate;
                    // Soft rhythmic stroke envelope (~6 Hz pen strokes)
                    float env = 0.5f + 0.5f * (float) Math.sin(2.0 * Math.PI * 6.5 * tSec);
                    float white = (rnd.nextFloat() * 2f - 1f);
                    lp = lp * 0.82f + white * 0.18f;
                    float sfx = lp * env * 0.045f;
                    for (int c = 0; c < channels; c++) {
                        mix[s * channels + c] += sfx;
                    }
                }
            }
        }

        // 3. Mix gentle ambient pad with automatic voiceover ducking
        if (ambientMusic) {
            double[] freqs = {261.63, 329.63, 392.00, 493.88}; // Cmaj7 warm pad
            float duckGain = 0.08f;
            for (int s = 0; s < totalSamples; s++) {
                float targetGain = voiceActive[s] ? 0.032f : 0.085f;
                duckGain = duckGain * 0.999f + targetGain * 0.001f;
                double t = (double) s / sampleRate;
                double pad = 0.0;
                for (double f : freqs) {
                    pad += Math.sin(2.0 * Math.PI * f * t);
                }
                // Gentle fade-in (0.8s) and fade-out (1.2s)
                float edge = 1f;
                if (t < 0.8) edge = (float) (t / 0.8);
                double rem = (totalSamples - s) / (double) sampleRate;
                if (rem < 1.2) edge = Math.min(edge, (float) (rem / 1.2));

                float sample = (float) (pad * 0.25) * duckGain * Math.max(0f, edge);
                for (int c = 0; c < channels; c++) {
                    mix[s * channels + c] += sample;
                }
            }
        }

        // 4. Soft limiter & convert back to 16-bit PCM
        byte[] out = new byte[totalSamples * channels * 2];
        ByteBuffer outBb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : mix) {
            float clamped = Math.max(-0.98f, Math.min(0.98f, v));
            outBb.putShort((short) (clamped * 32767f));
        }
        return out;
    }

    private static void encodePcmToAac(byte[] pcm, int sampleRate, int channels, File outM4a) throws Exception {
        if (outM4a.exists()) outM4a.delete();
        MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        format.setInteger(MediaFormat.KEY_BIT_RATE, 96_000);
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);

        MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        codec.start();

        MediaMuxer muxer = new MediaMuxer(outM4a.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int audioTrack = -1;
        boolean muxerStarted = false;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

        int bytesPerSample = 2 * channels;
        int offset = 0;
        long totalSamples = 0L;
        boolean inputDone = false;

        try {
            while (true) {
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(5_000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        if (inBuf != null) {
                            inBuf.clear();
                            if (offset >= pcm.length) {
                                codec.queueInputBuffer(inIdx, 0, 0,
                                        (totalSamples * 1_000_000L) / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                int chunk = Math.min(inBuf.remaining(), pcm.length - offset);
                                chunk = (chunk / bytesPerSample) * bytesPerSample;
                                inBuf.put(pcm, offset, chunk);
                                long ptsUs = (totalSamples * 1_000_000L) / sampleRate;
                                codec.queueInputBuffer(inIdx, 0, chunk, ptsUs, 0);
                                offset += chunk;
                                totalSamples += chunk / bytesPerSample;
                            }
                        }
                    }
                }

                int outIdx = codec.dequeueOutputBuffer(info, 5_000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxerStarted) {
                        audioTrack = muxer.addTrack(codec.getOutputFormat());
                        muxer.start();
                        muxerStarted = true;
                    }
                } else if (outIdx >= 0) {
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if (outBuf != null && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                            && info.size > 0 && muxerStarted) {
                        outBuf.position(info.offset);
                        outBuf.limit(info.offset + info.size);
                        muxer.writeSampleData(audioTrack, outBuf, info);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
        } finally {
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
            try { if (muxerStarted) muxer.stop(); } catch (Exception ignored) {}
            try { muxer.release(); } catch (Exception ignored) {}
        }
    }
}
