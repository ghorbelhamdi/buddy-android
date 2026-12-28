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
        List<WhiteboardElement> elements = new ArrayList<>();
    }

    private WhiteboardRenderer() {
    }

    static RenderResult render(Context ctx, JSONObject storyboard, File outputMp4, File muxAudioFile) throws Exception {
        int width = Math.max(320, Math.min(1920, storyboard.optInt("width", 1920)));
        int height = Math.max(320, Math.min(1920, storyboard.optInt("height", 1080)));
        // Ensure even dimensions for H.264 encoder
        width = (width / 2) * 2;
        height = (height / 2) * 2;
        int fps = Math.max(15, Math.min(60, storyboard.optInt("fps", 30)));
        int bgColor = parseColor(storyboard.optString("backgroundColor", "#FAF9F6"), Color.parseColor("#FAF9F6"));
        boolean paperGrain = storyboard.optBoolean("paperGrain", true);
        boolean showHand = storyboard.optBoolean("showHand", true);
        boolean subtitles = storyboard.optBoolean("subtitles", true);

        List<Scene> scenes = parseScenes(storyboard, width, height);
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

        Bitmap handBitmap = showHand ? loadOrCreateHandBitmap(ctx) : null;
        Typeface font = loadFont(ctx);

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
        format.setInteger(MediaFormat.KEY_BIT_RATE, width >= 1920 ? 6_000_000 : 3_500_000);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);

        MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        Surface inputSurface = codec.createInputSurface();
        codec.start();

        MediaMuxer muxer = new MediaMuxer(outFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int[] trackHolder = new int[]{-1};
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
        float panT = active.panMs > 0 ? Math.min(1f, (float) sceneElapsed / active.panMs) : 1f;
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
        for (int i = 0; i <= activeIdx; i++) {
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
            if (prevDone != null && nextUp != null) {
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
            float handScale = Math.max(0.45f, Math.min(width, height) / 1400f);
            float drawW = handBitmap.getWidth() * handScale;
            float drawH = handBitmap.getHeight() * handScale;
            // Pen tip is near top-left of hand sprite (12% from left, 8% from top)
            float left = penPos[0] - drawW * 0.12f;
            float top = penPos[1] - drawH * 0.08f;
            Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            shadowPaint.setColor(Color.argb(38, 0, 0, 0));
            canvas.drawOval(new RectF(left + drawW * 0.22f, top + drawH * 0.25f,
                    left + drawW * 0.92f, top + drawH * 0.95f), shadowPaint);
            canvas.drawBitmap(handBitmap, null, new RectF(left, top, left + drawW, top + drawH), null);
        }

        canvas.restore();

        if (subtitles && active.narration != null && !active.narration.trim().isEmpty()) {
            drawSubtitles(canvas, width, height, active.narration.trim(), subtitleBgPaint, subtitleTextPaint);
        }

        // Subtle intro/outro fade
        float fadeAlpha = 0f;
        if (timeMs < 250L) fadeAlpha = 1f - (timeMs / 250f);
        else if (totalDurationMs > 300L && timeMs > totalDurationMs - 300L) {
            fadeAlpha = (timeMs - (totalDurationMs - 300L)) / 300f;
        }
        if (fadeAlpha > 0.01f) {
            Paint fadePaint = new Paint();
            fadePaint.setColor(Color.argb((int) (Math.min(1f, fadeAlpha) * 255), 255, 255, 255));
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
            canvas.drawPath(el.fullPath, fillPaint);
        }

        strokePaint.setColor(el.strokeColor);
        strokePaint.setStrokeWidth(el.strokeWidth);

        if (drawProgress >= 1f) {
            canvas.drawPath(el.fullPath, strokePaint);
            return;
        }

        float targetDist = el.totalLength * drawProgress;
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
        textPaint.setTextAlign(el.align);

        float progress = el.drawMs > 0 ? Math.min(1f, (float) elapsed / el.drawMs) : 1f;
        String[] lines = wrapText(el.text, textPaint, el.maxWidth);
        float lineHeight = el.fontSize * 1.25f;
        int totalChars = 0;
        for (String l : lines) totalChars += l.length();
        int visibleChars = Math.max(1, (int) Math.ceil(totalChars * progress));

        int charsLeft = visibleChars;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            float ly = el.y + i * lineHeight;
            if (charsLeft <= 0) break;
            if (charsLeft >= line.length()) {
                canvas.drawText(line, el.x, ly, textPaint);
                charsLeft -= line.length();
            } else {
                String sub = line.substring(0, charsLeft);
                canvas.drawText(sub, el.x, ly, textPaint);
                if (penPos != null && hasPen != null && progress < 1f) {
                    float w = textPaint.measureText(sub);
                    float startX = el.align == Paint.Align.CENTER ? el.x - textPaint.measureText(line) * 0.5f
                            : (el.align == Paint.Align.RIGHT ? el.x - textPaint.measureText(line) : el.x);
                    penPos[0] = startX + w;
                    penPos[1] = ly - el.fontSize * 0.2f + (float) Math.sin(elapsed * 0.04) * 4f;
                    hasPen[0] = true;
                }
                break;
            }
        }
    }

    private static void drawSubtitles(Canvas canvas, int width, int height, String text, Paint bgPaint, Paint textPaint) {
        if (text.length() > 110) text = text.substring(0, 107) + "...";
        Rect bounds = new Rect();
        textPaint.getTextBounds(text, 0, text.length(), bounds);
        float padX = 28f, padY = 16f;
        float cx = width * 0.5f;
        float bottom = height - height * 0.05f;
        RectF pill = new RectF(cx - bounds.width() * 0.5f - padX, bottom - bounds.height() - padY * 2f,
                cx + bounds.width() * 0.5f + padX, bottom);
        canvas.drawRoundRect(pill, 18f, 18f, bgPaint);
        canvas.drawText(text, cx, bottom - padY, textPaint);
    }

    private static List<Scene> parseScenes(JSONObject storyboard, int width, int height) {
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
                    WhiteboardElement el = parseElement(eo, autoCursor);
                    s.elements.add(el);
                    long end = el.startOffsetMs + el.drawMs + (el.fillColor != null ? el.fillFadeMs : 0L);
                    autoCursor = end + 100L;
                    if (end > maxElEnd) maxElEnd = end;
                }
            }

            long requestedDur = obj.optLong("durationMs", 0L);
            s.durationMs = Math.max(1500L, Math.max(requestedDur, maxElEnd + 400L));
            runningStart += s.durationMs;
            list.add(s);
        }
        return list;
    }

    private static WhiteboardElement parseElement(JSONObject eo, long defaultOffset) {
        WhiteboardElement el = new WhiteboardElement();
        el.type = eo.optString("type", "path");
        el.x = (float) eo.optDouble("x", 0.0);
        el.y = (float) eo.optDouble("y", 0.0);
        el.w = (float) eo.optDouble("w", 100.0);
        el.h = (float) eo.optDouble("h", 80.0);
        el.maxWidth = (float) eo.optDouble("maxWidth", 0.0);
        el.fontSize = (float) eo.optDouble("fontSize", 48.0);
        el.strokeWidth = (float) eo.optDouble("strokeWidth", 5.0);
        el.strokeColor = parseColor(eo.optString("strokeColor", "#1A1A1A"), Color.parseColor("#1A1A1A"));
        if (eo.has("fillColor") && !eo.isNull("fillColor")) {
            String fc = eo.optString("fillColor", "");
            if (!fc.isEmpty()) el.fillColor = parseColor(fc, Color.TRANSPARENT);
        }
        el.drawMs = Math.max(100L, eo.optLong("drawMs", 1200L));
        el.fillFadeMs = Math.max(0L, eo.optLong("fillFadeMs", 300L));
        el.startOffsetMs = eo.has("delayMs") ? Math.max(0L, eo.optLong("delayMs")) : defaultOffset;

        String alignStr = eo.optString("align", "left");
        if ("center".equalsIgnoreCase(alignStr)) el.align = Paint.Align.CENTER;
        else if ("right".equalsIgnoreCase(alignStr)) el.align = Paint.Align.RIGHT;

        if ("text".equals(el.type)) {
            el.text = eo.optString("text", "");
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
                p = SvgPathParser.rect(el.x, el.y, (float) eo.optDouble("w", 100),
                        (float) eo.optDouble("h", 80), (float) eo.optDouble("rx", 0));
                break;
            case "circle":
                p = SvgPathParser.circle((float) eo.optDouble("cx", el.x),
                        (float) eo.optDouble("cy", el.y), (float) eo.optDouble("r", 50));
                break;
            case "line":
                p = SvgPathParser.line((float) eo.optDouble("x1", el.x), (float) eo.optDouble("y1", el.y),
                        (float) eo.optDouble("x2", el.x + 100), (float) eo.optDouble("y2", el.y));
                break;
            default:
                p = SvgPathParser.parse(eo.optString("d", ""));
                float scale = (float) eo.optDouble("scale", 1.0);
                if (scale != 1f || el.x != 0f || el.y != 0f) {
                    Matrix m = new Matrix();
                    m.postScale(scale, scale);
                    m.postTranslate(el.x, el.y);
                    p.transform(m);
                }
                break;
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
        if (!el.contours.isEmpty()) {
            Contour first = el.contours.get(0);
            Contour last = el.contours.get(el.contours.size() - 1);
            el.startX = first.startX;
            el.startY = first.startY;
            float[] endPos = new float[2];
            if (last.length > 0f) last.measure.getPosTan(last.length, endPos, null);
            el.endX = endPos[0];
            el.endY = endPos[1];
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
        ByteBuffer buf = ByteBuffer.allocate(512 * 1024);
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

    private static Bitmap loadOrCreateHandBitmap(Context ctx) {
        try (InputStream in = ctx.getAssets().open("whiteboard/hand.png")) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b != null) return b;
        } catch (Exception ignored) {
        }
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
        try {
            return Color.parseColor(hex);
        } catch (Exception e) {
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
