package app.buddy.assistant;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * The saved form of a video project: {"timeline": 1, "settings": {...}, "clips": [{"id", "module", "scenes"}]}.
 * To be rendered it is flattened to one storyboard, whose "_clips" says where each clip begins.
 */
final class VideoTimeline {

    private VideoTimeline() {
    }

    /** A storyboard, flattened or hand-written, as a timeline. */
    static JSONObject fromStoryboard(JSONObject storyboard) throws JSONException {
        JSONObject settings = new JSONObject();
        for (Iterator<String> keys = storyboard.keys(); keys.hasNext(); ) {
            String key = keys.next();
            if (!"scenes".equals(key) && !"_clips".equals(key)) settings.put(key, storyboard.get(key));
        }
        JSONArray scenes = storyboard.optJSONArray("scenes");
        if (scenes == null) scenes = new JSONArray();

        JSONArray marks = storyboard.optJSONArray("_clips");
        int marked = 0;
        for (int i = 0; marks != null && i < marks.length(); i++) marked += marks.getJSONObject(i).getInt("count");

        JSONArray clips = new JSONArray();
        if (marks == null || marked != scenes.length()) {
            clips.put(clip("c1", VideoModule.WHITEBOARD.name(), scenes));
        } else {
            int at = 0;
            for (int i = 0; i < marks.length(); i++) {
                JSONObject mark = marks.getJSONObject(i);
                JSONArray part = new JSONArray();
                for (int k = 0; k < mark.getInt("count"); k++) part.put(scenes.get(at++));
                clips.put(clip(mark.getString("id"), mark.getString("module"), part));
            }
        }
        return new JSONObject().put("timeline", 1).put("settings", settings).put("clips", clips);
    }

    /** One storyboard with every clip's scenes; each later clip starts on a clean board. */
    static JSONObject flatten(JSONObject timeline) throws JSONException {
        JSONObject out = new JSONObject(timeline.getJSONObject("settings").toString());
        JSONArray scenes = new JSONArray(), marks = new JSONArray();
        JSONArray clips = timeline.getJSONArray("clips");
        for (int i = 0; i < clips.length(); i++) {
            JSONObject clip = clips.getJSONObject(i);
            JSONArray own = clip.getJSONArray("scenes");
            for (int k = 0; k < own.length(); k++) {
                JSONObject scene = own.getJSONObject(k);
                if (k == 0 && scenes.length() > 0 && !scene.optBoolean("continue")) scene.put("clear", true);
                scenes.put(scene);
            }
            if (own.length() > 0) {
                marks.put(new JSONObject().put("id", clip.getString("id"))
                        .put("module", clip.getString("module")).put("count", own.length()));
            }
        }
        return out.put("scenes", scenes).put("_clips", marks);
    }

    static JSONObject clip(String id, String module, JSONArray scenes) throws JSONException {
        return new JSONObject().put("id", id).put("module", module).put("scenes", scenes);
    }

    static int sceneCount(JSONObject timeline) throws JSONException {
        JSONArray clips = timeline.getJSONArray("clips");
        int n = 0;
        for (int i = 0; i < clips.length(); i++) n += clips.getJSONObject(i).getJSONArray("scenes").length();
        return n;
    }

    /**
     * Renders every clip in order. If all clips use the whiteboard module, fast-paths to single pass.
     * For multi-module timelines, renders clips independently and concatenates them with audio.
     */
    static WhiteboardRenderer.RenderResult render(Context ctx, JSONObject storyboard, File outMp4, File audio)
            throws Exception {
        JSONArray marks = storyboard.optJSONArray("_clips");
        if (marks == null || marks.length() <= 1) {
            return VideoModule.WHITEBOARD.render(ctx, storyboard, outMp4, audio);
        }
        boolean allWhiteboard = true;
        for (int i = 0; i < marks.length(); i++) {
            String mod = marks.getJSONObject(i).optString("module", "whiteboard");
            if (!"whiteboard".equalsIgnoreCase(mod)) {
                allWhiteboard = false;
                break;
            }
        }
        if (allWhiteboard) {
            return VideoModule.WHITEBOARD.render(ctx, storyboard, outMp4, audio);
        }

        File scratchDir = new File(ctx.getCacheDir(), "timeline_" + System.currentTimeMillis());
        scratchDir.mkdirs();
        try {
            JSONArray scenes = storyboard.getJSONArray("scenes");
            List<File> clipFiles = new ArrayList<>();
            int sceneOffset = 0;
            int width = storyboard.optInt("width", 1920);
            int height = storyboard.optInt("height", 1080);
            int fps = storyboard.optInt("fps", 30);

            for (int i = 0; i < marks.length(); i++) {
                JSONObject mark = marks.getJSONObject(i);
                String moduleName = mark.optString("module", "whiteboard");
                int count = mark.getInt("count");
                JSONArray clipScenes = new JSONArray();
                for (int k = 0; k < count && sceneOffset < scenes.length(); k++) {
                    clipScenes.put(scenes.getJSONObject(sceneOffset++));
                }
                JSONObject clipStoryboard = new JSONObject(storyboard.toString());
                clipStoryboard.put("scenes", clipScenes);

                File clipMp4 = new File(scratchDir, "clip_" + i + ".mp4");
                VideoModule mod = DirectorModule.get(moduleName);
                mod.render(ctx, clipStoryboard, clipMp4, null);
                if (clipMp4.isFile() && clipMp4.length() > 0) {
                    clipFiles.add(clipMp4);
                }
            }

            if (clipFiles.isEmpty()) {
                throw new IllegalStateException("No clip rendered successfully.");
            }

            File joinedMp4 = new File(scratchDir, "joined.mp4");
            if (clipFiles.size() == 1) {
                java.nio.file.Files.copy(clipFiles.get(0).toPath(), joinedMp4.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } else {
                File listFile = new File(scratchDir, "files.txt");
                StringBuilder sb = new StringBuilder();
                for (File cf : clipFiles) {
                    sb.append("file '").append(cf.getAbsolutePath().replace("'", "'\\''")).append("'\n");
                }
                java.nio.file.Files.write(listFile.toPath(), sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));

                String concatCmd = "ffmpeg -y -f concat -safe 0 -i '" + listFile.getAbsolutePath().replace("'", "'\\''")
                        + "' -c copy '" + joinedMp4.getAbsolutePath().replace("'", "'\\''") + "'";
                String res = Linux.exec(ctx, concatCmd, 120);
                if (res == null || !res.contains("[exit 0]") || !joinedMp4.isFile()) {
                    String fallbackCmd = "ffmpeg -y -f concat -safe 0 -i '" + listFile.getAbsolutePath().replace("'", "'\\''")
                            + "' -c:v libx264 -preset veryfast -pix_fmt yuv420p '" + joinedMp4.getAbsolutePath().replace("'", "'\\''") + "'";
                    Linux.exec(ctx, fallbackCmd, 180);
                }
            }

            if (!joinedMp4.isFile()) {
                throw new IllegalStateException("Failed to join video timeline clips.");
            }

            if (audio != null && audio.isFile()) {
                String muxCmd = "ffmpeg -y -i '" + joinedMp4.getAbsolutePath().replace("'", "'\\''")
                        + "' -i '" + audio.getAbsolutePath().replace("'", "'\\''")
                        + "' -c:v copy -c:a aac -shortest '" + outMp4.getAbsolutePath().replace("'", "'\\''") + "'";
                String res = Linux.exec(ctx, muxCmd, 120);
                if (res == null || !res.contains("[exit 0]") || !outMp4.isFile()) {
                    java.nio.file.Files.copy(joinedMp4.toPath(), outMp4.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            } else {
                java.nio.file.Files.copy(joinedMp4.toPath(), outMp4.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }

            long durationMs = 0L;
            for (int i = 0; i < scenes.length(); i++) {
                durationMs += scenes.getJSONObject(i).optLong("durationMs", 2000L);
            }
            return new WhiteboardRenderer.RenderResult(outMp4, durationMs, width, height);

        } finally {
            deleteDir(scratchDir);
        }
    }

    private static void deleteDir(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) {
            if (f.isDirectory()) deleteDir(f);
            else f.delete();
        }
        dir.delete();
    }
}
