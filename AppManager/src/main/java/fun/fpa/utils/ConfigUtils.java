package fun.fpa.utils;

import android.content.SharedPreferences;

import fun.fpa.FPAApp;

/**
 * ConfigUtils 工具类，负责通用辅助逻辑。
 */
public class ConfigUtils {
    /**
     * 读取Int相关内容。
     */
    public static int readInt(String key, int defaultValue) {
        SharedPreferences sp = FPAApp.appContext.getSharedPreferences("CONFIG", 0);
        return sp.getInt(key, defaultValue);
    }
    /**
     * 写入Int相关内容。
     */
    public static void writeInt(String key, int value) {
        SharedPreferences sp = FPAApp.appContext.getSharedPreferences("CONFIG", 0);
        SharedPreferences.Editor editor = sp.edit();
        editor.putInt(key, value);
        editor.apply();
    }
}
