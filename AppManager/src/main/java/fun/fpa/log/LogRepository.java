package fun.fpa.log;

import android.content.Context;
import android.os.Environment;
import android.text.TextUtils;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import fun.fpa.R;
import fun.fpa.provider.IAppInfoProvider;

/**
 * 负责LogRepository相关逻辑。
 */
public final class LogRepository {
    public static final String FRAMEWORK_SOURCE_ID = "_framework";
    private static final String LOG_ROOT_DIR_NAME = ".logs";
    private static final Pattern ENTRY_PATTERN = Pattern.compile("^(\\[\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}])\\s?(.*)$");
    private static final Pattern LOG_FILE_PATTERN = Pattern.compile("^logs(?:_(\\d+))?\\.log$");
    private static final Pattern PACKAGE_NAME_PATTERN =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");
    private static final Pattern SOURCE_ID_PATTERN =
            Pattern.compile("^[A-Za-z0-9_][A-Za-z0-9._-]{0,127}$");

    /**
     * 初始化LogRepository实例。
     */
    private LogRepository() {
    }

    /**
     * 加载Sources相关内容。
     */
    public static List<LogModels.LogSourceItem> loadSources(Context context, String targetPackageName) {
        ArrayList<LogModels.LogSourceItem> result = new ArrayList<>();
        result.add(new LogModels.LogSourceItem(FRAMEWORK_SOURCE_ID, context.getString(R.string.log_viewer_framework_label), true));

        File rootDir = getLogRootDir(targetPackageName);
        if (rootDir == null || !rootDir.isDirectory()) {
            return result;
        }

        IAppInfoProvider provider = null;
        try {
            provider = IAppInfoProvider.checkAndGetProvider(context);
        } catch (Throwable ignored) {
        }
        File[] children = rootDir.listFiles();
        if (children == null) {
            return result;
        }

        ArrayList<LogModels.LogSourceItem> modules = new ArrayList<>();
        for (File child : children) {
            if (child == null || !child.isDirectory()) {
                continue;
            }
            String sourceId = child.getName();
            if (TextUtils.isEmpty(sourceId) || FRAMEWORK_SOURCE_ID.equals(sourceId)
                    || !SOURCE_ID_PATTERN.matcher(sourceId).matches()) {
                continue;
            }
            if (!containsLogFiles(child)) {
                continue;
            }
            String displayName = resolveDisplayName(provider, sourceId);
            modules.add(new LogModels.LogSourceItem(sourceId, displayName, false));
        }
        modules.sort(Comparator.comparing(item -> item.displayName.toLowerCase(Locale.ROOT)));
        result.addAll(modules);
        return result;
    }

    /**
     * 打开Reader相关内容。
     */
    public static PagedLogReader openReader(String targetPackageName, String sourceId) {
        File sourceDir = resolveSourceDir(targetPackageName, sourceId);
        return new PagedLogReader(sourceDir);
    }

    /**
     * 读取某个日志源的全部内容，用于复制或导出。
     * 按文件序号从旧到新拼接，保证时间顺序。
     */
    public static String readAllText(String targetPackageName, String sourceId) {
        File sourceDir = resolveSourceDir(targetPackageName, sourceId);
        if (sourceDir == null) {
            return "";
        }
        File[] files = sourceDir.listFiles();
        if (files == null || files.length == 0) {
            return "";
        }
        java.util.List<File> logFiles = new java.util.ArrayList<>();
        for (File file : files) {
            if (file != null && file.isFile() && isLogFileName(file.getName())) {
                logFiles.add(file);
            }
        }
        // logs.log -> logs_1.log -> logs_2.log …
        logFiles.sort((a, b) -> Integer.compare(indexOfLogFile(a.getName()), indexOfLogFile(b.getName())));
        StringBuilder out = new StringBuilder();
        for (File file : logFiles) {
            try (java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(file), "UTF-8"))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    out.append(line).append('\n');
                }
            } catch (Exception ignored) {
            }
        }
        return out.toString();
    }

    /**
     * 删除当前日志源下的全部日志文件。
     *
     * @return 是否全部删除成功。
     */
    public static boolean clearLogs(String targetPackageName, String sourceId) {
        File sourceDir = resolveSourceDir(targetPackageName, sourceId);
        if (sourceDir == null) {
            return false;
        }
        if (!sourceDir.exists()) {
            return true;
        }
        if (!sourceDir.isDirectory()) {
            return false;
        }
        File[] files = sourceDir.listFiles();
        if (files == null) {
            // 目录存在但无法枚举（权限/IO 错误）时不能误报清空成功
            return false;
        }
        boolean allDeleted = true;
        for (File file : files) {
            if (file != null && file.isFile() && isLogFileName(file.getName()) && !file.delete()) {
                allDeleted = false;
            }
        }
        return allDeleted;
    }

    private static int indexOfLogFile(String name) {
        Matcher matcher = LOG_FILE_PATTERN.matcher(name);
        if (!matcher.matches()) {
            return Integer.MAX_VALUE;
        }
        String digits = matcher.group(1);
        if (digits == null) {
            return 0;
        }
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException ignored) {
            return Integer.MAX_VALUE;
        }
    }

    /**
     * 获取LogRootDir相关信息。
     */
    private static File getLogRootDir(String targetPackageName) {
        if (TextUtils.isEmpty(targetPackageName)
                || !PACKAGE_NAME_PATTERN.matcher(targetPackageName).matches()) {
            return null;
        }
        File storageRoot = Environment.getExternalStorageDirectory();
        if (storageRoot == null) {
            return null;
        }
        return new File(storageRoot, "Android/media/" + targetPackageName + "/" + LOG_ROOT_DIR_NAME);
    }

    /**
     * 解析日志源目录并保证结果严格位于该目标包自己的日志根目录下。
     * targetPackageName 来自 Intent extras，sourceId 来自调用参数，两者都不能直接拼路径。
     */
    private static File resolveSourceDir(String targetPackageName, String sourceId) {
        if (TextUtils.isEmpty(sourceId) || !SOURCE_ID_PATTERN.matcher(sourceId).matches()) {
            return null;
        }
        File root = getLogRootDir(targetPackageName);
        if (root == null) {
            return null;
        }
        try {
            File canonicalRoot = root.getCanonicalFile();
            File candidate = new File(canonicalRoot, sourceId).getCanonicalFile();
            if (!canonicalRoot.equals(candidate.getParentFile())) {
                return null;
            }
            return candidate;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 处理resolveDisplayName相关逻辑。
     */
    private static String resolveDisplayName(IAppInfoProvider provider, String packageName) {
        if (provider == null) {
            return packageName;
        }
        try {
            IAppInfoProvider.AppInfo appInfo = provider.queryAppInfoByPackageName(packageName);
            if (appInfo != null && !TextUtils.isEmpty(appInfo.name)) {
                return appInfo.name;
            }
        } catch (Exception ignored) {
        }
        return packageName;
    }

    /**
     * 处理containsLogFiles相关逻辑。
     */
    private static boolean containsLogFiles(File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            return false;
        }
        for (File file : files) {
            if (file != null && file.isFile() && isLogFileName(file.getName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断LogFileName相关状态。
     */
    private static boolean isLogFileName(String fileName) {
        if (TextUtils.isEmpty(fileName)) {
            return false;
        }
        return LOG_FILE_PATTERN.matcher(fileName).matches();
    }

    /**
     * 负责PagedLogReader相关逻辑。
     */
    public static final class PagedLogReader {
        private static final int DEFAULT_PAGE_SIZE = 80;
        private final ArrayList<File> logFiles = new ArrayList<>();
        private int fileIndex = -1;
        private int entryIndex = -1;
        private List<LogModels.LogEntryItem> currentFileEntries = Collections.emptyList();

        /**
         * 初始化PagedLogReader实例。
         */
        PagedLogReader(File sourceDir) {
            if (sourceDir != null && sourceDir.isDirectory()) {
                File[] files = sourceDir.listFiles();
                if (files != null) {
                    for (File file : files) {
                        if (file != null && file.isFile() && isLogFileName(file.getName())) {
                            logFiles.add(file);
                        }
                    }
                }
                logFiles.sort(Comparator.comparingInt(file -> getLogFileOrder(file.getName())));
                fileIndex = logFiles.size() - 1;
            }
        }

        /**
         * 判断是否具备More相关条件。
         */
        public boolean hasMore() {
            return entryIndex >= 0 || fileIndex >= 0;
        }

        /**
         * 加载PreviousPage相关内容。
         */
        public List<LogModels.LogEntryItem> loadPreviousPage() {
            return loadPreviousPage(DEFAULT_PAGE_SIZE);
        }

        /**
         * 加载PreviousPage相关内容。
         */
        public List<LogModels.LogEntryItem> loadPreviousPage(int pageSize) {
            if (pageSize <= 0) {
                return Collections.emptyList();
            }
            ArrayList<LogModels.LogEntryItem> page = new ArrayList<>();
            while (page.size() < pageSize && moveToAvailableEntry()) {
                page.add(currentFileEntries.get(entryIndex));
                entryIndex--;
            }
            Collections.reverse(page);
            return page;
        }

        /**
         * 处理moveToAvailableEntry相关逻辑。
         */
        private boolean moveToAvailableEntry() {
            while (true) {
                if (entryIndex >= 0 && entryIndex < currentFileEntries.size()) {
                    return true;
                }
                if (fileIndex < 0) {
                    return false;
                }
                currentFileEntries = parseLogFile(logFiles.get(fileIndex));
                entryIndex = currentFileEntries.size() - 1;
                fileIndex--;
                if (!currentFileEntries.isEmpty()) {
                    return true;
                }
            }
        }

        /**
         * 处理parseLogFile相关逻辑。
         */
        private List<LogModels.LogEntryItem> parseLogFile(File file) {
            ArrayList<LogModels.LogEntryItem> entries = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                String currentTimestamp = null;
                StringBuilder currentContent = new StringBuilder();
                int entryCounter = 0;
                boolean firstLine = true;
                while ((line = reader.readLine()) != null) {
                    if (firstLine) {
                        firstLine = false;
                        if (line.startsWith("\uFEFF")) {
                            line = line.substring(1);
                        }
                    }
                    Matcher matcher = ENTRY_PATTERN.matcher(line);
                    if (matcher.find()) {
                        if (currentTimestamp != null) {
                            entries.add(buildEntry(file, entryCounter++, currentTimestamp, currentContent.toString()));
                        }
                        currentTimestamp = matcher.group(1);
                        currentContent.setLength(0);
                        String remainder = matcher.group(2);
                        if (!TextUtils.isEmpty(remainder)) {
                            currentContent.append(remainder);
                        }
                    } else {
                        if (currentTimestamp == null) {
                            continue;
                        }
                        if (currentContent.length() > 0) {
                            currentContent.append('\n');
                        }
                        currentContent.append(line);
                    }
                }
                if (currentTimestamp != null) {
                    entries.add(buildEntry(file, entryCounter, currentTimestamp, currentContent.toString()));
                }
            } catch (Exception ignored) {
            }
            return entries;
        }

        /**
         * 处理buildEntry相关逻辑。
         */
        private LogModels.LogEntryItem buildEntry(File file, int entryIndex, String timestamp, String content) {
            long stableId = (((long) file.getAbsolutePath().hashCode()) << 32) ^ entryIndex;
            return new LogModels.LogEntryItem(stableId, timestamp, content == null ? "" : content);
        }

        /**
         * 获取LogFileOrder相关信息。
         */
        private int getLogFileOrder(String name) {
            return indexOfLogFile(name);
        }
    }
}



