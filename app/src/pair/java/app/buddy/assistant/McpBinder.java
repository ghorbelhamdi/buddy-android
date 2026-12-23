package app.buddy.assistant;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.system.ErrnoException;

import java.io.IOException;

/**
 * The end of a connection that receives (the door, the line or the ear, see McpProtocol), written by hand as the phone's
 * build has no aidl compiler. It takes one-way messages only, and only from the app it is for: Android's own calls and
 * everything that waits for an answer get false. Nothing about a message or its sender goes to the log. Messages come on
 * Android's binder threads, one after the other in the order they were sent, so nothing here may wait.
 */
abstract class McpBinder extends Binder {
    private final String name;
    private final int most;

    /** name: one of McpProtocol's; most: how many bytes a message may hold. */
    McpBinder(String name, int most) {
        this.name = name;
        this.most = most;
    }

    /** May the app with this uid say something here now? Asked for each message, before a byte of it is read. */
    abstract boolean takes(int uid);

    /** A message. Whoever gets the body reads or closes it. with: the binder that came along, or null. */
    abstract void got(int code, long id, McpBody body, IBinder with);

    /** Never calls super, which would answer Android's own codes, also to an app this isn't for. */
    @Override
    protected final boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
        if ((flags & FLAG_ONEWAY) == 0) return false;
        try {
            if (!takes(getCallingUid())) return true;
            data.enforceInterface(name);
            long id = data.readLong();
            IBinder with = data.readStrongBinder();
            got(code, id, McpBody.from(data, most), with);
        } catch (RuntimeException ignored) { // (Android would write its stack trace to the log, with what was sent)
        }
        return true;
    }

    /** The end that sends to one of the above in the other app. */
    static final class Out implements McpPipe {
        private final IBinder to;
        private final String name;
        private final IBinder with;

        /** with: what goes along with message 1, HELLO or WELCOME: the ear, or the line (or null). */
        Out(IBinder to, String name, IBinder with) {
            this.to = to;
            this.name = name;
            this.with = with;
        }

        @Override
        public void send(int code, long id, byte[] bytes) throws IOException {
            Parcel p = Parcel.obtain();
            try (McpBody body = McpBody.of(bytes)) {
                p.writeInterfaceToken(name);
                p.writeLong(id);
                p.writeStrongBinder(code == 1 ? with : null);
                body.write(p);
                to.transact(code, p, null, FLAG_ONEWAY);
            } catch (RemoteException | ErrnoException | RuntimeException e) {
                throw new IOException(e);
            } finally {
                p.recycle();
            }
        }

        @Override
        public boolean alive() {
            return to.isBinderAlive();
        }
    }
}
