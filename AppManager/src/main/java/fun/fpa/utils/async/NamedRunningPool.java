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

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 负责NamedRunningPool相关逻辑。
 */
public class NamedRunningPool {
    /**
     * 负责RunningInfo相关逻辑。
     */
    private static class RunningInfo{
        private final AtomicInteger runningCount = new AtomicInteger(0);
        private final ConcurrentLinkedQueue<Runnable> waitQueue = new ConcurrentLinkedQueue<>();
    }
    private static final ConcurrentHashMap<String,RunningInfo> runInfo = new ConcurrentHashMap<>();
    /**
     * 处理submit相关逻辑。
     */
    public static void submit(String name, int maxThread, Runnable run){
        String runTag = name + "_" + maxThread;
        RunningInfo info = runInfo.get(runTag);
        if (info == null){
            info = new RunningInfo();
            runInfo.put(runTag,info);
        }
        info.waitQueue.add(run);
        if (info.runningCount.get() < maxThread){
           info.runningCount.incrementAndGet();
           new Thread(()->worker(runTag)).start();
       }
    }
    /**
     * 处理worker相关逻辑。
     */
    private static void worker(String tag){
        Thread.currentThread().setName(tag);
        RunningInfo info = runInfo.get(tag);
        if (info == null){
            return;
        }
        while (true){
            Runnable run = info.waitQueue.poll();
            if (run == null){
                info.runningCount.decrementAndGet();
                return;
            }
            try {
                run.run();
            }catch (Throwable t){

            }
        }
    }
}
