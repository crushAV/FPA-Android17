package fpa.hook;

import android.provider.Settings;
import android.system.Os;
import android.util.Log;

import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Array;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import dalvik.system.BaseDexClassLoader;
import fpa.core.NativeCalls;
import fpa.core.diagnostics.DiagnosticEvents;
import fpa.core.reflect.XField;
import fpa.utils.DataUtils;

/**
 * FPAHelper 工具类，负责通用辅助逻辑。
 */
public class FPAHelper {
    /**
     * 处理extractSo相关逻辑。
     */
    public static String extractSo(String libName) throws Exception {
        try (ZipFile zf = new ZipFile(AppEnv.selfApk)) {
            ZipEntry ze = zf.getEntry("fpa/" + libName);
            if (ze == null) {
                return "";
            }
            java.io.File dir = new java.io.File(AppEnv.baseApp.dataDir + "/cache/" + Settings.Secure.ANDROID_ID);
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
                throw new java.io.IOException("cannot create native lib cache dir: " + dir);
            }
            // 多进程应用（主进程 + :remote 等）会同时初始化并加载 core.so。
            // 共写同一个目标文件会互相截断，可能让某个进程 dlopen 到半截 so 直接崩溃，
            // 所以每个进程写自己的文件名，加载后由调用方删除。
            java.io.File target = new java.io.File(dir, libName + "-" + android.os.Process.myPid() + ".so");
            // 上次同 PID 异常退出时可能留下只读文件，先清掉再重写。
            if (target.exists() && !target.canWrite()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            try (InputStream is = zf.getInputStream(ze);
                 FileOutputStream os = new FileOutputStream(target)) {
                DataUtils.copyStream(is, os);
            }
            if (ze.getSize() >= 0 && target.length() != ze.getSize()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
                throw new java.io.IOException("extract " + libName + " incomplete: "
                        + target.length() + "/" + ze.getSize());
            }
            // Android 17（targetSdk 37）的 safer native DCL 要求 System.load 的原生库必须只读。
            // 必须在 System.load 之前设置 0444，否则会直接抛 UnsatisfiedLinkError。
            try {
                Os.chmod(target.getAbsolutePath(), 0444);
            } catch (Throwable t) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
                DiagnosticEvents.record("native", "so_prepare_failed", "failed",
                        "lib=" + libName + " reason=chmod_readonly error=" + t);
                throw new java.io.IOException("chmod read-only failed: " + libName, t);
            }
            if (target.canWrite()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
                DiagnosticEvents.record("native", "so_prepare_failed", "failed",
                        "lib=" + libName + " reason=still_writable");
                throw new java.io.IOException("extracted " + libName + " is still writable");
            }
            DiagnosticEvents.record("native", "so_ready", "ok",
                    "lib=" + libName + " readonly=1 size=" + target.length());
            return target.getAbsolutePath();
        }
    }

    /**
     * 设置ClassLoaderTrusted相关状态。
     */
    public static void setClassLoaderTrusted(ClassLoader cl){
        if (cl instanceof BaseDexClassLoader){
            try {
                Object dexPathList = XField.obj(cl).name("pathList").get();
                if (dexPathList == null) {
                    return;
                }
                Object obj = XField.obj(dexPathList).name("dexElements").get();
                if (obj == null) {
                    return;
                }
                int length = Array.getLength(obj);
                for (int i = 0; i < length; i++) {
                    try {
                        Object dexElement = Array.get(obj, i);
                        if (dexElement == null) {
                            continue;
                        }
                        Object dexFile = XField.obj(dexElement).name("dexFile").get();
                        if (dexFile == null) {
                            continue;
                        }
                        Object mCookie = XField.obj(dexFile).name("mCookie").get();
                        if (mCookie == null) {
                            continue;
                        }
                        NativeCalls.setCookieTrusted(mCookie);
                    } catch (Throwable e) {
                        FPAHook.log0("FPAHelper", "setCookieTrusted failed: " + Log.getStackTraceString(e));
                    }
                }
            } catch (Throwable e) {
                // 标记失败只会少一层隐藏 API 豁免，不能因此中断启动流程。
                FPAHook.log0("FPAHelper", "setClassLoaderTrusted failed: " + Log.getStackTraceString(e));
            }
        }
    }
}
