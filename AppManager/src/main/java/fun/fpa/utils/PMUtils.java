package fun.fpa.utils;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Process;
import android.util.Log;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import fun.fpa.FPAApp;
import fun.fpa.R;
import fun.fpa.provider.InstallProvider;
import fun.fpa.utils.async.Async;

/**
 * PMUtils 工具类，负责通用辅助逻辑。
 */
public class PMUtils {
    /**
     * 负责RemoteInstallStage相关逻辑。
     */
    public static class RemoteInstallStage {
        public final File stageDir;
        public final ArrayList<String> stagedPaths;

        /**
         * 初始化RemoteInstallStage实例。
         */
        public RemoteInstallStage(File stageDir, ArrayList<String> stagedPaths) {
            this.stageDir = stageDir;
            this.stagedPaths = stagedPaths;
        }

        /**
         * 处理cleanup相关逻辑。
         */
        public void cleanup() {
            FileUtils.delete(stageDir);
        }
    }

    /**
     * 判断apks相关状态。
     */
    public static boolean isapks(String path){
        try (ZipFile zf = new ZipFile(path)) {
            return zf.getEntry("base.apk") != null;
        }catch (Exception ignored){}
        return false;
    }
    /**
     * 获取ApkPackageName相关信息。
     */
    public static String getApkPackageName(Context context,String apkPath){
        try {
            PackageManager manager = context.getPackageManager();
            PackageInfo info = manager.getPackageArchiveInfo(apkPath, 0);
            return info.packageName;
        }catch (Exception e){
            return "";
        }
    }
    /**
     * 获取InstallSign相关信息。
     */
    public static String getInstallSign(Context context,String packageName){
        try {
            PackageManager manager = context.getPackageManager();
            PackageInfo info = manager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES);
            if (info.signingInfo == null || info.signingInfo.getApkContentsSigners() == null
                    || info.signingInfo.getApkContentsSigners().length == 0) {
                return "";
            }
            return info.signingInfo.getApkContentsSigners()[0].toCharsString();
        }catch (Exception e){
            return "";
        }

    }
    /**
     * 获取ApkSign相关信息。
     */
    public static String getApkSign(Context context,String apkPath){
        try {
            PackageManager manager = context.getPackageManager();
            PackageInfo info = manager.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES);
            if (info == null || info.signingInfo == null
                    || info.signingInfo.getApkContentsSigners() == null
                    || info.signingInfo.getApkContentsSigners().length == 0) {
                return "";
            }
            return info.signingInfo.getApkContentsSigners()[0].toCharsString();
        }catch (Exception e){
            return "";
        }
    }

    /**
     * 获取ApkVersionCode相关信息。
     */
    public static long getApkVersionCode(Context context,String apkPath){
        try {
            PackageManager manager = context.getPackageManager();
            PackageInfo info = manager.getPackageArchiveInfo(apkPath, 0);
            return info.getLongVersionCode();
        }catch (Exception e){
            return 0;
        }
    }
    /**
     * 获取ApkSignHash相关信息。
     */
    public static int getApkSignHash(Context context,String apkPath){
        try {
            PackageManager manager = context.getPackageManager();
            PackageInfo info = manager.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES);
            if (info == null || info.signingInfo == null
                    || info.signingInfo.getApkContentsSigners() == null
                    || info.signingInfo.getApkContentsSigners().length == 0) {
                return 0;
            }
            return info.signingInfo.getApkContentsSigners()[0].hashCode();
        }catch (Exception e){
            return 0;
        }
    }
    /**
     * 处理uninstallApk相关逻辑。
     */
    public static boolean uninstallApk(Context context,String packageName){
        try {
            Uri packageURI = Uri.parse("package:" + packageName);
            Intent uninstallIntent = new Intent(Intent.ACTION_DELETE, packageURI);
            uninstallIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(uninstallIntent);
            return true;
        }catch (Exception e){
            Log.w("PMUtils", "start system uninstall failed: " + e);
            return false;
        }
    }

    /**
     * 处理stageForRemoteInstall相关逻辑。
     */
    public static RemoteInstallStage stageForRemoteInstall(Context context, List<String> sourcePaths) throws IOException {
        if (sourcePaths == null || sourcePaths.isEmpty()) {
            throw new IOException("No APK paths provided for remote install staging");
        }

        File mediaRoot = new File(Environment.getExternalStorageDirectory(), "Android/media/" + context.getPackageName() + "/install");
        if (!mediaRoot.exists() && !mediaRoot.mkdirs()) {
            throw new IOException("Failed to create media install root: " + mediaRoot.getAbsolutePath());
        }

        String requestId = String.format(Locale.ROOT, "req_%d_%s", System.currentTimeMillis(),
                UUID.randomUUID().toString().substring(0, 8));
        File stageDir = new File(mediaRoot, requestId);
        if (!stageDir.exists() && !stageDir.mkdirs()) {
            throw new IOException("Failed to create media install stage dir: " + stageDir.getAbsolutePath());
        }

        ArrayList<String> stagedPaths = new ArrayList<>();
        boolean isSplitInstall = sourcePaths.size() > 1;
        HashSet<String> usedNames = new HashSet<>();
        try {
            for (int i = 0; i < sourcePaths.size(); i++) {
                File sourceFile = new File(sourcePaths.get(i));
                if (!sourceFile.exists() || !sourceFile.isFile()) {
                    throw new IOException("APK not found: " + sourceFile.getAbsolutePath());
                }
                String desiredName = isSplitInstall && i == 0 ? "base.apk" : sourceFile.getName();
                String targetName = uniqueFileName(desiredName, i, usedNames);
                File targetFile = new File(stageDir, targetName);
                copyFileOrThrow(sourceFile, targetFile);
                stagedPaths.add(targetFile.getAbsolutePath());
            }
            return new RemoteInstallStage(stageDir, stagedPaths);
        } catch (IOException e) {
            FileUtils.delete(stageDir);
            throw e;
        } catch (RuntimeException e) {
            FileUtils.delete(stageDir);
            throw new IOException("Failed to stage APK for remote install", e);
        }
    }

    /**
     * 生成互不冲突的文件名；即使 desiredName 恰好占用候选重名后缀也不会死循环。
     */
    static String uniqueFileName(String desiredName, int index, Set<String> usedNames) {
        String base = desiredName == null || desiredName.isEmpty() ? "apk_" + index + ".apk" : desiredName;
        String candidate = base;
        int suffix = 1;
        while (!usedNames.add(candidate)) {
            candidate = index + "_" + suffix + "_" + base;
            suffix++;
        }
        return candidate;
    }

    /**
     * 复制FileOrThrow相关内容。
     */
    private static void copyFileOrThrow(File sourceFile, File targetFile) throws IOException {
        File parent = targetFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Failed to create directory: " + parent.getAbsolutePath());
        }

        try (FileInputStream fis = new FileInputStream(sourceFile);
             FileOutputStream fos = new FileOutputStream(targetFile)) {
            byte[] buffer = new byte[8192];
            int len;
            while ((len = fis.read(buffer)) != -1) {
                fos.write(buffer, 0, len);
            }
            fos.flush();
        }
    }

    /**
     * 处理installApk相关逻辑。
     */
    public static void installApk(Context context, String path){
        // 大包复制要几秒到几十秒，放在主线程会阻塞 UI 触发 ANR，
        // 表现就是界面被系统退出或点击无响应。
        final Context appContext = context.getApplicationContext();
        Async.runCommon("fpa-install-apk", () -> {
            try {
                File apk = new File(path);
                if (!apk.isFile() || apk.length() == 0) {
                    throw new IllegalStateException("apk 不存在或为空: " + path);
                }

                // 产物本来就在应用 cacheDir 里，直接交给 FileProvider，
                // 不再往外部存储复制一份（大包上是双重开销）。
                Uri apkUri = FileProvider.getUriForFile(appContext,
                        appContext.getPackageName() + ".FileProvider", apk);

                Intent intent = new Intent(Intent.ACTION_VIEW);
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                intent.addCategory("android.intent.category.DEFAULT");
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                intent.setDataAndType(apkUri, "application/vnd.android.package-archive");

                appContext.startActivity(intent);
            } catch (Throwable ex) {
                // 复制/拉起失败必须告知，否则用户只看到“没反应”。
                Log.e("PMUtils", "install apk failed", ex);
                FPAApp.toast(appContext.getString(
                        R.string.install_launch_failed_format,
                        ex.getMessage() != null ? ex.getMessage() : ex.toString()
                ));
            }
        });
    }
    /**
     * 处理installApks相关逻辑。
     */
    public static void installApks(Context context, String baseApk, List<String> apkFiles){
        // 同 installApk：复制 + 写 session 都很耗时，不能占主线程。
        Async.runCommon("fpa-install-apks", () -> installApksBlocking(context, baseApk, apkFiles));
    }

    private static void installApksBlocking(Context context, String baseApk, List<String> apkFiles){
        final Context appContext = context.getApplicationContext();
        // 每次安装使用独立临时名，避免并发安装互相覆盖/删除 base 文件。
        final String baseApkPath = new File(appContext.getCacheDir(),
                "base_install_" + UUID.randomUUID().toString().substring(0, 8) + ".apk").getAbsolutePath();
        PackageInstaller packageInstaller = appContext.getPackageManager().getPackageInstaller();
        int sessionId = -1;
        PackageInstaller.Session session = null;
        boolean committed = false;
        try {
            copyFileOrThrow(new File(baseApk), new File(baseApkPath));
            ArrayList<String> mPatchs = new ArrayList<>();
            mPatchs.add(baseApkPath);
            if (apkFiles != null) {
                mPatchs.addAll(apkFiles);
            }

            try {
                for (PackageInstaller.SessionInfo info : packageInstaller.getMySessions()) {
                    try {
                        packageInstaller.abandonSession(info.getSessionId());
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
            // 创建 session 参数
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setInstallLocation(0);
            params.setInstallReason(PackageManager.INSTALL_REASON_USER);

            // 创建 Session
            sessionId = packageInstaller.createSession(params);
            session = packageInstaller.openSession(sessionId);

            // 写入所有 split apk 到 session
            HashSet<String> usedEntryNames = new HashSet<>();
            int entryIndex = 0;
            for (String path : mPatchs) {
                File apk = new File(path);
                if (!apk.isFile()) {
                    throw new IOException("APK not found: " + path);
                }
                String name = uniqueFileName(apk.getName(), entryIndex++, usedEntryNames);
                long sizeBytes = apk.length();
                try (OutputStream out = session.openWrite(name, 0, sizeBytes);
                     InputStream in = new FileInputStream(apk)) {
                    DataUtils.copyStream(in, out);
                    session.fsync(out);
                }
            }

            // 提交安装
            Intent callbackIntent = new Intent(appContext, InstallProvider.class);
            PendingIntent pendingIntent = PendingIntent.getService(
                    appContext,
                    0,
                    callbackIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE
            );
            session.commit(pendingIntent.getIntentSender());
            committed = true;
        } catch (Throwable e) {
            Log.e("FPA", "installApks failed", e);
            if (sessionId != -1 && !committed) {
                try {
                    packageInstaller.abandonSession(sessionId);
                } catch (Throwable ignored) {
                }
            }
            FPAApp.toast(appContext.getString(
                    R.string.install_result_failed_format,
                    e.getMessage() != null ? e.getMessage() : e.toString()
            ));
        } finally {
            if (session != null) {
                try {
                    session.close();
                } catch (Throwable ignored) {
                }
            }
            FileUtils.delete(new File(baseApkPath));
        }
    }
}
