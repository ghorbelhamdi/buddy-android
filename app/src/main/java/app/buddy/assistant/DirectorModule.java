package app.buddy.assistant;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Unified Video Production Director & Module Registry.
 * Modules register their capabilities and handle scene checking, preview rendering, and clip creation.
 */
public final class DirectorModule {

    private static final Map<String, VideoModule> registry = new HashMap<>();

    static {
        register(VideoModule.WHITEBOARD);
        register(VideoModule.FOOTAGE);
    }

    private DirectorModule() {
    }

    public static void register(VideoModule module) {
        if (module != null && module.name() != null) {
            registry.put(module.name().toLowerCase(Locale.ROOT), module);
        }
    }

    public static VideoModule get(String name) {
        if (name == null) return VideoModule.WHITEBOARD;
        VideoModule m = registry.get(name.toLowerCase(Locale.ROOT));
        return m != null ? m : VideoModule.WHITEBOARD;
    }

    public static JSONArray listModules() {
        JSONArray list = new JSONArray();
        for (VideoModule module : registry.values()) {
            try {
                list.put(new JSONObject()
                        .put("name", module.name())
                        .put("version", module.version())
                        .put("fields", module.sceneFields()));
            } catch (Exception ignored) {
            }
        }
        return list;
    }
}
