package fun.fpa.repo;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

import fun.fpa.FPAApp;
import fun.fpa.R;
import fun.fpa.RemoteInstallResult;
import fun.fpa.databinding.ModuleRepoItemBinding;
import fun.fpa.databinding.ModuleRepoItemPreviewBinding;
import fun.fpa.helper.ShizukuHelper;
import fun.fpa.utils.HttpUtils;
import fun.fpa.utils.LayoutUtils;
import fun.fpa.utils.PMUtils;
import fun.fpa.utils.RandomUtils;
import fun.fpa.utils.async.Async;
import io.noties.markwon.Markwon;
import io.noties.markwon.SoftBreakAddsNewLinePlugin;
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin;
import io.noties.markwon.ext.tables.TablePlugin;
import io.noties.markwon.ext.tasklist.TaskListPlugin;
import io.noties.markwon.html.HtmlPlugin;

/**
 * 负责RepoItemAct相关逻辑。
 */
public class RepoItemAct extends AppCompatActivity {
    public static HashMap<String, RepoData.ModuleInfo> sModuleCache = new HashMap<>();
    private static final SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
    /**
     * 处理onCreate相关回调。
     */
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        RepoData.ModuleInfo info = sModuleCache.get(getIntent().getStringExtra("pkg"));
        if (info == null) {
            finish();
            return;
        }

        ModuleRepoItemPreviewBinding binding = ModuleRepoItemPreviewBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        String moduleName = TextUtils.isEmpty(info.desc) ? info.pkg : info.desc;
        binding.tvTitle.setText(getString(fun.fpa.R.string.repo_detail_title_format, moduleName));

        binding.webview.loadData(info.readme_html, "text/html; charset=utf-8", "utf-8");

        binding.btnInfo.setOnClickListener(v -> {
            binding.webview.setVisibility(VISIBLE);
            binding.listContainer.setVisibility(GONE);
        });

        binding.btnDown.setOnClickListener(v -> {
            binding.webview.setVisibility(GONE);
            binding.listContainer.setVisibility(VISIBLE);

            Async.runLoading(this, operator -> {
                operator.setText(getString(R.string.repo_loading_versions));

                String json_text = HttpUtils.getString("https://repo.fpfast.top/repo/info/" + info.pkg);
                JSONObject mJson = new JSONObject(json_text);
                JSONArray versions = mJson.optJSONArray("modules");
                final JSONArray versionArray = versions == null ? new JSONArray() : versions;

                Async.runOnUi(()->{
                    binding.list.removeAllViews();
                    LinkedHashMap<String, List<JSONObject>> verMap = new LinkedHashMap<>();
                    for (int i = 0; i < versionArray.length(); i++) {
                        JSONObject ver = versionArray.optJSONObject(i);
                        if (ver == null) {
                            continue;
                        }
                        String tag = ver.optString("tag");
                        List<JSONObject> tagList = verMap.get(tag);
                        if (tagList == null) {
                            tagList = new java.util.ArrayList<>();
                            verMap.put(tag, tagList);
                        }
                        tagList.add(ver);
                    }
                    for (String tag : verMap.keySet()) {
                        List<JSONObject> list = verMap.get(tag);
                        if (list != null && !list.isEmpty()){
                            JSONObject info_item = list.get(0);

                            ModuleRepoItemBinding item = ModuleRepoItemBinding.inflate(getLayoutInflater());
                            item.tvTitle.setText(getString(
                                    R.string.repo_detail_version_title_format,
                                    info_item.optString("updateInfo"),
                                    info_item.optString("version")));
                            item.tvUseTip.setVisibility(GONE);
                            item.tvPkg.setVisibility(GONE);
                            item.tvInfo.setText(getString(
                                    R.string.repo_detail_update_time,
                                    sdf.format(info_item.optLong("version_time"))));
                            Markwon markwon = Markwon.builder(this)
                                    .usePlugin(SoftBreakAddsNewLinePlugin.create())
                                    .usePlugin(HtmlPlugin.create())
                                    .usePlugin(TablePlugin.create(this))
                                    .usePlugin(StrikethroughPlugin.create())
                                    .usePlugin(TaskListPlugin.create(this))

                                    .build();

                            var rebuild_info = info_item.optString("desc_text");
                            markwon.setMarkdown(item.tvDesc, rebuild_info);
                            item.tvDesc.setMaxLines(999);
                            binding.list.addView(item.getRoot());

                            for (JSONObject asset : list) {
                                String fileName = asset.optString("file_name");

                                TextView tv_new = new TextView(this);
                                tv_new.setText(buildFileTitle(fileName, asset, info_item, info));
                                tv_new.setTextSize(14);
                                tv_new.setTextColor(getColor(R.color.fpa_tertiary));
                                tv_new.setGravity(Gravity.CENTER_HORIZONTAL);
                                LinearLayout .LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                                lp.bottomMargin = LayoutUtils.dip2px(this, 6);
                                item.fileContainer.addView(tv_new, lp);

                                tv_new.setOnClickListener(vvv -> {
                                    new MaterialAlertDialogBuilder(this)
                                            .setTitle(R.string.repo_file_action_title)
                                            .setItems(R.array.repo_file_actions, (dialog, which) -> {
                                                String cache_path = getExternalCacheDir() + "/" + RandomUtils.getRandomString(8) + ".apk";
                                                String url = "https://repo.fpfast.top/repo/file/" + info.pkg + "/" + tag + "/" + fileName;
                                                if (which == 0) {
                                                    Async.runLoading(this, operator1 -> {
                                                        operator1.setText(getString(R.string.repo_downloading));
                                                        HttpUtils.download(url, cache_path);
                                                        operator1.setText(getString(R.string.repo_preparing_install));

                                                        if (ShizukuHelper.hasPermission() && FPAApp.service != null){
                                                            Async.runLoading(this, oo -> {
                                                                try {
                                                                    oo.setText(getString(R.string.repo_installing));
                                                                    PMUtils.RemoteInstallStage stage = PMUtils.stageForRemoteInstall(this, java.util.Collections.singletonList(cache_path));
                                                                    try {
                                                                        RemoteInstallResult result = FPAApp.service.installApk(stage.stagedPaths.get(0));
                                                                        if (!ensureInstallSucceeded(result)) {
                                                                            return;
                                                                        }
                                                                    } finally {
                                                                        stage.cleanup();
                                                                    }
                                                                    FPAApp.toast(getString(R.string.repo_install_complete));
                                                                } catch (Throwable throwable) {
                                                                    showInstallFailureDialog(throwable.getMessage());
                                                                }
                                                            });
                                                        }else {
                                                            PMUtils.installApk(this, cache_path);
                                                        }
                                                    });
                                                } else if (which == 1) {
                                                    //使用浏览器打开
                                                    try {
                                                        Intent intent = new Intent(Intent.ACTION_VIEW);
                                                        intent.setData(android.net.Uri.parse(url));
                                                        startActivity(intent);
                                                    } catch (Exception e) {
                                                        Toast.makeText(this, getString(R.string.repo_open_failed), Toast.LENGTH_LONG).show();
                                                    }
                                                }
                                            }).show();
                                });
                            }
                        }
                    }
                });
            });
        });
    }

    /**
     * 处理onActivityResult相关回调。
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
    }

    /**
     * 处理buildFileTitle相关逻辑。
     */
    private String buildFileTitle(String fileName, JSONObject asset, JSONObject versionInfo, RepoData.ModuleInfo moduleInfo) {
        String fileTitle = getString(R.string.repo_file_item_format, fileName);
        String apiLabel = buildApiLabel(
                asset.optInt("xplspmax", versionInfo.optInt("xplspmax", moduleInfo == null ? 0 : moduleInfo.xplspmax)),
                asset.optInt("xplegacymax", versionInfo.optInt("xplegacymax", moduleInfo == null ? 0 : moduleInfo.xplegacymax)));
        if (TextUtils.isEmpty(apiLabel)) {
            return fileTitle;
        }
        return fileTitle + " (Api " + apiLabel + ")";
    }

    /**
     * 处理buildApiLabel相关逻辑。
     */
    private String buildApiLabel(int xplspmax, int xplegacymax) {
        List<String> apiValues = new java.util.ArrayList<>(2);
        if (xplspmax > 0) {
            apiValues.add(String.valueOf(xplspmax));
        }
        if (xplegacymax > 0) {
            apiValues.add(String.valueOf(xplegacymax));
        }
        if (apiValues.isEmpty()) {
            return null;
        }
        return TextUtils.join(",", apiValues);
    }

    /**
     * 处理ensureInstallSucceeded相关逻辑。
     */
    private boolean ensureInstallSucceeded(RemoteInstallResult result) {
        if (result == null) {
            showInstallFailureDialog("Install result is null");
            return false;
        }
        if (!result.success) {
            showInstallFailureDialog(result.getDisplayMessage());
            return false;
        }
        return true;
    }

    /**
     * 显示InstallFailureDialog相关内容。
     */
    private void showInstallFailureDialog(String message) {
        Async.runOnUi(() -> new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_hint_title)
                .setMessage(TextUtils.isEmpty(message) ? getString(R.string.async_error_format, "unknown") : message)
                .setPositiveButton(R.string.dialog_ok, null)
                .show());
    }
}
