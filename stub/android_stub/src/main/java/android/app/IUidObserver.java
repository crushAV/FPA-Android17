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
    /** Android 13（API 33）及更早版本的旧签名。 */
    void onUidProcAdjChanged(int uid) throws RemoteException;
    /** Android 14+（API 34，含 Android 17）签名，新增 adj 参数。 */
    void onUidProcAdjChanged(int uid, int adj) throws RemoteException;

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


