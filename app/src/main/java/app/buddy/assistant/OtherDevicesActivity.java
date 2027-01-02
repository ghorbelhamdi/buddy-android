package app.buddy.assistant;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;
import static app.buddy.assistant.Ui.*;

/**
 * Settings → Other devices: the switch, the address to open, and the paired devices (see WebDevices); the user's watches
 * (WatchLink); computers agents can work on.
 */
public class OtherDevicesActivity extends Screen {
    private static final int ASK_NEARBY = 1, ASK_BLUETOOTH = 2;
    private LinearLayout body;
    /** "Add a watch", while it is open and then how it ended; null: nobody tapped it on this page. */
    private WatchLink.Adding adding;
    /** The permission was refused, or Bluetooth stayed off. */
    private boolean noBluetooth;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(R.string.web_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(0, dp(this, 4), 0, dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame)); // only the user lets devices in or removes them
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (WatchLink.adding() != null) { // (the page was made anew meanwhile: the phone was turned)
            adding = WatchLink.adding();
            adding.page(this::render);
        }
        render();
    }

    /** A new watch only while the user looks at this page. */
    @Override
    protected void onPause() {
        super.onPause();
        if (adding != null && !isChangingConfigurations()) adding.close();
    }

    private void render() {
        // (the user looks at the watch meanwhile: the page would close "Add a watch" as the screen went dark)
        boolean waits = adding != null && (adding.step == WatchLink.Step.WAITS || adding.step == WatchLink.Step.CODE || adding.step == WatchLink.Step.TAP);
        if (waits) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        body.removeAllViews();
        words(R.string.web_intro, 0);
        boolean on = WebDevices.on(this);
        String url = on ? WebDevices.url(this) : null;
        LinearLayout sw = rowGroup(this, CARD, 16);
        sw.addView(switchRow(this, getString(R.string.web_switch), getString(R.string.web_switch_info), on, now -> {
            WebDevices.setOn(this, now);
            render();
        }), full());
        if (on && Edition.full() != null) { // (only the phone turns this on: a paired device can only look)
            sw.addView(switchRow(this, getString(R.string.web_screens_switch), getString(R.string.web_screens_info),
                    Prefs.webScreens(this), now -> {
                        Prefs.setWebScreens(this, now);
                        WebDevices.changed();
                    }), full());
        }
        if (on && Edition.full() != null) sw.addView(switchRow(this, getString(R.string.stay_up), getString(R.string.stay_up_info), Prefs.staysUp(this),
                now -> BuddyCore.get().stayUp(now)), full());
        if (on) sw.addView(address(url), full());
        body.addView(sw, side(16));
        body.addView(sectionLabel(this, getString(R.string.web_devices_title)));
        List<WebDevices.Device> ds = WebDevices.devices(this);
        if (ds.isEmpty()) body.addView(text(this, getString(R.string.web_none), 14, MUTED), words());
        else {
            LinearLayout g = rowGroup(this, CARD, 16);
            for (WebDevices.Device d : ds) {
                g.addView(paired(d.name, seen(Math.max(d.seen, d.added)), getString(R.string.web_remove_text), () -> WebDevices.remove(this, d.id)), full());
            }
            body.addView(g, inset(this));
        }
        if (!on) { // (no address to open on another device yet)
            LinearLayout.LayoutParams p = words();
            p.topMargin = dp(this, 8);
            body.addView(text(this, getString(R.string.web_pair_off, getString(R.string.web_switch)), 13, MUTED), p);
        }
        if (WatchLink.hasBluetooth(this)) watches();
        computers();
    }

    /** What to open on the other device, and how it is let in there; or why no device gets here now. */
    private LinearLayout address(String url) {
        LinearLayout box = column(this);
        box.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        if (url == null) {
            box.addView(text(this, getString(R.string.web_no_tailscale), 14, WARN), full());
            return box;
        }
        box.addView(text(this, getString(R.string.web_address_label), 13, MUTED));
        TextView addr = text(this, url, 16, TEXT);
        addr.setTypeface(android.graphics.Typeface.MONOSPACE);
        addr.setTextIsSelectable(true);
        box.addView(addr, gap(6));
        Button copy = button(this, getString(R.string.web_copy), false);
        copy.setOnClickListener(v -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Buddy", url));
            Toast.makeText(this, R.string.web_copied, Toast.LENGTH_SHORT).show();
        });
        box.addView(copy, small(10));
        box.addView(text(this, getString(R.string.web_pair_how), 13, MUTED), gap(10));
        return box;
    }

    /** What is paired: its name, a line about it, and Remove, which asks first. */
    private LinearLayout paired(String name, String about, String lost, Runnable remove) {
        LinearLayout r = row(this);
        r.setPaddingRelative(dp(this, 16), dp(this, 10), dp(this, 10), dp(this, 10));
        LinearLayout tx = column(this);
        tx.setPaddingRelative(0, 0, dp(this, 12), 0);
        tx.addView(single(title(this, name, 15)));
        TextView s = text(this, about, 13, MUTED);
        s.setPaddingRelative(0, dp(this, 2), 0, 0);
        tx.addView(s);
        r.addView(tx, weight1());
        Button rm = dangerButton(this, getString(R.string.web_remove));
        rm.setOnClickListener(v -> confirmSheet(this, getString(R.string.web_remove_title, name), lost,
                getString(R.string.web_remove), true, true, () -> {
                    remove.run();
                    render();
                }));
        r.addView(rm, wrap());
        return r;
    }

    private String seen(long at) {
        return getString(R.string.web_device_seen, android.text.format.DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), 60000));
    }

    /** A paragraph on the page itself, in line with the headings. */
    private void words(int what, int bottom) {
        LinearLayout.LayoutParams p = words();
        p.bottomMargin = dp(this, bottom);
        body.addView(text(this, getString(what), 13, MUTED), p);
    }

    private LinearLayout.LayoutParams words() {
        LinearLayout.LayoutParams p = full();
        p.leftMargin = p.rightMargin = dp(this, 20);
        return p;
    }

    /** A group or a card on the page. */
    private LinearLayout.LayoutParams side(int top) {
        LinearLayout.LayoutParams p = inset(this);
        p.topMargin = dp(this, top);
        return p;
    }

    // ------------------------------------------------------------ watches

    /** The user's watches (see WatchLink). They come in over Bluetooth, whatever the switch for browsers says. */
    private void watches() {
        body.addView(sectionLabel(this, getString(R.string.watch_title)));
        words(R.string.watch_intro, 4);
        List<WatchLink.Watch> ws = WatchLink.watches(this);
        for (WatchLink.Watch w : ws) body.addView(watch(w), side(8));
        if (!ws.isEmpty() && !SetupState.batteryOk(this) && SetupState.grantable(this, SetupState.BATTERY)) {
            LinearLayout r = card();
            r.addView(title(this, getString(R.string.check_battery), 15));
            r.addView(text(this, getString(R.string.watch_battery), 13, MUTED), gap(2));
            Button fix = button(this, getString(R.string.check_fix), false);
            fix.setOnClickListener(v -> startActivity(SetupState.screen(this, SetupState.BATTERY)));
            r.addView(fix, small(10));
            body.addView(r, side(8));
        }
        if (adding != null) {
            switch (adding.step) {
                case WAITS: case CODE: case TAP:
                    body.addView(adding(), side(12));
                    return;
                case ADDED: body.addView(text(this, getString(R.string.watch_added, adding.name), 14, TEXT), note()); break;
                default: if (adding.failed) body.addView(text(this, getString(R.string.watch_add_failed), 14, TEXT), note());
            }
        }
        if (noBluetooth) body.addView(text(this, getString(R.string.watch_need_bluetooth), 14, TEXT), note());
        Button add = button(this, getString(R.string.watch_add), true);
        add.setOnClickListener(v -> {
            noBluetooth = false;
            add();
        });
        body.addView(add, belowList());
    }

    /** How adding a watch went, over the button for it. */
    private LinearLayout.LayoutParams note() {
        LinearLayout.LayoutParams p = words();
        p.topMargin = dp(this, 12);
        return p;
    }

    /** The button that adds one, under a list. */
    private LinearLayout.LayoutParams belowList() {
        LinearLayout.LayoutParams p = small(12);
        p.setMarginStart(dp(this, 16));
        p.setMarginEnd(dp(this, 16));
        return p;
    }

    private LinearLayout card() {
        LinearLayout r = column(this);
        r.setBackground(rounded(this, CARD, 20));
        r.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        return r;
    }

    private LinearLayout.LayoutParams small(int top) {
        LinearLayout.LayoutParams p = wrap(); // (a button is 44dp high by itself)
        p.topMargin = dp(this, top);
        return p;
    }

    private LinearLayout watch(WatchLink.Watch w) {
        LinearLayout box = rowGroup(this, CARD, 16);
        box.addView(paired(w.name, seen(Math.max(w.seen, w.added)), getString(R.string.watch_remove_text), () -> WatchLink.remove(this, w.id)), full());
        box.addView(switchRow(this, getString(R.string.watch_locked_switch), getString(R.string.watch_locked_info), w.whileLocked,
                on -> WatchLink.setWhileLocked(this, w.id, on)), full());
        if (Edition.full() != null) box.addView(switchRow(this, getString(R.string.watch_screen_switch),
                getString(R.string.watch_screen_info), w.screen, on -> WatchLink.setScreen(this, w.id, on)), full());
        return box;
    }

    /** The way to a new watch: it connects, both screens show a code, and the user says on both that it is the same. */
    private LinearLayout adding() {
        LinearLayout box = card();
        if (adding.step == WatchLink.Step.WAITS) {
            if (adding.failed) box.addView(text(this, getString(R.string.watch_add_again), 14, TEXT));
            box.addView(text(this, getString(R.string.watch_add_wait), 14, TEXT), gap(adding.failed ? 6 : 0));
            box.addView(stopAdding(), small(12));
            return box;
        }
        box.addView(single(title(this, adding.name, 15)));
        TextView code = title(this, adding.code, 34);
        code.setPaddingRelative(0, dp(this, 6), 0, dp(this, 6));
        box.addView(code);
        boolean asks = adding.step == WatchLink.Step.CODE;
        box.addView(text(this, getString(asks ? R.string.watch_add_code : R.string.watch_add_tap), 14, TEXT));
        if (!asks) { // (the watch may never answer)
            box.addView(stopAdding(), small(12));
            return box;
        }
        Button no = button(this, getString(R.string.card_deny), false), yes = button(this, getString(R.string.card_approve), true);
        no.setOnClickListener(v -> adding.answer(false));
        yes.setOnClickListener(v -> adding.answer(true));
        box.addView(sheetButtons(this, no, yes), gap(14));
        return box;
    }

    /** Leaves "Add a watch" with nothing added. */
    private Button stopAdding() {
        Button stop = button(this, getString(R.string.tools_handoff_cancel), false);
        stop.setOnClickListener(v -> {
            adding.close();
            adding = null;
            render();
        });
        return stop;
    }

    /** Asks for what is missing first: the permission, then Bluetooth itself. */
    private void add() {
        if (!Events.bluetoothAllowed(this)) { // (only asked for on Android 12 and newer)
            requestPermissions(new String[]{android.Manifest.permission.BLUETOOTH_CONNECT}, ASK_NEARBY);
            return;
        }
        if (!WatchLink.ready(this)) {
            try {
                startActivityForResult(new android.content.Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE), ASK_BLUETOOTH);
            } catch (android.content.ActivityNotFoundException | SecurityException e) {
                noBluetooth = true;
                render();
            }
            return;
        }
        adding = WatchLink.add(this, this::render);
        render();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] granted) {
        super.onRequestPermissionsResult(code, names, granted);
        if (code != ASK_NEARBY) return;
        if (Events.bluetoothAllowed(this)) {
            WatchLink.start(this); // (for the watches there are, if it had been taken away)
            add();
        } else {
            noBluetooth = true;
            render();
        }
    }

    @Override
    protected void onActivityResult(int code, int result, android.content.Intent data) {
        super.onActivityResult(code, result, data);
        if (code != ASK_BLUETOOTH) return;
        noBluetooth = !WatchLink.ready(this);
        if (!noBluetooth) add();
    }

    /** Computers agents can work on, over SSH (see Computers). */
    private void computers() {
        body.addView(sectionLabel(this, getString(R.string.computers_title)));
        words(R.string.computers_intro, 4);
        List<Computers.Computer> all = Computers.all(this);
        LinearLayout g = rowGroup(this, CARD, 16);
        for (Computers.Computer m : all) {
            g.addView(paired(m.name, m.where() + " · " + getString(R.string.computers_mode_each), getString(R.string.computers_remove_text),
                    () -> Computers.remove(this, m.id)), full());
        }
        if (!all.isEmpty()) body.addView(g, side(8));
        Button add = button(this, getString(R.string.computers_add), true);
        add.setOnClickListener(v -> addSheet());
        body.addView(add, belowList());
    }

    /** How a check went, over a sheet's button: read out, and a long answer scrolls in its place. */
    static TextView said(android.content.Context c) {
        TextView t = text(c, "", 13, TEXT2);
        t.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        t.setMaxLines(8);
        t.setMovementMethod(new android.text.method.ScrollingMovementMethod());
        t.setVisibility(android.view.View.GONE);
        return t;
    }

    /** A field under its name, which stays when there is text in it. */
    static void labelled(LinearLayout into, String name, android.widget.EditText field, int top) {
        android.content.Context c = into.getContext();
        TextView t = text(c, name, 13, MUTED);
        if (field.getId() == android.view.View.NO_ID) field.setId(android.view.View.generateViewId());
        t.setLabelFor(field.getId());
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(c, top);
        into.addView(t, p);
        LinearLayout.LayoutParams f = full();
        f.topMargin = dp(c, 4);
        into.addView(field, f);
    }

    private android.widget.EditText field(String hint, String value) {
        android.widget.EditText et = new android.widget.EditText(this);
        Ui.caret(et);
        et.setHint(hint);
        et.setText(value);
        et.setHintTextColor(MUTED);
        et.setTextColor(TEXT);
        et.setTextSize(15);
        et.setSingleLine(true);
        et.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        et.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        return et;
    }

    /** Name, address and user; Buddy's key to add on that computer (every command asks). */
    private void addSheet() {
        if (!Linux.installed(this)) {
            Toast.makeText(this, R.string.computers_need_linux, Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout c = column(this);
        sheetTitle(c, getString(R.string.computers_add), null);
        android.widget.EditText name = field("", getString(R.string.computers_name_default));
        android.widget.EditText host = field("100.x.y.z", "");
        android.widget.EditText user = field("", "");
        android.widget.EditText port = field("22", "22");
        port.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        labelled(c, getString(R.string.computers_name), name, 14);
        labelled(c, getString(R.string.computers_host), host, 10);
        labelled(c, getString(R.string.computers_user), user, 10);
        labelled(c, getString(R.string.computers_port), port, 10);
        c.addView(text(this, getString(R.string.computers_key_info), 13, MUTED), gap(14));
        TextView key = text(this, getString(R.string.computers_key_making), 12, TEXT);
        key.setTypeface(android.graphics.Typeface.MONOSPACE);
        key.setTextIsSelectable(true);
        key.setBackground(rounded(this, BG, 12));
        key.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        c.addView(key, gap(6));
        Button copy = button(this, getString(R.string.computers_copy_key), false);
        copy.setEnabled(false);
        c.addView(copy, small(8));
        // (how the check went stays in sight with the button)
        LinearLayout foot = column(this);
        TextView status = said(this);
        foot.addView(status, full());
        Button save = button(this, getString(R.string.computers_check_add), true);
        foot.addView(sheetButtons(this, save), gap(8));
        android.app.Dialog d = footerSheet(this, c, foot, true);
        new Thread(() -> {
            String pub, err = null;
            try {
                pub = Computers.publicKey(this);
            } catch (Exception e) {
                pub = null;
                err = e.getMessage();
            }
            final String k = pub, e = err;
            runOnUiThread(() -> {
                key.setText(k != null ? k : getString(R.string.computers_key_failed, String.valueOf(e)));
                copy.setEnabled(k != null);
                copy.setOnClickListener(v -> {
                    getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Buddy key", k));
                    Toast.makeText(this, R.string.computers_key_copied, Toast.LENGTH_SHORT).show();
                });
            });
        }, "computer-key").start();
        save.setOnClickListener(v -> {
            status.setVisibility(android.view.View.VISIBLE);
            String n = name.getText().toString().trim(), h = host.getText().toString().trim(), u = user.getText().toString().trim();
            int pt;
            try {
                pt = Integer.parseInt(port.getText().toString().trim());
            } catch (NumberFormatException ex) {
                pt = 22;
            }
            if (n.isEmpty() || !Computers.validHost(h) || !Computers.validUser(u) || pt < 1 || pt > 65535) {
                status.setText(R.string.computers_fill_in);
                return;
            }
            Computers.Computer m = new Computers.Computer(Computers.newId(), n, h, u, pt, "each");
            save.setEnabled(false);
            status.setText(R.string.computers_checking);
            new Thread(() -> {
                String why = Computers.check(this, m);
                runOnUiThread(() -> {
                    save.setEnabled(true);
                    if (why != null) {
                        status.setText(getString(R.string.computers_check_failed, why)); // SSH's own words
                        return;
                    }
                    Computers.add(this, m);
                    Toast.makeText(this, getString(R.string.computers_added, n), Toast.LENGTH_SHORT).show();
                    d.dismiss();
                    render();
                });
            }, "computer-check").start();
        });
        d.show();
    }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, top);
        return p;
    }
}
