package app.buddy.assistant;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.List;

/**
 * Interface and built-in implementations for video production modules.
 * The studio creates the narration first, so a module gets a storyboard whose scenes carry their durations.
 */
public interface VideoModule {

    String name();

    int version();

    /** The fields one of its scenes may have. */
    String sceneFields();

    /** Throws an IllegalArgumentException naming the scene and field. */
    void check(Context ctx, JSONObject storyboard);

    List<String> preview(Context ctx, JSONObject storyboard, File dir) throws Exception;

    WhiteboardRenderer.RenderResult render(Context ctx, JSONObject storyboard, File outMp4, File audio)
            throws Exception;

    VideoModule WHITEBOARD = new VideoModule() {
        @Override
        public String name() {
            return "whiteboard";
        }

        @Override
        public int version() {
            return 1;
        }

        @Override
        public String sceneFields() {
            return "narration, elements[] or layout+items, camera, clear, continue";
        }

        @Override
        public void check(Context ctx, JSONObject storyboard) {
            WhiteboardRenderer.check(ctx, storyboard);
        }

        @Override
        public List<String> preview(Context ctx, JSONObject storyboard, File dir) throws Exception {
            return WhiteboardRenderer.preview(ctx, storyboard, dir);
        }

        @Override
        public WhiteboardRenderer.RenderResult render(Context ctx, JSONObject storyboard, File outMp4, File audio)
                throws Exception {
            return WhiteboardRenderer.render(ctx, storyboard, outMp4, audio);
        }
    };

    VideoModule FOOTAGE = new VideoModule() {
        @Override
        public String name() {
            return "footage";
        }

        @Override
        public int version() {
            return 1;
        }

        @Override
        public String sceneFields() {
            return "source, file, trimStartMs, trimEndMs, speed";
        }

        @Override
        public void check(Context ctx, JSONObject storyboard) {
            JSONArray scenes = storyboard.optJSONArray("scenes");
            for (int i = 0; scenes != null && i < scenes.length(); i++) {
                JSONObject sc = scenes.optJSONObject(i);
                if (sc != null && !sc.has("source") && !sc.has("file")) {
                    throw new IllegalArgumentException("Footage scene " + (i + 1) + " needs 'source' or 'file' path.");
                }
            }
        }

        @Override
        public List<String> preview(Context ctx, JSONObject storyboard, File dir) throws Exception {
            return WHITEBOARD.preview(ctx, storyboard, dir);
        }

        @Override
        public WhiteboardRenderer.RenderResult render(Context ctx, JSONObject storyboard, File outMp4, File audio)
                throws Exception {
            return WHITEBOARD.render(ctx, storyboard, outMp4, audio);
        }
    };

    static VideoModule of(String name) {
        return DirectorModule.get(name);
    }
}
