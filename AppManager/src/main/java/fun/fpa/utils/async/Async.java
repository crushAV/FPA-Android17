/*
 *                               _ooOoo_
 *                              o8888888o
 *                              88" . "88
 *                              (| -_- |)
 *                              O\  =  /O
 *                           ____/`- -'\____
 *                         .'  \\|     |//  `.
 *                        /  \\|||  :  |||//  \
 *                       /  _||||| -:- |||||-  \
 *                       |   | \\\  -  /// |   |
 *                       | \_|  ''\- -/''  |   |
 *                       \  .-\__  `-`  ___/-. /
 *                     ___`. .'  / -.- \  `. . __
 *                  ."" '<  `.___\_<|>_/___.'  >'"".
 *                 | | :  `- \`.;`\ _ /`;.`/ - ` : | |
 *                 \  \ `-.   \_ __\ /__ _/   .-` /  /
 *            ======`-.____`-.___\_____/___.-`____.-'======
 *                               `=- -='
 *            ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
 *                       佛祖保佑        永无BUG
 *              佛曰:
 *                     写字楼里写字间，写字间里程序员；
 *                     程序人员写程序，又拿程序换酒钱。
 *                     酒醒只在网上坐，酒醉还来网下眠；
 *                     酒醉酒醒日复日，网上网下年复年。
 *                     但愿老死电脑间，不愿鞠躬老板前；
 *                     奔驰宝马贵者趣，公交自行程序员。
 *                     别人笑我忒疯癫，我笑自己命太贱；
 *                     不见满街漂亮妹，哪个归得程序员？
 */

package fun.fpa.utils.async;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import fpa.ui.pages.FpaLoading;
import fun.fpa.FPAApp;
import fun.fpa.R;


/**
 * 负责Async相关逻辑。
 */
public class Async {
    /**
     * 定义NoExceptionRunnable相关能力约束。
     */
    public interface NoExceptionRunnable{
        /**
         * 处理run相关逻辑。
         */
        void run() throws Throwable;
    }
    /**
     * 定义LoadingRunnable相关能力约束。
     */
    public interface LoadingRunnable{
        /**
         * 处理run相关逻辑。
         */
        void run(LoadingOperator operator) throws Throwable;
    }
    /**
     * 定义LoadingOperator相关能力约束。
     */
    public interface LoadingOperator{
        /**
         * 设置Text相关状态。
         */
        void setText(String text);
    }
    /**
     * 定义OnFailedRunnable相关能力约束。
     */
    public interface OnFailedRunnable{
        /**
         * 处理run相关逻辑。
         */
        void run(Throwable t);
    }
    /**
     * 处理safeInvoke相关逻辑。
     */
    public static void safeInvoke(NoExceptionRunnable run){
        try {
            run.run();
        }catch (Throwable t){
            Log.e("AsyncErr", "safeInvoke failed", t);
        }
    }
    /**
     * 处理runOnUi相关逻辑。
     */
    public static void runOnUi(NoExceptionRunnable run, OnFailedRunnable onFailed){
        getMainHandler().post(()->{
            try {
                run.run();
            }catch (Throwable t){
                Log.e("AsyncErr", "runOnUi failed", t);
                try {
                    onFailed.run(t);
                }catch (Throwable t2){
                    Log.e("AsyncErr", "onFailed callback failed", t2);
                }
            }
        });
    }
    /**
     * 处理runOnUi相关逻辑。
     */
    public static void runOnUi(NoExceptionRunnable run, long time){
        getMainHandler().postDelayed(()->{
            try {
                run.run();
            }catch (Throwable t){
                Log.e("AsyncErr", "delayed runOnUi failed", t);
            }
        },time);
    }
    /**
     * 处理runOnUi相关逻辑。
     */
    public static void runOnUi(NoExceptionRunnable run){
        getMainHandler().post(()->{
            try {
                run.run();
            }catch (Throwable t){
                Log.e("AsyncErr", "runOnUi failed", t);
            }
        });
    }
    /**
     * 处理runLoading相关逻辑。
     */
    public static void runLoading(Context mContext, LoadingRunnable run){
        // 统一走 Compose 层的全局加载遮罩，不再使用系统 ProgressDialog
        FpaLoading.show(mContext.getString(R.string.dialog_loading));
        RUN_POOL.execute(() -> {
            try {
                run.run(text -> FpaLoading.setText(text));
            } catch (Throwable t) {
                FPAApp.toast(mContext.getString(R.string.async_error_format, t));
                Log.e("AsyncErr", Log.getStackTraceString(t));
            } finally {
                FpaLoading.hide();
            }
        });
    }
    /**
     * 处理runCommon相关逻辑。
     */
    public static void runCommon(String tag, NoExceptionRunnable run){
        RUN_POOL.execute(() -> {
            try {
                run.run();
            } catch (Throwable t) {
                Log.e("AsyncErr", "runCommon(" + tag + ") failed", t);
            }
        });
    }
    /**
     * 处理runCommon相关逻辑。
     */
    public static void runCommon(String tag, NoExceptionRunnable run,OnFailedRunnable onFailed){
        RUN_POOL.execute(() -> {
            try {
                run.run();
            } catch (Throwable t) {
                Log.e("AsyncErr", "runCommon(" + tag + ") failed", t);
                try {
                    onFailed.run(t);
                } catch (Throwable t2) {
                    Log.e("AsyncErr", "runCommon onFailed failed", t2);
                }
            }
        });
    }
    private static volatile Handler mainHandler;
    /**
     * 处理sendToMainHandler相关逻辑。
     */
    private static void sendToMainHandler(Runnable run){
        getMainHandler().post(run);
    }
    /**
     * 获取MainHandler相关信息。
     */
    private static synchronized Handler getMainHandler(){
        if (mainHandler == null){
            mainHandler = new Handler(Looper.getMainLooper());
        }
        return mainHandler;
    }
    /** 共享后台线程池：避免每次任务新建裸线程，所有线程设为守护线程避免阻塞进程退出。 */
    private static final ExecutorService RUN_POOL = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "fpa-async");
        t.setDaemon(true);
        return t;
    });

    /**
     * 兼容旧调用：统一提交到共享后台线程池。
     */
    public static void runAsyncThread8(Runnable runnable){
        RUN_POOL.execute(runnable);
    }

    /**
     * 兼容旧调用：统一提交到共享后台线程池。
     */
    public static void runAsyncThread2(Runnable runnable){
        RUN_POOL.execute(runnable);
    }
}
