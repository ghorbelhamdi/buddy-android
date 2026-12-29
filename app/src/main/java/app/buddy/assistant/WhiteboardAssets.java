package app.buddy.assistant;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.TreeSet;

/** Whiteboard hands and sounds: the user's imported file wins over the bundled one. */
final class WhiteboardAssets {

    private WhiteboardAssets() {
    }

    static InputStream open(Context ctx, String path) throws IOException {
        File own = new File(ctx.getFilesDir(), path);
        return own.isFile() ? new FileInputStream(own) : ctx.getAssets().open(path);
    }

    static String[] list(Context ctx, String dir) throws IOException {
        TreeSet<String> names = new TreeSet<>();
        String[] bundled = ctx.getAssets().list(dir);
        if (bundled != null) java.util.Collections.addAll(names, bundled);
        String[] own = new File(ctx.getFilesDir(), dir).list();
        if (own != null) java.util.Collections.addAll(names, own);
        return names.toArray(new String[0]);
    }
}
