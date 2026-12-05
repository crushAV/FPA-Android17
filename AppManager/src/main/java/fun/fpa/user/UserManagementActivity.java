package fun.fpa.user;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.tabs.TabLayout;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

import fun.fpa.BuildConfig;
import fun.fpa.FPAApp;
import fun.fpa.IRemoteService;
import fun.fpa.RemoteInstallResult;
import fun.fpa.RemoteUserInfo;
import fun.fpa.R;
import fun.fpa.helper.AppHelper;
import fun.fpa.helper.ShizukuHelper;
import fun.fpa.provider.IAppInfoProvider;
import fun.fpa.scope.DaemonServiceController;
import fun.fpa.utils.UserUtils;
import fun.fpa.utils.async.Async;
import fun.fpa.databinding.ActivityUserManagementBinding;
import fun.fpa.databinding.ItemUserManageAppBinding;
import fun.fpa.databinding.ItemUserManageUserBinding;

/**
 * 多用户管理页面，负责查看模块或已处理应用在各用户下的安装情况，并执行补装操作。
 */
public class UserManagementActivity extends AppCompatActivity {
    private static final String STATE_SELECTED_TAB = "selected_tab";

    private ActivityUserManagementBinding binding;
    private MaterialToolbar toolbar;
    private TabLayout tabLayout;
    private LinearProgressIndicator progressIndicator;
    private LinearLayout appContainer;
    private TextView tvEmpty;
    private int loadGeneration;
    private ManagedItemType currentItemType = ManagedItemType.MODULE;

    /**
     * 初始化页面控件，并在功能可用时加载当前标签页的数据。
     */
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityUserManagementBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        if (savedInstanceState != null) {
            currentItemType = ManagedItemType.fromName(savedInstanceState.getString(STATE_SELECTED_TAB));
        }
        bindViews();
        setupTabs();

        if (!canUseFeature()) {
            FPAApp.toast(getString(R.string.user_manage_unavailable));
            finish();
            return;
        }
        loadData();
    }

    /**
     * 页面回到前台时再次校验运行环境，避免服务断开后继续停留在无效页面。
     */
    @Override
    protected void onResume() {
        super.onResume();
        if (!canUseFeature()) {
            finish();
        }
    }

    /**
     * 保存当前选中的标签页，便于页面重建后恢复展示状态。
     */
    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_SELECTED_TAB, currentItemType.name());
    }

    /**
     * 缓存页面控件引用，并初始化工具栏返回行为。
     */
    private void bindViews() {
        toolbar = binding.toolbar;
        tabLayout = binding.tabLayout;
        progressIndicator = binding.progressIndicator;
        appContainer = binding.appContainer;
        tvEmpty = binding.tvEmpty;

        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        toolbar.setNavigationOnClickListener(v -> finish());
        updateToolbarSubtitle();
    }

    /**
     * 初始化顶部标签页，并在标签切换时触发对应数据刷新。
     */
    private void setupTabs() {
        if (tabLayout == null) {
            return;
        }
        if (tabLayout.getTabCount() == 0) {
            tabLayout.addTab(tabLayout.newTab().setText(R.string.user_manage_tab_modules));
            tabLayout.addTab(tabLayout.newTab().setText(R.string.user_manage_tab_apps));
        }
        TabLayout.Tab currentTab = tabLayout.getTabAt(currentItemType.ordinal());
        if (currentTab != null) {
            currentTab.select();
        }
        tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            /**
             * 切换到新的数据类型后刷新工具栏和列表内容。
             */
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                ManagedItemType newType = ManagedItemType.fromPosition(tab.getPosition());
                if (newType == currentItemType) {
                    return;
                }
                currentItemType = newType;
                updateToolbarSubtitle();
                loadData();
            }

            /**
             * 当前实现不需要处理标签离开事件。
             */
            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            /**
             * 当前实现不需要处理重复点击标签事件。
             */
            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });
    }

    /**
     * 根据当前标签页刷新工具栏副标题。
     */
    private void updateToolbarSubtitle() {
        if (toolbar != null) {
            toolbar.setSubtitle(currentItemType.getTitle(this));
        }
    }

    /**
     * 判断当前环境是否满足多用户管理功能的使用条件。
     */
    private boolean canUseFeature() {
        return UserUtils.getSelfUserId() == 0
                && ShizukuHelper.isEnabled()
                && ShizukuHelper.hasPermission()
                && getRemoteService() != null;
    }

    /**
     * 获取当前可用的远端服务实例，并过滤掉已失效的 Binder 连接。
     */
    @Nullable
    private IRemoteService getRemoteService() {
        IRemoteService remoteService = DaemonServiceController.getCachedRemoteService();
        if (remoteService == null) {
            remoteService = FPAApp.service;
        }
        if (remoteService == null || remoteService.asBinder() == null || !remoteService.asBinder().pingBinder()) {
            return null;
        }
        return remoteService;
    }

    /**
     * 要求当前必须存在可用远端服务，否则直接抛出异常终止流程。
     */
    private IRemoteService requireRemoteService() {
        IRemoteService remoteService = getRemoteService();
        if (remoteService == null) {
            throw new IllegalStateException(getString(R.string.user_manage_unavailable));
        }
        return remoteService;
    }

    /**
     * 异步加载当前标签页所需的用户与应用数据，并回填到页面列表中。
     */
    private void loadData() {
        ManagedItemType itemType = currentItemType;
        setLoading(true);
        tvEmpty.setVisibility(View.GONE);
        tvEmpty.setText(itemType.getEmptyMessage(this));
        final int generation = ++loadGeneration;
        new Thread(() -> {
            try {
                IRemoteService remoteService = requireRemoteService();
                List<RemoteUserInfo> users = remoteService.getUsers();
                List<ManagedAppItem> items = loadManagedApps(itemType);
                if (users == null) {
                    users = new ArrayList<>();
                }
                users.sort(Comparator.comparingInt(user -> user.id));
                for (ManagedAppItem item : items) {
                    item.bindUsers(users, remoteService.getPackageInstalledUsers(item.packageName));
                }
                runOnUiThread(() -> {
                    if (isFinishing() || generation != loadGeneration) {
                        return;
                    }
                    renderAppList(itemType, items);
                    setLoading(false);
                });
            } catch (Throwable throwable) {
                String message = throwable.getMessage();
                if (TextUtils.isEmpty(message)) {
                    message = throwable.toString();
                }
                String finalMessage = message;
                runOnUiThread(() -> {
                    if (isFinishing() || generation != loadGeneration) {
                        return;
                    }
                    appContainer.removeAllViews();
                    tvEmpty.setText(getString(R.string.async_error_format, finalMessage));
                    tvEmpty.setVisibility(View.VISIBLE);
                    setLoading(false);
                });
            }
        }, "user-manage-load").start();
    }

    /**
     * 收集当前标签页需要展示的应用，并按名称排序后返回。
     */
    private List<ManagedAppItem> loadManagedApps(ManagedItemType itemType) {
        PackageManager packageManager = getPackageManager();
        List<PackageInfo> packages = packageManager.getInstalledPackages(PackageManager.GET_META_DATA);
        LinkedHashMap<String, ManagedAppItem> appMap = new LinkedHashMap<>();
        if (packages == null) {
            return new ArrayList<>();
        }
        for (PackageInfo packageInfo : packages) {
            if (packageInfo == null || packageInfo.applicationInfo == null) {
                continue;
            }
            IAppInfoProvider.AppInfo appInfo = buildAppInfo(packageManager, packageInfo);
            if (!itemType.shouldInclude(packageInfo, appInfo)) {
                continue;
            }
            appMap.putIfAbsent(packageInfo.packageName, ManagedAppItem.from(packageManager, packageInfo));
        }

        ArrayList<ManagedAppItem> items = new ArrayList<>(appMap.values());
        Collator collator = Collator.getInstance(Locale.getDefault());
        items.sort((left, right) -> {
            if (itemType == ManagedItemType.MODULE) {
                boolean leftIsFpa = TextUtils.equals(left.packageName, BuildConfig.APPLICATION_ID);
                boolean rightIsFpa = TextUtils.equals(right.packageName, BuildConfig.APPLICATION_ID);
                if (leftIsFpa != rightIsFpa) {
                    return leftIsFpa ? -1 : 1;
                }
            }
            return collator.compare(left.label, right.label);
        });
        return items;
    }

    /**
     * 根据系统安装包信息构造应用展示所需的基础数据。
     */
    private IAppInfoProvider.AppInfo buildAppInfo(PackageManager packageManager, PackageInfo packageInfo) {
        IAppInfoProvider.AppInfo appInfo = new IAppInfoProvider.AppInfo();
        appInfo.packageName = packageInfo.packageName;
        appInfo.name = String.valueOf(packageInfo.applicationInfo.loadLabel(packageManager));
        appInfo.versionName = packageInfo.versionName;
        appInfo.versionCode = packageInfo.getLongVersionCode();
        appInfo.apkPath = packageInfo.applicationInfo.sourceDir;
        CharSequence desc = packageInfo.applicationInfo.loadDescription(packageManager);
        if (desc != null) {
            appInfo.desc = desc.toString();
        }
        if (packageInfo.applicationInfo.splitPublicSourceDirs != null) {
            appInfo.splitPath = new ArrayList<>(java.util.Arrays.asList(packageInfo.applicationInfo.splitPublicSourceDirs));
        }
        return appInfo;
    }

    /**
     * 将应用列表渲染为卡片视图，并展示各用户下的安装状态。
     */
    private void renderAppList(ManagedItemType itemType, List<ManagedAppItem> items) {
        appContainer.removeAllViews();
        if (items.isEmpty()) {
            tvEmpty.setText(itemType.getEmptyMessage(this));
            tvEmpty.setVisibility(View.VISIBLE);
            return;
        }

        LayoutInflater inflater = LayoutInflater.from(this);
        for (ManagedAppItem item : items) {
            ItemUserManageAppBinding cardBinding = ItemUserManageAppBinding.inflate(inflater, appContainer, false);
            View card = cardBinding.getRoot();

            cardBinding.appitemIcon.setImageDrawable(item.icon);
            cardBinding.appitemName.setText(item.label);
            cardBinding.appitemVersion.setText(getString(R.string.user_manage_version_format,
                    TextUtils.isEmpty(item.versionName) ? "-" : item.versionName,
                    String.valueOf(item.versionCode)));
            cardBinding.appitemPkgname.setText(item.packageName);

            cardBinding.userContainer.removeAllViews();
            for (RemoteUserInfo userInfo : item.installedUsers) {
                ItemUserManageUserBinding userBinding = ItemUserManageUserBinding.inflate(inflater, cardBinding.userContainer, false);
                userBinding.tvUserName.setText(formatUserLabel(userInfo));
                cardBinding.userContainer.addView(userBinding.getRoot());
            }

            if (item.missingUsers.isEmpty()) {
                cardBinding.tvInstallHint.setVisibility(View.GONE);
            } else {
                cardBinding.tvInstallHint.setVisibility(View.VISIBLE);
                cardBinding.tvInstallHint.setText(getString(R.string.user_manage_install_hint, String.valueOf(item.missingUsers.size())));
            }

            card.setOnClickListener(v -> {
                if (item.missingUsers.isEmpty()) {
                    return;
                }
                showInstallTargetDialog(item);
            });
            appContainer.addView(card);
        }
        tvEmpty.setVisibility(View.GONE);
    }

    /**
     * 弹出目标用户选择对话框，供用户决定把应用补装到哪个用户空间。
     */
    private void showInstallTargetDialog(ManagedAppItem item) {
        CharSequence[] labels = new CharSequence[item.missingUsers.size()];
        for (int i = 0; i < item.missingUsers.size(); i++) {
            labels[i] = formatUserLabel(item.missingUsers.get(i));
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.user_manage_install_dialog_title)
                .setItems(labels, (dialog, which) -> installToUser(item, item.missingUsers.get(which)))
                .show();
    }

    /**
     * 调用远端服务把指定应用补装到目标用户，并在成功后刷新列表。
     */
    private void installToUser(ManagedAppItem item, RemoteUserInfo targetUser) {
        Async.runLoading(this, operator -> {
            operator.setText(getString(R.string.user_manage_installing_format, formatUserLabel(targetUser)));
            RemoteInstallResult result = requireRemoteService().installExistingPackageAsUser(item.packageName, targetUser.id);
            Async.runOnUi(() -> {
                showInstallResult(item, targetUser, result);
                if (result != null && result.success) {
                    loadData();
                }
            });
        });
    }

    /**
     * 展示补装结果，说明目标应用、目标用户以及最终执行状态。
     */
    private void showInstallResult(ManagedAppItem item, RemoteUserInfo targetUser, @Nullable RemoteInstallResult result) {
        String message;
        if (result == null) {
            message = getString(R.string.user_manage_install_result_unknown);
        } else {
            message = result.getDisplayMessage();
        }
        String displayMessage = getString(R.string.user_manage_install_result_message,
                item.label,
                formatUserLabel(targetUser),
                message);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.user_manage_install_result_title)
                .setMessage(displayMessage)
                .setPositiveButton(R.string.dialog_ok, null)
                .show();
    }

    /**
     * 组装用户展示文案，统一名称缺失时的兜底格式。
     */
    private String formatUserLabel(RemoteUserInfo userInfo) {
        String userName = userInfo == null ? "" : userInfo.name;
        if (TextUtils.isEmpty(userName)) {
            userName = getString(R.string.user_manage_user_fallback_name);
        }
        int userId = userInfo == null ? -1 : userInfo.id;
        return getString(R.string.user_manage_user_label_format, userName, userId);
    }

    /**
     * 切换页面顶部的加载进度条显示状态。
     */
    private void setLoading(boolean loading) {
        progressIndicator.setVisibility(loading ? View.VISIBLE : View.GONE);
    }

    /**
     * 承载单个应用在多用户安装页中的展示信息与安装分布状态。
     */
    private static final class ManagedAppItem {
        Drawable icon;
        String label;
        String packageName;
        String versionName;
        long versionCode;
        final List<RemoteUserInfo> installedUsers = new ArrayList<>();
        final List<RemoteUserInfo> missingUsers = new ArrayList<>();

        /**
         * 根据安装包信息创建展示项的基础字段。
         */
        static ManagedAppItem from(PackageManager packageManager, PackageInfo packageInfo) {
            ManagedAppItem item = new ManagedAppItem();
            item.icon = packageInfo.applicationInfo.loadIcon(packageManager);
            item.label = String.valueOf(packageInfo.applicationInfo.loadLabel(packageManager));
            item.packageName = packageInfo.packageName;
            item.versionName = packageInfo.versionName;
            item.versionCode = packageInfo.getLongVersionCode();
            return item;
        }

        /**
         * 根据已安装用户列表拆分“已安装用户”和“待安装用户”。
         */
        void bindUsers(List<RemoteUserInfo> allUsers, int[] installedIds) {
            installedUsers.clear();
            missingUsers.clear();
            HashSet<Integer> installedSet = new HashSet<>();
            if (installedIds != null) {
                for (int installedId : installedIds) {
                    installedSet.add(installedId);
                }
            }
            for (RemoteUserInfo userInfo : allUsers) {
                if (userInfo == null) {
                    continue;
                }
                if (installedSet.contains(userInfo.id)) {
                    installedUsers.add(userInfo);
                } else {
                    missingUsers.add(userInfo);
                }
            }
        }
    }

    /**
     * 定义页面当前支持展示的数据类型。
     */
    private enum ManagedItemType {
        MODULE(R.string.user_manage_tab_modules, R.string.user_manage_empty_modules) {
            /**
             * 判断当前应用是否应归入“模块”标签页。
             */
            @Override
            boolean shouldInclude(PackageInfo packageInfo, IAppInfoProvider.AppInfo appInfo) {
                return TextUtils.equals(packageInfo.packageName, BuildConfig.APPLICATION_ID)
                        || AppHelper.checkIsXposedModule(appInfo) != null;
            }
        },
        PATCHED_APP(R.string.user_manage_tab_apps, R.string.user_manage_empty_apps) {
            /**
             * 判断当前应用是否应归入“已处理应用”标签页。
             */
            @Override
            boolean shouldInclude(PackageInfo packageInfo, IAppInfoProvider.AppInfo appInfo) {
                return AppHelper.checkApkIsPatched(appInfo.apkPath) != null;
            }
        };

        private final int titleResId;
        private final int emptyMessageResId;

        /**
         * 初始化数据类型对应的标题与空状态文案。
         */
        ManagedItemType(int titleResId, int emptyMessageResId) {
            this.titleResId = titleResId;
            this.emptyMessageResId = emptyMessageResId;
        }

        /**
         * 判断给定应用是否属于当前数据类型。
         */
        abstract boolean shouldInclude(PackageInfo packageInfo, IAppInfoProvider.AppInfo appInfo);

        /**
         * 返回当前数据类型在工具栏中展示的标题。
         */
        String getTitle(UserManagementActivity activity) {
            return activity.getString(titleResId);
        }

        /**
         * 返回当前数据类型在列表为空时展示的提示文案。
         */
        String getEmptyMessage(UserManagementActivity activity) {
            return activity.getString(emptyMessageResId);
        }

        /**
         * 根据标签页索引解析出对应的数据类型。
         */
        static ManagedItemType fromPosition(int position) {
            return position == PATCHED_APP.ordinal() ? PATCHED_APP : MODULE;
        }

        /**
         * 根据持久化保存的名称恢复对应的数据类型。
         */
        static ManagedItemType fromName(@Nullable String name) {
            if (TextUtils.equals(PATCHED_APP.name(), name)) {
                return PATCHED_APP;
            }
            return MODULE;
        }
    }
}

