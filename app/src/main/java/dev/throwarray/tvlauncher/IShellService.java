package dev.throwarray.tvlauncher;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * Hand-written equivalent of the old IShellService.aidl, so the build doesn't need the SDK's native
 * aidl binary (which doesn't run under Termux). Wire format is identical to what aidl generated.
 */
public interface IShellService extends IInterface {
    String DESCRIPTOR = "dev.throwarray.tvlauncher.IShellService";
    int TX_EXEC = 1;
    int TX_DESTROY = 16777114; // reserved by Shizuku for user-service teardown

    void destroy() throws RemoteException;

    String exec(String command) throws RemoteException;

    abstract class Stub extends Binder implements IShellService {
        public Stub() {
            attachInterface(this, DESCRIPTOR);
        }

        @Override
        public IBinder asBinder() {
            return this;
        }

        public static IShellService asInterface(IBinder b) {
            if (b == null) return null;
            IInterface local = b.queryLocalInterface(DESCRIPTOR);
            if (local instanceof IShellService) return (IShellService) local;
            return new Proxy(b);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            switch (code) {
                case INTERFACE_TRANSACTION:
                    reply.writeString(DESCRIPTOR);
                    return true;
                case TX_EXEC: {
                    data.enforceInterface(DESCRIPTOR);
                    String r = exec(data.readString());
                    reply.writeNoException();
                    reply.writeString(r);
                    return true;
                }
                case TX_DESTROY:
                    data.enforceInterface(DESCRIPTOR);
                    destroy();
                    reply.writeNoException();
                    return true;
                default:
                    return super.onTransact(code, data, reply, flags);
            }
        }
    }

    final class Proxy implements IShellService {
        private final IBinder remote;

        Proxy(IBinder remote) {
            this.remote = remote;
        }

        @Override
        public IBinder asBinder() {
            return remote;
        }

        @Override
        public String exec(String command) throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                d.writeString(command);
                remote.transact(TX_EXEC, d, r, 0);
                r.readException();
                return r.readString();
            } finally {
                r.recycle();
                d.recycle();
            }
        }

        @Override
        public void destroy() throws RemoteException {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                remote.transact(TX_DESTROY, d, r, 0);
                r.readException();
            } finally {
                r.recycle();
                d.recycle();
            }
        }
    }
}
