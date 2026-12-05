package fun.fpa.wrapper;

import java.lang.reflect.Member;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import fpa.hook.FPAHook;

public class LegacySupport {
    public static XC_MethodHook.Unhook hookMethod(Member hookMethod, XC_MethodHook callback) {
        FPAHook.FPAUnhook unhook = FPAHook.doHook(hookMethod, callback.priority, param -> {
            XC_MethodHook.MethodHookParam hookParam = new XC_MethodHook.MethodHookParam(param);
            try {
                callback.beforeHookedMethod(hookParam);
            } catch (Throwable throwable) {
                XposedBridge.log(throwable);
            }

            if (!param.isSkipped() && param.getThrowable() == null) {
                try {
                    param.proceed();
                } catch (Throwable throwable) {
                    param.setThrowable(throwable);
                }
            }

            try {
                callback.afterHookedMethod(hookParam);
            } catch (Throwable throwable) {
                XposedBridge.log(throwable);
            }
        });

        return callback.new Unhook(unhook);
    }
}
