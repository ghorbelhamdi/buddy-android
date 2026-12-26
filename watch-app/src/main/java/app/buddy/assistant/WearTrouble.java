package app.buddy.assistant;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/** What a screen shows while there is no connection: what is wrong, and the one thing that helps. */
final class WearTrouble {
    private WearTrouble() {
    }

    static void show(WearScreen s, FrameLayout in) {
        WearLink link = s.link;
        int title, sub, label = R.string.wear_try_again, icon = R.drawable.wear_again, face = R.drawable.wear_face_sad;
        Runnable help = link::again;
        String more = "";
        WearLink.Trouble why = link.at == WearLink.At.NEW ? null : link.trouble;
        if (why == null && !WearLink.debuggable(s) && !s.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WATCH)) {
            page(s, in, R.drawable.wear_face, s.getText(R.string.wear_for_watch), "github.com/ghorbelhamdi/buddy-android");
            return;
        }
        if (why == null) {
            title = R.string.wear_connect;
            sub = R.string.wear_connect_sub;
            face = R.drawable.wear_face;
        } else if (why == WearLink.Trouble.BLUETOOTH) {
            title = R.string.wear_bluetooth_off;
            sub = 0;
            label = R.string.wear_turn_on;
            icon = R.drawable.ms_check;
            help = () -> bluetooth(s);
        } else if (why == WearLink.Trouble.PERMISSION) {
            title = R.string.wear_bluetooth_no;
            sub = 0;
            label = R.string.wear_allow;
            icon = R.drawable.ms_check;
            help = () -> allow(s);
        } else if (why == WearLink.Trouble.STRANGER) {
            title = R.string.wear_stranger;
            sub = R.string.wear_connect_again;
        } else if (why == WearLink.Trouble.KEY) {
            title = R.string.wear_connect_again;
            sub = 0;
            more = link.detail;
        } else if (why == WearLink.Trouble.VERSION) {
            title = R.string.wear_versions;
            sub = R.string.wear_versions_sub;
        } else if (why == WearLink.Trouble.WRONG) {
            title = R.string.wear_wrong;
            sub = 0;
        } else {
            title = R.string.wear_far;
            sub = R.string.wear_far_sub;
        }
        if (why == null || why == WearLink.Trouble.STRANGER || why == WearLink.Trouble.KEY) {
            label = R.string.wear_connect;
            icon = R.drawable.ms_smartphone;
            help = () -> s.startActivity(new Intent(s, WearPair.class));
        }
        // (a phone that isn't there may be a phone that is gone: only the settings can forget it)
        page(s, in, face, s.getText(title), sub != 0 ? s.getText(sub) : more, why != WearLink.Trouble.FAR ? null
                        : WearUi.round(s, R.drawable.ms_tune, 40, WearUi.TEXT, 84, WearUi.BUTTON, R.string.wear_settings, () -> WearList.open(s, WearList.SETTINGS)),
                WearUi.round(s, icon, 48, WearUi.DARK, 100, WearUi.ORANGE, label, help));
    }

    /** The ring without a piece, a face, a title and a line, and buttons. What the phone says may be longer than the screen. */
    static void page(WearScreen s, FrameLayout in, int face, CharSequence title, CharSequence sub, View... buttons) {
        s.rim(in);
        LinearLayout l = s.middle(in, 58, 40, 12);
        View f = WearUi.face(s, face, 124);
        l.addView(f);
        boolean much = title.length() > 70;
        l.addView(WearUi.line(s, title, much ? 27 : 34, WearUi.TEXT, much ? 500 : 700));
        if (sub != null && sub.length() > 0) l.addView(WearUi.line(s, sub, 26, WearUi.TEXT2, 400));
        float bottom = WearUi.low(26, 13);
        if (WearScreen.fit(l, f, bottom + 108)) {
            s.bar(in, bottom, 28, buttons);
            return;
        }
        // without the face it begins further down, where the circle is wider, and the buttons come after its end
        in.removeView(l);
        l.setPadding(WearUi.px(54), WearUi.px(74), WearUi.px(54), WearUi.px(bottom + 30));
        LinearLayout row = WearUi.buttons(s, 28, buttons);
        row.setPadding(0, WearUi.px(8), 0, 0);
        l.addView(row, WearUi.wide());
        s.scrolls(in, l);
    }

    /** Android's own question, on the watch. */
    static void bluetooth(WearScreen s) {
        if (!allowed(s)) {
            allow(s);
            return;
        }
        try {
            s.startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
        } catch (ActivityNotFoundException | SecurityException e) {
            open(s, Settings.ACTION_BLUETOOTH_SETTINGS);
        }
    }

    static boolean allowed(WearScreen s) {
        return Build.VERSION.SDK_INT < 31 || s.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == 0;
    }

    /** Android asks; after two refusals it doesn't any more, and then only its settings help. */
    static void allow(WearScreen s) {
        if (allowed(s)) {
            s.link.again();
        } else if (WearSecrets.sp(s).getBoolean("asked", false) && !s.shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT)) {
            settings(s);
        } else {
            WearSecrets.sp(s).edit().putBoolean("asked", true).apply();
            s.requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 1);
        }
    }

    /** This app's page in the watch's settings, where a refused permission can be given. */
    static void settings(WearScreen s) {
        try {
            s.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", s.getPackageName(), null)));
        } catch (ActivityNotFoundException e) {
            open(s, Settings.ACTION_SETTINGS);
        }
    }

    private static void open(WearScreen s, String page) {
        try {
            s.startActivity(new Intent(page));
        } catch (ActivityNotFoundException | SecurityException e) {
            // (this watch has no such page)
        }
    }
}
