package fun.fpa.provider;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.Nullable;

import fun.fpa.FPAApp;
import fun.fpa.R;
import fun.fpa.scope.DaemonServiceController;

/**
 * InstallProvider 提供器，负责封装数据访问或能力分发逻辑。
 */
public class InstallProvider extends Service {
    /**
     * 处理onStartCommand相关回调。
     */
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            return START_NOT_STICKY;
        }
        if (DaemonServiceController.ACTION_WARM_UP_MANAGER_PROCESS.equals(intent.getAction())) {
            DaemonServiceController.connectDaemonInBackground();
            return START_NOT_STICKY;
        }

        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -123);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // Android 13 起无类型的 getParcelableExtra 已废弃，且类型不匹配时返回 null；
            // 这里按 API 分流取 Intent，并对 null 做保护，避免 startActivity(null) 直接崩
            Intent confirmationIntent;
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                confirmationIntent = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
            } else {
                confirmationIntent = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            }
            if (confirmationIntent != null) {
                try {
                    confirmationIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    getApplicationContext().startActivity(confirmationIntent);
                } catch (Throwable t) {
                    Log.w("InstallProvider", "start install confirmation failed", t);
                }
            }
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            FPAApp.toast(getString(R.string.install_result_success));
        } else if (status >= 0) {
            String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            FPAApp.toast(getString(
                    R.string.install_result_failed_format,
                    message != null && !message.isEmpty() ? message : String.valueOf(status)
            ));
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
