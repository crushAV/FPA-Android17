package fun.fpa.provider;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.Nullable;

import fun.fpa.FPAApp;
import fun.fpa.scope.DaemonServiceController;

/**
 * InstallProvider 提供器，负责封装数据访问或能力分发逻辑。
 */
public class InstallProvider  extends Service {
    public static Context mContext;
    /**
     * 处理onStartCommand相关回调。
     */
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && DaemonServiceController.ACTION_WARM_UP_MANAGER_PROCESS.equals(intent.getAction())) {
            DaemonServiceController.connectDaemonInBackground();
            return START_NOT_STICKY;
        }

        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -123);
        if (status == -1){
            Intent confirmationIntent = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            Context context = mContext != null ? mContext : getApplicationContext();
            context.startActivity(confirmationIntent);
        }else if (status == 0){
            FPAApp.toast("安装成功");
        }else if (status == 1){
            FPAApp.toast("安装失败:" + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
        }

        return START_NOT_STICKY;
    }
    /**
     * 处理onBind相关回调。
     */
    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
