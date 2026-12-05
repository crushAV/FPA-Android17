package fun.fpa.provider;

import android.content.pm.ApplicationInfo;
import android.content.pm.IPackageManager;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ParceledListSlice;
import android.graphics.drawable.Drawable;
import android.util.Log;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import fun.fpa.utils.UserUtils;
import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

/**
 * ShizukuAppProvider 提供器，负责封装数据访问或能力分发逻辑。
 */
public class ShizukuAppProvider extends IAppInfoProvider{
    /**
     * 查询AllAppInfo相关信息。
     */
    @Override
    public List<AppInfo> queryAllAppInfo() {
        IPackageManager pm = IPackageManager.Stub.asInterface(new ShizukuBinderWrapper(SystemServiceHelper.getSystemService("package")));
        if (pm == null) return Collections.emptyList();
        ParceledListSlice<PackageInfo> slice = pm.getInstalledPackages(0, UserUtils.getSelfUserId());
        if (slice == null) return Collections.emptyList();
        List<PackageInfo> list = slice.getList();
        if (list == null) return Collections.emptyList();
        List<AppInfo> result = new java.util.ArrayList<>();
        for (PackageInfo info : list) {
            if (!info.applicationInfo.sourceDir.startsWith("/data/app")) continue;
            AppInfo newInfo = new AppInfo();
            newInfo.name = info.applicationInfo.loadLabel(mContext.getPackageManager()).toString();
            newInfo.packageName = info.packageName;
            newInfo.versionName = info.versionName;
            newInfo.versionCode = info.getLongVersionCode();
            newInfo.apkPath = info.applicationInfo.sourceDir;
            newInfo.userIds.add(info.applicationInfo.uid % 100000);
            boolean isSystemApp = (info.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean isUpdatedSystemApp = (info.applicationInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;

            newInfo.isSystemApp = isSystemApp || isUpdatedSystemApp;
            CharSequence desc = info.applicationInfo.loadDescription(mContext.getPackageManager());
            if (info.applicationInfo.splitPublicSourceDirs != null){
                newInfo.splitPath = Arrays.asList(info.applicationInfo.splitPublicSourceDirs);
            }
            if (desc != null) newInfo.desc = desc.toString();
            result.add(newInfo);
        }
        return result;
    }

    /**
     * 查询AppInfoByPackageName相关信息。
     */
    @Override
    public AppInfo queryAppInfoByPackageName(String packageName) {
        IPackageManager pm = IPackageManager.Stub.asInterface(new ShizukuBinderWrapper(SystemServiceHelper.getSystemService("package")));
        if (pm == null) return null;
        try {
            ApplicationInfo info = pm.getApplicationInfo(packageName, 0, UserUtils.getSelfUserId());
            PackageInfo pInfo = pm.getPackageInfo(packageName, 0, UserUtils.getSelfUserId());
            if (info == null) return null;
            AppInfo newInfo = new AppInfo();
            newInfo.name = info.loadLabel(mContext.getPackageManager()).toString();
            newInfo.packageName = info.packageName;
            newInfo.versionName = pInfo.versionName;
            newInfo.versionCode = pInfo.getLongVersionCode();
            newInfo.apkPath = info.sourceDir;
            newInfo.userIds.add(info.uid % 100000);
            boolean isSystemApp = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean isUpdatedSystemApp = (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;

            newInfo.isSystemApp = isSystemApp || isUpdatedSystemApp;
            CharSequence desc = info.loadDescription(mContext.getPackageManager());
            if (info.splitPublicSourceDirs != null){
                newInfo.splitPath = Arrays.asList(info.splitPublicSourceDirs);
            }

            if (desc != null) newInfo.desc = desc.toString();
            return newInfo;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 获取AppIconByPackageName相关信息。
     */
    @Override
    public Drawable getAppIconByPackageName(String packageName) {
        try {
            IPackageManager pm = IPackageManager.Stub.asInterface(new ShizukuBinderWrapper(SystemServiceHelper.getSystemService("package")));
            if (pm == null) return null;
            PackageManager manager = mContext.getPackageManager();
            PackageInfo info = pm.getPackageInfo(packageName, 0, UserUtils.getSelfUserId());
            return info.applicationInfo.loadIcon(manager);
        }catch (Exception e){
            e.printStackTrace();
        }
        return null;
    }
}
