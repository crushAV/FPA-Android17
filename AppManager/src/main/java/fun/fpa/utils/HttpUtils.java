package fun.fpa.utils;

import androidx.annotation.NonNull;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.HashMap;
import java.util.Objects;

import fun.fpa.utils.async.FunLock;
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

    static {
        try {
            client = new OkHttpClient.Builder()
                    .connectTimeout(Duration.ofSeconds(30))
                    .callTimeout(Duration.ofSeconds(30))
                    .readTimeout(Duration.ofSeconds(30)).build();

        } catch (Exception e) {

        }
    }


    /**
     * 获取String相关信息。
     */
    public static String getString(String url) throws IOException {

        Request request = new Request.Builder().url(url).build();
        try (Response response = client.newCall(request).execute()) {
            return response.body().string();
        }
    }
    /**
     * 获取Bytes相关信息。
     */
    public static byte[] getBytes(String url) throws IOException{
        Request request = new Request.Builder().url(url).build();
        try (Response response = client.newCall(request).execute()) {
            return response.body().bytes();
        }
    }
    /**
     * 处理post相关逻辑。
     */
    public static byte[] post(String url,  byte[] buffer) throws IOException{
        Request.Builder builder = new Request.Builder()
                .url(url)
                .post(okhttp3.RequestBody.create(null,buffer));
        try (Response response = client.newCall(builder.build()).execute()) {
            return response.body().bytes();
        }
    }
    /**
     * 处理postJson相关逻辑。
     */
    public static String postJson(String url, HashMap<String,String> header, String json) throws IOException{
        Request.Builder builder = new Request.Builder()
                .url(url)
                .post(okhttp3.RequestBody.create(okhttp3.MediaType.parse("application/json"),json));
        if (header != null){
            for (String key : header.keySet()){
                builder.addHeader(key, Objects.requireNonNull(header.get(key)));
            }
        }
        try (Response response = client.newCall(builder.build()).execute()) {
            return response.body().string();
        }
    }
    /**
     * 处理downloadLock相关逻辑。
     */
    public static void downloadLock(String url, String localPath, HashMap<String, String> headers){
        FunLock lock = new FunLock();
        download(url, localPath, headers, new TaskWatcher() {
            /**
             * 处理onStart相关回调。
             */
            @Override
            public void onStart(String url) {

            }

            /**
             * 处理onProgress相关回调。
             */
            @Override
            public void onProgress(String url, long current, long total) {

            }

            /**
             * 处理onFailed相关回调。
             */
            @Override
            public void onFailed(String url, String reason) {
                lock.unlock();
            }

            /**
             * 处理onSuccess相关回调。
             */
            @Override
            public void onSuccess(String url) {
                lock.unlock();
            }

            /**
             * 处理taskNotify相关逻辑。
             */
            @Override
            public void taskNotify() throws IOException {

            }
        });
        lock.tryLock(30 * 1000);
    }
    /**
     * 处理downloadLock相关逻辑。
     */
    public static void downloadLock(String url, String localPath, HashMap<String, String> headers, XAsyncCallVoid<String> failedCallback, XAsyncCallVoid<String> successCallback){
        FunLock lock = new FunLock();
        download(url, localPath, headers, new TaskWatcher() {
            /**
             * 处理onStart相关回调。
             */
            @Override
            public void onStart(String url) {

            }

            /**
             * 处理onProgress相关回调。
             */
            @Override
            public void onProgress(String url, long current, long total) {

            }

            /**
             * 处理onFailed相关回调。
             */
            @Override
            public void onFailed(String url, String reason) {
                lock.unlock();
                failedCallback.call(reason);
            }

            /**
             * 处理onSuccess相关回调。
             */
            @Override
            public void onSuccess(String url) {
                lock.unlock();
                successCallback.call(url);
            }

            /**
             * 处理taskNotify相关逻辑。
             */
            @Override
            public void taskNotify() throws IOException {

            }
        });
        lock.tryLock(30 * 1000);
    }
    /**
     * 处理download相关逻辑。
     */
    public static void download(String url, String localPath){
        download(url, localPath, null);
    }
    /**
     * 处理download相关逻辑。
     */
    public static void download(String url, String localPath, HashMap<String,String> header){
        FunLock lock = new FunLock();
        download(url, localPath, header, new DefTaskWatcher(){
            /**
             * 处理onSuccess相关回调。
             */
            @Override
            public void onSuccess(String url) {
                super.onSuccess(url);
                lock.unlock();
            }

            /**
             * 处理onFailed相关回调。
             */
            @Override
            public void onFailed(String url, String reason) {
                super.onFailed(url, reason);
                lock.unlock();
            }
        });
        lock.tryLock(30000);
    }
    /**
     * 处理download相关逻辑。
     */
    public static void download(String url, String localPath, HashMap<String,String> headers, TaskWatcher watcher){
        File parent = new File(localPath).getParentFile();
        if (!parent.exists()){
            parent.mkdirs();
        }
        var builder = new Request.Builder().url(url);
        if (headers != null){
            for (String key : headers.keySet()){
                builder.addHeader(key, headers.get(key));
            }
        }
        Request request = builder.build();
        client.newCall(request).enqueue(new Callback() {
            /**
             * 处理onFailure相关回调。
             */
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                watcher.onFailed(url, String.valueOf(e));
            }

            /**
             * 处理onResponse相关回调。
             */
            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                watcher.onStart(url);
                FileOutputStream fos = new FileOutputStream(localPath);
                ResponseBody body = response.body();
                long total = body.contentLength();
                watcher.onProgress(url,0,total);
                long read = 0;
                InputStream ins = body.byteStream();
                byte[] buffer = new byte[1024];
                int len;
                while ((len = ins.read(buffer)) != -1){
                    fos.write(buffer,0,len);
                    read += len;
                    watcher.onProgress(url,read,total);
                    watcher.taskNotify();
                }
                fos.close();
                ins.close();
                watcher.onSuccess(url);
            }
        });
    }
    /**
     * 获取Length相关信息。
     */
    public static long getLength(String url) throws IOException {
        Request request = new Request.Builder().url(url).build();
        try (Response response = client.newCall(request).execute()) {
            return Objects.requireNonNull(response.body()).contentLength();
        }
    }
    /**
     * 定义TaskWatcher相关能力约束。
     */
    public interface TaskWatcher{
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
    public static class DefTaskWatcher implements TaskWatcher{
        public boolean interrupt;
        /**
         * 处理onStart相关回调。
         */
        @Override
        public void onStart(String url) {

        }

        /**
         * 处理onProgress相关回调。
         */
        @Override
        public void onProgress(String url, long current, long total) {

        }

        /**
         * 处理onFailed相关回调。
         */
        @Override
        public void onFailed(String url, String reason) {

        }

        /**
         * 处理onSuccess相关回调。
         */
        @Override
        public void onSuccess(String url) {

        }

        /**
         * 处理taskNotify相关逻辑。
         */
        @Override
        public void taskNotify() throws IOException {
            if (interrupt){
                throw new IOException("Task Interrupted");
            }
        }
    }
}
