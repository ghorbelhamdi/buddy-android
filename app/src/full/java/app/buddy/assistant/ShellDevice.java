package app.buddy.assistant;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.content.Context;
import android.hardware.display.VirtualDisplay;
import android.hardware.display.VirtualDisplayConfig;
import android.os.Build;
import android.view.Surface;

import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;

/**
 * The virtual device behind hidden screens on phones where an ordinary one sleeps with the phone's own screen (issue
 * #91, see DisplayPower). Part of the helper (Shell), which runs as the shell user and is allowed to make one.
 *
 * Android wants an association with a companion device first. The helper makes one with an address of Buddy's own, and
 * removes it with the device; one left behind by a helper that was killed goes when the next one starts. One device
 * serves all chats, so their displays share one group, and it goes with the last of them. All of it is called with
 * Shell's lock held.
 */
// (this runs under app_process as the shell user, not in the app: the hidden-API rules lint checks don't apply)
@SuppressLint({"BlockedPrivateApi", "SoonBlockedPrivateApi", "DiscouragedPrivateApi", "PrivateApi"})
final class ShellDevice {
    private static final String VDM = "android.companion.virtual.";

    /** VirtualDeviceManager.VirtualDevice, while a display needs it. */
    private static Object device;
    private static final ShellAssociation association = new ShellAssociation(new ShellAssociation.Phone() {
        @Override
        public String run(String command) throws Exception {
            return ShellDevice.run(command);
        }

        @Override
        public void pause(long ms) throws InterruptedException {
            Thread.sleep(ms);
        }
    });
    /**
     * How many more times to look for an association that nothing uses: an earlier helper's, one that Android made too
     * late, or one that couldn't be removed. Not for ever, on a phone that never answers.
     */
    private static int untidy = 10;
    /** Why this phone gave the helper no such display: not tried again while this helper runs. */
    private static volatile String refused;

    private ShellDevice() {
    }

    static String refused() {
        return refused;
    }

    static void refuse(String why) {
        System.err.println("BUDDY_SHELL no virtual device: " + why);
        why = why.replaceAll("\\s+", " "); // (in one line, without a command's stack trace: it goes into "ping")
        refused = why.length() > 200 ? why.substring(0, 200) + "…" : why;
    }

    /** A display of the device, which is made now if there is none. */
    @TargetApi(34)
    static VirtualDisplay display(Context ctx, String name, int w, int h, int dpi, Surface to, int flags) throws Exception {
        if (device == null) device = make(ctx);
        VirtualDisplayConfig config = new VirtualDisplayConfig.Builder(name, w, h, dpi).setSurface(to).setFlags(flags).build();
        return (VirtualDisplay) device.getClass().getMethod("createVirtualDisplay", VirtualDisplayConfig.class, Executor.class,
                VirtualDisplay.Callback.class).invoke(device, config, null, null);
    }

    private static Object make(Context ctx) throws Exception {
        Object service = Shell.service("virtualdevice", VDM + "IVirtualDeviceManager");
        if (service == null || Shell.binder("companiondevice") == null) throw new IllegalStateException("this phone has no virtual devices");
        int id;
        try {
            id = association.get();
        } catch (Exception e) {
            untidy = 10; // (it may come yet)
            throw e;
        }
        Class<?> params = Class.forName(VDM + "VirtualDeviceParams$Builder"), manager = Class.forName(VDM + "VirtualDeviceManager");
        Object b = params.getConstructor().newInstance();
        params.getMethod("setName", String.class).invoke(b, "Buddy");
        params.getMethod("setLockState", int.class).invoke(b, 1 /* always unlocked: works while the phone is locked */);
        // copy and paste stays shared with the phone, as on an ordinary display: Buddy pastes into web pages
        params.getMethod("setDevicePolicy", int.class, int.class).invoke(b, 4 /* the clipboard */, 1 /* custom */);
        Constructor<?> c = manager.getDeclaredConstructor(Class.forName(VDM + "IVirtualDeviceManager"), Context.class);
        c.setAccessible(true);
        return manager.getMethod("createVirtualDevice", int.class, Class.forName(VDM + "VirtualDeviceParams"))
                .invoke(c.newInstance(service, ctx), id, params.getMethod("build").invoke(b));
    }

    /** The device goes, and the association with it. */
    static void close() {
        Object d = device;
        device = null;
        try {
            if (d != null) d.getClass().getMethod("close").invoke(d);
        } catch (Throwable ignored) { // (gone already)
        }
        try {
            if (association.end()) return;
            System.err.println("BUDDY_SHELL the association may still be there");
        } catch (Exception e) {
            System.err.println("BUDDY_SHELL the association stays: " + e);
        }
        untidy = 10; // (tidy tries again)
    }

    /** At the helper's start, and every minute: an association left behind goes, unless this helper uses it by now. */
    static void tidy() {
        if (untidy == 0 || device != null || Build.VERSION.SDK_INT < 34) return;
        untidy--;
        try {
            if (Shell.binder("companiondevice") == null || association.remove()) untidy = 0;
        } catch (Exception e) {
            System.err.println("BUDDY_SHELL no tidying: " + e);
        }
    }

    /** A command's exit code, a line break, and what it printed, errors too; it gets three seconds. */
    static String run(String command) throws Exception {
        return new String(Shell.exec(3, command), StandardCharsets.UTF_8);
    }
}
