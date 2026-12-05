package fun.fpa.helper;

import android.content.Context;
import android.content.pm.PackageManager;

/**
 * PMHelper 工具类，负责通用辅助逻辑。
 */
public class PMHelper {
    /**
     * 判断是否具备Permission相关条件。
     */
    public static boolean hasPermission(Context context){
        return context.checkSelfPermission("android.permission.QUERY_ALL_PACKAGES") == PackageManager.PERMISSION_GRANTED;
    }

}
