package fun.fpa.provider;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Build;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import fun.fpa.helper.ShizukuHelper;

/**
 * 应用信息查询抽象层，负责屏蔽不同后端的数据来源差异。
 */
public abstract class IAppInfoProvider {
    Context mContext;

    /**
     * 查询当前提供器可访问的全部应用信息。
     */
    public abstract List<AppInfo> queryAllAppInfo();

    /**
     * 根据包名查询单个应用信息。
     */
    public abstract AppInfo queryAppInfoByPackageName(String packageName);

    /**
     * 获取指定包名对应的应用图标。
     */
    public abstract Drawable getAppIconByPackageName(String packageName);

    /**
     * 按当前设备环境和权限状态选择可用的数据提供实现。
     */
    public static IAppInfoProvider checkAndGetProvider(Context context){
//        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2){
//            if (ShizukuHelper.isEnabled() && ShizukuHelper.hasPermission()){
//                IAppInfoProvider provider = new ShizukuAppProvider();
//                provider.mContext = context;
//                return provider;
//            }
//        }

        IAppInfoProvider provider = new PMAppProvider();
        provider.mContext = context;
        return provider;
    }

    /**
     * 单个应用的信息结构体。
     */
    public static class AppInfo{
        public String name;
        public String packageName;
        public String versionName;
        public long versionCode;
        public String apkPath;
        public List<Integer> userIds = new ArrayList<>();
        public String desc;
        public boolean isSystemApp;
        public List<String> splitPath;
    }
}
