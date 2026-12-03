package app.buddy.assistant;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/**
 * The microphone of the Bluetooth headset or car whose voice button started Buddy (issue #119): Android's headset
 * profile switches to it with startVoiceRecognition, as it does for the phone's own assistant, so Buddy hears the
 * car's microphone and not the phone's in a pocket. Switched back once Buddy has stopped listening (whichever engine
 * listened: it watches Voice.listening()). Without the Nearby devices permission, or with no headset connected, the
 * phone's microphone listens as before.
 */
final class HeadsetMic {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static BluetoothHeadset headset;
    private static BluetoothDevice device;
    /** The run of watching that is current: an earlier button press's watch must not stop a later one's. */
    private static int run;

    private HeadsetMic() {
    }

    /** Switches to the headset's microphone, if one is connected; then watches for the end of listening. */
    static void start(Context c) {
        if (!Events.bluetoothAllowed(c)) return;
        BluetoothManager bm = c.getSystemService(BluetoothManager.class);
        BluetoothAdapter a = bm == null ? null : bm.getAdapter();
        if (a == null || !a.isEnabled()) return;
        final int me = ++run;
        try {
            a.getProfileProxy(c.getApplicationContext(), new BluetoothProfile.ServiceListener() {
                @Override
                public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    if (me != run) { // (a later press took over meanwhile)
                        a.closeProfileProxy(BluetoothProfile.HEADSET, proxy);
                        return;
                    }
                    stopNow(a);
                    headset = (BluetoothHeadset) proxy;
                    try {
                        java.util.List<BluetoothDevice> on = headset.getConnectedDevices();
                        if (!on.isEmpty() && headset.startVoiceRecognition(on.get(0))) device = on.get(0);
                    } catch (SecurityException ignored) {
                    }
                    watch(a, me, false, 0);
                }

                @Override
                public void onServiceDisconnected(int profile) {
                    headset = null;
                    device = null;
                }
            }, BluetoothProfile.HEADSET);
        } catch (SecurityException ignored) {
        }
    }

    /**
     * Every half second: once listening has started and then stopped, back to the phone's microphone. It gives up
     * waiting for it to start after 15 s (the bubble asked something first, or the microphone was refused).
     */
    private static void watch(final BluetoothAdapter a, final int me, final boolean heard, final int ticks) {
        main.postDelayed(() -> {
            if (me != run) return;
            boolean on = Voice.listening() || CodexLive.on();
            if (on || (!heard && ticks < 30)) watch(a, me, heard || on, ticks + 1);
            else stopNow(a);
        }, 500);
    }

    private static void stopNow(BluetoothAdapter a) {
        BluetoothHeadset h = headset;
        BluetoothDevice d = device;
        headset = null;
        device = null;
        if (h == null) return;
        try {
            if (d != null) h.stopVoiceRecognition(d);
        } catch (SecurityException ignored) {
        }
        a.closeProfileProxy(BluetoothProfile.HEADSET, h);
    }
}
