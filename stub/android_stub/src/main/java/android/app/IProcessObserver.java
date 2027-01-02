package android.app;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

public interface IProcessObserver extends IInterface {
    /**
     * Android 15+（API 35，含 Android 17）新增的进程启动回调。
     * 必须由 Stub 子类实现，否则系统 AMS 回调时会触发 AbstractMethodError。
     */
    void onProcessStarted(int pid, int processUid, int packageUid,
                          String packageName, String processName) throws RemoteException;

    void onForegroundActivitiesChanged(int pid, int uid, boolean foregroundActivities) throws RemoteException;
    void onForegroundServicesChanged(int pid, int uid, int serviceTypes) throws RemoteException;
    /** 历史本地声明（AOSP IProcessObserver 中不存在），保留以兼容现有实现。 */
    void onProcessStateChanged(int pid, int uid, int procState) throws RemoteException;
    void onProcessDied(int pid, int uid) throws RemoteException;

    abstract class Stub extends Binder implements IProcessObserver {
        @Override
        public IBinder asBinder() {
            return this;
        }

        public static IProcessObserver asInterface(IBinder obj) {
            throw new UnsupportedOperationException();
        }
    }
}


