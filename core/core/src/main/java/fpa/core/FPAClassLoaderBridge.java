package fpa.core;

import android.util.Log;

import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import fpa.hook.FPAHook;
import fpa.utils.DataUtils;

/**
 * FPAClassLoaderBridge 桥接类，负责连接不同层级的调用逻辑。
 */
public class FPAClassLoaderBridge {
    private static final String zipSeparator = "!/";
    /**
     * 加载ApkFile相关内容。
     */
    public static ClassLoader loadApkFile(String apkPath){
        try {
            ArrayList<byte[]> dexFiles = new ArrayList<>();
            ZipInputStream zis = new ZipInputStream(new FileInputStream(apkPath));
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.getName().startsWith("classes") && entry.getName().endsWith(".dex")) {
                    dexFiles.add(DataUtils.readAllBytes(zis));
                }
            }
            zis.close();
            return loadBytesDexFile(apkPath, dexFiles.toArray(new byte[0][]));
        }catch (Exception e){
            FPAHook.log0("FPA","load module from " + apkPath + " failed, " + Log.getStackTraceString(e));
            return null;
        }
    }
    /**
     * 加载BytesDexFile相关内容。
     */
    public static ClassLoader loadBytesDexFile(String apkPath, byte[]... dexFiles){
        ByteBuffer[] dexes = new ByteBuffer[dexFiles.length];
        for (int i = 0; i < dexFiles.length; i++) {
            dexes[i] = ByteBuffer.wrap(dexFiles[i]);
        }
        return new FPAClassLoader(dexes, apkPath + zipSeparator + "lib/arm64-v8a/", FPAClassLoader.class.getClassLoader(), apkPath);
    }
}
