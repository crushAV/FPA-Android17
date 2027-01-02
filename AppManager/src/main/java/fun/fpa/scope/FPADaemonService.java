package fun.fpa.scope;

import android.app.ActivityThread;
import android.app.Application;
import android.app.IActivityManager;
import android.app.IUidObserver;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.IPackageManager;
import android.content.pm.PackageInstaller;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import fun.fpa.BuildConfig;
import fun.fpa.IRemoteService;
import fun.fpa.RemoteInstallResult;
import fun.fpa.RemoteUserInfo;
import fun.fpa.utils.DataUtils;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

/**
 * FPADaemonService 服务，负责后台处理或进程通信逻辑。
 */
public class FPADaemonService extends IRemoteService.Stub {
    private static final String TAG = "FPADaemonService";
    private static final Pattern INSTALL_SESSION_PATTERN = Pattern.compile("\\[(\\d+)]");
    private static final String TMP_INSTALL_ROOT = "/data/local/tmp/fpa-install";

    static IPackageManager manager;
    private final ModuleXposedServiceSupport moduleXposedServiceSupport;
    private final RemoteAccessService remoteAccessService;
    private final IActivityManager activityManager;
    private final IUidObserver managerUidObserver = new ManagerUidObserver();
    private volatile int managerAppUid = -1;

    /**
     * 初始化FPADaemonService实例。
     */
    public FPADaemonService() {
        HiddenApiBypass.addHiddenApiExemptions("");
        manager = IPackageManager.Stub.asInterface(ServiceManager.getService("package"));
        activityManager = IActivityManager.Stub.asInterface(ServiceManager.getService("activity"));
        moduleXposedServiceSupport = new ModuleXposedServiceSupport();
        remoteAccessService = new RemoteAccessService(moduleXposedServiceSupport);
        refreshXposedServicesAsync();
        configureManagerProcessAsync();
        registerManagerObserverAsync();
    }

    /**
     * 处理destroy相关逻辑。
     */
    @Override
    public void destroy() throws RemoteException {
        System.exit(0);
    }

    /**
     * 处理exit相关逻辑。
     */
    @Override
    public void exit() throws RemoteException {
        destroy();
    }

    /**
     * 处理installApk相关逻辑。
     */
    @Override
    public RemoteInstallResult installApk(String path) throws RemoteException {
        return installPackageWithPm(path);
    }

    /**
     * 处理uninstallApk相关逻辑。
     */
    @Override
    public void uninstallApk(String packageName) throws RemoteException {
        if (packageName == null || packageName.trim().isEmpty()) {
            throw new RemoteException("Package name is empty");
        }
        try {
            CommandResult result = execCommand(
                    new String[]{"/system/bin/pm", "uninstall", packageName}, 120);
            if (!result.success) {
                throw new RemoteException("pm uninstall failed (exit=" + result.exitCode + "): " + result.output);
            }
        } catch (RemoteException e) {
            throw e;
        } catch (Exception e) {
            throw new RemoteException(e.toString());
        }
    }

    /**
     * 处理doDexOpt相关逻辑：优先用 shell 的 cmd package compile -m speed -f 做完整
     * speed 编译，失败时退回 IPackageManager.performDexOptMode(speed)。
     */
    @Override
    public String doDexOpt(String pkgName) throws RemoteException {
        if (pkgName == null || pkgName.trim().isEmpty()) {
            throw new RemoteException("Package name is empty");
        }
        String lastError = null;
        try {
            CommandResult result = execCommand(new String[]{
                    "/system/bin/cmd", "package", "compile", "-m", "speed", "-f", pkgName
            }, 180);
            String output = result.output == null ? "" : result.output.trim();
            if (result.exitCode == 0 && isCompileSuccess(output)) {
                return output.isEmpty() ? "Success" : output;
            }
            lastError = "cmd package compile failed (exit=" + result.exitCode + "): " + output;
        } catch (Throwable e) {
            lastError = "cmd package compile error: " + e;
        }
        try {
            if (manager == null) {
                manager = IPackageManager.Stub.asInterface(ServiceManager.getService("package"));
            }
            if (manager != null) {
                boolean ok = manager.performDexOptMode(pkgName, true, "speed", true, true, null);
                if (ok) {
                    return "Success";
                }
                lastError = (lastError == null ? "" : lastError + "; ") + "performDexOptMode returned false";
            }
        } catch (Throwable e) {
            lastError = (lastError == null ? "" : lastError + "; ") + "performDexOptMode error: " + e;
        }
        throw new RemoteException("DexOpt failed: " + (lastError == null ? "unknown" : lastError));
    }

    /**
     * 判断 cmd package compile 的输出是否表示成功。
     */
    private boolean isCompileSuccess(String output) {
        if (output == null || output.isEmpty()) {
            return true;
        }
        String lower = output.toLowerCase(java.util.Locale.ROOT);
        return !(lower.contains("failure") || lower.contains("error")
                || lower.contains("exception") || lower.contains("not found")
                || lower.contains("unknown") || lower.contains("denied"));
    }

    /**
     * 处理forceStopPackage相关逻辑：通过 shell 的 am force-stop 立即停止应用进程。
     */
    @Override
    public void forceStopPackage(String pkgName) throws RemoteException {
        if (pkgName == null || pkgName.trim().isEmpty()) {
            throw new RemoteException("Package name is empty");
        }
        try {
            int userId = resolveCurrentUserId();
            CommandResult result = execCommand(new String[]{
                    "/system/bin/am", "force-stop", "--user", String.valueOf(userId), pkgName
            }, 30);
            String output = result.output == null ? "" : result.output.trim();
            String lower = output.toLowerCase(java.util.Locale.ROOT);
            boolean hasError = lower.contains("error") || lower.contains("exception") || lower.contains("failure");
            if (result.exitCode == 0 && !hasError) {
                return;
            }
            throw new RemoteException("am force-stop failed (exit=" + result.exitCode + "): " + output);
        } catch (RemoteException e) {
            throw e;
        } catch (Throwable e) {
            throw new RemoteException("force-stop error: " + e);
        }
    }

    /**
     * 处理installApks相关逻辑。
     */
    @Override
    public RemoteInstallResult installApks(String[] paths) throws RemoteException {
        if (paths == null || paths.length == 0) {
            return failedResult(PackageInstaller.STATUS_FAILURE, "No APK paths provided");
        }
        if (paths.length == 1) {
            return installPackageWithPm(paths[0]);
        }
        return installSplitPackagesWithPm(paths);
    }

    /**
     * 刷新XposedServices相关状态。
     */
    @Override
    public void refreshXposedServices() throws RemoteException {
        refreshXposedServicesAsync();
    }

    /**
     * 获取BuildNonce相关信息。
     */
    @Override
    public String getBuildNonce() throws RemoteException {
        return BuildConfig.BUILD_NONCE;
    }

    /**
     * 获取RemoteAccessBinder相关信息。
     */
    @Override
    public IBinder getRemoteAccessBinder() {
        return remoteAccessService;
    }

    /**
     * 获取Users相关信息。
     */
    @Override
    public List<RemoteUserInfo> getUsers() throws RemoteException {
        try {
            return queryUsersInternal();
        } catch (Exception e) {
            throw new RemoteException("Failed to query users: " + e);
        }
    }

    /**
     * 获取PackageInstalledUsers相关信息。
     */
    @Override
    public int[] getPackageInstalledUsers(String packageName) throws RemoteException {
        if (packageName == null || packageName.trim().isEmpty()) {
            return new int[0];
        }
        try {
            List<RemoteUserInfo> users = queryUsersInternal();
            ArrayList<Integer> installedUserIds = new ArrayList<>();
            for (RemoteUserInfo user : users) {
                if (user != null && isPackageInstalledForUser(packageName, user.id)) {
                    installedUserIds.add(user.id);
                }
            }
            int[] result = new int[installedUserIds.size()];
            for (int i = 0; i < installedUserIds.size(); i++) {
                result[i] = installedUserIds.get(i);
            }
            return result;
        } catch (Exception e) {
            throw new RemoteException("Failed to query package users: " + e);
        }
    }

    /**
     * 处理installExistingPackageAsUser相关逻辑。
     */
    @Override
    public RemoteInstallResult installExistingPackageAsUser(String packageName, int userId) throws RemoteException {
        if (packageName == null || packageName.trim().isEmpty()) {
            return failedResult(PackageInstaller.STATUS_FAILURE, "Package name is empty");
        }
        try {
            CommandResult commandResult = execPmCommand(new String[]{
                    "install-existing",
                    "--user", String.valueOf(userId),
                    packageName
            });
            return toInstallResult(commandResult, packageName);
        } catch (Exception e) {
            Log.e(TAG, "installExistingPackageAsUser failed", e);
            return failedResult(PackageInstaller.STATUS_FAILURE, e.toString());
        }
    }

    /**
     * 刷新XposedServicesAsync相关状态。
     */
    private void refreshXposedServicesAsync() {
        new Thread(moduleXposedServiceSupport::refreshModuleServices, "fpa-xposed-refresh").start();
    }

    /**
     * 查询UsersInternal相关信息。
     */
    private List<RemoteUserInfo> queryUsersInternal() throws Exception {
        CommandResult commandResult = execCommand(new String[]{"/system/bin/pm", "list", "users"}, 20);
        if (commandResult.exitCode != 0) {
            throw new IllegalStateException("pm list users failed: " + commandResult.output);
        }

        ArrayList<RemoteUserInfo> users = new ArrayList<>();
        String output = commandResult.output == null ? "" : commandResult.output;
        for (String rawLine : output.split("\\R")) {
            String line = rawLine == null ? "" : rawLine.trim();
            int start = line.indexOf("UserInfo{");
            if (start < 0) {
                continue;
            }
            int openBrace = line.indexOf('{', start);
            int closeBrace = line.indexOf('}', openBrace + 1);
            if (openBrace < 0 || closeBrace <= openBrace) {
                continue;
            }
            String body = line.substring(openBrace + 1, closeBrace);
            String[] parts = body.split(":", 3);
            if (parts.length < 2) {
                continue;
            }
            try {
                RemoteUserInfo userInfo = new RemoteUserInfo();
                userInfo.id = Integer.parseInt(parts[0].trim());
                userInfo.name = parts[1] == null ? "" : parts[1].trim();
                users.add(userInfo);
            } catch (NumberFormatException ignored) {
            }
        }

        if (users.isEmpty()) {
            RemoteUserInfo currentUser = new RemoteUserInfo();
            currentUser.id = resolveCurrentUserId();
            currentUser.name = "Owner";
            users.add(currentUser);
        }

        Collections.sort(users, Comparator.comparingInt(user -> user.id));
        return users;
    }

    /**
     * 判断PackageInstalledForUser相关状态。
     */
    private boolean isPackageInstalledForUser(String packageName, int userId) {
        if (manager == null || packageName == null || packageName.trim().isEmpty()) {
            return false;
        }
        try {
            ApplicationInfo info = manager.getApplicationInfo(packageName, 0L, userId);
            return info != null;
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * 处理configureManagerProcessAsync相关逻辑。
     */
    private void configureManagerProcessAsync() {
        new Thread(() -> {
            ensureManagerPowerPolicy();
        }, "fpa-manager-keepalive").start();
    }

    /**
     * 处理registerManagerObserverAsync相关逻辑。
     */
    private void registerManagerObserverAsync() {
        new Thread(() -> {
            if (activityManager == null) {
                return;
            }
            try {
                managerAppUid = resolveManagerAppUid();
                activityManager.registerUidObserver(managerUidObserver,
                        android.app.ActivityManagerHidden.UID_OBSERVER_GONE,
                        android.app.ActivityManagerHidden.PROCESS_STATE_UNKNOWN,
                        null);
            } catch (Throwable e) {
                Log.w(TAG, "Failed to register manager uid observer", e);
            }
        }, "fpa-manager-observer").start();
    }

    /**
     * 处理resolveManagerAppUid相关逻辑。
     */
    private int resolveManagerAppUid() throws Exception {
        return resolveApplication().getPackageManager().getApplicationInfo(BuildConfig.APPLICATION_ID, 0).uid;
    }

    /**
     * 处理resolveCurrentUserId相关逻辑。
     */
    private int resolveCurrentUserId() {
        return android.os.Process.myUid() / 100000;
    }

    /**
     * 处理ensureManagerPowerPolicy相关逻辑。
     */
    private void ensureManagerPowerPolicy() {
        int userId = resolveCurrentUserId();
        execBestEffort(new String[]{"/system/bin/cmd", "deviceidle", "whitelist", "+" + BuildConfig.APPLICATION_ID});
        execBestEffort(new String[]{"/system/bin/cmd", "appops", "set", "--user", String.valueOf(userId), BuildConfig.APPLICATION_ID, "RUN_IN_BACKGROUND", "allow"});
        execBestEffort(new String[]{"/system/bin/cmd", "appops", "set", "--user", String.valueOf(userId), BuildConfig.APPLICATION_ID, "RUN_ANY_IN_BACKGROUND", "allow"});
        execBestEffort(new String[]{"/system/bin/cmd", "activity", "set-bg-restriction-level", "--user", String.valueOf(userId), BuildConfig.APPLICATION_ID, "unrestricted"});
        execBestEffort(new String[]{"/system/bin/cmd", "activity", "set-bg-restriction-level", BuildConfig.APPLICATION_ID, "unrestricted"});
    }

    /**
     * 处理execBestEffort相关逻辑。
     */
    private void execBestEffort(String[] command) {
        try {
            CommandResult result = execCommand(command, 20);
            if (!result.success) {
                Log.w(TAG, "Command failed: " + String.join(" ", command) + " output=" + result.output);
            }
        } catch (Throwable e) {
            Log.w(TAG, "Command error: " + String.join(" ", command), e);
        }
    }

    /**
     * 处理installPackageWithPm相关逻辑。
     */
    private RemoteInstallResult installPackageWithPm(String path) throws RemoteException {
        LocalInstallStage localStage = null;
        try {
            File apkFile = requireApkFile(path);
            localStage = stageToLocalTmp(java.util.Collections.singletonList(apkFile));
            File localApkFile = localStage.stagedFiles.get(0);
            CommandResult commandResult = execPmCommand(new String[]{"install", "-r", localApkFile.getAbsolutePath()});
            RemoteInstallResult result = toInstallResult(commandResult, resolveArchivePackageName(apkFile));
            if (!result.success) {
                Log.e("FPA", "pm install failed: " + result.statusMessage);
            }
            return result;
        } catch (Exception e) {
            Log.e("FPA", "installPackageWithPm failed", e);
            return failedResult(PackageInstaller.STATUS_FAILURE, e.toString());
        } finally {
            if (localStage != null) {
                localStage.cleanup();
            }
        }
    }

    /**
     * 处理installSplitPackagesWithPm相关逻辑。
     */
    private RemoteInstallResult installSplitPackagesWithPm(String[] paths) throws RemoteException {
        int sessionId = -1;
        boolean committed = false;
        LocalInstallStage localStage = null;
        try {
            ArrayList<File> apkFiles = new ArrayList<>();
            long totalSize = 0L;
            for (String path : paths) {
                File apkFile = requireApkFile(path);
                apkFiles.add(apkFile);
            }

            localStage = stageToLocalTmp(apkFiles);
            for (File localFile : localStage.stagedFiles) {
                totalSize += localFile.length();
            }

            String packageName = resolveArchivePackageName(apkFiles.get(0));
            CommandResult createResult = execPmCommand(new String[]{"install-create", "-r", "-S", String.valueOf(totalSize)});
            if (!createResult.success) {
                return toInstallResult(createResult, packageName);
            }

            sessionId = parseInstallSessionId(createResult.output);
            for (File apkFile : localStage.stagedFiles) {
                CommandResult writeResult = execPmCommand(new String[]{
                        "install-write",
                        "-S", String.valueOf(apkFile.length()),
                        String.valueOf(sessionId),
                        apkFile.getName(),
                        apkFile.getAbsolutePath()
                });
                if (!writeResult.success) {
                    return toInstallResult(writeResult, packageName);
                }
            }

            CommandResult commitResult = execPmCommand(new String[]{"install-commit", String.valueOf(sessionId)});
            committed = commitResult.success;
            return toInstallResult(commitResult, packageName);
        } catch (Exception e) {
            Log.e("FPA", "installSplitPackagesWithPm failed", e);
            return failedResult(PackageInstaller.STATUS_FAILURE, e.toString());
        } finally {
            if (localStage != null) {
                localStage.cleanup();
            }
            if (sessionId >= 0 && !committed) {
                abandonPmSession(sessionId);
            }
        }
    }

    /**
     * 处理requireApkFile相关逻辑。
     */
    private File requireApkFile(String path) {
        File source = new File(path);
        if (!source.exists() || !source.isFile()) {
            throw new IllegalArgumentException("APK not found: " + path);
        }
        return source;
    }

    /**
     * 处理resolveApplication相关逻辑。
     */
    private Application resolveApplication() throws RemoteException {
        Application application = ActivityThread.currentApplication();
        if (application == null) {
            throw new RemoteException("currentApplication() == null");
        }
        return application;
    }

    /**
     * 处理stageToLocalTmp相关逻辑。
     */
    private LocalInstallStage stageToLocalTmp(java.util.List<File> sourceFiles) throws IOException {
        File tmpRoot = new File(TMP_INSTALL_ROOT);
        if (!tmpRoot.exists() && !tmpRoot.mkdirs()) {
            throw new IOException("Failed to create tmp install root: " + tmpRoot.getAbsolutePath());
        }

        String requestId = sourceFiles.get(0).getParentFile() != null ? sourceFiles.get(0).getParentFile().getName() : String.valueOf(System.currentTimeMillis());
        File requestDir = new File(tmpRoot, requestId + "_" + android.os.Process.myPid());
        if (!requestDir.exists() && !requestDir.mkdirs()) {
            throw new IOException("Failed to create tmp install dir: " + requestDir.getAbsolutePath());
        }

        ArrayList<File> stagedFiles = new ArrayList<>();
        try {
            for (File sourceFile : sourceFiles) {
                File targetFile = new File(requestDir, sourceFile.getName());
                copyFileOrThrow(sourceFile, targetFile);
                stagedFiles.add(targetFile);
            }
            return new LocalInstallStage(requestDir, stagedFiles);
        } catch (IOException e) {
            deleteRecursively(requestDir);
            throw e;
        }
    }

    /**
     * 处理resolveArchivePackageName相关逻辑。
     */
    private String resolveArchivePackageName(File apkFile) {
        try {
            Application application = resolveApplication();
            PackageInfo info = application.getPackageManager().getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
            if (info != null) {
                return info.packageName;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * 处理parseInstallSessionId相关逻辑。
     */
    private int parseInstallSessionId(String output) {
        Matcher matcher = INSTALL_SESSION_PATTERN.matcher(output == null ? "" : output);
        if (!matcher.find()) {
            throw new IllegalStateException("Unable to parse install session id from: " + output);
        }
        return Integer.parseInt(matcher.group(1));
    }

    /**
     * 处理abandonPmSession相关逻辑。
     */
    private void abandonPmSession(int sessionId) {
        try {
            execPmCommand(new String[]{"install-abandon", String.valueOf(sessionId)});
        } catch (Exception e) {
            Log.w("FPA", "install-abandon failed for session " + sessionId, e);
        }
    }

    /**
     * 复制FileOrThrow相关内容。
     */
    private void copyFileOrThrow(File sourceFile, File targetFile) throws IOException {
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
     * 移除Recursively相关内容。
     */
    private void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        if (!file.delete()) {
            Log.w("FPA", "Failed to delete temp file: " + file.getAbsolutePath());
        }
    }

    /**
     * 处理execPmCommand相关逻辑。
     */
    private CommandResult execPmCommand(String[] args) throws Exception {
        ArrayList<String> command = new ArrayList<>();
        command.add("/system/bin/pm");
        for (String arg : args) {
            command.add(arg);
        }

        return execCommand(command.toArray(new String[0]), 120);
    }

    /**
     * 处理execCommand相关逻辑。
     */
    private CommandResult execCommand(String[] command, long timeoutSeconds) throws Exception {
        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .start();

        // 必须并发读取输出：如果进程卡住不退出且不产生输出，先 readAllBytes 会永久阻塞，
        // 导致下面的 waitFor(timeout) 永远执行不到。
        final ByteArrayOutputStream collected = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream inputStream = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                int len;
                while ((len = inputStream.read(buffer)) != -1) {
                    synchronized (collected) {
                        if (collected.size() < 8 * 1024 * 1024) {
                            collected.write(buffer, 0, len);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }, "fpa-cmd-reader");
        reader.setDaemon(true);
        reader.start();

        boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            try {
                process.waitFor(2, TimeUnit.SECONDS);
            } catch (Throwable ignored) {
            }
            reader.join(500);
            throw new IllegalStateException("command timed out: " + String.join(" ", command));
        }
        try {
            reader.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        String output;
        synchronized (collected) {
            output = new String(collected.toByteArray(), StandardCharsets.UTF_8).trim();
        }

        int exitCode = process.exitValue();
        boolean success = command.length > 1 && "/system/bin/pm".equals(command[0])
                ? exitCode == 0 && isPmSuccessOutput(output)
                : exitCode == 0;
        return new CommandResult(success, exitCode, output);
    }

    /**
     * 判断 pm 命令输出是否成功：部分子命令（如 install-existing、grant）成功时没有输出，
     * 因此以退出码 0 + 不含失败关键字为准。
     */
    private boolean isPmSuccessOutput(String output) {
        if (output == null || output.isEmpty()) {
            return true;
        }
        String trimmed = output.trim();
        String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
        return !(lower.contains("failure") || lower.contains("failed")
                || lower.contains("error:") || lower.contains("exception")
                || lower.contains("aborted") || lower.contains("unknown command"));
    }

    /**
     * 处理toInstallResult相关逻辑。
     */
    private RemoteInstallResult toInstallResult(CommandResult commandResult, String packageName) {
        RemoteInstallResult result = new RemoteInstallResult();
        result.success = commandResult.success;
        result.status = commandResult.success ? PackageInstaller.STATUS_SUCCESS : mapPmFailureStatus(commandResult.output);
        result.statusMessage = commandResult.output == null || commandResult.output.isEmpty()
                ? (commandResult.success ? "Success" : "pm install failed")
                : commandResult.output;
        result.packageName = packageName;
        return result;
    }

    /**
     * 处理mapPmFailureStatus相关逻辑。
     */
    private int mapPmFailureStatus(String output) {
        if (output == null) {
            return PackageInstaller.STATUS_FAILURE;
        }
        if (output.contains("INSTALL_FAILED_ABORTED")) {
            return PackageInstaller.STATUS_FAILURE_ABORTED;
        }
        if (output.contains("INSTALL_FAILED_INVALID_APK") || output.contains("INSTALL_PARSE_FAILED")) {
            return PackageInstaller.STATUS_FAILURE_INVALID;
        }
        if (output.contains("INSTALL_FAILED_CONFLICT")
                || output.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE")
                || output.contains("INSTALL_FAILED_VERSION_DOWNGRADE")) {
            return PackageInstaller.STATUS_FAILURE_CONFLICT;
        }
        if (output.contains("INSTALL_FAILED_STORAGE") || output.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE")) {
            return PackageInstaller.STATUS_FAILURE_STORAGE;
        }
        if (output.contains("INSTALL_FAILED_BLOCKED") || output.contains("INSTALL_CANCELED_BY_USER")) {
            return PackageInstaller.STATUS_FAILURE_BLOCKED;
        }
        return PackageInstaller.STATUS_FAILURE;
    }

    /**
     * 处理failedResult相关逻辑。
     */
    private RemoteInstallResult failedResult(int status, String message) {
        RemoteInstallResult result = new RemoteInstallResult();
        result.success = false;
        result.status = status;
        result.statusMessage = message;
        return result;
    }

    /**
     * 负责CommandResult相关逻辑。
     */
    private static final class CommandResult {
        final boolean success;
        final int exitCode;
        final String output;

        /**
         * 初始化CommandResult实例。
         */
        CommandResult(boolean success, int exitCode, String output) {
            this.success = success;
            this.exitCode = exitCode;
            this.output = output;
        }
    }

    /**
     * 负责LocalInstallStage相关逻辑。
     */
    private static final class LocalInstallStage {
        final File stageDir;
        final ArrayList<File> stagedFiles;

        /**
         * 初始化LocalInstallStage实例。
         */
        LocalInstallStage(File stageDir, ArrayList<File> stagedFiles) {
            this.stageDir = stageDir;
            this.stagedFiles = stagedFiles;
        }

        /**
         * 处理cleanup相关逻辑。
         */
        void cleanup() {
            if (stageDir == null) {
                return;
            }
            File[] children = stageDir.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!child.delete()) {
                        Log.w("FPA", "Failed to delete staged install file: " + child.getAbsolutePath());
                    }
                }
            }
            if (!stageDir.delete()) {
                Log.w("FPA", "Failed to delete staged install dir: " + stageDir.getAbsolutePath());
            }
        }
    }

    /**
     * 负责ManagerUidObserver相关逻辑。
     */
    private final class ManagerUidObserver extends IUidObserver.Stub {
        /**
         * 处理onUidStateChanged相关回调。
         */
        @Override
        public void onUidStateChanged(int uid, int procState, long procStateSeq, int capability) {
        }

        /**
         * 处理onUidGone相关回调。
         */
        @Override
        public void onUidGone(int uid, boolean disabled) {
            if (uid == managerAppUid) {

            }
        }

        /**
         * 处理onUidActive相关回调。
         */
        @Override
        public void onUidActive(int uid) {
        }

        /**
         * 处理onUidIdle相关回调。
         */
        @Override
        public void onUidIdle(int uid, boolean disabled) {
        }

        /**
         * 处理onUidCachedChanged相关回调。
         */
        @Override
        public void onUidCachedChanged(int uid, boolean cached) {
        }

        /**
         * 处理 Android 14+（含 Android 17）onUidProcAdjChanged 回调。
         */
        @Override
        public void onUidProcAdjChanged(int uid, int adj) {
        }

        /**
         * 处理 Android 13 及更早版本的旧签名 onUidProcAdjChanged 回调。
         */
        @Override
        public void onUidProcAdjChanged(int uid) {
        }
    }

}
