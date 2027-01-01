package fpa.core;

import android.os.Build;

import org.json.JSONObject;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import fpa.core.diagnostics.DiagnosticEvents;

/**
 * Android 17（API 37）无锁 MessageQueue 兼容性探测。
 *
 * Android 17 针对 targetSdk 37 应用引入了新的无锁 MessageQueue 实现，旧的
 * mQueue / mMessages / mBlocked 等私有字段和部分私有方法可能被移除或不可访问。
 * FPA 自身不 Hook MessageQueue；这里在启动时做一次只读探测并记录结构化事件，
 * 供模块开发者排查：若探测失败，说明依赖这些私有字段的模块需要优雅降级，
 * 不要再假设反射一定成功。
 */
public final class MessageQueueCompat {
    private static volatile boolean reflectionAccessSafe = false;
    private static volatile String lastProbe = "{}";

    private MessageQueueCompat() {
    }

    public static boolean isReflectionAccessSafe() {
        return reflectionAccessSafe;
    }

    public static String lastProbe() {
        return lastProbe;
    }

    /** 启动时调用一次：只读探测（不修改任何字段），结果写入 FPADiag。 */
    public static String probeAndRecord() {
        String status = "ok";
        String detail = probeInternal();
        if (detail.startsWith("degraded")) {
            status = "degraded";
        }
        lastProbe = detail;
        DiagnosticEvents.record("android17", "message_queue_probe", status, detail);
        return detail;
    }

    private static String probeInternal() {
        JSONObject json = new JSONObject();
        try {
            int sdk = Build.VERSION.SDK_INT;
            Class<?> mq = Class.forName("android.os.MessageQueue");
            Field[] fields = mq.getDeclaredFields();
            Method[] methods = mq.getDeclaredMethods();
            int accessibleFields = 0;
            int accessibleMethods = 0;
            StringBuilder fieldNames = new StringBuilder();
            for (Field field : fields) {
                if (fieldNames.length() > 0) fieldNames.append(',');
                fieldNames.append(field.getName());
                try {
                    // 仅做可访问性探测；不读取/写入任何实例状态。
                    field.setAccessible(true);
                    accessibleFields++;
                } catch (Throwable ignored) {
                }
            }
            for (Method method : methods) {
                try {
                    method.setAccessible(true);
                    accessibleMethods++;
                } catch (Throwable ignored) {
                }
            }
            boolean lockFreeLikely = sdk >= 37 && accessibleFields == 0;
            reflectionAccessSafe = accessibleFields > 0;
            json.put("sdk", sdk);
            json.put("fields", fields.length);
            json.put("fieldsAccessible", accessibleFields);
            json.put("methods", methods.length);
            json.put("methodsAccessible", accessibleMethods);
            json.put("lockFreeLikely", lockFreeLikely);
            json.put("reflectionSafe", reflectionAccessSafe);
            json.put("fieldNames", fieldNames.toString());
            if (!reflectionAccessSafe) {
                json.put("hint", "MessageQueue 私有成员不可访问：模块请勿依赖 mQueue/mMessages/mBlocked，改用公开 API");
                return "degraded:" + json;
            }
            return json.toString();
        } catch (Throwable t) {
            reflectionAccessSafe = false;
            try {
                json.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
            return "degraded:" + json;
        }
    }
}
