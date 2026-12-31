package android.content;

import android.net.Uri;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

/** Stand-in for tools/skills-test.sh. */
public class ContentResolver {
    public InputStream openInputStream(Uri uri) {
        return new ByteArrayInputStream(uri.data);
    }
}
