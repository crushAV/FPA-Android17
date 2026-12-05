package android.app;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

public interface IUidObserver extends IInterface {
    void onUidStateChanged(int uid, int procState, long procStateSeq, int capability) throws RemoteException;
    void onUidGone(int uid, boolean disabled) throws RemoteException;
    void onUidActive(int uid) throws RemoteException;
    void onUidIdle(int uid, boolean disabled) throws RemoteException;
    void onUidCachedChanged(int uid, boolean cached) throws RemoteException;
    void onUidProcAdjChanged(int uid) throws RemoteException;

    abstract class Stub extends Binder implements IUidObserver {
        @Override
        public IBinder asBinder() {
            return this;
        }

        public static IUidObserver asInterface(IBinder obj) {
            throw new UnsupportedOperationException();
        }
    }
}


