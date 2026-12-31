package android.net;

/** Stand-in for tools/skills-test.sh: a file is its bytes. */
public class Uri {
    public final byte[] data;

    public Uri(byte[] data) {
        this.data = data;
    }
}
