package app.buddy.assistant;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Resolves and searches for media files (videos, audio, images) across internal storage,
 * mounted SD cards, and external storage directories for the video editing studio.
 */
public final class MediaStorageResolver {
    private static final String TAG = "MediaStorageResolver";

    private MediaStorageResolver() {}

    public static class MediaItem {
        public final String name;
        public final String path;
        public final long durationMs;
        public final long sizeBytes;

        public MediaItem(String name, String path, long durationMs, long sizeBytes) {
            this.name = name;
            this.path = path;
            this.durationMs = durationMs;
            this.sizeBytes = sizeBytes;
        }
    }

    /**
     * Searches for video files matching a query string across MediaStore and external storage.
     */
    public static List<MediaItem> searchVideos(Context context, String query) {
        List<MediaItem> results = new ArrayList<>();
        if (context == null) return results;

        ContentResolver resolver = context.getContentResolver();
        Uri uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        String[] projection = {
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DATA,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.SIZE
        };

        String selection = MediaStore.Video.Media.DISPLAY_NAME + " LIKE ?";
        String[] selectionArgs = new String[]{"%" + (query != null ? query : "") + "%"};

        try (Cursor cursor = resolver.query(uri, projection, selection, selectionArgs, MediaStore.Video.Media.DATE_ADDED + " DESC")) {
            if (cursor != null) {
                int nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME);
                int dataCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATA);
                int durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION);
                int sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE);

                while (cursor.moveToNext()) {
                    String name = cursor.getString(nameCol);
                    String path = cursor.getString(dataCol);
                    long duration = cursor.getLong(durationCol);
                    long size = cursor.getLong(sizeCol);

                    if (path != null && new File(path).exists()) {
                        results.add(new MediaItem(name, path, duration, size));
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error querying MediaStore for videos", e);
        }

        // Fallback or additional search in common storage directories if needed
        if (results.isEmpty() && query != null && !query.isEmpty()) {
            searchDirectoryRecursive(new File("/storage/emulated/0"), query, results);
        }

        return results;
    }

    private static void searchDirectoryRecursive(File dir, String query, List<MediaItem> results) {
        if (dir == null || !dir.isDirectory() || results.size() >= 20) return;
        File[] files = dir.listFiles();
        if (files == null) return;

        String lowerQuery = query.toLowerCase();
        for (File file : files) {
            if (file.isDirectory()) {
                // Skip restricted or heavy system directories
                String name = file.getName();
                if (!name.startsWith(".")) {
                    searchDirectoryRecursive(file, query, results);
                }
            } else {
                String fileName = file.getName().toLowerCase();
                if (fileName.contains(lowerQuery) && (fileName.endsWith(".mp4") || fileName.endsWith(".mkv") || fileName.endsWith(".mov") || fileName.endsWith(".avi"))) {
                    results.add(new MediaItem(file.getName(), file.getAbsolutePath(), 0, file.length()));
                }
            }
        }
    }
}
