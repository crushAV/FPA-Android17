package fun.fpa;

import android.app.Application;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

import fun.fpa.provider.SignatureProvider;
import fun.fpa.repo.RepoCache;
import fun.fpa.utils.AppLanguage;
import fun.fpa.utils.DataUtils;
import fun.fpa.utils.UserUtils;

/**
 * 应用入口类，负责管理端进程的全局初始化与共享状态准备。
 */
public class FPAApp extends Application {
    public static Context appContext;
    public static String fp_path;

    public static volatile IRemoteService service;
    private static volatile Handler mainHandler;

    private static Handler getMainHandler() {
        Handler handler = mainHandler;
        if (handler == null) {
            synchronized (FPAApp.class) {
                handler = mainHandler;
                if (handler == null) {
                    handler = new Handler(Looper.getMainLooper());
                    mainHandler = handler;
                }
            }
        }
        return handler;
    }

    /**
     * 在主线程弹出一条短提示。
     */
    public static void toast(String msg){
        Context context = appContext;
        if (context == null) {
            return;
        }
        getMainHandler().post(()-> Toast.makeText(context, "" + msg, Toast.LENGTH_SHORT).show());
    }

    /**
     * 在应用附加基础上下文时缓存全局 Context。
     */
    @Override
    protected void attachBaseContext(Context base) {
        Context wrapped = AppLanguage.wrap(base);
        appContext = wrapped;
        super.attachBaseContext(wrapped);
    }

    /**
     * 将内置辅助 dex 复制到应用私有目录。
     */
    @Override
    public void onCreate() {
        super.onCreate();

        UserUtils.getAllUserIds();

        fp_path = new File(appContext.getFilesDir(), "fp.dex").getAbsolutePath();
        copyAsset("assets/fp.dex", new File(fp_path));

        SignatureProvider.ensureBuiltinSignature();

        // 冷启动就把仓库列表拉好，打开仓库页直接命中缓存。
        RepoCache.prefetch(appContext);
    }

    /**
     * 将内置资源复制到应用私有目录；资源缺失时跳过。
     */
    private void copyAsset(String assetName, File dest) {
        try (InputStream input = getClassLoader().getResourceAsStream(assetName)) {
            if (input == null) {
                return;
            }
            File parent = dest.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            try (FileOutputStream output = new FileOutputStream(dest)) {
                DataUtils.copyStream(input, output);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
