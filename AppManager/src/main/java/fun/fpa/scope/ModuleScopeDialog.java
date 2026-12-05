package fun.fpa.scope;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.widget.FrameLayout;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.widget.SwitchCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Iterator;
import java.util.List;

import fun.fpa.R;
import fun.fpa.databinding.ModuleItemBinding;
import fun.fpa.databinding.ModuleScopeRootBinding;
import fun.fpa.helper.AppHelper;
import fun.fpa.provider.IAppInfoProvider;

/**
 * ModuleScopeDialog 对话框，负责相关配置或提示交互。
 */
@SuppressLint("ResourceType")
public class ModuleScopeDialog {

    /**
     * 处理show相关逻辑。
     */
    public static void show(Context context, String targetApp){
        new ModuleScopeDialog(context, targetApp).show();
    }
    private final Context mContext;
    private final String mTargetApp;

    /**
     * 初始化ModuleScopeDialog实例。
     */
    private ModuleScopeDialog(Context context, String targetApp){
        mContext = context;
        mTargetApp = targetApp;
    }

    /**
     * 处理show相关逻辑。
     */
    private void show(){
        Dialog mDialog = new Dialog(mContext, R.style.Theme_FPA_Dialog_FullScreen);
        ModuleScopeRootBinding scopeBinding = ModuleScopeRootBinding.inflate(LayoutInflater.from(mContext), new FrameLayout(mContext), false);
        ViewGroup root = (ViewGroup) scopeBinding.getRoot();
        TextView tv_title = scopeBinding.moduleScopeRootTitle;
        LinearLayout module_list = scopeBinding.moduleScopeRootList;

        ProgressDialog pd = new ProgressDialog(mContext);
        pd.setMessage(mContext.getString(R.string.module_scope_loading_modules));
        pd.setTitle("请稍候...");
        pd.setCancelable(false);
        pd.show();

        tv_title.setText(mContext.getString(R.string.module_scope_title_format, IAppInfoProvider.checkAndGetProvider(mContext).queryAppInfoByPackageName(mTargetApp).name));
        ModuleScopeProvider.AppScopeInfo scopeInfo = ModuleScopeProvider.getAppScopeInfo(mTargetApp);


        new Thread(()->{
            var provider = IAppInfoProvider.checkAndGetProvider(mContext);
            List<IAppInfoProvider.AppInfo> info = provider.queryAllAppInfo();
            //rebuildScopeInfo

            Iterator<ModuleScopeProvider.ModuleScopeInfo> iterator = scopeInfo.scopes.values().iterator();
            ScopeLoop:
            while (iterator.hasNext()){
                ModuleScopeProvider.ModuleScopeInfo moduleScopeInfo = iterator.next();
                for (IAppInfoProvider.AppInfo appInfo : info) {
                    if (appInfo.packageName.equals(moduleScopeInfo.packageName)){
                        continue ScopeLoop;
                    }
                }
                iterator.remove();
            }

            for (IAppInfoProvider.AppInfo appInfo : info) {
                AppHelper.ModuleAppInfo moduleInfo = AppHelper.checkIsXposedModule(appInfo);
                if (moduleInfo != null) {
                    List<Integer> availableApiLevels = moduleInfo.getAvailableApiLevels();
                    ModuleScopeProvider.ModuleScopeInfo moduleScope = scopeInfo.scopes.computeIfAbsent(appInfo.packageName, a -> {
                        var newScope = new ModuleScopeProvider.ModuleScopeInfo();
                        newScope.globalEnable = false;
                        newScope.packageName = appInfo.packageName;
                        newScope.apkPath = moduleInfo.apkPath;
                        newScope.useApiLevel = moduleInfo.getDefaultUseApiLevel();
                        return newScope;
                    });
                    moduleScope.apkPath = moduleInfo.apkPath;
                    moduleScope.useApiLevel = resolveUseApiLevel(moduleScope.useApiLevel, availableApiLevels, moduleInfo.getDefaultUseApiLevel());

                    new Handler(Looper.getMainLooper()).post(()->{
                        ModuleItemBinding itemBinding = ModuleItemBinding.inflate(LayoutInflater.from(mContext), module_list, false);
                        ViewGroup app_root = (ViewGroup) itemBinding.getRoot();

                        itemBinding.moduleItemName.setText(appInfo.name);
                        if (moduleScope.globalEnable){
                            itemBinding.moduleEnable.setChecked(true);
                        }
                        itemBinding.moduleEnable.setOnCheckedChangeListener((buttonView, isChecked) -> {
                            moduleScope.globalEnable = isChecked;

                            ModuleScopeProvider.writeAppScope(mTargetApp, scopeInfo);
                        });

                        itemBinding.moduleItemIcon.setImageDrawable(provider.getAppIconByPackageName(appInfo.packageName));

                        itemBinding.moduleItemXpApi.setText(moduleInfo.buildModuleInfoText(mContext, appInfo.versionName));
                        bindApiSelector(itemBinding.moduleItemSelectedApi, appInfo.name, moduleScope, scopeInfo, availableApiLevels);

                        itemBinding.moduleItemDesc.setText(moduleInfo.desc);

                        app_root.setOnClickListener(v -> {
                            try {
                                launchSpecificActivityOrMain(mContext, appInfo.packageName);
                            }catch (Exception e){
                                Log.e("ModuleScopeDialog", "Failed to open module app", e);
                            }
                        });

                        module_list.addView(app_root);
                    });
                }
            }

            new Handler(Looper.getMainLooper()).post(()-> {
                pd.dismiss();
                mDialog.setContentView(root);
                mDialog.show();
            });
            ModuleScopeProvider.writeAppScope(mTargetApp, scopeInfo);
        }).start();
    }

    /**
     * 处理launchSpecificActivityOrMain相关逻辑。
     */
    public synchronized void launchSpecificActivityOrMain(Context context, String packageName) {
        try {
            // 1. 获取PackageManager
            PackageManager pm = context.getPackageManager();

            // 2. 构建查找特定Activity的Intent
            Intent specificIntent = new Intent("android.intent.action.MAIN");
            specificIntent.addCategory("de.robv.android.xposed.category.MODULE_SETTINGS");
            specificIntent.setPackage(packageName);

            // 3. 查询是否有Activity能处理这个Intent
            ResolveInfo resolveInfo = pm.resolveActivity(specificIntent, PackageManager.MATCH_DEFAULT_ONLY);

            if (resolveInfo != null) {
                // 4. 如果找到特定Activity，则启动它
                context.startActivity(specificIntent);
            } else {
                // 5. 否则启动App的主Activity
                Intent launchIntent = pm.getLaunchIntentForPackage(packageName);
                if (launchIntent != null) {
                    context.startActivity(launchIntent);
                }
            }
        } catch (Exception e) {
            Log.e("ModuleScopeDialog", "Failed to launch module activity", e);
        }
    }

    /**
     * 绑定ApiSelector相关对象或状态。
     */
    private void bindApiSelector(TextView selectedApiView,
                                 String moduleName,
                                 ModuleScopeProvider.ModuleScopeInfo moduleScope,
                                 ModuleScopeProvider.AppScopeInfo scopeInfo,
                                 List<Integer> availableApiLevels) {
        if (availableApiLevels.size() <= 1) {
            selectedApiView.setVisibility(android.view.View.GONE);
            selectedApiView.setOnClickListener(null);
            return;
        }

        selectedApiView.setVisibility(android.view.View.VISIBLE);
        updateSelectedApiText(selectedApiView, moduleScope.useApiLevel);
        selectedApiView.setOnClickListener(v -> showApiSelectorDialog(moduleName, moduleScope, scopeInfo, availableApiLevels, selectedApiView));
    }

    /**
     * 显示ApiSelectorDialog相关内容。
     */
    private void showApiSelectorDialog(String moduleName,
                                       ModuleScopeProvider.ModuleScopeInfo moduleScope,
                                       ModuleScopeProvider.AppScopeInfo scopeInfo,
                                       List<Integer> availableApiLevels,
                                       TextView selectedApiView) {
        String[] options = new String[availableApiLevels.size()];
        int checkedItem = -1;
        for (int i = 0; i < availableApiLevels.size(); i++) {
            int apiLevel = availableApiLevels.get(i);
            options[i] = String.valueOf(apiLevel);
            if (apiLevel == moduleScope.useApiLevel) {
                checkedItem = i;
            }
        }

        new MaterialAlertDialogBuilder(mContext)
                .setTitle(mContext.getString(R.string.module_scope_choose_api_title_format, moduleName))
                .setSingleChoiceItems(options, checkedItem, (dialog, which) -> {
                    moduleScope.useApiLevel = availableApiLevels.get(which);
                    updateSelectedApiText(selectedApiView, moduleScope.useApiLevel);
                    ModuleScopeProvider.writeAppScope(mTargetApp, scopeInfo);
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * 更新SelectedApiText相关状态。
     */
    private void updateSelectedApiText(TextView selectedApiView, int apiLevel) {
        selectedApiView.setText(mContext.getString(R.string.module_scope_selected_api_format, apiLevel));
    }

    /**
     * 处理resolveUseApiLevel相关逻辑。
     */
    private static int resolveUseApiLevel(int savedApiLevel, List<Integer> availableApiLevels, int defaultApiLevel) {
        if (availableApiLevels.isEmpty()) {
            return savedApiLevel > 0 ? savedApiLevel : defaultApiLevel;
        }
        if (availableApiLevels.contains(savedApiLevel)) {
            return savedApiLevel;
        }
        if (availableApiLevels.contains(defaultApiLevel)) {
            return defaultApiLevel;
        }
        return availableApiLevels.get(availableApiLevels.size() - 1);
    }

}
