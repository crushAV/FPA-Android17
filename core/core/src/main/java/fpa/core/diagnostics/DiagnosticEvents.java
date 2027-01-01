package fpa.core.diagnostics;

import android.os.Build;
import android.os.Process;
import android.util.Log;

import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import fpa.hook.LogSupport;

/**
 * 过签链路的轻量结构化诊断事件。
 *
 * 每条事件同时写 logcat（tag=FPADiag，JSON 行）与 FPA 日志文件（_framework/FPADIAG ...），
 * 内存中只保留最近 64 条，发生未捕获异常时连同最近事件一起落盘，方便区分
 * “过签未生效导致应用 abort”与“过签 hook 自身崩溃”。
 *
 * 只依赖 Android 基础 API，避免在启动早期触发额外类加载或文件依赖。
 */
public final class DiagnosticEvents {
    public static final String LOGCAT_TAG = "FPADiag";
    private static final int MAX_RECENT = 64;
    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final Deque<String> RECENT = new ArrayDeque<>(MAX_RECENT);
    private static final AtomicBoolean CRASH_HOOK_INSTALLED = new AtomicBoolean(false);

    private DiagnosticEvents() {
    }

    /** 记录一条分类事件；任何字段都不允许为 null。 */
    public static String record(String category, String event, String status, String detail) {
        int seq = SEQ.incrementAndGet();
        String safeCategory = category == null ? "general" : category;
        String safeEvent = event == null ? "unknown" : event;
        String safeStatus = status == null ? "unknown" : status;
        String safeDetail = detail == null ? "" : detail;
        String line;
        try {
            JSONObject json = new JSONObject();
            json.put("seq", seq);
            json.put("ts", System.currentTimeMillis());
            json.put("pid", Process.myPid());
            json.put("tid", Process.myTid());
            json.put("sdk", Build.VERSION.SDK_INT);
            json.put("cat", safeCategory);
            json.put("event", safeEvent);
            json.put("status", safeStatus);
            json.put("detail", safeDetail);
            line = json.toString();
        } catch (Throwable t) {
            line = "{\"seq\":" + seq + ",\"cat\":\"" + safeCategory + "\",\"event\":\""
                    + safeEvent + "\",\"status\":\"" + safeStatus + "\"}";
        }
        synchronized (RECENT) {
            if (RECENT.size() >= MAX_RECENT) {
                RECENT.removeFirst();
            }
            RECENT.addLast(line);
        }
        try {
            Log.i(LOGCAT_TAG, line);
        } catch (Throwable ignored) {
        }
        try {
            LogSupport.writeLine("_framework", "FPADIAG " + line);
        } catch (Throwable ignored) {
        }
        return line;
    }

    /** 最近 count 条事件（旧到新）。 */
    public static List<String> recent(int count) {
        synchronized (RECENT) {
            List<String> all = new ArrayList<>(RECENT);
            if (count >= all.size()) {
                return all;
            }
            return all.subList(all.size() - count, all.size());
        }
    }

    /**
     * 包装系统默认 UncaughtExceptionHandler：崩溃前记录 crash 事件（附带最近过签事件），
     * 再交还给原 handler，不改变应用原有崩溃处理行为。
     */
    public static void installCrashRecorder() {
        if (!CRASH_HOOK_INSTALLED.compareAndSet(false, true)) {
            return;
        }
        try {
            final Thread.UncaughtExceptionHandler previous =
                    Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
                try {
                    List<String> recent = recent(8);
                    StringBuilder detail = new StringBuilder();
                    detail.append("thread=").append(thread == null ? "?" : thread.getName())
                            .append(" error=").append(throwable == null ? "null"
                                    : throwable.getClass().getName() + ": " + throwable.getMessage());
                    detail.append(" recent=");
                    for (int i = 0; i < recent.size(); i++) {
                        if (i > 0) detail.append(" | ");
                        // 避免单条过长，截断到 240 字符
                        String item = recent.get(i);
                        detail.append(item.length() > 240 ? item.substring(0, 240) : item);
                    }
                    record("crash", "uncaught_exception", "fatal", detail.toString());
                } catch (Throwable ignored) {
                }
                if (previous != null) {
                    previous.uncaughtException(thread, throwable);
                } else if (throwable != null) {
                    Log.e("FPA", "Uncaught exception", throwable);
                    Process.killProcess(Process.myPid());
                }
            });
        } catch (Throwable ignored) {
        }
    }
}
