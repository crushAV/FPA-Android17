package fpa.core.signbypass;

import android.text.TextUtils;

import fpa.hook.AppEnv;

/**
 * 负责基于 native IO 重定向的签名绕过公共流程。
 */
abstract class BaseNativeSignBypass implements SignBypassLevel {
    protected String getRedirectTarget() {
        if (TextUtils.isEmpty(AppEnv.o_apk_path)) {
            return AppEnv.source_apk_path;
        }
        return AppEnv.o_apk_path;
    }

    protected boolean hasUsableRedirect(String target) {
        return AppEnv.selfApk != null && target != null && !target.isEmpty()
                && new java.io.File(target).isFile();
    }
}
