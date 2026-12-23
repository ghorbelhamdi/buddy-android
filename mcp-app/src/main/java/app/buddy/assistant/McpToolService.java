package app.buddy.assistant;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/**
 * What Buddy Code binds. Any app can bind it, as Android can't be told in a manifest which one may; so everybody gets the
 * same object, the door, whatever the intent, and that takes nothing from an app it doesn't know (McpHandler). The
 * session isn't kept here: Android calls onUnbind only when the last app has gone, which says nothing about Buddy Code.
 */
public final class McpToolService extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        return McpScreenHost.door();
    }
}
