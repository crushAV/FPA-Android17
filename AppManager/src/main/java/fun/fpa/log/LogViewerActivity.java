package fun.fpa.log;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.List;

import fun.fpa.R;
import fun.fpa.databinding.ActivityLogViewerBinding;

/**
 * LogViewerActivity 页面，负责界面展示与交互逻辑。
 */
public class LogViewerActivity extends AppCompatActivity {
    private static final String EXTRA_TARGET_PACKAGE = "target_package";
    private static final String EXTRA_TARGET_LABEL = "target_label";
    private static final int PAGE_SIZE = 80;

    private ActivityLogViewerBinding binding;
    private MaterialToolbar toolbar;
    private TextView tvCurrentSource;
    private TextView tvEmpty;
    private LinearProgressIndicator progressIndicator;
    private RecyclerView recyclerView;

    private LinearLayoutManager layoutManager;
    private LogViewerAdapter adapter;

    private String targetPackageName;
    private String targetLabel;
    private List<LogModels.LogSourceItem> sources = new ArrayList<>();
    private LogModels.LogSourceItem currentSource;
    private LogRepository.PagedLogReader currentReader;
    private boolean loading;
    private boolean reachedStart;
    private int loadGeneration;

    /**
     * 创建Intent相关内容。
     */
    public static Intent createIntent(Context context, String targetPackageName, String targetLabel) {
        Intent intent = new Intent(context, LogViewerActivity.class);
        intent.putExtra(EXTRA_TARGET_PACKAGE, targetPackageName);
        intent.putExtra(EXTRA_TARGET_LABEL, targetLabel);
        return intent;
    }

    /**
     * 处理onCreate相关回调。
     */
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityLogViewerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        targetPackageName = getIntent().getStringExtra(EXTRA_TARGET_PACKAGE);
        targetLabel = getIntent().getStringExtra(EXTRA_TARGET_LABEL);
        if (TextUtils.isEmpty(targetPackageName)) {
            finish();
            return;
        }
        if (TextUtils.isEmpty(targetLabel)) {
            targetLabel = targetPackageName;
        }

        bindViews();
        bindRecyclerView();
        loadSources();
    }

    /**
     * 绑定Views相关对象或状态。
     */
    private void bindViews() {
        toolbar = binding.toolbar;
        tvCurrentSource = binding.tvCurrentSource;
        tvEmpty = binding.tvEmpty;
        progressIndicator = binding.progressIndicator;
        recyclerView = binding.logList;

        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.inflateMenu(R.menu.log_viewer_menu);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_copy_all) {
                copyAllLogs();
                return true;
            }
            if (item.getItemId() == R.id.action_share_all) {
                shareAllLogs();
                return true;
            }
            if (item.getItemId() == R.id.action_clear_logs) {
                confirmClearLogs();
                return true;
            }
            return false;
        });
        tvCurrentSource.setOnClickListener(v -> showSourceSelector());
    }

    /**
     * 绑定RecyclerView相关对象或状态。
     */
    private void bindRecyclerView() {
        adapter = new LogViewerAdapter();
        layoutManager = new LinearLayoutManager(this);
        recyclerView.setLayoutManager(layoutManager);
        recyclerView.setAdapter(adapter);
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            /**
             * 处理onScrolled相关回调。
             */
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy >= 0 || loading || currentReader == null) {
                    return;
                }
                int firstVisible = layoutManager.findFirstVisibleItemPosition();
                if (firstVisible <= 3) {
                    loadOlderEntries();
                }
            }
        });
    }

    /**
     * 当前日志源的 id；未选中时为框架日志。
     */
    private String currentSourceId() {
        return currentSource == null ? LogRepository.FRAMEWORK_SOURCE_ID : currentSource.id;
    }

    /**
     * 复制当前日志源的全部内容到剪贴板。
     */
    private void copyAllLogs() {
        new Thread(() -> {
            String text = LogRepository.readAllText(targetPackageName, currentSourceId());
            runOnUiThread(() -> {
                if (isFinishing()) {
                    return;
                }
                if (text.isEmpty()) {
                    toast(R.string.log_viewer_empty_logs);
                    return;
                }
                android.content.ClipboardManager clipboard =
                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (clipboard == null) {
                    toast(R.string.log_viewer_copy_failed);
                    return;
                }
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FPA log", text));
                toast(R.string.log_viewer_copied_format);
            });
        }).start();
    }

    /**
     * 把当前日志源的全部内容作为文本分享出去（可保存到文件或发给他人）。
     */
    private void shareAllLogs() {
        new Thread(() -> {
            String text = LogRepository.readAllText(targetPackageName, currentSourceId());
            runOnUiThread(() -> {
                if (isFinishing()) {
                    return;
                }
                if (text.isEmpty()) {
                    toast(R.string.log_viewer_empty_logs);
                    return;
                }
                try {
                    java.io.File out = new java.io.File(getCacheDir(),
                            "fpa-log-" + System.currentTimeMillis() + ".txt");
                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                        fos.write(text.getBytes("UTF-8"));
                    }
                    android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(
                            this, getPackageName() + ".FileProvider", out);
                    android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_SEND);
                    intent.setType("text/plain");
                    intent.putExtra(android.content.Intent.EXTRA_STREAM, uri);
                    intent.putExtra(android.content.Intent.EXTRA_SUBJECT,
                            targetLabel + " FPA log");
                    intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(android.content.Intent.createChooser(intent,
                            getString(R.string.log_viewer_share_all)));
                } catch (Throwable t) {
                    toast(R.string.log_viewer_copy_failed);
                }
            });
        }).start();
    }

    /**
     * 清空当前日志源：先确认，再删除；无全部文件访问权限时引导去设置。
     */
    private void confirmClearLogs() {
        if (!android.os.Environment.isExternalStorageManager()) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.dialog_hint_title)
                    .setMessage(R.string.main_all_files_access_message)
                    .setPositiveButton(R.string.main_open_settings,
                            (dialog, which) -> openAllFilesAccessSettings())
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }

        String sourceName = currentSource != null
                ? currentSource.displayName
                : getString(R.string.log_viewer_framework_label);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.log_viewer_clear_confirm_title)
                .setMessage(getString(R.string.log_viewer_clear_confirm_message, sourceName))
                .setPositiveButton(R.string.log_viewer_clear, (dialog, which) -> clearLogs())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * 在后台线程删除日志文件，成功后重新载入当前日志源。
     */
    private void clearLogs() {
        final String sourceId = currentSourceId();
        setLoading(true);
        new Thread(() -> {
            boolean cleared = LogRepository.clearLogs(targetPackageName, sourceId);
            runOnUiThread(() -> {
                if (isFinishing()) {
                    return;
                }
                if (!cleared) {
                    setLoading(false);
                    toast(R.string.log_viewer_clear_failed);
                    return;
                }
                toast(R.string.log_viewer_cleared);
                switchSource(currentSource, true);
            });
        }, "log-viewer-clear").start();
    }

    /**
     * 打开应用对应的「所有文件访问权限」设置页，必要时回退到通用页。
     */
    private void openAllFilesAccessSettings() {
        android.content.Intent intent =
                new android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
        intent.setData(android.net.Uri.parse("package:" + getPackageName()));
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
        } catch (Exception e) {
            android.content.Intent fallbackIntent =
                    new android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
            fallbackIntent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(fallbackIntent);
        }
    }

    private void toast(int resId) {
        android.widget.Toast.makeText(this, resId, android.widget.Toast.LENGTH_SHORT).show();
    }

    /**
     * 加载Sources相关内容。
     */
    private void loadSources() {
        setLoading(true);
        int generation = ++loadGeneration;
        new Thread(() -> {
            List<LogModels.LogSourceItem> loadedSources = LogRepository.loadSources(this, targetPackageName);
            runOnUiThread(() -> {
                if (isFinishing() || generation != loadGeneration) {
                    return;
                }
                sources = loadedSources;
                LogModels.LogSourceItem defaultSource = findSource(LogRepository.FRAMEWORK_SOURCE_ID);
                if (defaultSource == null && !sources.isEmpty()) {
                    defaultSource = sources.get(0);
                }
                switchSource(defaultSource, true);
            });
        }, "log-viewer-sources").start();
    }

    /**
     * 显示SourceSelector相关内容。
     */
    private void showSourceSelector() {
        if (sources.isEmpty()) {
            return;
        }
        CharSequence[] labels = new CharSequence[sources.size()];
        int checkedIndex = -1;
        for (int i = 0; i < sources.size(); i++) {
            labels[i] = sources.get(i).displayName;
            if (currentSource != null && TextUtils.equals(currentSource.id, sources.get(i).id)) {
                checkedIndex = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.log_viewer_select_source_title)
                .setSingleChoiceItems(labels, checkedIndex, (dialog, which) -> {
                    dialog.dismiss();
                    switchSource(sources.get(which), true);
                })
                .show();
    }

    /**
     * 处理switchSource相关逻辑。
     */
    private void switchSource(@Nullable LogModels.LogSourceItem source, boolean scrollToBottom) {
        currentSource = source;
        currentReader = source == null ? null : LogRepository.openReader(targetPackageName, source.id);
        reachedStart = false;
        adapter.replaceAll(new ArrayList<>());
        tvCurrentSource.setText(getString(R.string.log_viewer_current_source_format,
                source != null ? source.displayName : getString(R.string.log_viewer_framework_label)));
        setLoading(true);
        int generation = ++loadGeneration;
        new Thread(() -> {
            List<LogModels.LogEntryItem> page = currentReader != null ? currentReader.loadPreviousPage(PAGE_SIZE) : new ArrayList<>();
            runOnUiThread(() -> {
                if (isFinishing() || generation != loadGeneration) {
                    return;
                }
                adapter.replaceAll(page);
                reachedStart = currentReader == null || !currentReader.hasMore();
                updateEmptyState(page.isEmpty());
                setLoading(false);
                if (scrollToBottom && !page.isEmpty()) {
                    recyclerView.scrollToPosition(page.size() - 1);
                }
            });
        }, "log-viewer-initial").start();
    }

    /**
     * 加载OlderEntries相关内容。
     */
    private void loadOlderEntries() {
        if (currentReader == null || loading || reachedStart || !currentReader.hasMore()) {
            return;
        }
        loading = true;
        progressIndicator.setVisibility(View.VISIBLE);
        final int firstVisible = layoutManager.findFirstVisibleItemPosition();
        final View firstView = recyclerView.getChildAt(0);
        final int topOffset = firstView != null ? firstView.getTop() : 0;
        int generation = loadGeneration;
        new Thread(() -> {
            List<LogModels.LogEntryItem> page = currentReader.loadPreviousPage(PAGE_SIZE);
            runOnUiThread(() -> {
                if (isFinishing() || generation != loadGeneration) {
                    return;
                }
                if (!page.isEmpty()) {
                    adapter.prepend(page);
                    layoutManager.scrollToPositionWithOffset(firstVisible + page.size(), topOffset);
                } else {
                    reachedStart = true;
                }
                reachedStart = reachedStart || !currentReader.hasMore();
                loading = false;
                progressIndicator.setVisibility(View.GONE);
            });
        }, "log-viewer-more").start();
    }

    /**
     * 更新EmptyState相关状态。
     */
    private void updateEmptyState(boolean empty) {
        tvEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        recyclerView.setVisibility(empty ? View.INVISIBLE : View.VISIBLE);
    }

    /**
     * 设置Loading相关状态。
     */
    private void setLoading(boolean show) {
        loading = show;
        progressIndicator.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            updateEmptyState(false);
        }
    }

    /**
     * 查找Source相关内容。
     */
    private LogModels.LogSourceItem findSource(String sourceId) {
        for (LogModels.LogSourceItem source : sources) {
            if (TextUtils.equals(source.id, sourceId)) {
                return source;
            }
        }
        return null;
    }
}




