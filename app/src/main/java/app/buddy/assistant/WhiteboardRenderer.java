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
        String role = "body"; // title, header, body, label, caption
        String emphasis = ""; // bold, italic, uppercase, accent, highlight
        boolean uppercase;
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
        boolean mark; // ring, underline or arrow: meant to touch other elements
    }

    private static final class Scene {
        long startMs;
        long durationMs;
        float camX, camY, camZoom = 1f;
        float offX, offY; // set when a panned scene was written in screen coordinates
        long panMs = 500L;
        String narration = "";
        boolean fresh;
        long voiceMs;
        List<long[]> wordTimes = new ArrayList<>();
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
        String tool = storyboard.optString("tool", "hand");
        Bitmap handBitmap = null;
        if (showHand && !"none".equals(hand) && !"none".equals(tool)) {
            handBitmap = "pencil".equals(tool) || "marker".equals(tool)
                    ? toolBitmap("pencil".equals(tool)) : loadOrCreateHandBitmap(ctx, hand);
        }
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

        boolean finished = false;
        try {
            encodeVideo(tempVideo, width, height, fps, totalFrames, totalDurationMs, scenes, paperPaint, handBitmap,
                    strokePaint, fillPaint, textPaint, subtitles, subtitleBgPaint, subtitleTextPaint);

            if (muxAudioFile != null && muxAudioFile.isFile()) {
                muxVideoAndAudio(tempVideo, muxAudioFile, outputMp4);
                tempVideo.delete();
            }
            finished = true;
        } finally {
            if (!finished) { // failed or cancelled: leave no partial files
                tempVideo.delete();
                outputMp4.delete();
            }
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
                WhiteboardJobs.checkpoint(frame, totalFrames);
                long timeMs = (long) ((frame * 1000.0) / fps);
                if (WhiteboardJobs.previewDue()) { // a small copy of this frame for the queue page
                    android.graphics.Bitmap full = android.graphics.Bitmap.createBitmap(width, height,
                            android.graphics.Bitmap.Config.ARGB_8888);
                    drawFrame(new Canvas(full), width, height, timeMs, totalDurationMs, scenes, paperPaint, handBitmap,
                            strokePaint, fillPaint, textPaint, subtitles, subtitleBgPaint, subtitleTextPaint,
                            scratchPartial, camMatrix, penPos, hasPen);
                    WhiteboardJobs.preview(full);
                    full.recycle();
                }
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
            canvas.save();
            canvas.translate(s.offX, s.offY);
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
            canvas.restore();
        }

        // Smooth hand glide between elements in active scene during brief gaps
        if (handBitmap != null && !hasPen[0]) {
            long sElapsed = Math.max(0L, timeMs - active.startMs);
            WhiteboardElement prevDone = null;
            WhiteboardElement nextUp = null;
            for (WhiteboardElement el : active.elements) {
                long endMs = el.startOffsetMs + el.drawMs + (el.fillColor != null ? el.fillFadeMs : 0L);
                if (sElapsed >= endMs) {
                    prevDone = el;
                } else if (sElapsed < el.startOffsetMs && nextUp == null) {
                    nextUp = el;
                }
            }
            if (prevDone != null && nextUp != null
                    && nextUp.startOffsetMs - prevDone.startOffsetMs - prevDone.drawMs
                    - (prevDone.fillColor != null ? prevDone.fillFadeMs : 0L) <= 1500L) { // long pause: hand leaves
                long gapStart = prevDone.startOffsetMs + prevDone.drawMs
                        + (prevDone.fillColor != null ? prevDone.fillFadeMs : 0L);
                long gapDur = Math.max(1L, nextUp.startOffsetMs - gapStart);
                float t = easeInOutCubic(Math.min(1f, (float) (sElapsed - gapStart) / gapDur));
                penPos[0] = lerp(prevDone.endX, nextUp.startX, t);
                penPos[1] = lerp(prevDone.endY, nextUp.startY, t);
                hasPen[0] = true;
            }
        }

        if (hasPen[0]) { // pen positions are in the scene's own coordinates
            penPos[0] += active.offX;
            penPos[1] += active.offY;
        }

        // Draw hand sprite in world space at pen tip with soft drop shadow
        if (handBitmap != null && hasPen[0]) {
            float drawH = Math.min(width, height) * handSize;
            float drawW = drawH * handBitmap.getWidth() / handBitmap.getHeight();
            // Pen tip is near top-left of hand sprite (12% from left, 8% from top)
            float left = penPos[0] - drawW * handNibX;
            float top = penPos[1] - drawH * handNibY;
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

        // The marker colors the shape in once its outline is finished
        if (el.fillColor != null && drawProgress >= 1f) {
            long fillElapsed = elapsed - el.drawMs;
            float fillProgress = el.fillFadeMs > 0 ? Math.min(1f, (float) fillElapsed / el.fillFadeMs) : 1f;
            Path shape = el.backdrop != null ? el.backdrop : el.fullPath;
            fillPaint.setColor(el.fillColor);
            if (fillProgress >= 1f) canvas.drawPath(shape, fillPaint);
            else colorIn(canvas, shape, fillProgress, fillPaint, scratch, penPos, hasPen);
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

    /** Back-and-forth marker strokes, clipped to the shape, with the tip at the end of the last one. */
    private static void colorIn(Canvas canvas, Path shape, float progress, Paint paint, Path scratch,
            float[] penPos, boolean[] hasPen) {
        RectF box = new RectF();
        shape.computeBounds(box, true);
        int rows = Math.max(3, Math.min(12, (int) (box.height() / 40f) + 1));
        float step = box.height() / rows;
        Path zigzag = new Path();
        zigzag.moveTo(box.left, box.top + step * 0.5f);
        for (int i = 0; i < rows; i++) {
            float y = box.top + step * (i + 0.5f);
            float to = i % 2 == 0 ? box.right : box.left;
            zigzag.lineTo(to, y);
            if (i + 1 < rows) zigzag.lineTo(to, y + step);
        }
        PathMeasure measure = new PathMeasure(zigzag, false);
        float reached = measure.getLength() * progress;
        scratch.reset();
        measure.getSegment(0f, reached, scratch, true);
        canvas.save();
        canvas.clipPath(shape);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(step * 1.3f);
        canvas.drawPath(scratch, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();
        if (penPos != null && hasPen != null && measure.getPosTan(reached, penPos, null)) hasPen[0] = true;
    }

    private static void drawTextElement(
            Canvas canvas, WhiteboardElement el, long elapsed, Paint textPaint,
            float[] penPos, boolean[] hasPen) {
        if (el.text == null || el.text.isEmpty()) return;
        textPaint.setColor(el.strokeColor);
        int styleFlags = Typeface.NORMAL;
        if (el.emphasis.contains("bold") || "title".equals(el.role) || "header".equals(el.role)) {
            styleFlags |= Typeface.BOLD;
        }
        if (el.emphasis.contains("italic")) {
            styleFlags |= Typeface.ITALIC;
        }
        if (styleFlags != Typeface.NORMAL) {
            textPaint.setTypeface(Typeface.create(textPaint.getTypeface(), styleFlags));
        }

        float currentFontSize = el.fontSize;
        textPaint.setTextSize(currentFontSize);
        textPaint.setTextAlign(Paint.Align.LEFT);

        String[] lines = wrapText(el.text, textPaint, el.maxWidth);
        float availH = (canvas.getHeight() * 0.80f) - el.y;
        if (availH > 40f && lines.length * currentFontSize * 1.25f > availH) {
            while (currentFontSize > 20f && lines.length * currentFontSize * 1.25f > availH) {
                currentFontSize -= 2f;
                textPaint.setTextSize(currentFontSize);
                lines = wrapText(el.text, textPaint, el.maxWidth);
            }
        }

        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float fontAscent = Math.abs(fm.ascent);
        float fontDescent = fm.descent;
        float lineHeight = currentFontSize * 1.25f;

        float progress = el.drawMs > 0 ? Math.min(1f, (float) elapsed / el.drawMs) : 1f;
        int totalChars = 0;
        for (String l : lines) totalChars += l.length();
        int visibleChars = (int) (totalChars * progress);
        float glyphPart = totalChars * progress - visibleChars;

        int charsLeft = visibleChars;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            float ly = el.y + fontAscent + i * lineHeight;
            float lineW = textPaint.measureText(line);
            float left = el.align == Paint.Align.CENTER ? el.x - lineW * 0.5f
                    : (el.align == Paint.Align.RIGHT ? el.x - lineW : el.x);
            if (charsLeft >= line.length()) {
                canvas.drawText(line, left, ly, textPaint);
                charsLeft -= line.length();
            } else {
                String sub = line.substring(0, charsLeft);
                float tipX = left + textPaint.measureText(sub)
                        + textPaint.measureText(line, charsLeft, Math.min(line.length(), charsLeft + 1)) * glyphPart;
                float tipY = ly - currentFontSize * (0.3f + 0.2f * (float) Math.sin(glyphPart * 2 * Math.PI));
                canvas.save();
                canvas.clipRect(left - currentFontSize, ly - fontAscent - 4f, tipX, ly + fontDescent + 4f);
                canvas.drawText(line, left, ly, textPaint);
                canvas.restore();
                if (penPos != null && hasPen != null) {
                    penPos[0] = tipX;
                    penPos[1] = tipY;
                    hasPen[0] = true;
                }
                break;
            }
        }
    }

    /** Shows the narration a phrase at a time, on at most about two lines. */
    private static void drawSubtitles(Canvas canvas, int width, int height, Scene scene, long elapsed,
            Paint bgPaint, Paint textPaint) {
        String trimmed = scene.narration.trim();
        if (trimmed.isEmpty()) return;
        String[] words = trimmed.split("\\s+");
        if (words.length == 0) return;

        int at = -1;
        if (scene.wordTimes != null && !scene.wordTimes.isEmpty()) {
            long charAt = -1;
            for (long[] wt : scene.wordTimes) {
                if (wt[1] <= elapsed) {
                    charAt = wt[0];
                } else {
                    break;
                }
            }
            if (charAt >= 0) {
                int[] wordStarts = new int[words.length];
                int wordIdx = 0;
                for (int i = 0; i < trimmed.length() && wordIdx < words.length; i++) {
                    if (i == 0 || (Character.isWhitespace(trimmed.charAt(i - 1)) && !Character.isWhitespace(trimmed.charAt(i)))) {
                        wordStarts[wordIdx++] = i;
                    }
                }
                int best = 0;
                for (int k = 0; k < wordIdx; k++) {
                    if (wordStarts[k] <= charAt) {
                        best = k;
                    } else {
                        break;
                    }
                }
                at = best;
            }
        }
        if (at < 0) {
            at = (int) Math.min(words.length - 1, elapsed * words.length / Math.max(1L, scene.voiceMs));
        }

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

    static boolean pencil(JSONObject storyboard) {
        return "pencil".equals(storyboard.optString("lineStyle",
                "pencil".equals(storyboard.optString("tool")) ? "pencil" : "marker"));
    }

    /** Rejects a bad storyboard before any slow work starts. */
    static void check(Context ctx, JSONObject storyboard) {
        String tool = storyboard.optString("tool", "hand");
        if (!java.util.Arrays.asList("hand", "pencil", "marker", "none").contains(tool)) {
            throw new IllegalArgumentException("unknown tool \"" + tool + "\"; use hand, pencil, marker or none");
        }
        String lineStyle = storyboard.optString("lineStyle", "marker");
        if (!"marker".equals(lineStyle) && !"pencil".equals(lineStyle)) {
            throw new IllegalArgumentException("unknown lineStyle \"" + lineStyle + "\"; use marker or pencil");
        }
        int width = storyboard.optInt("width", 1920);
        int height = storyboard.optInt("height", 1080);
        List<Scene> scenes = parseScenes(ctx, storyboard, width, height);

        // Layout validation: off-screen items, subtitle overlap, and unintentional overlaps
        boolean subtitlesEnabled = storyboard.optBoolean("subtitles", true);
        float subtitleTopThreshold = height * 0.80f;
        Typeface font = textFont(ctx, storyboard);

        for (int sIdx = 0; sIdx < scenes.size(); sIdx++) {
            Scene sc = scenes.get(sIdx);
            for (int eIdx = 0; eIdx < sc.elements.size(); eIdx++) {
                WhiteboardElement el = sc.elements.get(eIdx);
                // Off-screen check, on the element's whole box as the camera sees it
                RectF seen = onScreen(getElementBounds(el, font), sc, width, height);
                if (seen.left < -8f || seen.right > width + 8f || seen.top < -8f || seen.bottom > height + 8f) {
                    throw new IllegalArgumentException("Scene " + (sIdx + 1) + ", element " + (eIdx + 1)
                            + " ('" + el.type + "') is placed off-screen at (" + (int) el.startX + ", " + (int) el.startY + ").");
                }
                // Subtitle area check
                if (subtitlesEnabled && seen.bottom > subtitleTopThreshold + 8f && !"highlight".equals(el.type)) {
                    throw new IllegalArgumentException("Scene " + (sIdx + 1) + ", element " + (eIdx + 1)
                            + " ('" + el.type + "') is in the subtitle area (bottom=" + (int) seen.bottom
                            + " > " + (int) subtitleTopThreshold + "). Place content higher.");
                }
            }
            // Check for unintentional overlaps between elements in the same scene
            for (int a = 0; a < sc.elements.size(); a++) {
                WhiteboardElement elA = sc.elements.get(a);
                RectF boxA = getElementBounds(elA, font);
                for (int b = a + 1; b < sc.elements.size(); b++) {
                    WhiteboardElement elB = sc.elements.get(b);
                    if (elA.mark || elB.mark) continue;
                    RectF boxB = getElementBounds(elB, font);
                    // Shapes may cross each other (that is how drawings are built); text and icons may not be crossed.
                    boolean soloA = "text".equals(elA.type) || "icon".equals(elA.type);
                    boolean soloB = "text".equals(elB.type) || "icon".equals(elB.type);
                    if ((soloA || soloB) && RectF.intersects(boxA, boxB)) {
                        boolean isContainerA = !soloA && boxA.contains(boxB);
                        boolean isContainerB = !soloB && boxB.contains(boxA);
                        boolean isHighlight = "highlight".equals(elA.type) || "highlight".equals(elB.type);
                        if (!isContainerA && !isContainerB && !isHighlight) {
                            throw new IllegalArgumentException("Scene " + (sIdx + 1) + ": element " + (a + 1)
                                    + " ('" + elA.type + "') overlaps with element " + (b + 1)
                                    + " ('" + elB.type + "'). Adjust x/y positions so elements do not collide.");
                        }
                    }
                }
            }
        }

        String hand = storyboard.optString("hand", "").replaceAll("[^A-Za-z0-9_-]", "");
        if (!hand.isEmpty() && !"none".equals(hand)) {
            try (InputStream in = WhiteboardAssets.open(ctx, "whiteboard/hands/" + hand + ".png")) {
                // it exists
            } catch (java.io.IOException e) {
                throw new IllegalArgumentException("unknown hand \"" + hand + "\"; leave \"hand\" out for the default");
            }
        }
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

    static Typeface textFont(Context ctx, JSONObject storyboard) {
        String theme = storyboard.optString("theme", "");
        return "chalkboard".equals(theme) || "marker".equals(theme)
                ? Typeface.create("casual", Typeface.BOLD) : loadFont(ctx);
    }

    private static RectF onScreen(RectF b, Scene s, int width, int height) {
        float dx = s.offX - s.camX, dy = s.offY - s.camY;
        return new RectF((b.left + dx) * s.camZoom + width * 0.5f, (b.top + dy) * s.camZoom + height * 0.5f,
                (b.right + dx) * s.camZoom + width * 0.5f, (b.bottom + dy) * s.camZoom + height * 0.5f);
    }

    private static RectF getElementBounds(WhiteboardElement el, Typeface font) {
        if ("text".equals(el.type)) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setTypeface(font);
            p.setTextSize(el.fontSize);
            String[] lines = wrapText(el.text, p, el.maxWidth);
            float maxW = 0f;
            for (String l : lines) maxW = Math.max(maxW, p.measureText(l));
            float h = lines.length * el.fontSize * 1.25f;
            float left = el.align == Paint.Align.CENTER ? el.x - maxW * 0.5f : (el.align == Paint.Align.RIGHT ? el.x - maxW : el.x);
            return new RectF(left, el.y, left + maxW, el.y + h);
        }
        if ("highlight".equals(el.type)) return new RectF(el.x, el.y, el.x + el.w, el.y + el.h);
        RectF box = new RectF();
        el.fullPath.computeBounds(box, true);
        if (el.backdrop != null) {
            RectF disc = new RectF();
            el.backdrop.computeBounds(disc, true);
            box.left = Math.min(box.left, disc.left);
            box.top = Math.min(box.top, disc.top);
            box.right = Math.max(box.right, disc.right);
            box.bottom = Math.max(box.bottom, disc.bottom);
        }
        return box;
    }

    /** {start, draw, fill fade} of one element; audio and video both use this. */
    private static long[] timing(JSONObject eo, long cursor) {
        String fill = !eo.isNull("fillColor") ? eo.optString("fillColor", "") : eo.isNull("fill_color") ? "" : eo.optString("fill_color", "");
        long draw = Math.max(100L, eo.optLong("drawMs", eo.optLong("draw_ms", 1200L)));
        boolean autoFill = "icon".equalsIgnoreCase(eo.optString("type")) && !eo.has("fillColor") && !eo.has("fill_color");
        boolean colored = (!fill.isEmpty() || autoFill) && !"text".equalsIgnoreCase(eo.optString("type"))
                && !"highlight".equalsIgnoreCase(eo.optString("type"));
        long fade = colored ? Math.max(0L, eo.optLong("fillFadeMs", eo.optLong("fill_fade_ms", 700L))) : 0L;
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
            out.add(new long[]{t[0], t[0] + t[1] + t[2]}); // outline, then coloring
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
        Typeface font = textFont(ctx, storyboard);
        WhiteboardLayout.apply(storyboard, font); // scenes that name a layout get their elements here

        long runningStart = 0L;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) continue;
            Scene s = new Scene();
            s.startMs = runningStart;
            s.narration = obj.optString("narration", "");

            boolean explicitClear = obj.optBoolean("clear", obj.optBoolean("fresh", obj.optBoolean("clearBoard", obj.optBoolean("clear_board", false))));
            boolean explicitContinue = obj.optBoolean("continue", false);

            JSONObject cam = obj.optJSONObject("camera");
            if (obj.optBoolean("_board")) { // a layout scene: one board further right than the last
                try {
                    cam = new JSONObject().put("x", width * (i + 0.5)).put("y", height * 0.5);
                } catch (org.json.JSONException e) {
                    throw new IllegalStateException(e);
                }
            }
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

            if (explicitClear) {
                s.fresh = true;
            } else if (explicitContinue) {
                s.fresh = false;
            } else if (i == 0 || cam == null) {
                s.fresh = true;
            } else {
                // Clear unless the camera reached a board that no still-visible scene has drawn on.
                float viewW = width / Math.max(0.1f, s.camZoom);
                float viewH = height / Math.max(0.1f, s.camZoom);
                s.fresh = false;
                for (int k = list.size() - 1; k >= 0 && k >= list.size() - 3; k--) {
                    Scene seen = list.get(k);
                    if (Math.abs(s.camX - seen.camX) < viewW * 0.95f && Math.abs(s.camY - seen.camY) < viewH * 0.95f) {
                        s.fresh = true;
                    }
                    if (seen.fresh) break;
                }
            }

            JSONArray wtArr = obj.optJSONArray("_wordTimes");
            if (wtArr != null) {
                for (int k = 0; k < wtArr.length(); k++) {
                    JSONArray pair = wtArr.optJSONArray(k);
                    if (pair != null && pair.length() >= 2) {
                        s.wordTimes.add(new long[]{pair.optLong(0), pair.optLong(1)});
                    }
                }
            }

            boolean cameraMoving = false;
            if (i > 0 && !s.fresh && cam != null) {
                Scene prevScene = list.get(i - 1);
                if (s.panMs > 0 && (Math.abs(s.camX - prevScene.camX) > 0.01f
                        || Math.abs(s.camY - prevScene.camY) > 0.01f
                        || Math.abs(s.camZoom - prevScene.camZoom) > 0.01f)) {
                    cameraMoving = true;
                }
            }
            long autoCursor = cameraMoving ? s.panMs : 0L;
            try {
                obj.put("_panMs", autoCursor); // the audio timing waits exactly as long as the video does
            } catch (org.json.JSONException e) {
                throw new IllegalStateException(e);
            }
            long maxElEnd = autoCursor;
            JSONArray els = obj.optJSONArray("elements");
            java.util.Map<String, WhiteboardElement> byId = new java.util.HashMap<>();
            if (els != null) {
                for (int j = 0; j < els.length(); j++) {
                    JSONObject eo = els.optJSONObject(j);
                    if (eo == null) continue;
                    WhiteboardElement el;
                    try {
                        String cue = eo.optString("cue");
                        if (!cue.isEmpty() && !s.narration.toLowerCase(java.util.Locale.ROOT)
                                .contains(cue.toLowerCase(java.util.Locale.ROOT))) {
                            throw new IllegalArgumentException("cue \"" + cue + "\" is not in the narration");
                        }
                        String type = eo.optString("type");
                        if ("ring".equals(type) || "underline".equals(type) || "arrow".equals(type)) {
                            JSONObject path = new JSONObject(eo.toString()).put("type", "path")
                                    .put("d", movePath(type, eo, byId, font));
                            path.remove("x");
                            path.remove("y");
                            path.remove("scale");
                            el = parseElement(ctx, path, autoCursor, width, font);
                            el.mark = true;
                        } else {
                            el = parseElement(ctx, eo, autoCursor, width, font);
                            el.mark = eo.optBoolean("_mark"); // a layout's link arrow
                        }
                        if ("title".equals(eo.optString("style")) && !eo.has("color")) {
                            el.strokeColor = Color.parseColor(
                                    "chalkboard".equals(storyboard.optString("theme")) ? "#FFE082" : "#1565C0");
                        }
                        if (!eo.optString("id").isEmpty()) byId.put(eo.optString("id"), el);
                    } catch (Exception e) {
                        throw new IllegalArgumentException("Scene " + (i + 1) + ", element " + (j + 1) + ": " + e.getMessage());
                    }
                    if ("chalkboard".equals(storyboard.optString("theme"))
                            && Color.red(el.strokeColor) + Color.green(el.strokeColor) + Color.blue(el.strokeColor) < 240) {
                        el.strokeColor = Color.parseColor("#F2F2EC");
                    }
                    if (pencil(storyboard) && !"highlight".equals(el.type)) { // thinner, graphite lines
                        el.strokeWidth = Math.max(2f, el.strokeWidth * 0.6f);
                        if (Color.red(el.strokeColor) + Color.green(el.strokeColor) + Color.blue(el.strokeColor) < 240) {
                            el.strokeColor = Color.parseColor("#4A4A4A");
                        }
                    }
                    s.elements.add(el);
                    long end = el.startOffsetMs + el.drawMs + (el.fillColor != null ? el.fillFadeMs : 0L);
                    autoCursor = end + GAP_MS;
                    if (end > maxElEnd) maxElEnd = end;
                }
            }

            // The camera moved away but everything was placed as if it hadn't: move the drawing with it.
            if (cam != null && !s.elements.isEmpty()) {
                float halfW = width * 0.5f / Math.max(0.1f, s.camZoom), halfH = height * 0.5f / Math.max(0.1f, s.camZoom);
                boolean screenRelative = true;
                for (WhiteboardElement el : s.elements) {
                    boolean onFirstBoard = el.startX >= 0 && el.startX <= width && el.startY >= 0 && el.startY <= height;
                    boolean inView = Math.abs(el.startX - s.camX) <= halfW && Math.abs(el.startY - s.camY) <= halfH;
                    if (!onFirstBoard || inView) screenRelative = false;
                }
                if (screenRelative) {
                    s.offX = s.camX - width * 0.5f;
                    s.offY = s.camY - height * 0.5f;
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

    /** The path for a teaching move, fitted to the elements it names (they must come earlier in the scene). */
    private static String movePath(String type, JSONObject eo, java.util.Map<String, WhiteboardElement> byId,
            Typeface font) {
        WhiteboardElement target = byId.get(eo.optString("target"));
        if (target == null) throw new IllegalArgumentException(type + " needs \"target\": the id of an earlier element");
        RectF b = getElementBounds(target, font);
        if ("underline".equals(type)) {
            return "M " + b.left + " " + (b.bottom + 6f) + " L " + b.right + " " + (b.bottom + 6f);
        }
        if ("ring".equals(type)) {
            float rx = b.width() * 0.62f + 12f, ry = b.height() * 0.7f + 8f;
            float l = b.centerX() - rx, r = b.centerX() + rx, cy = b.centerY();
            String arc = " A " + rx + " " + ry + " 0 1 1 ";
            return "M " + l + " " + cy + arc + r + " " + cy + arc + l + " " + cy;
        }
        WhiteboardElement from = byId.get(eo.optString("from"));
        if (from == null) throw new IllegalArgumentException("arrow needs \"from\": the id of an earlier element");
        RectF a = getElementBounds(from, font);
        float dx = b.centerX() - a.centerX(), dy = b.centerY() - a.centerY();
        float len = (float) Math.max(1.0, Math.hypot(dx, dy));
        float ux = dx / len, uy = dy / len;
        float out = edge(a, ux, uy) + 16f, in = edge(b, ux, uy) + 16f;
        float x1 = a.centerX() + ux * out, y1 = a.centerY() + uy * out;
        float x2 = b.centerX() - ux * in, y2 = b.centerY() - uy * in;
        float h = 22f;
        return "M " + x1 + " " + y1 + " L " + x2 + " " + y2
                + " M " + (x2 - h * ux + h * 0.7f * uy) + " " + (y2 - h * uy - h * 0.7f * ux) + " L " + x2 + " " + y2
                + " L " + (x2 - h * ux - h * 0.7f * uy) + " " + (y2 - h * uy + h * 0.7f * ux);
    }

    /** Distance from a box's centre to its edge in the direction (ux, uy). */
    private static float edge(RectF box, float ux, float uy) {
        float tx = Math.abs(ux) < 0.001f ? Float.MAX_VALUE : box.width() * 0.5f / Math.abs(ux);
        float ty = Math.abs(uy) < 0.001f ? Float.MAX_VALUE : box.height() * 0.5f / Math.abs(uy);
        return Math.min(tx, ty);
    }

    private static WhiteboardElement parseElement(Context ctx, JSONObject eo, long defaultOffset, int width,
            Typeface font) throws Exception {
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
        el.role = eo.optString("role", eo.optString("style", "body")).toLowerCase(java.util.Locale.ROOT);
        el.emphasis = eo.optString("emphasis", eo.optString("fontStyle", "")).toLowerCase(java.util.Locale.ROOT);
        if (eo.optBoolean("allCaps", eo.optBoolean("uppercase", false))
                || "uppercase".equals(el.emphasis) || "allcaps".equals(el.emphasis)) {
            el.uppercase = true;
        }
        double styled = "title".equals(el.role) || "header".equals(el.role) ? 72.0 : "label".equals(el.role) ? 36.0 : 48.0;
        el.fontSize = (float) eo.optDouble("font_size", eo.optDouble("fontSize", styled));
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
            if (el.uppercase) el.text = el.text.toUpperCase(java.util.Locale.ROOT);

            float spaceLeft;
            if (el.align == Paint.Align.CENTER) {
                spaceLeft = Math.min(el.x, width - el.x) * 1.9f;
            } else if (el.align == Paint.Align.RIGHT) {
                spaceLeft = (el.x - width * 0.05f) * 0.95f;
            } else {
                spaceLeft = (width * 0.95f - el.x);
            }
            if (spaceLeft > 50f && (el.maxWidth <= 0f || el.maxWidth > spaceLeft)) {
                el.maxWidth = spaceLeft;
            } else if (el.maxWidth <= 0f) {
                el.maxWidth = width * 0.9f;
            }

            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setTypeface(font);
            tp.setTextSize(el.fontSize);
            String[] lines = wrapText(el.text, tp, el.maxWidth);
            Paint.FontMetrics fm = tp.getFontMetrics();
            float fontAscent = Math.abs(fm.ascent);
            float lineHeight = el.fontSize * 1.25f;
            String firstLine = lines.length > 0 ? lines[0] : "";
            String lastLine = lines.length > 0 ? lines[lines.length - 1] : "";
            float firstLineW = tp.measureText(firstLine);
            float lastLineW = tp.measureText(lastLine);
            float firstLeft = el.align == Paint.Align.CENTER ? el.x - firstLineW * 0.5f
                    : (el.align == Paint.Align.RIGHT ? el.x - firstLineW : el.x);
            float lastLeft = el.align == Paint.Align.CENTER ? el.x - lastLineW * 0.5f
                    : (el.align == Paint.Align.RIGHT ? el.x - lastLineW : el.x);

            el.startX = firstLeft;
            el.startY = el.y + fontAscent * 0.5f;
            el.endX = lastLeft + lastLineW;
            el.endY = el.y + fontAscent + (Math.max(1, lines.length) - 1) * lineHeight;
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

    static String[] wrapText(String text, Paint paint, float maxWidth) {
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

    /** A pencil or marker on its own, drawn here, tip towards the top left. */
    private static Bitmap toolBitmap(boolean pencil) {
        handNibX = handNibY = 20f / 260f;
        handSize = 0.22f;
        Bitmap bmp = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        c.translate(20f, 20f);
        c.rotate(45f);
        Path tip = new Path();
        tip.moveTo(0, 0);
        tip.lineTo(44, -17);
        tip.lineTo(44, 17);
        tip.close();
        p.setColor(Color.parseColor(pencil ? "#E0B98A" : "#111111"));
        c.drawPath(tip, p);
        if (pencil) { // the lead
            Path lead = new Path();
            lead.moveTo(0, 0);
            lead.lineTo(15, -6);
            lead.lineTo(15, 6);
            lead.close();
            p.setColor(Color.parseColor("#333333"));
            c.drawPath(lead, p);
        }
        p.setColor(Color.parseColor(pencil ? "#F4C430" : "#2B2F3A"));
        c.drawRect(44, -17, 270, 17, p);
        p.setColor(Color.parseColor(pencil ? "#E57373" : "#E53935"));
        c.drawRoundRect(new RectF(260, -17, 305, 17), 8f, 8f, p);
        return bmp;
    }

    private static Bitmap loadOrCreateHandBitmap(Context ctx, String name) {
        // A named hand from whiteboard/hands, else hand.png; the user's imported file wins over the bundled one.
        String base = name.isEmpty() ? "whiteboard/hand" : "whiteboard/hands/" + name;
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
