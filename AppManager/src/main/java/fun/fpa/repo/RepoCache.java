package fun.fpa.repo;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import fun.fpa.provider.IAppInfoProvider;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 模块仓库数据的内存与磁盘缓存。
 *
 * 冷启动时在后台预取；仓库响应解压后约 20MB、近 2000 个模块，旧实现用 org.json 整包解析并
 * 写入 SharedPreferences，容易出现超时、卡顿或空白。这里改为：
 * - 独立 OkHttp 超时，优先直连新域名，旧域名作为兜底；
 * - JsonReader 流式解析，安装列表转 HashSet 后线性匹配；
 * - gzip 文件缓存替代 SharedPreferences，避免 XML/主线程磁盘开销；
 * - 记录最近一次错误，供界面展示重试入口。
 */
public final class RepoCache {

    private static final String TAG = "FPA_RepoCache";
    private static final String[] URLS = {
            "https://repoact.dtproj.top/repo/modules",
            "https://repo.fpfast.top/repo/modules"
    };
    private static final String PREFS = "repo_cache";
    private static final String KEY_PAYLOAD = "payload";
    private static final String CACHE_FILE = "repo_modules_v2.json.gz";
    private static final long REFRESH_DEBOUNCE_MS = 15_000L;
    /** 仓库索引解压后当前约 20MB；上限留足增长空间，防止异常响应把内存撑爆。 */
    private static final long MAX_INDEX_BYTES = 64L * 1024 * 1024;

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(Duration.ofSeconds(20))
            .readTimeout(Duration.ofSeconds(60))
            .callTimeout(Duration.ofSeconds(90))
            .retryOnConnectionFailure(true)
            .build();

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "fpa-repo-prefetch");
        t.setDaemon(true);
        return t;
    });

    private static final Object FETCH_LOCK = new Object();

    private static volatile List<RepoData.ModuleInfo> sModules;
    private static volatile CountDownLatch sLatch;
    private static volatile boolean sStarted;
    private static volatile long sLastFetchAt;
    private static volatile String sLastError;

    private RepoCache() {
    }

    /**
     * 冷启动时调用：后台先读磁盘缓存，再拉取最新仓库列表，不阻塞任何界面。
     */
    public static void prefetch(Context context) {
        if (sStarted) {
            return;
        }
        synchronized (RepoCache.class) {
            if (sStarted) {
                return;
            }
            sStarted = true;
            sLatch = new CountDownLatch(1);
        }
        final CountDownLatch latch = sLatch;
        Context appContext = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            try {
                // 清理 5.7 及之前写入 SharedPreferences 的超大 payload，避免残留占用磁盘/内存
                try {
                    SharedPreferences prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                    if (prefs.contains(KEY_PAYLOAD)) {
                        prefs.edit().remove(KEY_PAYLOAD).apply();
                    }
                } catch (Throwable ignored) {
                }
                List<RepoData.ModuleInfo> loaded = loadFromDisk(appContext);
                if (loaded != null && !loaded.isEmpty()) {
                    sModules = loaded;
                    latch.countDown();
                }
                synchronized (FETCH_LOCK) {
                    fetchLocked(appContext);
                }
            } catch (Throwable t) {
                Log.w(TAG, "prefetch failed", t);
                if (sLastError == null) {
                    sLastError = String.valueOf(t);
                }
            } finally {
                latch.countDown();
            }
        });
    }

    /**
     * 取仓库列表；缓存未就绪时等待预取完成，最多等 timeoutMs。
     * 仍未取到则返回空列表，由调用方决定是否重试。
     */
    public static List<RepoData.ModuleInfo> await(long timeoutMs) {
        List<RepoData.ModuleInfo> cached = sModules;
        if (cached != null) {
            return cached;
        }
        CountDownLatch latch = sLatch;
        if (latch != null) {
            try {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        cached = sModules;
        return cached != null ? cached : new ArrayList<>();
    }

    /**
     * 强制重新拉取（带短时间防抖），用于下拉刷新或失败重试。
     */
    public static List<RepoData.ModuleInfo> refresh(Context context) {
        Context appContext = context.getApplicationContext();
        CountDownLatch latch = sLatch;
        if (sModules == null && latch != null) {
            try {
                latch.await(70, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        synchronized (FETCH_LOCK) {
            fetchLocked(appContext);
            List<RepoData.ModuleInfo> current = sModules;
            return current != null ? current : new ArrayList<>();
        }
    }

    /**
     * 最近一次拉取失败的原因；成功拉取后会清空。
     */
    public static String getLastError() {
        return sLastError;
    }

    /** 清除全部内存缓存状态（清理应用数据后调用），避免界面继续展示已删除的列表。 */
    public static void reset() {
        synchronized (RepoCache.class) {
            synchronized (FETCH_LOCK) {
                sModules = null;
                sLatch = null;
                sStarted = false;
                sLastFetchAt = 0;
                sLastError = null;
            }
        }
    }

    /** 调用方必须持有 FETCH_LOCK。 */
    private static boolean fetchLocked(Context context) {
        long now = System.currentTimeMillis();
        List<RepoData.ModuleInfo> current = sModules;
        if (current != null && sLastError == null && sLastFetchAt > 0
                && now - sLastFetchAt < REFRESH_DEBOUNCE_MS) {
            return true;
        }
        List<RepoData.ModuleInfo> fresh = fetch(context);
        if (fresh != null && !fresh.isEmpty()) {
            sModules = fresh;
            sLastFetchAt = System.currentTimeMillis();
            sLastError = null;
            return true;
        }
        return false;
    }

    private static List<RepoData.ModuleInfo> fetch(Context context) {
        String lastError = null;
        for (String url : URLS) {
            try {
                Request request = new Request.Builder()
                        .url(url)
                        .header("Accept", "application/json")
                        .build();
                String payload = null;
                try (Response response = HTTP.newCall(request).execute()) {
                    if (!response.isSuccessful()) {
                        lastError = "HTTP " + response.code();
                        continue;
                    }
                    ResponseBody body = response.body();
                    if (body == null) {
                        lastError = "empty response body";
                        continue;
                    }
                    if (body.contentLength() > MAX_INDEX_BYTES) {
                        lastError = "response too large";
                        continue;
                    }
                    try (InputStream input = body.byteStream()) {
                        payload = readLimitedUtf8(input, MAX_INDEX_BYTES);
                    }
                }
                if (payload == null || payload.isEmpty()) {
                    lastError = "empty response";
                    continue;
                }
                List<RepoData.ModuleInfo> parsed = parse(context, new StringReader(payload));
                if (parsed == null || parsed.isEmpty()) {
                    lastError = "empty module list";
                    continue;
                }
                try {
                    writeDiskCache(context, payload);
                } catch (Throwable t) {
                    Log.w(TAG, "write repo cache failed", t);
                }
                sLastError = null;
                return parsed;
            } catch (Throwable t) {
                lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
                Log.w(TAG, "fetch failed: " + url, t);
            }
        }
        sLastError = lastError != null ? lastError : "unknown error";
        return null;
    }

    private static String readLimitedUtf8(InputStream input, long maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        long total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IOException("repo index exceeds limit: " + maxBytes + " bytes");
            }
            out.write(buffer, 0, read);
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }

    private static final class LimitedInputStream extends FilterInputStream {
        private final long limit;
        private long count;

        LimitedInputStream(InputStream in, long limit) {
            super(in);
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value != -1) {
                addCount(1);
            }
            return value;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int read = super.read(b, off, len);
            if (read > 0) {
                addCount(read);
            }
            return read;
        }

        private void addCount(int delta) throws IOException {
            count += delta;
            if (count > limit) {
                throw new IOException("repo cache exceeds limit: " + limit + " bytes");
            }
        }
    }

    private static File cacheFile(Context context) {
        return new File(context.getFilesDir(), CACHE_FILE);
    }

    private static void writeDiskCache(Context context, String payload) throws IOException {
        File file = cacheFile(context);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmp = new File(parent, CACHE_FILE + ".tmp." + System.nanoTime());
        try (FileOutputStream fos = new FileOutputStream(tmp);
             BufferedOutputStream bos = new BufferedOutputStream(fos);
             GZIPOutputStream gz = new GZIPOutputStream(bos)) {
            gz.write(payload.getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(file)) {
            if (!(file.exists() && file.delete() && tmp.renameTo(file))) {
                Log.w(TAG, "rename repo cache failed");
                tmp.delete();
            }
        }
    }

    private static List<RepoData.ModuleInfo> loadFromDisk(Context context) {
        File file = cacheFile(context);
        if (!file.isFile() || file.length() <= 0) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(file);
             BufferedInputStream bis = new BufferedInputStream(fis);
             GZIPInputStream gz = new GZIPInputStream(bis);
             InputStream limited = new LimitedInputStream(gz, MAX_INDEX_BYTES);
             InputStreamReader reader = new InputStreamReader(limited, StandardCharsets.UTF_8)) {
            return parse(context, reader);
        } catch (Throwable t) {
            Log.w(TAG, "load repo cache failed", t);
            return null;
        }
    }

    /**
     * 流式解析仓库接口返回；已安装应用集合用于计算每个模块的可用作用域。
     */
    private static List<RepoData.ModuleInfo> parse(Context context, Reader reader) throws Exception {
        Set<String> installed = new HashSet<>();
        try {
            List<IAppInfoProvider.AppInfo> pkgs =
                    IAppInfoProvider.checkAndGetProvider(context).queryAllAppInfo();
            if (pkgs != null) {
                for (IAppInfoProvider.AppInfo pkg : pkgs) {
                    if (pkg != null && pkg.packageName != null && !pkg.packageName.isEmpty()) {
                        installed.add(pkg.packageName);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "query installed apps failed", t);
        }

        List<RepoData.ModuleInfo> result = new ArrayList<>(2048);
        JsonReader jr = new JsonReader(reader);
        jr.setLenient(true);
        jr.beginObject();
        while (jr.hasNext()) {
            String name = jr.nextName();
            if ("modules".equals(name)) {
                jr.beginArray();
                while (jr.hasNext()) {
                    result.add(readModule(jr, installed));
                }
                jr.endArray();
            } else {
                jr.skipValue();
            }
        }
        jr.endObject();

        result = sanitizeModules(result);
        result.sort((o1, o2) -> {
            int byAvail = Integer.compare(o2.avail_apps.size(), o1.avail_apps.size());
            if (byAvail != 0) {
                return byAvail;
            }
            return Long.compare(o2.new_version_time, o1.new_version_time);
        });
        return result;
    }

    /**
     * 过滤缺少包名的坏条目并按包名去重，避免列表出现重复 key 或点开详情时崩溃。
     */
    static List<RepoData.ModuleInfo> sanitizeModules(List<RepoData.ModuleInfo> source) {
        List<RepoData.ModuleInfo> result = new ArrayList<>();
        if (source == null) {
            return result;
        }
        Set<String> seenPkgs = new HashSet<>();
        for (RepoData.ModuleInfo info : source) {
            if (info == null || info.pkg == null) {
                continue;
            }
            String pkg = info.pkg.trim();
            if (pkg.isEmpty() || !seenPkgs.add(pkg)) {
                continue;
            }
            info.pkg = pkg;
            result.add(info);
        }
        return result;
    }

    private static RepoData.ModuleInfo readModule(JsonReader jr, Set<String> installed) throws IOException {
        RepoData.ModuleInfo info = new RepoData.ModuleInfo();
        info.pkg = "";
        info.author = "";
        info.readme_text = "";
        info.readme_html = "";
        info.summary = "";
        info.desc = "";
        info.new_version_name = "";
        jr.beginObject();
        while (jr.hasNext()) {
            String name = jr.nextName();
            switch (name) {
                case "pkg":
                    info.pkg = nextString(jr);
                    break;
                case "author":
                    info.author = nextString(jr);
                    break;
                case "readme_text":
                    info.readme_text = nextString(jr);
                    break;
                case "readme_html":
                    info.readme_html = nextString(jr);
                    break;
                case "summary":
                    info.summary = nextString(jr);
                    break;
                case "desc":
                    info.desc = nextString(jr);
                    break;
                case "createTime":
                case "create_time": {
                    long v = nextLong(jr);
                    if (info.version_time == 0 || "createTime".equals(name)) {
                        info.version_time = v;
                    }
                    break;
                }
                case "new_update_time":
                    info.new_version_time = nextLong(jr);
                    break;
                case "new_version":
                    info.new_version_name = nextString(jr);
                    break;
                case "new_version_code":
                    info.new_version_code = nextLong(jr);
                    break;
                case "xplspmax":
                    info.xplspmax = (int) nextLong(jr);
                    break;
                case "xplegacymax":
                    info.xplegacymax = (int) nextLong(jr);
                    break;
                case "xp89scope":
                case "xp100scope":
                    readScopes(jr, info.full_avail_apps);
                    break;
                default:
                    jr.skipValue();
                    break;
            }
        }
        jr.endObject();
        if (!installed.isEmpty()) {
            for (String scope : info.full_avail_apps) {
                if (installed.contains(scope)) {
                    info.avail_apps.add(scope);
                }
            }
        }
        return info;
    }

    private static String nextString(JsonReader jr) throws IOException {
        JsonToken token = jr.peek();
        if (token == JsonToken.NULL) {
            jr.skipValue();
            return "";
        }
        return jr.nextString();
    }

    private static long nextLong(JsonReader jr) throws IOException {
        JsonToken token = jr.peek();
        if (token == JsonToken.NUMBER) {
            return jr.nextLong();
        }
        if (token == JsonToken.STRING) {
            String value = jr.nextString();
            try {
                return Long.parseLong(value.trim());
            } catch (Throwable ignored) {
                return 0L;
            }
        }
        jr.skipValue();
        return 0L;
    }

    private static void readScopes(JsonReader jr, List<String> out) throws IOException {
        JsonToken token = jr.peek();
        if (token == JsonToken.NULL) {
            jr.skipValue();
            return;
        }
        if (token != JsonToken.BEGIN_ARRAY) {
            jr.skipValue();
            return;
        }
        jr.beginArray();
        while (jr.hasNext()) {
            String value = nextString(jr);
            if (!value.isEmpty() && !out.contains(value)) {
                out.add(value);
            }
        }
        jr.endArray();
    }

    /**
     * 仓库页打开后写入详情缓存，供 RepoItemAct 复用。
     */
    static void publish(HashMap<String, RepoData.ModuleInfo> target, List<RepoData.ModuleInfo> source) {
        if (target == null || source == null) {
            return;
        }
        target.clear();
        for (RepoData.ModuleInfo info : source) {
            target.put(info.pkg, info);
        }
    }
}
