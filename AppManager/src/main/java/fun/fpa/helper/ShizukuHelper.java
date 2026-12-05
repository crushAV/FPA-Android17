package fun.fpa.helper;

import android.content.pm.PackageManager;

import fun.fpa.utils.XCall;
import rikka.shizuku.Shizuku;

/**
 * ShizukuHelper 工具类，负责通用辅助逻辑。
 */
public class ShizukuHelper {
    /**
     * 判断Enabled相关状态。
     */
    public static boolean isEnabled(){
        try {
            return Shizuku.getVersion() != -1;
        }catch (Exception e){
            return false;
        }

    }
    /**
     * 判断是否具备Permission相关条件。
     */
    public static boolean hasPermission(){
        try {
            if (Shizuku.isPreV11()){
                return false;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED){
                return true;
            }
        }catch (Exception e){
            return false;
        }


        return false;
    }

    /**
     * 处理requestPermission相关逻辑。
     */
    public static void requestPermission(XCall<Boolean> callback){
        var requestResult = new Shizuku.OnRequestPermissionResultListener() {
            /**
             * 处理onRequestPermissionResult相关回调。
             */
            @Override
            public void onRequestPermissionResult(int requestCode, int grantResult) {
                Shizuku.removeRequestPermissionResultListener(this);
                callback.call(grantResult == PackageManager.PERMISSION_GRANTED);
            }
        };
        Shizuku.addRequestPermissionResultListener(requestResult);
        Shizuku.requestPermission(999);
    }
}
