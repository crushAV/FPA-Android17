package fpa.hook;

import android.provider.Settings;
import android.util.Log;

import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Array;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import dalvik.system.BaseDexClassLoader;
import fpa.core.NativeCalls;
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
        ZipFile zf = new ZipFile(AppEnv.selfApk);
        ZipEntry ze = zf.getEntry("fpa/" + libName);
        if (ze != null){
            InputStream is = zf.getInputStream(ze);
            String targetPath = AppEnv.baseApp.dataDir + "/cache/" + Settings.Secure.ANDROID_ID + "/" + libName.hashCode();
            OutputStream os = new FileOutputStream(targetPath);
            DataUtils.copyStream(is, os);
            is.close();
            os.close();
            zf.close();
            return targetPath;
        }
        zf.close();
        return "";
    }

    /**
     * 设置ClassLoaderTrusted相关状态。
     */
    public static void setClassLoaderTrusted(ClassLoader cl){
        if (cl instanceof BaseDexClassLoader){
            try {
                Object dexPathList = XField.obj(cl).name("pathList").get();
                Object obj = XField.obj(dexPathList).name("dexElements").get();
                int length = Array.getLength(obj);
                for (int i = 0; i < length; i++) {
                    Object dexElement = Array.get(obj, i);
                    Object dexFile = XField.obj(dexElement).name("dexFile").get();
                    Object mCookie = XField.obj(dexFile).name("mCookie").get();
                    try{
                        NativeCalls.setCookieTrusted(mCookie);
                    }catch (Throwable e){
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
