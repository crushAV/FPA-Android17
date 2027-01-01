package fun.fpa;

import android.app.ProgressDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.AttributeSet;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

import fun.fpa.log.LogViewerActivity;
import fun.fpa.helper.AppHelper;
import fun.fpa.helper.ShizukuHelper;
import fun.fpa.patcher.AppSelectDialog;
import fun.fpa.patcher.PatchConfig;
import fun.fpa.patcher.Patcher_PrePatch;
import fun.fpa.provider.IAppInfoProvider;
import fun.fpa.scope.ModuleScopeProvider;
import fun.fpa.repo.RepoAct;
import fun.fpa.scope.ModuleScopeDialog;
import fun.fpa.scope.DaemonServiceController;
import fun.fpa.utils.DataUtils;
import fun.fpa.utils.FileUtils;
import fun.fpa.utils.SigningUtils;
import fun.fpa.utils.SystemFileSelector;
import fun.fpa.utils.UserUtils;
import fun.fpa.utils.async.Async;
import fun.fpa.user.UserManagementActivity;
import fun.fpa.databinding.ActivityMainBinding;
import rikka.shizuku.Shizuku;

/**
 * 应用主页面，负责展示已处理应用、Shizuku 状态以及常用入口操作。
 */
public class MainActivity extends AppCompatActivity {
    private ActivityMainBinding binding;
    private PatchedAppAdapter appAdapter;
    private ProgressDialog loadingDialog;
    private volatile boolean reloadingApps;
    TextView tv_shizuku_status;

    private final ServiceConnection shizukuServiceConnection = new ServiceConnection() {
        /**
         * 在用户服务连接成功后缓存远端服务，并刷新页面上的连接状态。
         */
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            if (service != null && service.pingBinder()) {
                FPAApp.service = IRemoteService.Stub.asInterface(service);
                DaemonServiceController.cacheRemoteService(FPAApp.service);
                try {
                    FPAApp.service.refreshXposedServices();
                    runOnUiThread(() -> {
                        updateShizukuStatus(true);
                    });
                } catch (Exception e) {
                    Log.e("FPA_SCOPE", "Shizuku service err: ", e);
                }
            }
        }

        /**
         * 在用户服务断开后清理缓存，并尝试重新建立后台连接。
         */
        @Override
        public void onServiceDisconnected(ComponentName name) {
            FPAApp.service = null;
            DaemonServiceController.cacheRemoteService(null);
            DaemonServiceController.connectDaemonInBackground();
            runOnUiThread(() -> {
                updateShizukuStatus(false);
            });
        }
    };
    static Runnable onAppListChanged = null;
    /**
     * 通知主页面重新加载已处理应用列表。
     */
    public static void callOnAppListChanged(){
        if(onAppListChanged != null){
            new Handler(Looper.getMainLooper()).post(onAppListChanged);
        }
    }
    /**
     * 初始化主页面布局、入口按钮以及 Shizuku 相关状态。
     */
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        HiddenApiBypass.addHiddenApiExemptions("");
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        tv_shizuku_status = binding.tvShizukuStatus;
        appAdapter = new PatchedAppAdapter(new PatchedAppAdapter.Listener() {
            @Override
            public void onItemClick(PatchedAppAdapter.Item item) {
                if (item.patchVersionCode < 36) {
                    Toast.makeText(MainActivity.this, R.string.main_scope_requires_core_update, Toast.LENGTH_SHORT).show();
                    return;
                }
                ModuleScopeDialog.show(MainActivity.this, item.packageName);
            }

            @Override
            public boolean onItemLongClick(PatchedAppAdapter.Item item) {
                showAppOperations(item);
                return true;
            }
        });
        binding.appList.setLayoutManager(new LinearLayoutManager(this));
        binding.appList.setHasFixedSize(true);
        binding.appList.setAdapter(appAdapter);
        updateShizukuStatus(false);
        tv_shizuku_status.setOnClickListener(v -> onShizukuStatusBadgeClick());

        ensureAllFilesAccessPermission();

        binding.headPanel.setOnClickListener(v -> callOnAppListChanged());


        // Android 15（targetSdk 35）起系统强制边到边，setStatusBarColor / setNavigationBarColor
        // 与 setSystemUiVisibility 全部失效，本机 targetSdk 37 更是如此。
        // 这里改为监听 WindowInsets，用状态栏 / 导航栏 / 刘海的实际高度给根布局补 padding，
        // 否则内容会钻到状态栏和手势条下面。
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (view, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(binding.getRoot());

        binding.btnAdd.setOnClickListener(v -> {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.main_choose_app_title)
                    .setItems(R.array.main_add_app_actions, (dialog, which) -> {
                        if (which == 0) {
                            AppSelectDialog.createAppSelectDialog(this);
                        }else if (which == 1) {
                            SystemFileSelector.selectFiles(getString(R.string.main_select_apk_file_title), "*/*", file -> {
                                try {
                                    String cachePath = getCacheDir().getAbsolutePath() + "/cached_.apk";
                                    FileUtils.delete(new File(cachePath));
                                    InputStream selected = getContentResolver().openInputStream(file.getUri());
                                    if (selected == null) {
                                        Toast.makeText(this, "无法读取所选文件", Toast.LENGTH_SHORT).show();
                                        return;
                                    }
                                    try (InputStream ins = selected;
                                         OutputStream out = new FileOutputStream(cachePath)) {
                                        DataUtils.copyStream(ins, out);
                                    }

                                    Patcher_PrePatch.doProcess(this, cachePath, null, false);
                                }catch (Exception e){
                                    Log.e("SystemFileSelector",Log.getStackTraceString(e));
                                }

                            });
                        }
                    }).show();

        });

        binding.btnMore.setOnClickListener(v -> showMoreActions());
        binding.btnRepo.setOnClickListener(v -> startActivity(new Intent(this, RepoAct.class)));
        binding.btnSignature.setOnClickListener(v -> SignatureEditDialog.createDialog(this));

        onAppListChanged = this::reloadPatchedAppList;
        reloadPatchedAppList();
        if (Environment.isExternalStorageManager()) {
            syncPatchedAppScopes();
        }

        if (!ShizukuHelper.hasPermission() && ShizukuHelper.isEnabled()){
            ShizukuHelper.requestPermission(result -> {
                if (result){
                    createBindShizukuService();
                }
            });
        }else if (ShizukuHelper.isEnabled() && ShizukuHelper.hasPermission()){
            createBindShizukuService();
        }

        showDebugBuildNotice();
    }

    /**
     * 当当前 APK 由内置调试签名签发时，提示这是调试版本。
     */
    private void showDebugBuildNotice() {
        if (!BuildConfig.FPA_DEBUG_SIGNING) {
            return;
        }
        String expected = BuildConfig.FPA_DEBUG_CERT_SHA256;
        if (TextUtils.isEmpty(expected)) {
            return;
        }
        String actual = SigningUtils.getSelfCertSha256(this);
        if (!expected.equalsIgnoreCase(actual)) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("调试版本")
                .setMessage("当前 FPA 使用内置调试签名，仅供测试使用，请勿用于正式发布。")
                .setPositiveButton("我知道了", null)
                .show();
    }

    /**
     * 页面回到前台时刷新用户管理按钮和作用域同步状态。
     */
    @Override
    protected void onResume() {
        super.onResume();
        if (Environment.isExternalStorageManager()) {
            syncPatchedAppScopes();
        }
    }

    /**
     * 绑定 Shizuku 用户服务，建立与守护进程的通信通道。
     */
    private void createBindShizukuService() {
        Shizuku.UserServiceArgs args = DaemonServiceController.createUserServiceArgs();
        Shizuku.bindUserService(args, shizukuServiceConnection);
    }

    /**
     * 响应状态徽标点击，按当前状态提示授权、重连或查看版本信息。
     */
    private void onShizukuStatusBadgeClick() {
        if (!ShizukuHelper.isEnabled()) {
            Toast.makeText(this, R.string.shizuku_disabled, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!ShizukuHelper.hasPermission()) {
            ShizukuHelper.requestPermission(granted -> {
                if (granted) {
                    createBindShizukuService();
                }
            });
            return;
        }
        showUserServiceVersionDialog();
    }

    /**
     * 展示本地与远端用户服务的版本信息，并允许手动重启服务。
     */
    private void showUserServiceVersionDialog() {
        String remoteNonce = null;
        try {
            IRemoteService svc = FPAApp.service;
            if (svc != null && svc.asBinder() != null && svc.asBinder().pingBinder()) {
                remoteNonce = svc.getBuildNonce();
            }
        } catch (Throwable e) {
            Log.w("MainActivity", "getBuildNonce", e);
        }

        String remoteDisplay = remoteNonce != null ? remoteNonce : getString(R.string.user_service_remote_nonce_unknown);
        String hint;
        if (remoteNonce == null) {
            hint = getString(R.string.user_service_nonce_unknown);
        } else if (TextUtils.equals(remoteNonce, BuildConfig.BUILD_NONCE)) {
            hint = getString(R.string.user_service_nonce_match);
        } else {
            hint = getString(R.string.user_service_nonce_mismatch);
        }

        int declaredVersion = DaemonServiceController.getUserServiceVersionCode();
        String message = getString(
                R.string.user_service_version_message,
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE,
                BuildConfig.BUILD_NONCE,
                remoteDisplay,
                declaredVersion,
                hint);

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.user_service_version_title)
                .setMessage(message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.user_service_restart, (dialog, which) -> restartShizukuUserService())
                .show();
    }

    /**
     * 重新拉起 Shizuku 用户服务，处理版本不一致或连接异常的情况。
     */
    private void restartShizukuUserService() {
        Shizuku.UserServiceArgs args = DaemonServiceController.createUserServiceArgs();
        try {
            Shizuku.unbindUserService(args, shizukuServiceConnection, true);
        } catch (Throwable e) {
            Log.w("MainActivity", "unbindUserService", e);
        }
        FPAApp.service = null;
        DaemonServiceController.cacheRemoteService(null);
        updateShizukuStatus(false);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                Shizuku.bindUserService(args, shizukuServiceConnection);
            } catch (Throwable e) {
                Log.e("MainActivity", "bindUserService after restart", e);
                Toast.makeText(MainActivity.this, R.string.user_service_restart_failed, Toast.LENGTH_SHORT).show();
            }
        }, 400L);
    }

    /**
     * 在缺少全部文件访问权限时，引导用户前往系统设置授权。
     */
    private void ensureAllFilesAccessPermission() {
        if (Environment.isExternalStorageManager()) {
            return;
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_hint_title)
                .setMessage(R.string.main_all_files_access_message)
                .setPositiveButton(R.string.main_open_settings, (dialog, which) -> openAllFilesAccessSettings())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * 打开应用对应的“所有文件访问权限”设置页，必要时回退到通用设置页。
     */
    private void openAllFilesAccessSettings() {
        Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
        intent.setData(Uri.parse("package:" + getPackageName()));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
        } catch (Exception e) {
            Intent fallbackIntent = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
            fallbackIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(fallbackIntent);
        }
    }

    /**
     * 根据连接状态刷新 Shizuku 状态徽标的文字和样式。
     */
    private void updateShizukuStatus(boolean enabled) {
        if (tv_shizuku_status == null) {
            return;
        }

        int textColor = ContextCompat.getColor(this, enabled
                ? R.color.shizuku_status_enabled_text
                : R.color.shizuku_status_disabled_text);
        int backgroundColor = ContextCompat.getColor(this, enabled
                ? R.color.shizuku_status_enabled_bg
                : R.color.shizuku_status_disabled_bg);

        tv_shizuku_status.setText(enabled ? R.string.shizuku_enabled : R.string.shizuku_disabled);
        tv_shizuku_status.setTextColor(textColor);
        // 背景是纯 shape，tint 才会生效；ripple 作为前景提供点击反馈。
        tv_shizuku_status.setBackgroundTintList(ColorStateList.valueOf(backgroundColor));
    }

    /**
     * 根据当前用户、授权状态和服务连接情况决定是否在「更多」里展示用户管理入口。
     */
    private boolean shouldShowUserManage() {
        return UserUtils.getSelfUserId() == 0
                && ShizukuHelper.isEnabled()
                && ShizukuHelper.hasPermission()
                && DaemonServiceController.getCachedRemoteService() != null;
    }

    /**
     * 「更多操作」面板，收起仓库、签名、用户管理等次要入口。
     */
    private void showMoreActions() {
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();

        labels.add(getString(R.string.repo_content_desc));
        actions.add(() -> startActivity(new Intent(this, RepoAct.class)));

        labels.add(getString(R.string.signature_manage_content_desc));
        actions.add(() -> SignatureEditDialog.createDialog(this));

        if (shouldShowUserManage()) {
            labels.add(getString(R.string.user_manage_content_desc));
            actions.add(() -> startActivity(new Intent(this, UserManagementActivity.class)));
        }

        labels.add(getString(R.string.main_about_entry));
        actions.add(this::showAboutDialog);

        if (labels.isEmpty()) {
            return;
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.main_more_sheet_title)
                .setItems(labels.toArray(new String[0]), (dialog, which) -> actions.get(which).run())
                .show();
    }

    /**
     * 关于对话框：版本、官方频道、QQ 群。
     */
    private void showAboutDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.main_about_entry)
                .setMessage(getString(R.string.main_about_message))
                .setNeutralButton(R.string.join_official_channel, (dialog, which) -> openTelegramChannel())
                .setPositiveButton(R.string.join_qq_group, (dialog, which) -> openQqGroup())
                .show();
    }

    /**
     * 打开官方 Telegram 频道；装了 Telegram 就直接进会话。
     */
    private void openTelegramChannel() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?domain=QToolCI")));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/QToolCI")));
            } catch (Exception ignored) {
                Toast.makeText(this, R.string.join_qq_group_failed, Toast.LENGTH_SHORT).show();
            }
        }
    }

    /**
     * 列表项的长按操作：dexopt、查看日志、重新 patch。
     */
    private void showAppOperations(PatchedAppAdapter.Item item) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.main_app_operations_title)
                .setItems(R.array.main_app_operation_actions, (dialog, which) -> {
                    if (which == 0) {
                        if (ShizukuHelper.hasPermission() && FPAApp.service != null) {
                            Async.runLoading(MainActivity.this, operator -> {
                                operator.setText(getString(R.string.main_dexopt_running));
                                FPAApp.service.doDexOpt(item.packageName);
                                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                                        getString(R.string.main_dexopt_complete), Toast.LENGTH_SHORT).show());
                            });
                        } else {
                            Toast.makeText(MainActivity.this, R.string.shizuku_disabled, Toast.LENGTH_SHORT).show();
                        }
                    } else if (which == 1) {
                        startActivity(LogViewerActivity.createIntent(MainActivity.this, item.packageName, item.appName));
                    } else if (which == 2) {
                        Patcher_PrePatch.doProcess(this, item.apkPath, item.splitPath, true);
                    }
                }).show();
    }

    /**
     * 后台扫描已处理应用，并把对应作用域配置同步到本地文件。
     */
    private static void syncPatchedAppScopes(){
        new Thread(()->{
            try {
                var provider = IAppInfoProvider.checkAndGetProvider(FPAApp.appContext);
                List<IAppInfoProvider.AppInfo> info = provider.queryAllAppInfo();
                for (IAppInfoProvider.AppInfo appInfo : info) {
                    AppHelper.PatchAppInfo patchAppInfo = AppHelper.checkApkIsPatched(appInfo.apkPath);
                    if (patchAppInfo != null) {
                        ModuleScopeProvider.syncScopeToFile(appInfo.packageName);
                    }
                }
            } catch (Throwable throwable) {
                // 后台线程未捕获异常会让整个进程崩溃（Shizuku 未授权/服务断开时很常见）。
                Log.w("MainActivity", "syncPatchedAppScopes failed: " + throwable);
            }
        }).start();

    }

    /**
     * 重新扫描并渲染已处理应用列表，同时补齐作用域与长按操作入口。
     */
    private void reloadPatchedAppList(){
        // 频繁点击头部/返回前台时会并发触发多次全量扫描，这里做单次执行保护
        if (reloadingApps || isFinishing() || isDestroyed()) {
            return;
        }
        reloadingApps = true;
        ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage(getString(R.string.main_loading_app_list));
        pd.setTitle(getString(R.string.dialog_please_wait));
        pd.setCancelable(false);
        pd.show();
        loadingDialog = pd;

        new Thread(()->{
            ArrayList<PatchedAppAdapter.Item> items = new ArrayList<>();
            try {
                var provider = IAppInfoProvider.checkAndGetProvider(this);
                List<IAppInfoProvider.AppInfo> info = provider.queryAllAppInfo();
                for (IAppInfoProvider.AppInfo appInfo : info) {
                    AppHelper.PatchAppInfo patchAppInfo = AppHelper.checkApkIsPatched(appInfo.apkPath);
                    if (patchAppInfo == null) {
                        continue;
                    }
                    ModuleScopeProvider.syncScopeToFile(appInfo.packageName);
                    items.add(new PatchedAppAdapter.Item(
                            appInfo.packageName,
                            getString(R.string.main_app_name_format, appInfo.name,
                                    getHookCoreDesc(patchAppInfo.core_type), String.valueOf(patchAppInfo.vercode)),
                            getString(R.string.main_app_version_format, appInfo.versionName,
                                    String.valueOf(appInfo.versionCode)),
                            provider.getAppIconByPackageName(appInfo.packageName),
                            patchAppInfo.vercode,
                            appInfo.apkPath,
                            appInfo.splitPath,
                            appInfo.name));
                }
            } catch (Throwable throwable) {
                // 扫描失败不能让后台线程带着未捕获异常退出：那会直接崩溃整个应用，
                // 并且 loading 弹窗永远关不掉。这里兜底记录并继续走清理流程。
                Log.w("MainActivity", "reloadPatchedAppList failed: " + throwable);
            } finally {
                final ArrayList<PatchedAppAdapter.Item> finalItems = items;
                runOnUiThread(()->{
                    try {
                        // Activity 已销毁时直接丢弃结果，避免 BadTokenException / WindowLeaked
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        appAdapter.submit(finalItems);
                        boolean empty = finalItems.isEmpty();
                        binding.emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
                        binding.appList.setVisibility(empty ? View.GONE : View.VISIBLE);
                    } finally {
                        reloadingApps = false;
                        if (pd.isShowing()) {
                            pd.dismiss();
                        }
                        if (loadingDialog == pd) {
                            loadingDialog = null;
                        }
                    }
                });
            }
        }, "fpa-app-list").start();
    }

    /**
     * 页面销毁时收尾：关闭可能残留的加载弹窗，并断开静态回调对 Activity 的引用。
     */
    @Override
    protected void onDestroy() {
        if (loadingDialog != null) {
            if (loadingDialog.isShowing()) {
                loadingDialog.dismiss();
            }
            loadingDialog = null;
        }
        reloadingApps = false;
        if (onAppListChanged != null) {
            onAppListChanged = null;
        }
        super.onDestroy();
    }

    /**
     * 打开 QQ 群邀请页；系统会交给已安装的 QQ 或浏览器处理。
     */
    private void openQqGroup() {
        String url = getString(R.string.qq_group_url);
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, R.string.join_qq_group_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private String getHookCoreDesc(int hook_core) {
        return switch (hook_core) {
            case PatchConfig.HOOK_CORE_LSPLANT -> "LSPlant";
            case PatchConfig.HOOK_CORE_PINE -> "Pine";
            case PatchConfig.HOOK_CORE_LSPLANT_NOINLINE -> "LSPlantNoInline";
            default -> "未知";
        };
    }
}
