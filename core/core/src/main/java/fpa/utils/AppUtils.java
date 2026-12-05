package fpa.utils;

import android.system.Os;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

/**
 * AppUtils 工具类，负责通用辅助逻辑。
 */
public class AppUtils {
    /**
     * 获取ProcessName相关信息。
     */
    public static String getProcessName() {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/cmdline"))) {
            return reader.readLine().trim();
        } catch (IOException e) {
            e.printStackTrace();
            return null;
        }
    }
    /**
     * 移除ProfileFiles相关内容。
     */
    public static void removeProfileFiles(String packageName){
        FileUtils.delete(new File("/data/misc/profiles/cur/" + (Os.getuid() / 100000)+ "/" + packageName + "/primary.prof"));
        new File("/data/misc/profiles/cur/" + (Os.getuid() / 100000)+ "/" + packageName + "/primary.prof").mkdirs();
    }

    /**
     * 处理remoteOATFiles相关逻辑。
     */
    public static void remoteOATFiles(String packageName){
        FileUtils.delete(new File("/data/user/"+  (Os.getuid() / 100000)+ "/"+packageName + "/cache/oat_primary"));
    }
}
