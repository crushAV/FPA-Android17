package fun.fpa.repo;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import fun.fpa.provider.IAppInfoProvider;
import fun.fpa.utils.HttpUtils;

/**
 * 模块仓库数据的内存缓存。
 *
 * 应用冷启动时就在后台把仓库列表拉好，打开仓库页直接命中缓存，
 * 不必再等一次网络往返；命中失败时回落到磁盘快照，仍然失败才去请求网络。
 */
public final class RepoCache {

    private static final String TAG = "FPA_RepoCache";
    private static final String URL = "https://repo.fpfast.top/repo/modules";
    private static final String PREFS = "repo_cache";
    private static final String KEY_PAYLOAD = "payload";
    private static final String KEY_TIME = "time";
    private static final long MAX_AGE_MS = 6 * 60 * 60 * 1000L;

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "fpa-repo-prefetch");
        t.setDaemon(true);
        return t;
    });

    private static volatile List<RepoData.ModuleInfo> sModules;
    private static volatile CountDownLatch sLatch;
    private static volatile boolean sStarted;

    private RepoCache() {
    }

    /**
     * 冷启动时调用：后台拉取仓库列表，不阻塞任何界面。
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
        Context appContext = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            try {
                List<RepoData.ModuleInfo> loaded = loadFromDisk(appContext);
                if (loaded != null && !loaded.isEmpty()) {
                    sModules = loaded;
                    sLatch.countDown();
                }
                List<RepoData.ModuleInfo> fresh = fetch(appContext);
                if (fresh != null && !fresh.isEmpty()) {
                    sModules = fresh;
                }
            } catch (Throwable t) {
                Log.w(TAG, "prefetch failed", t);
            } finally {
                sLatch.countDown();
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
     * 强制重新拉取，用于下拉刷新或缓存过期。
     */
    public static List<RepoData.ModuleInfo> refresh(Context context) {
        List<RepoData.ModuleInfo> fresh = fetch(context.getApplicationContext());
        if (fresh != null && !fresh.isEmpty()) {
            sModules = fresh;
        }
        return sModules != null ? sModules : new ArrayList<>();
    }

    private static List<RepoData.ModuleInfo> fetch(Context context) {
        String payload = null;
        for (String url : new String[]{URL}) {
            try {
                payload = HttpUtils.getString(url);
                if (payload != null && !payload.isEmpty()) {
                    break;
                }
            } catch (Throwable t) {
                Log.w(TAG, "fetch failed: " + url, t);
            }
        }
        if (payload == null || payload.isEmpty()) {
            return null;
        }
        try {
            List<RepoData.ModuleInfo> parsed = parse(context, payload);
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_PAYLOAD, payload)
                    .putLong(KEY_TIME, System.currentTimeMillis())
                    .apply();
            return parsed;
        } catch (Throwable t) {
            Log.w(TAG, "parse failed", t);
            return null;
        }
    }

    private static List<RepoData.ModuleInfo> loadFromDisk(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String payload = prefs.getString(KEY_PAYLOAD, null);
        if (payload == null || payload.isEmpty()) {
            return null;
        }
        try {
            return parse(context, payload);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 解析仓库接口返回；已安装应用清单用于计算每个模块的可用作用域。
     */
    private static List<RepoData.ModuleInfo> parse(Context context, String data) throws Exception {
        List<IAppInfoProvider.AppInfo> pkgs = null;
        try {
            pkgs = IAppInfoProvider.checkAndGetProvider(context).queryAllAppInfo();
        } catch (Throwable t) {
            Log.w(TAG, "query installed apps failed", t);
        }

        JSONObject json = new JSONObject(data);
        JSONArray array = json.getJSONArray("modules");
        List<RepoData.ModuleInfo> result = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.getJSONObject(i);
            RepoData.ModuleInfo info = new RepoData.ModuleInfo();
            info.pkg = obj.optString("pkg");
            info.author = obj.optString("author");
            info.readme_text = obj.optString("readme_text");
            info.readme_html = obj.optString("readme_html");
            info.summary = obj.optString("summary");
            info.desc = obj.optString("desc");
            info.version_time = obj.optLong("createTime", obj.optLong("create_time", 0));
            info.new_version_time = obj.optLong("new_update_time", 0);
            info.new_version_name = obj.optString("new_version");
            info.new_version_code = obj.optLong("new_version_code", 0);
            info.xplspmax = obj.optInt("xplspmax", 0);
            info.xplegacymax = obj.optInt("xplegacymax", 0);

            Set<String> onlineScopes = new HashSet<>();
            collectScopes(obj.optJSONArray("xp89scope"), onlineScopes);
            collectScopes(obj.optJSONArray("xp100scope"), onlineScopes);
            if (pkgs != null) {
                for (String scope : onlineScopes) {
                    for (IAppInfoProvider.AppInfo pkg : pkgs) {
                        if (scope.equals(pkg.packageName)) {
                            info.avail_apps.add(pkg.packageName);
                        }
                    }
                }
            }
            info.full_avail_apps.addAll(onlineScopes);
            result.add(info);
        }

        result.sort((o1, o2) -> -Long.compare(o1.new_version_time, o2.new_version_time));
        result.sort((o1, o2) -> Integer.compare(o2.avail_apps.size(), o1.avail_apps.size()));
        return result;
    }

    private static void collectScopes(JSONArray array, Set<String> out) {
        if (array == null) {
            return;
        }
        for (int i = 0; i < array.length(); i++) {
            String value = array.optString(i);
            if (value != null && !value.isEmpty()) {
                out.add(value);
            }
        }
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
