package fun.fpa.utils;

import androidx.annotation.NonNull;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.HashMap;
import java.util.Objects;

import fun.fpa.utils.async.XAsyncCallVoid;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * HttpUtils 工具类，负责通用辅助逻辑。
 */
public class HttpUtils {

    public static OkHttpClient client;
    /** 下载大文件用独立客户端：不受 30 秒短请求总超时限制。 */
    private static OkHttpClient downloadClient;

    static {
        try {
            client = new OkHttpClient.Builder()
                    .connectTimeout(Duration.ofSeconds(30))
                    .callTimeout(Duration.ofSeconds(30))
                    .readTimeout(Duration.ofSeconds(30)).build();
            downloadClient = new OkHttpClient.Builder()
                    .connectTimeout(Duration.ofSeconds(30))
                    .readTimeout(Duration.ofSeconds(60))
                    .callTimeout(Duration.ofMinutes(10)).build();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void ensureSuccess(Response response) throws IOException {
        if (!response.isSuccessful()) {
            throw new IOException("HTTP " + response.code() + (response.message().isEmpty() ? "" : " " + response.message()));
        }
    }

    private static ResponseBody requireBody(Response response) throws IOException {
        ResponseBody body = response.body();
        if (body == null) {
            throw new IOException("HTTP response body is empty");
        }
        return body;
    }

    /**
     * 获取String相关信息。
     */
    public static String getString(String url) throws IOException {
        Request request = new Request.Builder().url(url).build();
        try (Response response = client.newCall(request).execute()) {
            ensureSuccess(response);
            return requireBody(response).string();
        }
    }

    /**
     * 获取Bytes相关信息。
     */
    public static byte[] getBytes(String url) throws IOException {
        Request request = new Request.Builder().url(url).build();
        try (Response response = client.newCall(request).execute()) {
            ensureSuccess(response);
            return requireBody(response).bytes();
        }
    }

    /**
     * 处理post相关逻辑。
     */
    public static byte[] post(String url, byte[] buffer) throws IOException {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .post(okhttp3.RequestBody.create(null, buffer));
        try (Response response = client.newCall(builder.build()).execute()) {
            ensureSuccess(response);
            return requireBody(response).bytes();
        }
    }

    /**
     * 处理postJson相关逻辑。
     */
    public static String postJson(String url, HashMap<String, String> header, String json) throws IOException {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .post(okhttp3.RequestBody.create(okhttp3.MediaType.parse("application/json"), json));
        if (header != null) {
            for (String key : header.keySet()) {
                builder.addHeader(key, Objects.requireNonNull(header.get(key)));
            }
        }
        try (Response response = client.newCall(builder.build()).execute()) {
            ensureSuccess(response);
            return requireBody(response).string();
        }
    }

    /**
     * 处理downloadLock相关逻辑。
     */
    public static void downloadLock(String url, String localPath, HashMap<String, String> headers) {
        try {
            downloadSync(url, localPath, headers);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 处理downloadLock相关逻辑。
     */
    public static void downloadLock(String url, String localPath, HashMap<String, String> headers,
                                    XAsyncCallVoid<String> failedCallback, XAsyncCallVoid<String> successCallback) {
        try {
            downloadSync(url, localPath, headers);
            if (successCallback != null) {
                successCallback.call(url);
            }
        } catch (Throwable t) {
            if (failedCallback != null) {
                failedCallback.call(String.valueOf(t.getMessage() != null ? t.getMessage() : t));
            }
        }
    }

    /**
     * 同步下载到本地路径；失败抛 IOException，成功后才原子替换目标文件。
     */
    public static void download(String url, String localPath) throws IOException {
        downloadSync(url, localPath, null);
    }

    /**
     * 同步下载到本地路径（兼容旧三参数签名）。
     */
    public static void download(String url, String localPath, HashMap<String, String> header) throws IOException {
        downloadSync(url, localPath, header);
    }

    private static void downloadSync(String url, String localPath, HashMap<String, String> headers) throws IOException {
        File target = new File(localPath);
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("Failed to create download dir: " + parent);
        }
        File tmp = new File(parent, target.getName() + ".part." + System.nanoTime());
        Request.Builder builder = new Request.Builder().url(url);
        if (headers != null) {
            for (String key : headers.keySet()) {
                builder.addHeader(key, headers.get(key));
            }
        }
        boolean moved = false;
        try (Response response = downloadClient.newCall(builder.build()).execute()) {
            ensureSuccess(response);
            ResponseBody body = requireBody(response);
            long total = body.contentLength();
            long readTotal = 0;
            try (InputStream ins = body.byteStream();
                 FileOutputStream fos = new FileOutputStream(tmp)) {
                byte[] buffer = new byte[64 * 1024];
                int len;
                while ((len = ins.read(buffer)) != -1) {
                    if (len == 0) continue;
                    fos.write(buffer, 0, len);
                    readTotal += len;
                }
                fos.flush();
                fos.getFD().sync();
            }
            if (total >= 0 && readTotal != total) {
                throw new IOException("Incomplete download: " + readTotal + "/" + total);
            }
            if (!tmp.renameTo(target)) {
                if (target.exists() && target.delete() && tmp.renameTo(target)) {
                    moved = true;
                } else {
                    throw new IOException("Failed to move downloaded file into place: " + target);
                }
            } else {
                moved = true;
            }
        } finally {
            if (!moved) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }

    /**
     * 异步下载（保留旧回调接口）；状态码非 2xx、网络异常或写入失败都会回调 onFailed。
     */
    public static void download(String url, String localPath, HashMap<String, String> headers, TaskWatcher watcher) {
        File target = new File(localPath);
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        Request.Builder builder = new Request.Builder().url(url);
        if (headers != null) {
            for (String key : headers.keySet()) {
                builder.addHeader(key, headers.get(key));
            }
        }
        Request request = builder.build();
        downloadClient.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                safeFailed(watcher, url, String.valueOf(e));
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                File tmp = new File(parent, target.getName() + ".part." + System.nanoTime());
                boolean completed = false;
                try (response) {
                    if (!response.isSuccessful()) {
                        safeFailed(watcher, url, "HTTP " + response.code() + " " + response.message());
                        return;
                    }
                    ResponseBody body = response.body();
                    if (body == null) {
                        safeFailed(watcher, url, "HTTP response body is empty");
                        return;
                    }
                    watcher.onStart(url);
                    long total = body.contentLength();
                    watcher.onProgress(url, 0, total);
                    long read = 0;
                    try (InputStream ins = body.byteStream();
                         FileOutputStream fos = new FileOutputStream(tmp)) {
                        byte[] buffer = new byte[64 * 1024];
                        int len;
                        while ((len = ins.read(buffer)) != -1) {
                            if (len == 0) continue;
                            fos.write(buffer, 0, len);
                            read += len;
                            watcher.onProgress(url, read, total);
                            watcher.taskNotify();
                        }
                        fos.flush();
                        fos.getFD().sync();
                    }
                    if (total >= 0 && read != total) {
                        throw new IOException("Incomplete download: " + read + "/" + total);
                    }
                    if (!tmp.renameTo(target)) {
                        if (!(target.delete() && tmp.renameTo(target))) {
                            throw new IOException("Failed to move downloaded file into place");
                        }
                    }
                    completed = true;
                    watcher.onSuccess(url);
                } catch (Throwable t) {
                    if (!completed) {
                        safeFailed(watcher, url, String.valueOf(t));
                    }
                } finally {
                    if (!completed) {
                        //noinspection ResultOfMethodCallIgnored
                        tmp.delete();
                    }
                }
            }
        });
    }

    private static void safeFailed(TaskWatcher watcher, String url, String reason) {
        try {
            watcher.onFailed(url, reason);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 获取Length相关信息。
     */
    public static long getLength(String url) throws IOException {
        Request request = new Request.Builder().url(url).build();
        try (Response response = client.newCall(request).execute()) {
            ensureSuccess(response);
            return requireBody(response).contentLength();
        }
    }

    /**
     * 定义TaskWatcher相关能力约束。
     */
    public interface TaskWatcher {
        /**
         * 处理onStart相关回调。
         */
        void onStart(String url);

        /**
         * 处理onProgress相关回调。
         */
        void onProgress(String url, long current, long total);

        /**
         * 处理onFailed相关回调。
         */
        void onFailed(String url, String reason);

        /**
         * 处理onSuccess相关回调。
         */
        void onSuccess(String url);

        /**
         * 处理taskNotify相关逻辑。
         */
        void taskNotify() throws IOException;
    }

    /**
     * 负责DefTaskWatcher相关逻辑。
     */
    public static class DefTaskWatcher implements TaskWatcher {
        public volatile boolean interrupt;

        @Override
        public void onStart(String url) {
        }

        @Override
        public void onProgress(String url, long current, long total) {
        }

        @Override
        public void onFailed(String url, String reason) {
        }

        @Override
        public void onSuccess(String url) {
        }

        @Override
        public void taskNotify() throws IOException {
            if (interrupt) {
                throw new IOException("Task Interrupted");
            }
        }
    }
}
