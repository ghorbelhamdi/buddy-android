package app.buddy.assistant;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.TimeZone;

/** See tools/linux-zone-test.sh. Argument: a folder of its own. */
public final class LinuxZoneTest {
    private static int checks, failed;

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failed++;
            System.out.println("FAIL " + what);
        }
    }

    /** A zone file whose rule gives the offsets from here on. */
    private static byte[] file(String rule) {
        String s = new String(LinuxZone.fixed(0), StandardCharsets.ISO_8859_1);
        return (s.substring(0, s.indexOf('\n')) + "\n" + rule + "\n").getBytes(StandardCharsets.ISO_8859_1);
    }

    /** Android's one file of them all: name, file, name, file… */
    private static byte[] bundle(Object... zones) {
        int index = 24, data = index + zones.length / 2 * 52, at = 0;
        ByteBuffer b = ByteBuffer.allocate(4096);
        b.put("tzdata2026e\0".getBytes(StandardCharsets.US_ASCII)).putInt(index).putInt(data).putInt(0);
        for (int i = 0; i < zones.length; i += 2) {
            b.put(Arrays.copyOf(((String) zones[i]).getBytes(StandardCharsets.US_ASCII), 40));
            int n = ((byte[]) zones[i + 1]).length;
            b.putInt(at).putInt(n).putInt(0);
            at += n;
        }
        for (int i = 1; i < zones.length; i += 2) b.put((byte[]) zones[i]);
        return Arrays.copyOf(b.array(), b.position());
    }

    private static TimeZone tz(String id) {
        return TimeZone.getTimeZone(id);
    }

    public static void main(String[] a) throws Exception {
        File dir = new File(a[0]), root = new File(dir, "linux"), tzdata = new File(dir, "tzdata");
        byte[] paris = file("CET-1CEST,M3.5.0,M10.5.0/3"), india = file("IST-5:30"), old = file("GMT0");
        old[4] = 0;
        Files.write(tzdata.toPath(), bundle("Asia/Kolkata", india, "Europe/Paris", paris, "Africa/Abidjan", old));
        Path link = new File(root, "etc/localtime").toPath(), zones = new File(root, "usr/share/zoneinfo").toPath();
        long winter = 1798200000000L, summer = 1814400000000L;

        LinuxZone.follow(root, tz("Europe/Paris"), winter, tzdata);
        check("no Linux there: none is begun", !root.exists());
        Files.createDirectories(link.getParent());
        LinuxZone.follow(root, tz("Europe/Paris"), winter, tzdata);
        check("linked by its name", Files.readSymbolicLink(link).toString().equals("/usr/share/zoneinfo/Europe/Paris"));
        check("Android's own file", Arrays.equals(paris, Files.readAllBytes(zones.resolve("Europe/Paris"))));
        Files.write(new File(dir, "Paris").toPath(), Files.readAllBytes(zones.resolve("Europe/Paris")));
        LinuxZone.follow(root, tz("Asia/Kolkata"), winter, tzdata);
        check("the phone travels, by half an hour too", Files.readSymbolicLink(link).toString().endsWith("/Asia/Kolkata")
                && Arrays.equals(india, Files.readAllBytes(zones.resolve("Asia/Kolkata"))));
        Files.delete(zones.resolve("Asia/Kolkata"));
        LinuxZone.follow(root, tz("Asia/Kolkata"), winter, tzdata);
        check("a file that went comes back", Files.isRegularFile(zones.resolve("Asia/Kolkata")));
        Files.delete(link);
        LinuxZone.follow(root, tz("Asia/Kolkata"), winter, tzdata);
        check("and so does the link", Files.isSymbolicLink(link));

        // a zone Android's file hasn't (or no file at all): the offset of the day
        LinuxZone.follow(root, tz("America/New_York"), winter, tzdata);
        Path ny = zones.resolve("America/New_York");
        check("not in the file", Arrays.equals(LinuxZone.fixed(-5 * 3600_000), Files.readAllBytes(ny)));
        LinuxZone.follow(root, tz("America/New_York"), summer, new File(dir, "none"));
        check("made again when the clocks change", Arrays.equals(LinuxZone.fixed(-4 * 3600_000), Files.readAllBytes(ny)));
        check("the oldest format isn't taken", LinuxZone.zone(tzdata, "Africa/Abidjan") == null);
        Files.write(new File(dir, "cut").toPath(), Arrays.copyOf(Files.readAllBytes(tzdata.toPath()), 60));
        check("a damaged file", LinuxZone.zone(new File(dir, "cut"), "Europe/Paris") == null);
        for (int m : new int[]{330, -570, 0, -210}) Files.write(new File(dir, "fixed" + m).toPath(), LinuxZone.fixed(m * 60_000));

        // the user's own choices stay
        Files.delete(link);
        Files.createSymbolicLink(link, Paths.get("/usr/share/zoneinfo/Asia/Tokyo"));
        LinuxZone.follow(root, tz("Europe/Paris"), winter, tzdata);
        check("the user's own link", Files.readSymbolicLink(link).toString().endsWith("/Asia/Tokyo"));
        Files.delete(link);
        Files.write(link, new byte[]{1});
        LinuxZone.follow(root, tz("Europe/Paris"), winter, tzdata);
        check("the user's own file", !Files.isSymbolicLink(link));
        Files.delete(link);
        Files.write(zones.resolve("zone.tab"), new byte[0]);
        Files.write(zones.resolve("Europe/Paris"), new byte[]{2});
        LinuxZone.follow(root, tz("Europe/Paris"), winter, tzdata);
        check("Alpine's own zones", Files.isSymbolicLink(link) && Files.readAllBytes(zones.resolve("Europe/Paris")).length == 1);

        // a folder that leads out of the Linux
        File out = new File(dir, "out");
        out.mkdir();
        Files.createSymbolicLink(zones.resolve("Asia2"), out.toPath());
        Files.move(zones.resolve("Asia"), zones.resolve("Asia-old"));
        Files.move(zones.resolve("Asia2"), zones.resolve("Asia"));
        try {
            LinuxZone.follow(root, tz("Asia/Dhaka"), winter, tzdata);
        } catch (java.io.IOException expected) {
        }
        check("nothing is written outside", out.list().length == 0 && Files.exists(zones.resolve("Asia"), LinkOption.NOFOLLOW_LINKS));

        long at = 1798200000000L;
        check("a time in UTC", Iso.iso("2026-12-25T12:00:00Z") == at);
        check("the same with the phone's offset", Iso.iso("2026-12-25T17:30:00+05:30") == at && Iso.iso("2026-12-25T13:00:00.0+01:00") == at);
        check("no time", Iso.iso("") == 0 && Iso.iso("soon") == 0);
        System.out.println(failed == 0 ? checks + " checks passed" : failed + " of " + checks + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
