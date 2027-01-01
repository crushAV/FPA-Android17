package fun.fpa.patcher;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import fun.fpa.FPAApp;
import fun.fpa.R;
import fun.fpa.databinding.PatchDialogRootBinding;
import fun.fpa.RemoteInstallResult;
import fun.fpa.helper.ShizukuHelper;
import fun.fpa.utils.DataUtils;
import fun.fpa.utils.FileUtils;
import fun.fpa.utils.PMUtils;
import fun.fpa.utils.async.Async;

/**
 * AppPatchDialog 对话框，负责相关配置或提示交互。
 */
@SuppressLint("ResourceType")
public class AppPatchDialog {
    /**
     * 定义PatchDialogResultCallback相关能力约束。
     */
    public interface PatchDialogResultCallback {
        /**
         * 处理onDialogDismiss相关回调。
         */
        void onDialogDismiss(boolean patchSucceeded);
    }

    /**
     * 启动Patch相关流程。
     */
    public static void startPatch(Context context, PatchConfig config, PatchDialogResultCallback callback){
        Dialog mDialog = new Dialog(context, R.style.Theme_FPA_Dialog_FullScreen);
        mDialog.setCancelable(false);

        PatchDialogRootBinding patchBinding = PatchDialogRootBinding.inflate(LayoutInflater.from(context), new FrameLayout(context), false);
        mDialog.setContentView(patchBinding.getRoot());

        TextView patch_summary_title = patchBinding.patchSummaryTitle;
        TextView patch_summary_message = patchBinding.patchSummaryMessage;
        LinearProgressIndicator patch_loading_indicator = patchBinding.patchLoadingIndicator;
        RecyclerView patch_progress_list = patchBinding.patchProgressList;
        Button btn_install = patchBinding.patchInstallBtn;
        Button btn_copy_to_download = patchBinding.patchCopyToDownload;
        final boolean[] patchSucceeded = {false};
        final boolean[] patchTerminalState = {false};

        ArrayList<PatchProgressItem> progressItems = createProgressItems(context, config);
        PatchProgressAdapter progressAdapter = new PatchProgressAdapter(progressItems);
        patch_progress_list.setLayoutManager(new LinearLayoutManager(context));
        patch_progress_list.setAdapter(progressAdapter);
        patch_summary_title.setText(R.string.patch_progress_dialog_title);
        patch_summary_message.setText(R.string.patch_progress_dialog_subtitle);
        patch_loading_indicator.setVisibility(View.VISIBLE);

        Handler handler = new Handler(Looper.getMainLooper());
        mDialog.setOnDismissListener(dialog -> {
            removeCache();
            if (callback != null) {
                callback.onDialogDismiss(patchSucceeded[0]);
            }
        });
        mDialog.show();

        new Thread(()->{
            AppPatchHandler patchHandler = new AppPatchHandler(config, new PrintWriter(new Writer() {
                /**
                 * 处理write相关逻辑。
                 */
                @Override
                public void write(char[] cbuf, int off, int len) {
                    String message = extractProgressMessage(new String(cbuf, off, len));
                    if (patchTerminalState[0] || TextUtils.isEmpty(message)) {
                        return;
                    }
                    handler.post(() -> patch_summary_message.setText(message));
                }

                /**
                 * 处理flush相关逻辑。
                 */
                @Override
                public void flush() {

                }

                /**
                 * 处理close相关逻辑。
                 */
                @Override
                public void close() {

                }
            }), (stage, status, detail) -> handler.post(() -> {
                PatchProgressItem item = progressAdapter.updateStage(stage, status);
                if (item == null) {
                    return;
                }
                if (status == AppPatchHandler.STAGE_STATUS_RUNNING) {
                    patch_summary_title.setText(context.getString(R.string.patch_progress_summary_running_format, item.title));
                    patch_loading_indicator.setVisibility(View.VISIBLE);
                } else if (status == AppPatchHandler.STAGE_STATUS_FAILED) {
                    patchTerminalState[0] = true;
                    patch_summary_title.setText(R.string.patch_progress_failed_title);
                    patch_summary_message.setText(TextUtils.isEmpty(detail) ? context.getString(R.string.patch_progress_failed_message) : detail);
                    patch_loading_indicator.setVisibility(View.GONE);
                }
            }));
            if (patchHandler.startPatch()){
                patchSucceeded[0] = true;
                handler.post(()-> {
                    patchTerminalState[0] = true;
                    patch_summary_title.setText(R.string.patch_progress_success_title);
                    patch_summary_message.setText(R.string.patch_progress_success_message);
                    patch_loading_indicator.setVisibility(View.GONE);
                    btn_install.setEnabled(true);
                    btn_copy_to_download.setEnabled(true);
                });
            } else {
                handler.post(() -> {
                    patch_loading_indicator.setVisibility(View.GONE);
                    if (TextUtils.equals(context.getString(R.string.patch_progress_dialog_subtitle), patch_summary_message.getText())) {
                        patch_summary_message.setText(R.string.patch_progress_failed_message);
                    }
                });
            }
            handler.post(()-> mDialog.setCancelable(true));
        }).start();

        btn_install.setOnClickListener(v-> {
            String apkSign = PMUtils.getApkSign(context, config.targetApkPath);
            String installSign = PMUtils.getInstallSign(context, config.packageName);
            if (TextUtils.equals(apkSign, installSign) || TextUtils.isEmpty(installSign)){
                doInstall(context, config);
            }else {
                new AlertDialog.Builder(context)
                        .setTitle(R.string.dialog_hint_title)
                        .setMessage(R.string.patch_install_conflict_message)
                        .setNeutralButton(R.string.patch_install_directly, (dialog, which) -> {
                            doInstall(context, config);
                        }).setPositiveButton(R.string.patch_uninstall_app, (dialog, which) -> {
                            doUninstall(context, config);
                        }).show();
            }

        });

        SimpleDateFormat format = new SimpleDateFormat("yyyyMMddHHmmss", Locale.getDefault());

        btn_copy_to_download.setOnClickListener(v -> {

            try {
                Async.runLoading(mDialog.getContext(), operator -> {
                    operator.setText(context.getString(R.string.patch_writing_file));
                    File download = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "FPA");
                    if (!download.exists() && !download.mkdirs()) {
                        throw new IOException("Failed to create download directory");
                    }
                    if (config.splitApkPaths == null || config.splitApkPaths.isEmpty()){
                        String fileName = "FPA_Patch_" + format.format(System.currentTimeMillis())+ ".apk";
                        File targetFile = new File(download, fileName);
                        try {
                            try (InputStream ins = new FileInputStream(config.targetApkPath);
                                 FileOutputStream fos = new FileOutputStream(targetFile)) {
                                DataUtils.copyStream(ins, fos);
                            }
                        } catch (Exception e) {
                            //noinspection ResultOfMethodCallIgnored
                            targetFile.delete();
                            throw e;
                        }
                        FPAApp.toast(context.getString(R.string.patch_saved_to_download_format, fileName));
                    }else {
                        String fileName = "FPA_Patch_" + format.format(System.currentTimeMillis())+ ".apks";
                        File targetFile = new File(download, fileName);
                        try {
                            try (ZipOutputStream zOut = new ZipOutputStream(new FileOutputStream(targetFile))) {
                                zOut.putNextEntry(new ZipEntry("base.apk"));
                                try (InputStream baseIns = new FileInputStream(config.targetApkPath)) {
                                    DataUtils.copyStream(baseIns, zOut);
                                }
                                zOut.closeEntry();
                                for (String split_apk_path : config.splitApkPaths){
                                    String split_name = new File(split_apk_path).getName();
                                    zOut.putNextEntry(new ZipEntry(split_name));
                                    try (InputStream splitIns = new FileInputStream(split_apk_path)) {
                                        DataUtils.copyStream(splitIns, zOut);
                                    }
                                    zOut.closeEntry();
                                }
                            }
                        } catch (Exception e) {
                            //noinspection ResultOfMethodCallIgnored
                            targetFile.delete();
                            throw e;
                        }

                        Async.runOnUi(()->{
                            Toast.makeText(context, context.getString(R.string.patch_saved_to_download_format, fileName), Toast.LENGTH_SHORT).show();
                        });

                    }
                });


            }catch (Exception e){
                Toast.makeText(context, context.getString(R.string.patch_save_failed_format, e), Toast.LENGTH_SHORT).show();
            }

        });
    }
    /**
     * 处理doInstall相关逻辑。
     */
    private static void doInstall(Context context, PatchConfig config) {
        if (ShizukuHelper.hasPermission() && FPAApp.service != null){
            Async.runLoading(context, operator -> {
                try {
                    operator.setText(context.getString(R.string.repo_installing));
                    if (config.splitApkPaths != null && !config.splitApkPaths.isEmpty()){
                        ArrayList<String> paths = new ArrayList<>();
                        paths.add(config.targetApkPath);
                        paths.addAll(config.splitApkPaths);

                        PMUtils.RemoteInstallStage stage = PMUtils.stageForRemoteInstall(context, paths);
                        try {
                            RemoteInstallResult result = FPAApp.service.installApks(stage.stagedPaths.toArray(new String[0]));
                            if (!ensureInstallSucceeded(context, result)) {
                                return;
                            }
                        } finally {
                            stage.cleanup();
                        }

                        FPAApp.toast(context.getString(R.string.patch_split_install_complete));
                    }else {

                        PMUtils.RemoteInstallStage stage = PMUtils.stageForRemoteInstall(context, java.util.Collections.singletonList(config.targetApkPath));
                        try {
                            RemoteInstallResult result = FPAApp.service.installApk(stage.stagedPaths.get(0));
                            if (!ensureInstallSucceeded(context, result)) {
                                return;
                            }
                        } finally {
                            stage.cleanup();
                        }

                        FPAApp.toast(context.getString(R.string.patch_apk_install_complete));
                    }
                } catch (Throwable throwable) {
                    showInstallFailureDialog(context, throwable.getMessage());
                }
            });
        }else {
            if (config.splitApkPaths != null && !config.splitApkPaths.isEmpty()){
                PMUtils.installApks(context, config.targetApkPath, config.splitApkPaths);
            }else {
                PMUtils.installApk(context, config.targetApkPath);
            }

        }
    }

    /**
     * 处理doUninstall相关逻辑。
     */
    private static void doUninstall(Context context, PatchConfig config){
        if (ShizukuHelper.hasPermission() && FPAApp.service != null){
            Async.runLoading(context, operator -> {
                operator.setText(context.getString(R.string.patch_uninstalling));
                FPAApp.service.uninstallApk(config.packageName);
                FPAApp.toast(context.getString(R.string.patch_uninstalled));
            });
        }else {
            PMUtils.uninstallApk(context, config.packageName);
        }
    }

    /**
     * 处理ensureInstallSucceeded相关逻辑。
     */
    private static boolean ensureInstallSucceeded(Context context, RemoteInstallResult result) {
        if (result == null) {
            showInstallFailureDialog(context, "Install result is null");
            return false;
        }
        if (!result.success) {
            showInstallFailureDialog(context, result.getDisplayMessage());
            return false;
        }
        return true;
    }

    /**
     * 显示InstallFailureDialog相关内容。
     */
    private static void showInstallFailureDialog(Context context, String message) {
        Async.runOnUi(() -> new AlertDialog.Builder(context)
                .setTitle(R.string.dialog_hint_title)
                .setMessage(TextUtils.isEmpty(message) ? context.getString(R.string.async_error_format, "unknown") : message)
                .setPositiveButton(R.string.dialog_ok, null)
                .show());
    }

    /**
     * 移除Cache相关内容。
     */
    private static void removeCache(){
        FileUtils.delete(FPAApp.appContext.getCacheDir());
        File cacheDir = FPAApp.appContext.getCacheDir();
        if (!cacheDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            cacheDir.mkdirs();
        }
    }

    /**
     * 创建ProgressItems相关内容。
     */
    private static ArrayList<PatchProgressItem> createProgressItems(Context context, PatchConfig config) {
        ArrayList<PatchProgressItem> items = new ArrayList<>();
        items.add(new PatchProgressItem(AppPatchHandler.STAGE_PREPARE_APK, context.getString(R.string.patch_progress_stage_prepare_apk), AppPatchHandler.STAGE_STATUS_PENDING));
        items.add(new PatchProgressItem(AppPatchHandler.STAGE_PATCH_MANIFEST, context.getString(R.string.patch_progress_stage_patch_manifest), AppPatchHandler.STAGE_STATUS_PENDING));
        items.add(new PatchProgressItem(AppPatchHandler.STAGE_READ_SIGNATURE, context.getString(R.string.patch_progress_stage_read_signature), AppPatchHandler.STAGE_STATUS_PENDING));
        items.add(new PatchProgressItem(AppPatchHandler.STAGE_BUILD_TARGET_APK, context.getString(R.string.patch_progress_stage_build_target_apk), AppPatchHandler.STAGE_STATUS_PENDING));
        if (config.splitApkPaths != null && !config.splitApkPaths.isEmpty()) {
            items.add(new PatchProgressItem(AppPatchHandler.STAGE_SIGN_SPLIT_APK, context.getString(R.string.patch_progress_stage_sign_split_apk), AppPatchHandler.STAGE_STATUS_PENDING));
        }
        return items;
    }

    /**
     * 处理extractProgressMessage相关逻辑。
     */
    private static String extractProgressMessage(String raw) {
        if (TextUtils.isEmpty(raw)) {
            return null;
        }
        String normalized = raw.replace("\r", "");
        String[] lines = normalized.split("\n");
        for (String line : lines) {
            String message = line.trim();
            if (!TextUtils.isEmpty(message)) {
                return message;
            }
        }
        return null;
    }
}
