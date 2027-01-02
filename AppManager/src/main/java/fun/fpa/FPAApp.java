package fun.fpa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import fun.fpa.provider.SignatureProvider;
import fun.fpa.repo.RepoCache;
import fun.fpa.utils.AppLanguage;
import fun.fpa.utils.DataUtils;

/**
 * 应用入口类，负责管理端进程的全局初始化与共享状态准备。
 */
public class FPAApp extends Application {
    public static Context appContext;
    public static String fp_path;

    public static volatile IRemoteService service;
    private static volatile Handler mainHandler;

    private static final String PREFS_INIT = "fpa_init";
    private static final String KEY_FP_DEX_VERSION = "fp_dex_version";
    private static final ExecutorService INIT_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "fpa-init");
        t.setDaemon(true);
        return t;
    });
    private static final CountDownLatch INIT_LATCH = new CountDownLatch(1);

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

        final Context ctx = appContext;
        fp_path = new File(ctx.getFilesDir(), "fp.dex").getAbsolutePath();

        // 首帧只做轻量初始化：释放内置 dex 与内置签名都放到后台线程，
        // 真正打补丁前在 AppPatchHandler 中等待初始化完成。
        INIT_EXECUTOR.execute(() -> {
            try {
                copyAssetIfNeeded(ctx);
            } catch (Throwable e) {
                e.printStackTrace();
            }
            try {
                SignatureProvider.ensureBuiltinSignature();
            } catch (Throwable e) {
                e.printStackTrace();
            } finally {
                INIT_LATCH.countDown();
            }
        });

        // 冷启动就把仓库列表拉好，打开仓库页直接命中缓存（内部已走后台线程）。
        RepoCache.prefetch(appContext);
    }

    /** 等待后台初始化完成；由后台修补线程调用，超时后继续以便由调用方暴露真实错误。 */
    public static void awaitBackgroundInit() {
        try {
            INIT_LATCH.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 将内置 fp.dex 复制到应用私有目录；仅首次安装或版本升级后执行，资源缺失时跳过。
     */
    private static void copyAssetIfNeeded(Context ctx) {
        File dest = new File(fp_path);
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_INIT, Context.MODE_PRIVATE);
        if (dest.isFile() && dest.length() > 0
                && prefs.getInt(KEY_FP_DEX_VERSION, -1) == BuildConfig.VERSION_CODE) {
            return;
        }
        try (InputStream input = openFpDexAsset(ctx)) {
            if (input == null) {
                return;
            }
            File parent = dest.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            File tmp = new File(parent, "fp.dex.tmp");
            try (FileOutputStream output = new FileOutputStream(tmp)) {
                DataUtils.copyStream(input, output);
                output.getFD().sync();
            }
            if (!tmp.renameTo(dest)) {
                //noinspection ResultOfMethodCallIgnored
                dest.delete();
                if (!tmp.renameTo(dest)) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                    return;
                }
            }
            prefs.edit().putInt(KEY_FP_DEX_VERSION, BuildConfig.VERSION_CODE).apply();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static InputStream openFpDexAsset(Context ctx) throws Exception {
        InputStream input = FPAApp.class.getClassLoader().getResourceAsStream("assets/fp.dex");
        if (input != null) {
            return input;
        }
        try {
            return ctx.getAssets().open("fp.dex");
        } catch (Exception ignored) {
            return null;
        }
    }
}
