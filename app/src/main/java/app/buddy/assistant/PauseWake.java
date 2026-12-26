package app.buddy.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

/**
 * Ends a pause on time when the phone slept through its end: the main thread's timer stands still in deep sleep, so
 * RunControl looks at the time again when the screen goes on or is unlocked. Listens only while there is a pause.
 */
final class PauseWake extends BroadcastReceiver implements RunControl.Listener {
    private final Context app;
    private boolean on;

    PauseWake(Context c) {
        app = c.getApplicationContext();
    }

    @Override
    public void paused(boolean browser, int note, int toast) {
        if (on) return;
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        app.registerReceiver(this, f);
        on = true;
    }

    @Override
    public void pauseEnded() {
        if (!on) return;
        on = false;
        app.unregisterReceiver(this);
    }

    @Override
    public void onReceive(Context c, Intent i) {
        RunControl.checkOverdue();
    }
}
