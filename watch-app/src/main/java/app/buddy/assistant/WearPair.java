package app.buddy.assistant;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.view.View;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * Connects the watch with Buddy on a phone. The watch is paired with that phone in Android already, so nothing is searched:
 * the phone is one of the devices the watch knows. Both then show a code, and the user says on both that it's the same.
 */
public class WearPair extends WearScreen {
    private boolean same, tried;
    /** Bluetooth wasn't allowed at the last try. */
    private boolean refused;
    /** Bluetooth was off at the last try. */
    private boolean off;
    /** Several phones, and none is chosen yet. */
    private List<BluetoothDevice> choice;

    @Override
    boolean alone() {
        return true;
    }

    @Override
    protected void onDestroy() {
        if (isFinishing()) link.cancelPair();
        super.onDestroy();
    }

    @Override
    void seen() {
        // (also when it was allowed or turned on meanwhile, in the watch's settings or on Android's question)
        if (!tried || refused && WearTrouble.allowed(this) || off && !refused && on()) begin();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (refused && WearTrouble.allowed(this)) begin();
        else remake();
    }

    private static boolean on() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        return a != null && a.isEnabled();
    }

    private void begin() {
        same = false;
        off = false;
        choice = null;
        tried = true;
        refused = link.demo == null && !WearTrouble.allowed(this);
        if (link.demo != null) {
            pair("", "Sample phone");
            return;
        }
        if (refused) {
            WearTrouble.allow(this);
            remake();
            return;
        }
        off = !on();
        List<BluetoothDevice> phones = new ArrayList<>(), all = new ArrayList<>();
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a != null && a.isEnabled()) for (BluetoothDevice d : a.getBondedDevices()) {
                all.add(d);
                BluetoothClass k = d.getBluetoothClass();
                if (k != null && k.getMajorDeviceClass() == BluetoothClass.Device.Major.PHONE) phones.add(d);
            }
        } catch (SecurityException e) {
            // (taken away this very moment: the list stays empty)
        }
        // some phones don't say what they are
        choice = phones.isEmpty() ? all : phones;
        if (choice.size() == 1) pair(choice.get(0));
        else remake();
    }

    private void pair(BluetoothDevice d) {
        String name = null;
        try {
            name = d.getName();
        } catch (SecurityException e) {
            // (it has none then)
        }
        pair(d.getAddress(), name == null ? d.getAddress() : name);
    }

    private void pair(String address, String name) {
        choice = null;
        stayOn(WatchWire.PAIR_MS + 20_000);
        link.pair(address, name);
        remake();
    }

    @Override
    void link() {
        super.link();
        if (!tried) return;
        if (link.at == WearLink.At.ON) {
            WearBuzz.tick(this);
            finish();
        } else {
            if (link.at != WearLink.At.CALLING) stayOn(30_000); // (it failed)
            remake();
        }
    }

    private void tapped() {
        same = true;
        link.same();
        remake();
    }

    @Override
    void make() {
        float bottom = WearUi.low(26, 13);
        View cancel = WearUi.round(this, R.drawable.ms_close, 40, WearUi.TEXT, 84, WearUi.BUTTON, R.string.wear_cancel, this::finish);
        View again = WearUi.round(this, R.drawable.wear_again, 50, WearUi.DARK, 100, WearUi.ORANGE, R.string.wear_try_again, this::begin);
        if (choice != null && choice.size() > 1) {
            LinearLayout l = list(30, 90, 42, 10);
            head(l, getText(R.string.wear_which_phone));
            for (BluetoothDevice d : choice) {
                String name = null;
                try {
                    name = d.getName();
                } catch (SecurityException e) {
                    // (the address says it as well)
                }
                l.addView(new WearRow(this, name == null ? d.getAddress() : name).icon(R.drawable.ms_smartphone, WearUi.ORANGE).to(() -> pair(d)));
            }
        } else if (link.code != null) {
            code(bottom, cancel);
        } else if (refused) {
            WearTrouble.page(this, page, R.drawable.wear_face_sad, getText(R.string.wear_bluetooth_no), null, cancel,
                    WearUi.round(this, R.drawable.ms_check, 50, WearUi.DARK, 100, WearUi.ORANGE, R.string.wear_allow, this::begin));
        } else if (choice != null) {
            WearTrouble.page(this, page, R.drawable.wear_face_sad, getText(off ? R.string.wear_bluetooth_off : R.string.wear_no_phone),
                    off ? null : getText(R.string.wear_no_phone_sub), cancel, !off ? again
                            : WearUi.round(this, R.drawable.ms_check, 50, WearUi.DARK, 100, WearUi.ORANGE, R.string.wear_turn_on,
                                    () -> WearTrouble.bluetooth(this)));
        } else if (link.at == WearLink.At.CALLING || !tried) {
            rim(page).arc(WearUi.ORANGE, -60, 120).turning(true);
            LinearLayout l = middle(page, 58, 40, 12);
            l.addView(WearUi.face(this, R.drawable.wear_face, 124));
            l.addView(WearUi.line(this, getText(R.string.wear_connecting), 34, WearUi.TEXT, 700));
            bar(page, bottom, 0, cancel);
        } else {
            failed(cancel, again);
        }
    }

    private void code(float bottom, View cancel) {
        rim(page).arc(WearUi.ORANGE, -60, 120).turning(true);
        LinearLayout l = middle(page, 60, 44, 14);
        View face = WearUi.face(this, R.drawable.wear_face, WearUi.low(104, 88));
        l.addView(face);
        l.addView(WearUi.line(this, link.code, 66, WearUi.TEXT, 700));
        // the tap here and the one on the phone may come in either order
        l.addView(WearUi.line(this, getText(!same ? R.string.wear_same_ask : link.allowed ? R.string.wear_moment : R.string.wear_approve_on), 27,
                WearUi.TEXT2, 400));
        bar(page, bottom, 28, cancel, same ? null
                : WearUi.round(this, R.drawable.ms_check, 52, WearUi.DARK, 100, WearUi.ORANGE, R.string.wear_same, this::tapped));
        fit(l, face, bottom + 108);
    }

    private void failed(View cancel, View again) {
        WearLink.Trouble why = link.trouble;
        int title, sub = 0;
        if (why == WearLink.Trouble.WINDOW) {
            title = R.string.wear_open_phone;
            sub = R.string.wear_connect_sub;
        } else if (why == WearLink.Trouble.DENIED) {
            title = R.string.wear_pair_denied;
        } else if (why == WearLink.Trouble.BLUETOOTH) {
            title = R.string.wear_bluetooth_off;
        } else if (why == WearLink.Trouble.VERSION) {
            title = R.string.wear_versions;
            sub = R.string.wear_versions_sub;
        } else if (why == WearLink.Trouble.WRONG) {
            title = R.string.wear_wrong;
        } else if (why == WearLink.Trouble.KEY) {
            title = R.string.wear_not_saved;
        } else {
            title = R.string.wear_no_buddy;
            sub = R.string.wear_connect_sub;
        }
        WearTrouble.page(this, page, R.drawable.wear_face_sad, getText(title), sub != 0 ? getText(sub) : why == WearLink.Trouble.KEY ? link.detail : null,
                cancel, again);
    }
}
