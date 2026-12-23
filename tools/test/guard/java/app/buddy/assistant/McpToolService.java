package app.buddy.assistant;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/** The service other apps may bind, by name only. */
public class McpToolService extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
