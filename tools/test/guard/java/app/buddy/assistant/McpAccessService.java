package app.buddy.assistant;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/** Stands for Buddy MCP's accessibility service, by name only. */
public class McpAccessService extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
