package app.buddy.assistant;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.BitmapShader;
import android.graphics.Typeface;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.view.Surface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Hardware-accelerated Whiteboard Explainer video renderer.
 * Renders SVG paths, shapes, and text stroke-by-stroke using {@link PathMeasure}, tracks a drawing hand sprite,
 * interpolates virtual camera pan/zoom across scenes, and encodes directly to H.264 MP4 via {@link MediaCodec}.
 */
final class WhiteboardRenderer {

    static final class RenderResult {
        final File outputFile;
        final long durationMs;
        final int width;
        final int height;

        RenderResult(File outputFile, long durationMs, int width, int height) {
            this.outputFile = outputFile;
            this.durationMs = durationMs;
            this.width = width;
            this.height = height;
        }
    }

    private static final class Contour {
        final PathMeasure measure;
        final float length;
        final float startX;
        final float startY;

        Contour(Path path) {
            this.measure = new PathMeasure(path, false);
            this.length = this.measure.getLength();
            float[] pos = new float[2];
            if (this.length > 0f) {
                this.measure.getPosTan(0f, pos, null);
            }
            this.startX = pos[0];
            this.startY = pos[1];
        }
    }

    private static final class WhiteboardElement {
        String type; // path, rect, circle, line, text, highlight
        Path fullPath;
        Path backdrop; // soft colour disc behind an icon
        List<Contour> contours = new ArrayList<>();
        float totalLength;
        float startX, startY;
        float endX, endY;
        String text;
        float x, y;
        float w = 100f, h = 80f;
        float maxWidth = 0f;
        float fontSize = 48f;
        Paint.Align align = Paint.Align.LEFT;
        int strokeColor = Color.parseColor("#1A1A1A");
        Integer fillColor = null;
        float strokeWidth = 5f;
        long drawMs = 1200L;
        long fillFadeMs = 300L;
        long startOffsetMs = 0L;
    }

    private static final class Scene {
        long startMs;
        long durationMs;
        float camX, camY, camZoom = 1f;
        long panMs = 500L;
        String narration = "";
        boolean fresh;
        long voiceMs;
        List<WhiteboardElement> elements = new ArrayList<>();
    }

    private WhiteboardRenderer() {
    }

    static RenderResult render(Context ctx, JSONObject storyboard, File outputMp4, File muxAudioFile) throws Exception {
        return render(ctx, storyboard, outputMp4, muxAudioFile, null);
    }

    /** One PNG per scene, showing it fully drawn. */
    static List<String> preview(Context ctx, JSONObject storyboard, File dir) throws Exception {
        check(ctx, storyboard);
        render(ctx, storyboard, null, null, dir);
        List<String> out = new ArrayList<>();
        for (int i = 1; new File(dir, "scene_" + i + ".png").isFile(); i++) {
            out.add(new File(dir, "scene_" + i + ".png").getAbsolutePath());
        }
        return out;
    }

    private static RenderResult render(Context ctx, JSONObject storyboard, File outputMp4, File muxAudioFile,
            File previewDir) throws Exception {
        int rawW = storyboard.optInt("width", 1920);
        int rawH = storyboard.optInt("height", 1080);
        boolean portrait = rawH > rawW;
        int width = Math.max(320, Math.min(portrait ? 1080 : 1920, rawW)) & ~1;
        int height = Math.max(320, Math.min(portrait ? 1920 : 1080, rawH)) & ~1;
        int fps = Math.max(15, Math.min(60, storyboard.optInt("fps", 30)));
        String theme = storyboard.optString("theme", "");
        String themeBg = "chalkboard".equals(theme) ? "#24392F" : "classic".equals(theme) ? "#FFFFFF"
                : "marker".equals(theme) ? "#FAF9F6" : storyboard.optString("backgroundColor", "#FAF9F6");
        int bgColor = parseColor(themeBg, Color.parseColor("#FAF9F6"));
        boolean paperGrain = storyboard.optBoolean("paperGrain", true);
        boolean showHand = storyboard.optBoolean("showHand", true);
        boolean subtitles = storyboard.optBoolean("subtitles", true);

        List<Scene> scenes = parseScenes(ctx, storyboard, width, height);
        if (scenes.isEmpty()) throw new IllegalArgumentException("Storyboard has no scenes.");

        long totalDurationMs = 0L;
        for (Scene s : scenes) totalDurationMs += s.durationMs;
        int totalFrames = Math.max(1, (int) Math.ceil((totalDurationMs / 1000.0) * fps));

        Bitmap paperTile = paperGrain ? createPaperTile(bgColor) : null;
        Paint paperPaint = new Paint();
        if (paperTile != null) {
            paperPaint.setShader(new BitmapShader(paperTile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        } else {
            paperPaint.setColor(bgColor);
        }

        String hand = storyboard.optString("hand", "").replaceAll("[^A-Za-z0-9_-]", "");
        Bitmap handBitmap = showHand && !"none".equals(hand) ? loadOrCreateHandBitmap(ctx, hand) : null;
        Typeface font = "chalkboard".equals(theme) || "marker".equals(theme)
                ? Typeface.create("casual", Typeface.BOLD) : loadFont(ctx);

        Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);

        Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        fillPaint.setStyle(Paint.Style.FILL);

        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setTypeface(font);

        Paint subtitleBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        subtitleBgPaint.setColor(Color.argb(190, 20, 20, 24));
        Paint subtitleTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        subtitleTextPaint.setColor(Color.WHITE);
        subtitleTextPaint.setTextSize(Math.max(24f, height * 0.03f));
        subtitleTextPaint.setTextAlign(Paint.Align.CENTER);

        if (previewDir != null) {
            Bitmap frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(frame);
            for (int i = 0; i < scenes.size(); i++) {
                Scene s = scenes.get(i);
                drawFrame(canvas, width, height, s.startMs + s.durationMs - 1, Long.MAX_VALUE / 2, scenes, paperPaint,
                        null, strokePaint, fillPaint, textPaint, subtitles, subtitleBgPaint, subtitleTextPaint,
                        new Path(), new Matrix(), new float[2], new boolean[1]);
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(new File(previewDir, "scene_" + (i + 1) + ".png"))) {
                    frame.compress(Bitmap.CompressFormat.PNG, 100, out);
                }
            }
            frame.recycle();
            return new RenderResult(previewDir, totalDurationMs, width, height);
        }

        File tempVideo = muxAudioFile != null && muxAudioFile.isFile()
                ? new File(outputMp4.getParentFile(), outputMp4.getName() + ".video.tmp.mp4")
                : outputMp4;
        if (tempVideo.exists()) tempVideo.delete();

        encodeVideo(tempVideo, width, height, fps, totalFrames, totalDurationMs, scenes, paperPaint, handBitmap,
                strokePaint, fillPaint, textPaint, subtitles, subtitleBgPaint, subtitleTextPaint);

        if (muxAudioFile != null && muxAudioFile.isFile()) {
            muxVideoAndAudio(tempVideo, muxAudioFile, outputMp4);
            tempVideo.delete();
        }

        return new RenderResult(outputMp4, totalDurationMs, width, height);
    }

    private static void encodeVideo(
            File outFile, int width, int height, int fps, int totalFrames, long totalDurationMs, List<Scene> scenes,
            Paint paperPaint, Bitmap handBitmap, Paint strokePaint, Paint fillPaint, Paint textPaint,
            boolean subtitles, Paint subtitleBgPaint, Paint subtitleTextPaint) throws Exception {

        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, width * height >= 1920 * 1080 ? 6_000_000 : 3_500_000);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);

        MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        Surface inputSurface = codec.createInputSurface();
        codec.start();

        MediaMuxer muxer = new MediaMuxer(outFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int[] trackHolder = new int[]{-1, 0, fps}; // track, frames written, fps
        boolean muxerStarted = false;
        MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();

        float[] penPos = new float[2];
        boolean[] hasPen = new boolean[1];
        Path scratchPartial = new Path();
        Matrix camMatrix = new Matrix();

        try {
            for (int frame = 0; frame < totalFrames; frame++) {
                long timeMs = (long) ((frame * 1000.0) / fps);
                Canvas canvas = inputSurface.lockCanvas(null);
                try {
                    drawFrame(canvas, width, height, timeMs, totalDurationMs, scenes, paperPaint, handBitmap,
                            strokePaint, fillPaint, textPaint, subtitles, subtitleBgPaint, subtitleTextPaint,
                            scratchPartial, camMatrix, penPos, hasPen);
                } finally {
                    inputSurface.unlockCanvasAndPost(canvas);
                }
                muxerStarted = drainEncoder(codec, muxer, bufferInfo, false, trackHolder);
            }
            codec.signalEndOfInputStream();
            drainEncoder(codec, muxer, bufferInfo, true, trackHolder);
        } finally {
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
            try { inputSurface.release(); } catch (Exception ignored) {}
            try { if (muxerStarted) muxer.stop(); } catch (Exception ignored) {}
            try { muxer.release(); } catch (Exception ignored) {}
        }
    }

    private static boolean drainEncoder(MediaCodec codec, MediaMuxer muxer, MediaCodec.BufferInfo info,
                                        boolean eos, int[] trackHolder) {
        boolean started = trackHolder[0] >= 0;
        while (true) {
            int outIndex = codec.dequeueOutputBuffer(info, eos ? 10_000 : 0);
            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!eos) break;
            } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (!started) {
                    trackHolder[0] = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    started = true;
                }
            } else if (outIndex >= 0) {
                ByteBuffer buf = codec.getOutputBuffer(outIndex);
                if (buf != null && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && started) {
                    buf.position(info.offset);
                    buf.limit(info.offset + info.size);
                    // Surface frames carry wall-clock times; stamp each by its place in the video.
                    info.presentationTimeUs = trackHolder[1]++ * 1_000_000L / trackHolder[2];
                    muxer.writeSampleData(trackHolder[0], buf, info);
                }
                codec.releaseOutputBuffer(outIndex, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
        }
        return started;
    }

    private static void drawFrame(
            Canvas canvas, int width, int height, long timeMs, long totalDurationMs, List<Scene> scenes,
            Paint paperPaint, Bitmap handBitmap, Paint strokePaint, Paint fillPaint, Paint textPaint,
            boolean subtitles, Paint subtitleBgPaint, Paint subtitleTextPaint,
            Path scratchPartial, Matrix camMatrix, float[] penPos, boolean[] hasPen) {

        canvas.drawRect(0, 0, width, height, paperPaint);

        int activeIdx = 0;
        for (int i = 0; i < scenes.size(); i++) {
            Scene s = scenes.get(i);
            if (timeMs >= s.startMs) activeIdx = i;
        }
        Scene active = scenes.get(activeIdx);
        Scene prev = activeIdx > 0 ? scenes.get(activeIdx - 1) : active;

        long sceneElapsed = Math.max(0L, timeMs - active.startMs);
        float panT = !active.fresh && active.panMs > 0 ? Math.min(1f, (float) sceneElapsed / active.panMs) : 1f;
        panT = easeInOutCubic(panT);

        float camX = lerp(prev.camX, active.camX, panT);
        float camY = lerp(prev.camY, active.camY, panT);
        float camZoom = lerp(prev.camZoom, active.camZoom, panT);

        canvas.save();
        camMatrix.reset();
        camMatrix.postTranslate(-camX, -camY);
        camMatrix.postScale(camZoom, camZoom);
        camMatrix.postTranslate(width * 0.5f, height * 0.5f);
        canvas.concat(camMatrix);

        hasPen[0] = false;

        // Draw all elements from scenes up to active (infinite canvas persistence)
        // Only recent scenes are drawn, so frame cost doesn't grow over a long video.
        // A scene without a camera starts a clean board.
        int first = activeIdx;
        while (first > Math.max(0, activeIdx - 3) && !scenes.get(first).fresh) first--;
        for (int i = first; i <= activeIdx; i++) {
            Scene s = scenes.get(i);
            long sElapsed = Math.max(0L, timeMs - s.startMs);
            for (WhiteboardElement el : s.elements) {
                long elElapsed = sElapsed - el.startOffsetMs;
                if (elElapsed <= 0L) continue;

                if ("text".equals(el.type)) {
                    drawTextElement(canvas, el, elElapsed, textPaint, i == activeIdx ? penPos : null,
                            i == activeIdx ? hasPen : null);
                } else if ("highlight".equals(el.type)) {
                    drawHighlightElement(canvas, el, elElapsed, fillPaint, i == activeIdx ? penPos : null,
                            i == activeIdx ? hasPen : null);
                } else {
                    drawVectorElement(canvas, el, elElapsed, strokePaint, fillPaint, scratchPartial,
                            i == activeIdx ? penPos : null, i == activeIdx ? hasPen : null);
                }
            }
        }

        // Smooth hand glide between elements in active scene during brief gaps
        if (handBitmap != null && !hasPen[0]) {
            long sElapsed = Math.max(0L, timeMs - active.startMs);
            WhiteboardElement prevDone = null;
            WhiteboardElement nextUp = null;
            for (WhiteboardElement el : active.elements) {
                long endMs = el.startOffsetMs + el.drawMs;
                if (sElapsed >= endMs) {
                    prevDone = el;
                } else if (sElapsed < el.startOffsetMs && nextUp == null) {
                    nextUp = el;
                }
            }
            if (prevDone != null && nextUp != null
                    && nextUp.startOffsetMs - prevDone.startOffsetMs - prevDone.drawMs <= 1500L) { // long pause: hand leaves
                long gapStart = prevDone.startOffsetMs + prevDone.drawMs;
                long gapDur = Math.max(1L, nextUp.startOffsetMs - gapStart);
                float t = easeInOutCubic(Math.min(1f, (float) (sElapsed - gapStart) / gapDur));
                penPos[0] = lerp(prevDone.endX, nextUp.startX, t);
                penPos[1] = lerp(prevDone.endY, nextUp.startY, t);
                hasPen[0] = true;
            }
        }

        // Draw hand sprite in world space at pen tip with soft drop shadow
        if (handBitmap != null && hasPen[0]) {
            float drawH = Math.min(width, height) * handSize;
            float drawW = drawH * handBitmap.getWidth() / handBitmap.getHeight();
            // Pen tip is near top-left of hand sprite (12% from left, 8% from top)
            float left = penPos[0] - drawW * handNibX;
            float top = penPos[1] - drawH * handNibY;
            Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            shadowPaint.setColor(Color.argb(38, 0, 0, 0));
            canvas.drawOval(new RectF(left + drawW * 0.22f, top + drawH * 0.25f,
                    left + drawW * 0.92f, top + drawH * 0.95f), shadowPaint);
            // Lean with the direction of the stroke, smoothly.
            float lean = Math.max(-6f, Math.min(6f, (penPos[0] - lastPenX) * 0.4f));
            handTilt = handTilt * 0.85f + lean * 0.15f;
            lastPenX = penPos[0];
            canvas.save();
            canvas.rotate(handTilt, penPos[0], penPos[1]);
            canvas.drawBitmap(handBitmap, null, new RectF(left, top, left + drawW, top + drawH), null);
            canvas.restore();
        }

        canvas.restore();

        if (subtitles && !active.narration.trim().isEmpty()) {
            drawSubtitles(canvas, width, height, active, timeMs - active.startMs, subtitleBgPaint, subtitleTextPaint);
        }

        // Subtle intro/outro fade
        float fadeAlpha = 0f;
        if (timeMs < 250L) fadeAlpha = 1f - (timeMs / 250f);
        else if (totalDurationMs > 300L && timeMs > totalDurationMs - 300L) {
            fadeAlpha = (timeMs - (totalDurationMs - 300L)) / 300f;
        }
        if (fadeAlpha > 0.01f) {
            Paint fadePaint = new Paint(paperPaint);
            fadePaint.setAlpha((int) (Math.min(1f, fadeAlpha) * 255));
            canvas.drawRect(0, 0, width, height, fadePaint);
        }
    }

    private static void drawHighlightElement(
            Canvas canvas, WhiteboardElement el, long elapsed, Paint fillPaint,
            float[] penPos, boolean[] hasPen) {
        float progress = el.drawMs > 0 ? Math.min(1f, (float) elapsed / el.drawMs) : 1f;
        int color = el.fillColor != null ? el.fillColor : Color.argb(140, 255, 241, 118);
        fillPaint.setColor(color);
        if (Color.alpha(color) == 255) fillPaint.setAlpha(140);
        float curW = el.w * progress;
        canvas.drawRoundRect(new RectF(el.x, el.y, el.x + curW, el.y + el.h), 10f, 10f, fillPaint);
        if (penPos != null && hasPen != null && progress < 1f) {
            penPos[0] = el.x + curW;
            penPos[1] = el.y + el.h * 0.5f;
            hasPen[0] = true;
        }
    }

    private static void drawVectorElement(
            Canvas canvas, WhiteboardElement el, long elapsed, Paint strokePaint, Paint fillPaint,
            Path scratch, float[] penPos, boolean[] hasPen) {

        float drawProgress = el.drawMs > 0 ? Math.min(1f, (float) elapsed / el.drawMs) : 1f;

        // Fill fades in after stroke finishes
        if (el.fillColor != null && drawProgress >= 1f) {
            long fillElapsed = elapsed - el.drawMs;
            float fillAlpha = el.fillFadeMs > 0 ? Math.min(1f, (float) fillElapsed / el.fillFadeMs) : 1f;
            fillPaint.setColor(el.fillColor);
            fillPaint.setAlpha((int) (Color.alpha(el.fillColor) * fillAlpha));
            canvas.drawPath(el.backdrop != null ? el.backdrop : el.fullPath, fillPaint);
        }

        strokePaint.setColor(el.strokeColor);
        strokePaint.setStrokeWidth(el.strokeWidth);

        if (drawProgress >= 1f) {
            canvas.drawPath(el.fullPath, strokePaint);
            return;
        }

        float targetDist = el.totalLength * (0.6f * drawProgress + 0.4f * easeInOutCubic(drawProgress));
        float accum = 0f;
        for (Contour c : el.contours) {
            if (accum + c.length <= targetDist) {
                scratch.reset();
                c.measure.getSegment(0f, c.length, scratch, true);
                canvas.drawPath(scratch, strokePaint);
                accum += c.length;
            } else {
                float localDist = Math.max(0f, targetDist - accum);
                scratch.reset();
                c.measure.getSegment(0f, localDist, scratch, true);
                canvas.drawPath(scratch, strokePaint);
                if (penPos != null && hasPen != null) {
                    c.measure.getPosTan(localDist, penPos, null);
                    hasPen[0] = true;
                }
                break;
            }
        }
    }

    private static void drawTextElement(
            Canvas canvas, WhiteboardElement el, long elapsed, Paint textPaint,
            float[] penPos, boolean[] hasPen) {
        if (el.text == null || el.text.isEmpty()) return;
        textPaint.setColor(el.strokeColor);
        textPaint.setTextSize(el.fontSize);
        // Always reveal from the left: the full line's left edge is computed below.
        textPaint.setTextAlign(Paint.Align.LEFT);

        float progress = el.drawMs > 0 ? Math.min(1f, (float) elapsed / el.drawMs) : 1f;
        String[] lines = wrapText(el.text, textPaint, el.maxWidth);
        float lineHeight = el.fontSize * 1.25f;
        int totalChars = 0;
        for (String l : lines) totalChars += l.length();
        int visibleChars = (int) (totalChars * progress);
        float glyphPart = totalChars * progress - visibleChars;

        int charsLeft = visibleChars;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            float ly = el.y + i * lineHeight;
            float lineW = textPaint.measureText(line);
            float left = el.align == Paint.Align.CENTER ? el.x - lineW * 0.5f
                    : (el.align == Paint.Align.RIGHT ? el.x - lineW : el.x);
            if (charsLeft >= line.length()) {
                canvas.drawText(line, left, ly, textPaint);
                charsLeft -= line.length();
            } else {
                String sub = line.substring(0, charsLeft);
                canvas.drawText(sub, left, ly, textPaint);
                // Trace the next letter's outline; it fills once complete.
                Path glyph = new Path();
                textPaint.getTextPath(line, charsLeft, charsLeft + 1, left + textPaint.measureText(sub), ly, glyph);
                Paint outline = new Paint(textPaint);
                outline.setStyle(Paint.Style.STROKE);
                outline.setStrokeWidth(el.fontSize * 0.04f);
                float total = 0f;
                PathMeasure pm = new PathMeasure(glyph, false);
                do { total += pm.getLength(); } while (pm.nextContour());
                float target = total * glyphPart;
                pm.setPath(glyph, false);
                float[] tip = {left + textPaint.measureText(sub), ly};
                do {
                    float part = Math.min(target, pm.getLength());
                    if (part <= 0f) break;
                    Path seg = new Path();
                    pm.getSegment(0f, part, seg, true);
                    canvas.drawPath(seg, outline);
                    pm.getPosTan(part, tip, null);
                    target -= part;
                } while (pm.nextContour());
                if (penPos != null && hasPen != null) {
                    penPos[0] = tip[0];
                    penPos[1] = tip[1];
                    hasPen[0] = true;
                }
                break;
            }
        }
    }

    /** Shows the narration a phrase at a time, on at most about two lines. */
    private static void drawSubtitles(Canvas canvas, int width, int height, Scene scene, long elapsed,
            Paint bgPaint, Paint textPaint) {
        String[] words = scene.narration.trim().split("\\s+");
        int at = (int) Math.min(words.length - 1, elapsed * words.length / Math.max(1L, scene.voiceMs));
        int from = at / 8 * 8;
        String phrase = android.text.TextUtils.join(" ",
                java.util.Arrays.copyOfRange(words, from, Math.min(words.length, from + 8)));
        String[] lines = wrapText(phrase, textPaint, width * 0.84f);
        float lineH = textPaint.getTextSize() * 1.3f, widest = 0f;
        for (String l : lines) widest = Math.max(widest, textPaint.measureText(l));
        float cx = width * 0.5f, bottom = height * 0.93f, top = bottom - lines.length * lineH - 20f;
        canvas.drawRoundRect(new RectF(cx - widest * 0.5f - 28f, top, cx + widest * 0.5f + 28f, bottom), 18f, 18f, bgPaint);
        for (int i = 0; i < lines.length; i++) {
            canvas.drawText(lines[i], cx, top + (i + 1) * lineH - 4f, textPaint);
        }
    }

    private static final long GAP_MS = 100L;

    /** Rejects a bad storyboard before any slow work starts. */
    static void check(Context ctx, JSONObject storyboard) {
        parseScenes(ctx, storyboard, 1920, 1080);
        int target = storyboard.optInt("targetSeconds", 0);
        if (target <= 0) return;
        JSONArray arr = storyboard.optJSONArray("scenes");
        int words = 0;
        for (int i = 0; arr != null && i < arr.length(); i++) {
            JSONObject s = arr.optJSONObject(i);
            String n = s == null ? "" : s.optString("narration", "").trim();
            if (!n.isEmpty()) words += n.split("\\s+").length;
        }
        int wanted = (int) Math.round(target * 2.5 * storyboard.optDouble("speechRate", 1.0));
        if (words < wanted * 0.9 || words > wanted * 1.1) {
            throw new IllegalArgumentException("narration has " + words + " words; a " + target
                    + " second video needs about " + wanted + ". Rewrite the narration to that length.");
        }
    }

    /** {start, draw, fill fade} of one element; audio and video both use this. */
    private static long[] timing(JSONObject eo, long cursor) {
        String fill = !eo.isNull("fillColor") ? eo.optString("fillColor", "") : eo.isNull("fill_color") ? "" : eo.optString("fill_color", "");
        long draw = Math.max(100L, eo.optLong("drawMs", eo.optLong("draw_ms", 1200L)));
        boolean autoFill = "icon".equalsIgnoreCase(eo.optString("type")) && !eo.has("fillColor") && !eo.has("fill_color");
        long fade = fill.isEmpty() && !autoFill ? 0L : Math.max(0L, eo.optLong("fillFadeMs", eo.optLong("fill_fade_ms", 300L)));
        long start = eo.has("delayMs") ? Math.max(0L, eo.optLong("delayMs"))
                : eo.has("delay_ms") ? Math.max(0L, eo.optLong("delay_ms")) : cursor;
        return new long[]{start, draw, fade};
    }

    /** {start, end} of each element's drawing within its scene, for the marker sound. */
    static List<long[]> strokeWindows(JSONObject scene, long panMs) {
        List<long[]> out = new ArrayList<>();
        JSONArray els = scene.optJSONArray("elements");
        long cursor = panMs;
        for (int j = 0; els != null && j < els.length(); j++) {
            JSONObject eo = els.optJSONObject(j);
            if (eo == null) continue;
            long[] t = timing(eo, cursor);
            out.add(new long[]{t[0], t[0] + t[1]});
            cursor = t[0] + t[1] + t[2] + GAP_MS;
        }
        return out;
    }

    static long elementsEndMs(JSONObject scene, long panMs) {
        JSONArray els = scene.optJSONArray("elements");
        long cursor = panMs, maxEnd = panMs;
        for (int j = 0; els != null && j < els.length(); j++) {
            JSONObject eo = els.optJSONObject(j);
            if (eo == null) continue;
            long[] t = timing(eo, cursor);
            long end = t[0] + t[1] + t[2];
            cursor = end + GAP_MS;
            maxEnd = Math.max(maxEnd, end);
        }
        return maxEnd;
    }

    private static List<Scene> parseScenes(Context ctx, JSONObject storyboard, int width, int height) {
        List<Scene> list = new ArrayList<>();
        JSONArray arr = storyboard.optJSONArray("scenes");
        if (arr == null) return list;

        long runningStart = 0L;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) continue;
            Scene s = new Scene();
            s.startMs = runningStart;
            s.narration = obj.optString("narration", "");
            s.fresh = obj.optJSONObject("camera") == null;

            JSONObject cam = obj.optJSONObject("camera");
            if (cam != null) {
                s.camX = (float) cam.optDouble("x", width * 0.5);
                s.camY = (float) cam.optDouble("y", height * 0.5);
                s.camZoom = (float) cam.optDouble("zoom", 1.0);
                s.panMs = Math.max(0L, cam.optLong("panMs", 500L));
            } else {
                s.camX = width * 0.5f;
                s.camY = height * 0.5f;
                s.camZoom = 1f;
            }

            long autoCursor = s.panMs;
            long maxElEnd = autoCursor;
            JSONArray els = obj.optJSONArray("elements");
            if (els != null) {
                for (int j = 0; j < els.length(); j++) {
                    JSONObject eo = els.optJSONObject(j);
                    if (eo == null) continue;
                    WhiteboardElement el;
                    try {
                        el = parseElement(ctx, eo, autoCursor);
                    } catch (Exception e) {
                        throw new IllegalArgumentException("Scene " + (i + 1) + ", element " + (j + 1) + ": " + e.getMessage());
                    }
                    if ("chalkboard".equals(storyboard.optString("theme"))
                            && Color.red(el.strokeColor) + Color.green(el.strokeColor) + Color.blue(el.strokeColor) < 240) {
                        el.strokeColor = Color.parseColor("#F2F2EC");
                    }
                    if ("text".equals(el.type) && (el.maxWidth <= 0f || el.maxWidth > width * 0.9f)) {
                        el.maxWidth = width * 0.9f; // safe margin
                    }
                    s.elements.add(el);
                    long end = el.startOffsetMs + el.drawMs + (el.fillColor != null ? el.fillFadeMs : 0L);
                    autoCursor = end + GAP_MS;
                    if (end > maxElEnd) maxElEnd = end;
                }
            }

            long requestedDur = obj.optLong("durationMs", 0L);
            s.durationMs = Math.max(1500L, Math.max(requestedDur, maxElEnd + 400L));
            s.voiceMs = obj.optLong("voiceMs", 0L) > 0 ? obj.optLong("voiceMs") : s.durationMs;
            runningStart += s.durationMs;
            list.add(s);
        }
        return list;
    }

    private static WhiteboardElement parseElement(Context ctx, JSONObject eo, long defaultOffset) throws Exception {
        WhiteboardElement el = new WhiteboardElement();
        String typeRaw = eo.optString("type", "path").toLowerCase(java.util.Locale.ROOT);
        if ("rectangle".equals(typeRaw) || "box".equals(typeRaw)) typeRaw = "rect";
        else if ("ellipse".equals(typeRaw)) typeRaw = "circle";
        el.type = typeRaw;

        el.x = (float) eo.optDouble("x", eo.optDouble("cx", 0.0));
        el.y = (float) eo.optDouble("y", eo.optDouble("cy", 0.0));
        el.w = (float) eo.optDouble("width", eo.optDouble("w", 100.0));
        el.h = (float) eo.optDouble("height", eo.optDouble("h", 80.0));
        el.maxWidth = (float) eo.optDouble("maxWidth", 0.0);
        el.fontSize = (float) eo.optDouble("font_size", eo.optDouble("fontSize", 48.0));
        el.strokeWidth = (float) eo.optDouble("strokeWidth", eo.optDouble("stroke_width", 5.0));

        String rawColor = eo.optString("color", eo.optString("strokeColor", "#1A1A1A"));
        el.strokeColor = parseColor(rawColor, Color.parseColor("#1A1A1A"));
        if (eo.has("fillColor") && !eo.isNull("fillColor")) {
            String fc = eo.optString("fillColor", "");
            if (!fc.isEmpty()) el.fillColor = parseColor(fc, Color.TRANSPARENT);
        } else if (eo.has("fill_color") && !eo.isNull("fill_color")) {
            String fc = eo.optString("fill_color", "");
            if (!fc.isEmpty()) el.fillColor = parseColor(fc, Color.TRANSPARENT);
        }
        long[] t = timing(eo, defaultOffset);
        el.startOffsetMs = t[0];
        el.drawMs = t[1];
        el.fillFadeMs = t[2];

        String alignStr = eo.optString("align", "left");
        if ("center".equalsIgnoreCase(alignStr)) el.align = Paint.Align.CENTER;
        else if ("right".equalsIgnoreCase(alignStr)) el.align = Paint.Align.RIGHT;

        if ("text".equals(el.type)) {
            el.text = eo.optString("text", eo.optString("label", ""));
            if (el.text.trim().isEmpty()) throw new IllegalArgumentException("text is empty");
            el.startX = el.x;
            el.startY = el.y;
            el.endX = el.x + 120f;
            el.endY = el.y;
            return el;
        }
        if ("highlight".equals(el.type)) {
            el.startX = el.x;
            el.startY = el.y + el.h * 0.5f;
            el.endX = el.x + el.w;
            el.endY = el.y + el.h * 0.5f;
            return el;
        }

        Path p;
        switch (el.type) {
            case "rect":
                p = SvgPathParser.rect(el.x, el.y, el.w, el.h, (float) eo.optDouble("rx", 0));
                break;
            case "circle":
                float radius = (float) eo.optDouble("radius", eo.optDouble("r", Math.min(el.w, el.h) * 0.5));
                p = SvgPathParser.circle(el.x, el.y, radius);
                break;
            case "line":
                p = SvgPathParser.line((float) eo.optDouble("x1", el.x), (float) eo.optDouble("y1", el.y),
                        (float) eo.optDouble("x2", el.x + el.w), (float) eo.optDouble("y2", el.y));
                break;
            case "icon":
                float size = (float) eo.optDouble("size", 300.0);
                p = WhiteboardIcons.path(ctx, eo.optString("name", ""), el.x, el.y, size);
                if (el.fillColor == null && !eo.has("fillColor") && !eo.has("fill_color")) {
                    String[] pastels = {"#FFE082", "#90CAF9", "#A5D6A7", "#FFAB91", "#CE93D8"};
                    el.fillColor = Color.parseColor(pastels[Math.floorMod(eo.optString("name").hashCode(), pastels.length)]);
                }
                el.backdrop = SvgPathParser.circle(el.x + size * 0.5f, el.y + size * 0.5f, size * 0.66f);
                break;
            case "path":
                p = SvgPathParser.parse(eo.optString("d", eo.optString("pathData", "")));
                float scale = (float) eo.optDouble("scale", 1.0);
                if (scale != 1f || el.x != 0f || el.y != 0f) {
                    Matrix m = new Matrix();
                    m.postScale(scale, scale);
                    m.postTranslate(el.x, el.y);
                    p.transform(m);
                }
                break;
            default:
                throw new IllegalArgumentException("unknown type \"" + el.type + "\"");
        }

        el.fullPath = p;
        PathMeasure pm = new PathMeasure(p, false);
        float total = 0f;
        do {
            Path sub = new Path();
            float len = pm.getLength();
            if (len > 0f) {
                pm.getSegment(0f, len, sub, true);
                Contour c = new Contour(sub);
                el.contours.add(c);
                total += c.length;
            }
        } while (pm.nextContour());
        el.totalLength = total;
        if (el.contours.isEmpty()) throw new IllegalArgumentException(el.type + " draws nothing (empty path or zero size)");
        if (!el.contours.isEmpty()) {
            Contour first = el.contours.get(0);
            Contour last = el.contours.get(el.contours.size() - 1);
            el.startX = first.startX;
            el.startY = first.startY;
            float[] endPos = new float[2];
            if (last.length > 0f) last.measure.getPosTan(last.length, endPos, null);
            el.endX = endPos[0];
            el.endY = endPos[1];
        } else {
            el.startX = el.x;
            el.startY = el.y;
            el.endX = el.x + el.w;
            el.endY = el.y + el.h;
        }
        return el;
    }

    private static String[] wrapText(String text, Paint paint, float maxWidth) {
        if (maxWidth <= 0f) return text.split("\n");
        List<String> out = new ArrayList<>();
        for (String rawLine : text.split("\n")) {
            String[] words = rawLine.split(" ");
            StringBuilder cur = new StringBuilder();
            for (String w : words) {
                String cand = cur.length() == 0 ? w : cur + " " + w;
                if (paint.measureText(cand) > maxWidth && cur.length() > 0) {
                    out.add(cur.toString());
                    cur = new StringBuilder(w);
                } else {
                    cur = new StringBuilder(cand);
                }
            }
            out.add(cur.toString());
        }
        return out.toArray(new String[0]);
    }

    private static void muxVideoAndAudio(File videoFile, File audioFile, File outFile) throws Exception {
        MediaExtractor videoExtractor = new MediaExtractor();
        MediaExtractor audioExtractor = new MediaExtractor();
        MediaMuxer muxer = new MediaMuxer(outFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try {
            videoExtractor.setDataSource(videoFile.getAbsolutePath());
            audioExtractor.setDataSource(audioFile.getAbsolutePath());

            int vSrc = selectTrack(videoExtractor, "video/");
            int aSrc = selectTrack(audioExtractor, "audio/");
            if (vSrc < 0) throw new IllegalStateException("No video track in temp file");

            int vOut = muxer.addTrack(videoExtractor.getTrackFormat(vSrc));
            int aOut = aSrc >= 0 ? muxer.addTrack(audioExtractor.getTrackFormat(aSrc)) : -1;
            muxer.start();

            copySamples(videoExtractor, muxer, vOut);
            if (aOut >= 0) copySamples(audioExtractor, muxer, aOut);
        } finally {
            try { videoExtractor.release(); } catch (Exception ignored) {}
            try { audioExtractor.release(); } catch (Exception ignored) {}
            try { muxer.stop(); } catch (Exception ignored) {}
            try { muxer.release(); } catch (Exception ignored) {}
        }
    }

    private static int selectTrack(MediaExtractor ex, String prefix) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            String mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(prefix)) {
                ex.selectTrack(i);
                return i;
            }
        }
        return -1;
    }

    private static void copySamples(MediaExtractor ex, MediaMuxer muxer, int outTrack) {
        ByteBuffer buf = ByteBuffer.allocate(4 * 1024 * 1024);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            int size = ex.readSampleData(buf, 0);
            if (size < 0) break;
            info.offset = 0;
            info.size = size;
            info.presentationTimeUs = ex.getSampleTime();
            int sampleFlags = ex.getSampleFlags();
            int codecFlags = 0;
            if ((sampleFlags & MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                codecFlags |= MediaCodec.BUFFER_FLAG_KEY_FRAME;
            }
            if ((sampleFlags & MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
                codecFlags |= MediaCodec.BUFFER_FLAG_PARTIAL_FRAME;
            }
            info.flags = codecFlags;
            muxer.writeSampleData(outTrack, buf, info);
            ex.advance();
        }
    }

    private static Bitmap createPaperTile(int baseColor) {
        Bitmap bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        Random rnd = new Random(42L);
        int r = Color.red(baseColor);
        int g = Color.green(baseColor);
        int b = Color.blue(baseColor);
        for (int y = 0; y < 128; y++) {
            for (int x = 0; x < 128; x++) {
                int delta = rnd.nextInt(7) - 3;
                bmp.setPixel(x, y, Color.rgb(
                        Math.max(0, Math.min(255, r + delta)),
                        Math.max(0, Math.min(255, g + delta)),
                        Math.max(0, Math.min(255, b + delta))));
            }
        }
        return bmp;
    }

    // Where the marker tip sits in the hand picture, and the picture's height relative to the frame.
    private static float handNibX, handNibY, handSize, handTilt, lastPenX;

    private static Bitmap loadOrCreateHandBitmap(Context ctx, String name) {
        String base = "whiteboard/" + (name.isEmpty() ? "hand" : "hands/" + name);
        handNibX = 0.12f;
        handNibY = 0.08f;
        handSize = 0.5f;
        try (InputStream in = WhiteboardAssets.open(ctx, base + ".png")) {
            Bitmap b = BitmapFactory.decodeStream(in);
            try (InputStream meta = WhiteboardAssets.open(ctx, base + ".json")) {
                byte[] bytes = new byte[2048];
                int n = meta.read(bytes);
                JSONObject o = new JSONObject(new String(bytes, 0, Math.max(0, n), "UTF-8"));
                handNibX = (float) o.optDouble("nibX", handNibX);
                handNibY = (float) o.optDouble("nibY", handNibY);
                handSize = (float) o.optDouble("size", handSize);
            } catch (Exception ignored) {
            }
            if (b != null) return b;
        } catch (Exception ignored) {
        }
        handSize = 0.2f;
        // Clean vector fallback: marker pen + stylized hand silhouette
        Bitmap bmp = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        // Marker nib at (31, 21) -> ~12% width, 8% height
        p.setColor(Color.parseColor("#111111"));
        Path nib = new Path();
        nib.moveTo(26, 18);
        nib.lineTo(44, 28);
        nib.lineTo(36, 40);
        nib.lineTo(22, 26);
        nib.close();
        c.drawPath(nib, p);

        // Marker body
        p.setColor(Color.parseColor("#2B2F3A"));
        c.save();
        c.rotate(38f, 38f, 34f);
        c.drawRoundRect(new RectF(36, 20, 175, 48), 8f, 8f, p);
        p.setColor(Color.parseColor("#E53935"));
        c.drawRect(130, 20, 165, 48, p);
        c.restore();

        // Stylized hand holding the marker
        p.setColor(Color.parseColor("#F5CBA7"));
        c.drawOval(new RectF(78, 58, 220, 190), p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(4f);
        p.setColor(Color.parseColor("#C68B59"));
        c.drawOval(new RectF(78, 58, 220, 190), p);

        return bmp;
    }

    private static Typeface loadFont(Context ctx) {
        try {
            return Typeface.createFromAsset(ctx.getAssets(), "fonts/Geist.ttf");
        } catch (Exception ignored) {
            return Typeface.DEFAULT_BOLD;
        }
    }

    private static int parseColor(String hex, int fallback) {
        if (hex == null || hex.trim().isEmpty()) return fallback;
        String h = hex.trim().toLowerCase(java.util.Locale.ROOT);
        try {
            if ("transparent".equals(h)) return Color.TRANSPARENT;
            if ("black".equals(h)) return Color.BLACK;
            if ("white".equals(h)) return Color.WHITE;
            if ("red".equals(h)) return Color.RED;
            if ("green".equals(h)) return Color.GREEN;
            if ("blue".equals(h)) return Color.BLUE;
            if ("yellow".equals(h) || "gold".equals(h)) return Color.YELLOW;
            if ("cyan".equals(h)) return Color.CYAN;
            if ("magenta".equals(h)) return Color.MAGENTA;
            if ("gray".equals(h) || "grey".equals(h)) return Color.GRAY;
            if ("lightgray".equals(h) || "lightgrey".equals(h)) return Color.LTGRAY;
            if ("darkgray".equals(h) || "darkgrey".equals(h)) return Color.DKGRAY;
            if (!h.startsWith("#")) h = "#" + h;
            return Color.parseColor(h);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float easeInOutCubic(float t) {
        return t < 0.5f ? 4f * t * t * t : 1f - (float) Math.pow(-2f * t + 2f, 3) / 2f;
    }
}
