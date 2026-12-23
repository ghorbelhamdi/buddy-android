package app.buddy.fixture;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/** A declared service. */
public class Worker extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
