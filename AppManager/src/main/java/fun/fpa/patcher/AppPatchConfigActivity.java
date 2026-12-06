package fun.fpa.patcher;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import fun.fpa.MainActivity;
import fun.fpa.R;
import fun.fpa.SignatureEditDialog;
import fun.fpa.databinding.ActivityAppPatchConfigBinding;
import fun.fpa.databinding.AppPatchConfigRootBinding;
import fun.fpa.provider.SignatureProvider;
import fun.fpa.utils.ConfigUtils;
import fun.fpa.utils.DataUtils;
import fun.fpa.utils.SystemFileSelector;

/**
 * AppPatchConfigActivity 页面，负责界面展示与交互逻辑。
 */
public class AppPatchConfigActivity extends AppCompatActivity {
    private static final String EXTRA_SOURCE_APK_PATH = "source_apk_path";
    private static final String EXTRA_SPLIT_APK_PATHS = "split_apk_paths";
    private static final String EXTRA_HOOK_CORE = "hook_core";
    private static final String EXTRA_BYPASS_SIGN_TYPE = "bypass_sign_type";
    private static final String EXTRA_INJECT_FILE_PROVIDER = "inject_file_provider";
    private static final String EXTRA_USE_DYNAMIC_LOADER = "use_dynamic_loader";
    private static final String EXTRA_EXTRA_APP_APK_PATH = "extra_app_apk_path";
    private static final String EXTRA_BYPASS_SIGN_ENGINE = "bypass_sign_engine";

    private ActivityAppPatchConfigBinding binding;
    private AppPatchConfigRootBinding contentBinding;
    private PatchConfig patchConfig;
    private List<SignConfig> signConfigs;
    private AtomicInteger selectedSignatureIndex;
    private PackageInfo packageInfo;
    private ApplicationInfo applicationInfo;
    private boolean pendingSignatureReload;

    /**
     * 创建Intent相关内容。
     */
    public static Intent createIntent(Context context, PatchConfig config) {
        Intent intent = new Intent(context, AppPatchConfigActivity.class);
        intent.putExtra(EXTRA_SOURCE_APK_PATH, config.sourceApkPath);
        if (config.splitApkPaths != null) {
            intent.putStringArrayListExtra(EXTRA_SPLIT_APK_PATHS, new ArrayList<>(config.splitApkPaths));
        }
        intent.putExtra(EXTRA_HOOK_CORE, PatchConfig.normalizeHookCore(config.hook_core));
        int engine = PatchConfig.normalizeBypassEngine(config.bypass_sign_engine);
        intent.putExtra(EXTRA_BYPASS_SIGN_ENGINE, engine);
        intent.putExtra(EXTRA_BYPASS_SIGN_TYPE,
                PatchConfig.normalizeBypassSignType(engine, config.bypass_sign_type));
        intent.putExtra(EXTRA_INJECT_FILE_PROVIDER, config.inject_file_provider);
        intent.putExtra(EXTRA_USE_DYNAMIC_LOADER, config.useDynamicLoader);
        intent.putExtra(EXTRA_EXTRA_APP_APK_PATH, config.extra_app_apk_path);
        return intent;
    }

    /**
     * 处理onCreate相关回调。
     */
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAppPatchConfigBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        binding.toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        contentBinding = AppPatchConfigRootBinding.inflate(getLayoutInflater(), binding.configContainer, true);
        patchConfig = readPatchConfig();
        if (TextUtils.isEmpty(patchConfig.sourceApkPath)) {
            Toast.makeText(this, R.string.patch_config_missing, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        packageInfo = getPackageManager().getPackageArchiveInfo(patchConfig.sourceApkPath, 0);
        if (packageInfo == null || packageInfo.applicationInfo == null) {
            Toast.makeText(this, R.string.patch_parse_apk_failed, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        applicationInfo = packageInfo.applicationInfo;
        applicationInfo.sourceDir = patchConfig.sourceApkPath;
        applicationInfo.publicSourceDir = patchConfig.sourceApkPath;

        signConfigs = SignatureProvider.getSignatures();
        if (signConfigs.isEmpty()) {
            // 以前这里复用「配置已失效」文案直接 finish()，用户既不知道原因，也没有补救入口。
            // 现在明确提示缺签名，并给出「去添加签名」的通道。
            showMissingSignatureDialog();
            return;
        }

        int savedSignatureIndex = ConfigUtils.readInt("useSignConfig", 0);
        selectedSignatureIndex = new AtomicInteger(Math.max(0, Math.min(savedSignatureIndex, signConfigs.size() - 1)));

        bindHeader();
        bindContent();
        bindActions();
    }

    /**
     * 签名列表为空时的兜底提示：说明原因并提供去签名管理的入口，不再直接退出。
     */
    private void showMissingSignatureDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.patch_signature_missing_title)
                .setMessage(R.string.patch_signature_missing_message)
                .setPositiveButton(R.string.patch_signature_missing_action, (dialog, which) -> {
                    SignatureEditDialog.createDialog(this);
                    pendingSignatureReload = true;
                    waitForSignatureThenReload();
                })
                .setNegativeButton(R.string.patch_signature_missing_retry, (dialog, which) -> recreate())
                .setCancelable(false)
                .show();
    }

    /**
     * 用户补充签名后重新进入本页；签名弹窗还开着时先等着，等它关掉再重建页面。
     */
    private void waitForSignatureThenReload() {
        final android.os.Handler handler = new android.os.Handler(getMainLooper());
        final long deadline = System.currentTimeMillis() + 180_000L;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed() || !pendingSignatureReload) {
                    return;
                }
                boolean hasSignature = !SignatureProvider.getSignatures().isEmpty();
                boolean dialogClosed = getWindow() != null && getWindow().getDecorView().hasWindowFocus();
                if (hasSignature && dialogClosed) {
                    pendingSignatureReload = false;
                    recreate();
                    return;
                }
                if (System.currentTimeMillis() < deadline) {
                    handler.postDelayed(this, 800L);
                }
            }
        }, 800L);
    }

    /**
     * 读取PatchConfig相关内容。
     */
    private PatchConfig readPatchConfig() {
        Intent intent = getIntent();
        PatchConfig config = new PatchConfig();
        config.sourceApkPath = intent.getStringExtra(EXTRA_SOURCE_APK_PATH);
        config.splitApkPaths = intent.getStringArrayListExtra(EXTRA_SPLIT_APK_PATHS);
        config.hook_core = PatchConfig.normalizeHookCore(intent.getIntExtra(EXTRA_HOOK_CORE, PatchConfig.HOOK_CORE_LSPLANT));
        config.bypass_sign_engine = PatchConfig.normalizeBypassEngine(
                intent.getIntExtra(EXTRA_BYPASS_SIGN_ENGINE, ConfigUtils.readInt("bypassSignEngine", PatchConfig.BYPASS_ENGINE_FPA)));
        config.bypass_sign_type = PatchConfig.coerceBypassType(config.bypass_sign_engine,
                intent.getIntExtra(EXTRA_BYPASS_SIGN_TYPE, 1));
        config.inject_file_provider = intent.getBooleanExtra(EXTRA_INJECT_FILE_PROVIDER, false);
        config.useDynamicLoader = intent.getBooleanExtra(EXTRA_USE_DYNAMIC_LOADER, false);
        config.extra_app_apk_path = intent.getStringExtra(EXTRA_EXTRA_APP_APK_PATH);
        return config;
    }

    /**
     * 绑定Header相关对象或状态。
     */
    private void bindHeader() {
        binding.tvPageTitle.setText(applicationInfo.loadLabel(getPackageManager()));
        String version = packageInfo.versionName == null ? "" : packageInfo.versionName;
        binding.tvPageSubtitle.setText(getString(R.string.patch_page_subtitle_format,
                applicationInfo.packageName, version));
    }

    /**
     * 绑定Content相关对象或状态。
     */
    private void bindContent() {
        contentBinding.rbCoreLsplant.setChecked(patchConfig.hook_core == PatchConfig.HOOK_CORE_LSPLANT);
        contentBinding.rbCorePine.setChecked(patchConfig.hook_core == PatchConfig.HOOK_CORE_PINE);
        contentBinding.rbCoreLsplantNoinline.setChecked(patchConfig.hook_core == PatchConfig.HOOK_CORE_LSPLANT_NOINLINE);
        contentBinding.rbEngineFpa.setChecked(patchConfig.bypass_sign_engine == PatchConfig.BYPASS_ENGINE_FPA);
        contentBinding.rbEngineNpatch.setChecked(patchConfig.bypass_sign_engine == PatchConfig.BYPASS_ENGINE_NPATCH);
        contentBinding.rbEngineXpatch.setChecked(patchConfig.bypass_sign_engine == PatchConfig.BYPASS_ENGINE_XPATCH);
        contentBinding.rbEngineGotbinder.setChecked(patchConfig.bypass_sign_engine == PatchConfig.BYPASS_ENGINE_GOTBINDER);
        rebuildBypassChips(patchConfig.bypass_sign_type);
        contentBinding.cbExtraInjectFileProvider.setChecked(patchConfig.inject_file_provider);
        contentBinding.cbExtraDynamicLoad.setChecked(patchConfig.useDynamicLoader);
        contentBinding.edExtraChangeVersionCode.setText(String.valueOf(packageInfo.getLongVersionCode()));
        updateSignatureText();
        updateExtraSignText();
    }

    /**
     * 按当前引擎重建档位选项；切换引擎时旧档位可能不适用，需要重新收敛。
     */
    private void rebuildBypassChips(int preferredType) {
        int engine = patchConfig.bypass_sign_engine;
        contentBinding.tvBypassEngineHint.setText(engineHintRes(engine));

        int[][] levels = engineLevels(engine);
        int type = PatchConfig.coerceBypassType(engine, preferredType);
        patchConfig.bypass_sign_type = type;

        ChipGroup group = contentBinding.groupBypassScheme;
        group.removeAllViews();
        for (int[] level : levels) {
            Chip chip = new Chip(this);
            chip.setId(View.generateViewId());
            chip.setText(level[1]);
            chip.setCheckable(true);
            chip.setClickable(true);
            chip.setTag(level[0]);
            chip.setChecked(level[0] == type);
            chip.setChipBackgroundColor(androidx.core.content.ContextCompat.getColorStateList(this, R.color.chip_choice_background));
            chip.setTextColor(androidx.core.content.ContextCompat.getColorStateList(this, R.color.chip_choice_text));
            chip.setCheckedIconVisible(false);
            chip.setOnClickListener(v -> {
                patchConfig.bypass_sign_type = (int) v.getTag();
                updateSummary();
            });
            group.addView(chip);
        }
        contentBinding.groupBypassScheme.setVisibility(View.VISIBLE);
    }

    /**
     * 各引擎档位：{值, 显示文案资源}。
     */
    private int[][] engineLevels(int engine) {
        return switch (engine) {
            case PatchConfig.BYPASS_ENGINE_NPATCH -> new int[][]{
                    {PatchConfig.BYPASS_SIGN_DISABLE, R.string.patch_bypass_none},
                    {PatchConfig.BYPASS_SIGN_SECCOMP, R.string.patch_bypass_np_basic},
                    {PatchConfig.BYPASS_SIGN_HOOK, R.string.patch_bypass_np_high},
                    {PatchConfig.BYPASS_SIGN_MIX, R.string.patch_bypass_np_extreme},
                    {PatchConfig.BYPASS_SIGN_PLT, R.string.patch_bypass_np_seccomp},
            };
            case PatchConfig.BYPASS_ENGINE_XPATCH -> new int[][]{
                    {PatchConfig.BYPASS_SIGN_SECCOMP, R.string.patch_bypass_seccomp},
                    {PatchConfig.BYPASS_SIGN_HOOK, R.string.patch_bypass_hook},
                    {PatchConfig.BYPASS_SIGN_MIX, R.string.patch_bypass_mix},
                    {PatchConfig.BYPASS_SIGN_PLT, R.string.patch_bypass_plt},
            };
            case PatchConfig.BYPASS_ENGINE_GOTBINDER -> new int[][]{
                    {PatchConfig.BYPASS_SIGN_SECCOMP, R.string.patch_bypass_gb_minimal},
            };
            default -> new int[][]{
                    {PatchConfig.BYPASS_SIGN_DISABLE, R.string.patch_bypass_none},
                    {PatchConfig.BYPASS_SIGN_SECCOMP, R.string.patch_bypass_seccomp},
                    {PatchConfig.BYPASS_SIGN_HOOK, R.string.patch_bypass_hook},
                    {PatchConfig.BYPASS_SIGN_MIX, R.string.patch_bypass_mix},
            };
        };
    }

    private int engineHintRes(int engine) {
        return switch (engine) {
            case PatchConfig.BYPASS_ENGINE_NPATCH -> R.string.patch_bypass_engine_npatch_hint;
            case PatchConfig.BYPASS_ENGINE_XPATCH -> R.string.patch_bypass_engine_xpatch_hint;
            case PatchConfig.BYPASS_ENGINE_GOTBINDER -> R.string.patch_bypass_engine_gotbinder_hint;
            default -> R.string.patch_bypass_engine_fpa_hint;
        };
    }

    /**
     * 绑定Actions相关对象或状态。
     */
    private void bindActions() {
        contentBinding.rowSignature.setOnClickListener(v -> showSignaturePicker());
        contentBinding.rowPrebuiltApk.setOnClickListener(v -> showPrebuiltApkActions());
        contentBinding.rowAdvancedToggle.setOnClickListener(v -> toggleAdvancedPanel());
        contentBinding.groupBypassEngine.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) {
                return;
            }
            int checked = checkedIds.get(0);
            int engine = checked == R.id.rb_engine_npatch ? PatchConfig.BYPASS_ENGINE_NPATCH
                    : checked == R.id.rb_engine_xpatch ? PatchConfig.BYPASS_ENGINE_XPATCH
                    : checked == R.id.rb_engine_gotbinder ? PatchConfig.BYPASS_ENGINE_GOTBINDER
                    : PatchConfig.BYPASS_ENGINE_FPA;
            if (engine == patchConfig.bypass_sign_engine) {
                return;
            }
            patchConfig.bypass_sign_engine = engine;
            ConfigUtils.writeInt("bypassSignEngine", engine);
            rebuildBypassChips(patchConfig.bypass_sign_type);
            updateSummary();
        });
        contentBinding.groupHookCore.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) {
                return;
            }
            int checked = checkedIds.get(0);
            patchConfig.hook_core = checked == R.id.rb_core_pine ? PatchConfig.HOOK_CORE_PINE
                    : checked == R.id.rb_core_lsplant_noinline ? PatchConfig.HOOK_CORE_LSPLANT_NOINLINE
                    : PatchConfig.HOOK_CORE_LSPLANT;
            updateSummary();
        });
        binding.btnStartPatch.setOnClickListener(v -> startPatch());
    }

    /**
     * 显示SignaturePicker相关内容。
     */
    private void showSignaturePicker() {
        ArrayList<String> signTitles = new ArrayList<>();
        for (SignConfig sign : signConfigs) {
            signTitles.add(sign.name);
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.patch_select_signature_title)
                .setItems(signTitles.toArray(new String[0]), (dialog, which) -> {
                    selectedSignatureIndex.set(which);
                    ConfigUtils.writeInt("useSignConfig", which);
                    updateSignatureText();
                })
                .show();
    }

    /**
     * 显示PrebuiltApkActions相关内容。
     */
    private void showPrebuiltApkActions() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.patch_prebuilt_apk_action_title)
                .setItems(R.array.patch_prebuilt_apk_actions, (dialog, which) -> {
                    if (which == 0) {
                        SystemFileSelector.selectFiles(getString(R.string.patch_select_apk_for_signature), "application/vnd.android.package-archive", files -> {
                            String cachePath = getCacheDir().getAbsolutePath() + "/sign_temp.apk";
                            try (InputStream is = getContentResolver().openInputStream(files.getUri());
                                 OutputStream os = new FileOutputStream(cachePath)) {
                                if (is == null) {
                                    throw new IllegalStateException("prebuilt apk stream is null");
                                }
                                DataUtils.copyStream(is, os);
                                patchConfig.extra_app_apk_path = cachePath;
                                updateExtraSignText();
                            } catch (Exception e) {
                                Toast.makeText(this, getString(R.string.patch_fetch_prebuilt_signature_failed_format, e), Toast.LENGTH_LONG).show();
                            }
                        });
                    } else {
                        patchConfig.extra_app_apk_path = null;
                        updateExtraSignText();
                    }
                })
                .setPositiveButton(R.string.dialog_ok, null)
                .show();
    }

    /**
     * 更新SignatureText相关状态。
     */
    private void updateSignatureText() {
        contentBinding.tvApkSign.setText(signConfigs.get(selectedSignatureIndex.get()).name);
        updateSummary();
    }

    /**
     * 更新ExtraSignText相关状态。
     */
    private void updateExtraSignText() {
        contentBinding.btnExtraSign.setText(TextUtils.isEmpty(patchConfig.extra_app_apk_path)
                ? R.string.patch_status_unused
                : R.string.patch_status_used);
    }

    /**
     * 展开/收起高级选项。
     */
    private void toggleAdvancedPanel() {
        boolean expanding = contentBinding.panelAdvanced.getVisibility() != View.VISIBLE;
        contentBinding.panelAdvanced.setVisibility(expanding ? View.VISIBLE : View.GONE);
        contentBinding.ivAdvancedArrow.setImageResource(
                expanding ? R.drawable.icon_chevron_down : R.drawable.icon_chevron_right);
    }

    /**
     * 底部显示当前组合，点开始前可以一眼确认。
     */
    private void updateSummary() {
        String core = "LSPlant";
        if (patchConfig.hook_core == PatchConfig.HOOK_CORE_PINE) {
            core = "Pine";
        } else if (patchConfig.hook_core == PatchConfig.HOOK_CORE_LSPLANT_NOINLINE) {
            core = "LSPlant(无内联)";
        }
        String engine = getString(engineNameRes(patchConfig.bypass_sign_engine));
        String level = getString(bypassLevelNameRes(patchConfig.bypass_sign_engine, patchConfig.bypass_sign_type));
        String sign = signConfigs.get(selectedSignatureIndex.get()).name;
        binding.tvPatchSummary.setText(getString(R.string.patch_summary_format, core, engine, level, sign));
    }

    private int engineNameRes(int engine) {
        return switch (engine) {
            case PatchConfig.BYPASS_ENGINE_NPATCH -> R.string.patch_bypass_engine_npatch;
            case PatchConfig.BYPASS_ENGINE_XPATCH -> R.string.patch_bypass_engine_xpatch;
            case PatchConfig.BYPASS_ENGINE_GOTBINDER -> R.string.patch_bypass_engine_gotbinder;
            default -> R.string.patch_bypass_engine_fpa;
        };
    }

    private int bypassLevelNameRes(int engine, int type) {
        if (engine == PatchConfig.BYPASS_ENGINE_GOTBINDER) {
            return R.string.patch_bypass_gb_minimal;
        }
        if (engine == PatchConfig.BYPASS_ENGINE_NPATCH) {
            return switch (type) {
                case PatchConfig.BYPASS_SIGN_DISABLE -> R.string.patch_bypass_none;
                case PatchConfig.BYPASS_SIGN_HOOK -> R.string.patch_bypass_np_high;
                case PatchConfig.BYPASS_SIGN_MIX -> R.string.patch_bypass_np_extreme;
                case PatchConfig.BYPASS_SIGN_PLT -> R.string.patch_bypass_np_seccomp;
                default -> R.string.patch_bypass_np_basic;
            };
        }
        return switch (type) {
            case PatchConfig.BYPASS_SIGN_DISABLE -> R.string.patch_bypass_none;
            case PatchConfig.BYPASS_SIGN_HOOK -> R.string.patch_bypass_hook;
            case PatchConfig.BYPASS_SIGN_MIX -> R.string.patch_bypass_mix;
            case PatchConfig.BYPASS_SIGN_PLT -> R.string.patch_bypass_plt;
            default -> R.string.patch_bypass_seccomp;
        };
    }

    /**
     * 启动Patch相关流程。
     */
    private void startPatch() {
        contentBinding.tilExtraChangeVersionCode.setError(null);
        CharSequence versionCodeText = contentBinding.edExtraChangeVersionCode.getText();
        if (versionCodeText == null) {
            contentBinding.tilExtraChangeVersionCode.setError(getString(R.string.patch_invalid_version_code));
            Toast.makeText(this, R.string.patch_invalid_version_code, Toast.LENGTH_SHORT).show();
            return;
        }

        String versionCodeValue = versionCodeText.toString().trim();
        if (versionCodeValue.isEmpty()) {
            contentBinding.tilExtraChangeVersionCode.setError(getString(R.string.patch_invalid_version_code));
            Toast.makeText(this, R.string.patch_invalid_version_code, Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            patchConfig.targetApkPath = getCacheDir() + "/" + applicationInfo.packageName + ".apk";
            patchConfig.signaturePath = signConfigs.get(selectedSignatureIndex.get());
            patchConfig.inject_file_provider = contentBinding.cbExtraInjectFileProvider.isChecked();
            patchConfig.useDynamicLoader = contentBinding.cbExtraDynamicLoad.isChecked();
            patchConfig.real_version_code = packageInfo.getLongVersionCode();
            patchConfig.patch_version_code = Long.parseLong(versionCodeValue);

            if (contentBinding.rbCoreLsplant.isChecked()) {
                patchConfig.hook_core = PatchConfig.HOOK_CORE_LSPLANT;
            } else if (contentBinding.rbCorePine.isChecked()) {
                patchConfig.hook_core = PatchConfig.HOOK_CORE_PINE;
            } else if (contentBinding.rbCoreLsplantNoinline.isChecked()) {
                patchConfig.hook_core = PatchConfig.HOOK_CORE_LSPLANT_NOINLINE;
            }

            patchConfig.bypass_sign_type = PatchConfig.coerceBypassType(
                    patchConfig.bypass_sign_engine, patchConfig.bypass_sign_type);

            AppPatchDialog.startPatch(this, patchConfig, patchSucceeded -> {
                if (!patchSucceeded) {
                    return;
                }
                setResult(RESULT_OK);
                MainActivity.callOnAppListChanged();
                finish();
            });
        } catch (NumberFormatException e) {
            contentBinding.tilExtraChangeVersionCode.setError(getString(R.string.patch_invalid_version_code));
            Toast.makeText(this, R.string.patch_invalid_version_code, Toast.LENGTH_SHORT).show();
        }
    }
}



