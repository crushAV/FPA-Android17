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

package fun.fpa.utils;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.documentfile.provider.DocumentFile;

import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

import fun.fpa.FPAApp;

/**
 * 负责SystemFileSelector相关逻辑。
 */
public class SystemFileSelector {
    private static final ConcurrentHashMap<Integer,OnFileSelectResult> fileSelectResult = new ConcurrentHashMap<>();
    /**
     * 定义OnFileSelectResult相关能力约束。
     */
    public interface OnFileSelectResult{
        /**
         * 处理onSelectResult相关回调。
         */
        void onSelectResult(DocumentFile files);
    }
    /**
     * 处理selectFiles相关逻辑。
     */
    public static void selectFiles(String title, String types, OnFileSelectResult result){
        if (result == null) return;
        int iHash = result.hashCode();
        fileSelectResult.put(iHash,result);

        Intent intent = new Intent();
        intent.setClass(FPAApp.appContext,FileProxyAct.class);
        intent.putExtra("method",1);
        intent.putExtra("type",types);
        intent.putExtra("title",title);
        intent.putExtra("hash",iHash);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            FPAApp.appContext.startActivity(intent);
        } catch (Throwable t) {
            fileSelectResult.remove(iHash);
            Log.w("SystemFileSelector", "start file picker failed", t);
        }
    }
    /**
     * 负责FileProxyAct相关逻辑。
     */
    public static class FileProxyAct extends Activity{
        /**
         * 处理onCreate相关回调。
         */
        @Override
        protected void onCreate(@Nullable Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);

            try {
                String type = getIntent().getStringExtra("type");
                String title = getIntent().getStringExtra("title");

                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.setType(type);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(Intent.createChooser(intent,title),2);
            }catch (Throwable e){
                fileSelectResult.remove(getIntent().getIntExtra("hash", 0));
                finish();
            }
        }

        /**
         * 处理onActivityResult相关回调。
         */
        @Override
        protected void onActivityResult(int requestCode, int resultCode, Intent data) {
            super.onActivityResult(requestCode, resultCode, data);
            int hash = getIntent().getIntExtra("hash", 0);
            OnFileSelectResult result = fileSelectResult.remove(hash);
            try {
                if (resultCode == RESULT_OK && data != null && result != null){
                    Uri u = data.getData();
                    if (u != null) {
                        try {
                            getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        } catch (Throwable t) {
                            Log.w("SystemFileSelector", "takePersistableUriPermission failed", t);
                        }
                        DocumentFile file = DocumentFile.fromSingleUri(FPAApp.appContext, u);
                        if (file != null) {
                            new Handler(Looper.getMainLooper()).post(()->{
                                try {
                                    result.onSelectResult(file);
                                } catch (Throwable t) {
                                    Log.w("SystemFileSelector", "file select callback failed", t);
                                }
                            });
                        }
                    }
                }
            }catch (Throwable e){
                Log.d("SystemFileSelector",Log.getStackTraceString(e));
            }finally {
                finish();
            }
        }
    }
}
