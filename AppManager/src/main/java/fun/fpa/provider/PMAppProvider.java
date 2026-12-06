package fun.fpa.provider;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

import fun.fpa.utils.UserUtils;

/**
 * PMAppProvider 提供器，负责封装数据访问或能力分发逻辑。
 */
public class PMAppProvider extends IAppInfoProvider{
    private static final String TAG = "PMAppProvider";

    /**
     * 应用图标缓存。
     *
     * loadIcon() 每次都会重新解析资源、生成新的 Drawable，主列表和选择对话框里
     * 逐项调用时开销不小；这里按包名缓存最近用到的图标，命中就直接复用。
     */
    private static final android.util.LruCache<String, Drawable> ICON_CACHE =
            new android.util.LruCache<String, Drawable>(64) {
                @Override
                protected int sizeOf(String key, Drawable value) {
                    return 1;
                }
            };

    /**
     * 查询AllAppInfo相关信息。
     */
    @Override
    public List<AppInfo> queryAllAppInfo() {
        var pm = mContext.getPackageManager();
        List<PackageInfo> pkgs = getCurrentUserApkInfo(pm);
        HashMap<String, AppInfo> infos = new HashMap<>();
        int currentUserId = UserUtils.getSelfUserId();

        for (PackageInfo info : pkgs){
            if (info == null || info.applicationInfo == null || info.applicationInfo.sourceDir == null
                    || !info.applicationInfo.sourceDir.startsWith("/data/app")) continue;
            AppInfo newInfo = infos.computeIfAbsent(info.packageName, k -> new AppInfo());
            newInfo.name = info.applicationInfo.loadLabel(pm).toString();
            newInfo.packageName = info.packageName;
            newInfo.versionName = info.versionName;
            newInfo.versionCode = info.getLongVersionCode();
            newInfo.apkPath = info.applicationInfo.sourceDir;

            if (!newInfo.userIds.contains(currentUserId)) {
                newInfo.userIds.add(currentUserId);
            }
            boolean isSystemApp = (info.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean isUpdatedSystemApp = (info.applicationInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;

            newInfo.isSystemApp = isSystemApp || isUpdatedSystemApp;
            CharSequence desc = info.applicationInfo.loadDescription(pm);

            if (info.applicationInfo.splitPublicSourceDirs != null){
                newInfo.splitPath = new ArrayList<>(Arrays.asList(info.applicationInfo.splitPublicSourceDirs));
            }


            if (desc != null) newInfo.desc = desc.toString();
        }

        return new ArrayList<>(infos.values());
    }

    /**
     * 获取CurrentUserApkInfo相关信息。
     */
    private static List<PackageInfo> getCurrentUserApkInfo(PackageManager pm){
        HashMap<String, PackageInfo> result = new HashMap<>();
        int userId = UserUtils.getSelfUserId();
        try {
            List<PackageInfo> packages = getInstalledPackagesForUser(pm, 0L, userId);
            if (packages != null) {
                for (PackageInfo info : packages) {
                    if (info != null && info.packageName != null) {
                        result.put(info.packageName, info);
                    }
                }
            }
        }catch (Exception ignored){}

        return new ArrayList<>(result.values());
    }

    /**
     * 获取InstalledPackagesForUser相关信息。
     */
    @SuppressWarnings("unchecked")
    private static List<PackageInfo> getInstalledPackagesForUser(PackageManager pm, long flags, int userId) {
        try {
            Method method = pm.getClass().getMethod("getInstalledPackages", long.class, int.class);
            method.setAccessible(true);
            Object value = method.invoke(pm, flags, userId);
            if (value instanceof List<?>) {
                ArrayList<PackageInfo> packages = new ArrayList<>();
                for (Object item : (List<?>) value) {
                    if (item instanceof PackageInfo) {
                        packages.add((PackageInfo) item);
                    }
                }
                return packages;
            }
        } catch (Exception e) {
            Log.w(TAG, "Falling back to public getInstalledPackages for user=" + userId, e);
        }
        return pm.getInstalledPackages((int) flags);
    }

    /**
     * 查询AppInfoByPackageName相关信息。
     */
    @Override
    public AppInfo queryAppInfoByPackageName(String packageName) {
        try {
            PackageManager manager = mContext.getPackageManager();
            AppInfo newInfo = new AppInfo();
            PackageInfo info = manager.getPackageInfo(packageName, 0);
            newInfo.name = info.applicationInfo.loadLabel(manager).toString();
            newInfo.packageName = info.packageName;
            newInfo.versionName = info.versionName;
            newInfo.versionCode = info.getLongVersionCode();
            newInfo.apkPath = info.applicationInfo.sourceDir;
            newInfo.userIds.add(UserUtils.getSelfUserId());
            boolean isSystemApp = (info.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean isUpdatedSystemApp = (info.applicationInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            newInfo.isSystemApp = isSystemApp || isUpdatedSystemApp;
            if (info.applicationInfo.splitPublicSourceDirs != null){
                newInfo.splitPath = new ArrayList<>(Arrays.asList(info.applicationInfo.splitPublicSourceDirs));
            }
            return newInfo;
        }catch (Exception e){
            return null;
        }

    }

    /**
     * 获取AppIconByPackageName相关信息。
     */
    @Override
    public Drawable getAppIconByPackageName(String packageName) {
        Drawable cached = ICON_CACHE.get(packageName);
        if (cached != null) {
            return cached;
        }
        try {
            PackageManager manager = mContext.getPackageManager();
            PackageInfo info = manager.getPackageInfo(packageName, 0);
            Drawable icon = info.applicationInfo.loadIcon(manager);
            if (icon != null) {
                ICON_CACHE.put(packageName, icon);
            }
            return icon;
        }catch (Exception e){
            Log.w(TAG, "load icon failed: " + packageName, e);
        }
        return null;
    }
}
