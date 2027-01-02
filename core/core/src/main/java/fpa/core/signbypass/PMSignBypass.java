package fpa.core.signbypass;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.content.pm.VersionedPackage;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;
import org.lsposed.hidden.HiddenApiBypass;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipFile;

import fpa.core.diagnostics.DiagnosticEvents;
import fpa.core.reflect.XClass;
import fpa.hook.AppEnv;
import fpa.core.reflect.XField;
import fpa.core.reflect.XMethod;
import fpa.hook.FPAHook;
import fpa.utils.DataUtils;

/**
 * 负责PMSignBypass相关逻辑。
 */
public class PMSignBypass {

    /** 打印次数上限：替换会在启动阶段被反复调用，只记前几次。 */
    private static final java.util.concurrent.atomic.AtomicInteger detailedLogCount =
            new java.util.concurrent.atomic.AtomicInteger();
    /** native hook 本身幂等，但回调会被重复追加，这里兜住重复初始化（需线程安全）。 */
    private static final java.util.concurrent.atomic.AtomicBoolean hooksInstalled =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean getPackageInfoHookInstalled =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean standardHooksInstalled =
            new java.util.concurrent.atomic.AtomicBoolean();
    /** checkSignatures 首次命中日志标记。 */
    private static volatile boolean checkSignaturesHitLogged;
    private static volatile boolean hasSigningCertificateHitLogged;
    /** 外包包体签名读取缓存，避免 getPackageInfo 高频路径反复解压别的 APK。 */
    private static final ConcurrentHashMap<String, Signature[]> foreignSignCache = new ConcurrentHashMap<>();
    /**
     * 处理enableSignBypassByHook相关逻辑。
     */
    public static void enableSignBypassByHook() throws Exception {
        if (!hooksInstalled.compareAndSet(false, true)) {
            return;
        }
        try {
            if (FPAHook.doHook(XClass.getInit(PackageInfo.class, Parcel.class), 0, new FPAHook.FPACallback() {
                /**
                 * 处理onHook相关回调。
                 */
                @Override
                public void onHook(FPAHook.FPAParam param) throws Throwable {
                    param.proceed();
                    PackageInfo packageInfo = (PackageInfo) param.this0;
                    if (packageInfo == null) {
                        return;
                    }
                    replaceSignature(packageInfo);
                    if (AppEnv.packageName.equals(packageInfo.packageName) && AppEnv.read_version_code > 0){
                        packageInfo.setLongVersionCode(AppEnv.read_version_code);
                    }
                }
            }) == null) {
                throw new IllegalStateException("hook PackageInfo(Parcel) failed");
            }
            hookHasSigningCertificate();
            hookCheckSignatures();
            // 解析 APK 归档的签名也要换：应用可直接 getPackageArchiveInfo 自校验。
            hookPackageArchiveInfo();
            int enhanceLevel = AppEnv.resolveSignBypassEnhanceLevel();
            if (enhanceLevel >= AppEnv.SIGN_BYPASS_ENHANCE_STANDARD) {
                ensureStandardEnhanceHooks();
            }
            // 全部 getPackageInfo 重载属于高风险增强：只给 strong / GOTBINDER 或显式开启，
            // 并且只处理查询本包的结果，避免对其它包做 ZipFile 读取导致启动卡死。
            if (enhanceLevel >= AppEnv.SIGN_BYPASS_ENHANCE_FULL) {
                ensureGetPackageInfoHook();
            }
            // 确认 hook 真的装上了；成功时也必须留一条记录，
            // 否则无法从日志区分「hook 未生效」与「应用没调用」。
            FPAHook.log0("FPASignBypass", "bypass hooks installed enhanceLevel=" + enhanceLevel
                    + " mode=" + AppEnv.sign_bypass_enhance_mode);
            DiagnosticEvents.record("bypass", "signature_hooks_installed", "ok",
                    "mode=hook enhanceLevel=" + enhanceLevel
                            + " enhanceMode=" + AppEnv.sign_bypass_enhance_mode
                            + " snapshot=" + describeSnapshot());
        } catch (Throwable e) {
            // 安装失败时回滚标记，允许后续重试；Error/LinkageError 也要走降级，不能中断启动。
            hooksInstalled.set(false);
            FPAHook.log0("FPASignBypass", "signBypassByHooker fail: " + Log.getStackTraceString(e));
            DiagnosticEvents.record("bypass", "signature_hooks_installed", "failed",
                    "error=" + e.getClass().getName() + ": " + e.getMessage());
            try {
                enableSignBypass();
            } catch (Throwable fallbackError) {
                FPAHook.log0("FPASignBypass", "legacy signBypass fallback fail: "
                        + Log.getStackTraceString(fallbackError));
                DiagnosticEvents.record("bypass", "signature_hooks_fallback", "failed",
                        "error=" + fallbackError.getClass().getName() + ": "
                                + fallbackError.getMessage());
            }
        }

    }

    /**
     * 用官方签名重建 SigningInfo。
     *
     * 历史与当前签名保持一致：官方包本身就是单一证书，
     * 空历史会让 getSigningCertificateHistory 看到一个不存在的签名轮换记录。
     */
    private static SignatureSnapshot snapshot() {
        SignatureSnapshot snapshot = AppEnv.signatureSnapshot;
        if (snapshot == null) {
            snapshot = SignatureSnapshot.capture(AppEnv.signatures);
            AppEnv.signatureSnapshot = snapshot;
        }
        return snapshot;
    }

    private static String describeSnapshot() {
        SignatureSnapshot snapshot = snapshot();
        return snapshot == null ? "empty" : snapshot.describe();
    }

    private static SigningInfo rebuildSigningInfo(SigningInfo original) {
        if (original == null) {
            return null;
        }
        SignatureSnapshot snapshot = snapshot();
        if (snapshot == null || snapshot.isEmpty()) {
            return null;
        }
        SigningInfo rebuilt = snapshot.buildSigningInfo(original);
        if (rebuilt == null) {
            FPAHook.log0("FPASignBypass", "rebuild SigningInfo failed: snapshot=" + snapshot.describe());
            DiagnosticEvents.record("bypass", "signing_info_rebuild", "failed",
                    "snapshot=" + snapshot.describe());
            return null;
        }
        DiagnosticEvents.record("bypass", "signing_info_rebuild", "ok",
                "snapshot=" + snapshot.describe() + " scheme=" + rebuilt.getSchemeVersion());
        return rebuilt;
    }

    /**
     * 直接覆盖 PackageManager 上的取包入口。
     *
     * 安全 SDK 通过 JNI 调 getPackageManager().getPackageInfo(...) 读签名，
     * 这条路径不经过 Parcel 构造器（同进程内直接返回），需要单独补。
     */
    private static void hookPackageManagerGetPackageInfo() {
        try {
            Class<?> apm = XClass.loadEx("android.app.ApplicationPackageManager");
            if (apm != null) {
                hookGetPackageInfoOn(apm);
            }
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "skip ApplicationPackageManager hook: " + t);
        }
    }

    /**
     * 强制补齐 getPackageInfo 入口，供 NPatch High/Extreme 与 XPatch 档位使用。
     *
     * auto 策略默认只给 FPA strong / GOTBinder 打开完整 getPackageInfo，但 NPatch/XPatch
     * 的 High 及以上本身就是“更严格的 PM 校验档位”，需要显式补齐这一层。
     */
    public static void ensureGetPackageInfoHook() {
        if (!getPackageInfoHookInstalled.compareAndSet(false, true)) {
            return;
        }
        hookPackageManagerGetPackageInfo();
    }

    /**
     * 强制补齐签名摘要与安装来源外观 hook，供 XPatch / NPatch 档位对齐上游使用。
     */
    public static void ensureStandardEnhanceHooks() {
        if (!standardHooksInstalled.compareAndSet(false, true)) {
            return;
        }
        try {
            hookSignatureDigest();
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "hookSignatureDigest failed: " + t);
        }
        try {
            hookInstallSourceInfo();
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "hookInstallSourceInfo failed: " + t);
        }
        try {
            hookSigningInfoProviders();
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "hookSigningInfoProviders failed: " + t);
        }
    }

    /**
     * 覆盖所有返回 SigningInfo / Signature[] 的签名查询入口。
     *
     * Android 17 新增静态 PackageManager.getVerifiedSigningInfo(String, int)，
     * 安全 SDK 还可能调用隐藏的 getPackageSigningCertificates / getSigningCertificates。
     * 这些入口绕过 PackageInfo(Parcel) 与 getPackageInfo，只能按返回类型统一接管。
     */
    private static void hookSigningInfoProviders() {
        Class<?>[] targets = new Class<?>[]{
                PackageManager.class,
                XClass.loadEx("android.app.ApplicationPackageManager")
        };
        int installed = 0;
        for (Class<?> clazz : targets) {
            if (clazz == null) {
                continue;
            }
            for (Method method : clazz.getDeclaredMethods()) {
                if (!Modifier.isPublic(method.getModifiers())) {
                    continue;
                }
                Class<?> returnType = method.getReturnType();
                if (returnType != SigningInfo.class && returnType != SigningInfo[].class
                        && returnType != Signature[].class) {
                    continue;
                }
                String lower = method.getName().toLowerCase(java.util.Locale.ROOT);
                if (!lower.contains("signing") && !lower.contains("signature")) {
                    continue;
                }
                try {
                    if (FPAHook.doHook(method, 0, param -> {
                        if (!isSelfPackageProviderCall(param.args)) {
                            param.proceed();
                            return;
                        }
                        param.proceed();
                        Object result = param.getResult();
                        if (result instanceof SigningInfo signingInfo) {
                            SigningInfo rebuilt = rebuildSigningInfo(signingInfo);
                            if (rebuilt != null) {
                                param.setResult(rebuilt);
                                DiagnosticEvents.record("bypass", "signing_provider_hook", "hit",
                                        "method=" + clazz.getSimpleName() + "." + method.getName()
                                                + " kind=SigningInfo");
                            }
                        } else if (result instanceof SigningInfo[] signingInfos && signingInfos.length > 0) {
                            for (int i = 0; i < signingInfos.length; i++) {
                                SigningInfo rebuilt = rebuildSigningInfo(signingInfos[i]);
                                if (rebuilt != null) {
                                    signingInfos[i] = rebuilt;
                                }
                            }
                            param.setResult(signingInfos);
                            DiagnosticEvents.record("bypass", "signing_provider_hook", "hit",
                                    "method=" + clazz.getSimpleName() + "." + method.getName()
                                            + " kind=SigningInfo[]");
                        } else if (result instanceof Signature[] signatures && signatures.length > 0) {
                            SignatureSnapshot snap = snapshot();
                            if (snap != null && !snap.isEmpty()) {
                                param.setResult(snap.cloneCurrent());
                                DiagnosticEvents.record("bypass", "signing_provider_hook", "hit",
                                        "method=" + clazz.getSimpleName() + "." + method.getName()
                                                + " kind=Signature[]");
                            }
                        }
                    }) != null) {
                        installed++;
                    }
                } catch (Throwable t) {
                    FPAHook.log0("FPASignBypass", "hook signing provider " + clazz.getSimpleName()
                            + "." + method.getName() + " failed: " + t);
                }
            }
        }
        DiagnosticEvents.record("bypass", "signing_provider_hooks_installed", installed > 0 ? "ok" : "failed",
                "count=" + installed);
    }

    private static boolean isSelfPackageProviderCall(Object[] args) {
        if (AppEnv.packageName == null) {
            return false;
        }
        if (args == null || args.length == 0) {
            return true;
        }
        for (Object arg : args) {
            if (arg instanceof String name) {
                return AppEnv.packageName.equals(name);
            }
            if (arg instanceof VersionedPackage versioned) {
                return AppEnv.packageName.equals(versioned.getPackageName());
            }
        }
        return false;
    }

    /**
     * 只挂 ApplicationPackageManager 的公开 2 参 getPackageInfo(String/VersionedPackage, ...)，
     * 且回调只处理请求本包的结果。旧实现把接口上的全部重载一起 hook，
     * 还在回调里对所有包读取 ZipFile，是 Android 17 上部分应用启动卡死的来源。
     */
    private static void hookGetPackageInfoOn(Class<?> clazz) {
        if (clazz == null) {
            return;
        }
        for (Method method : clazz.getDeclaredMethods()) {
            if (!"getPackageInfo".equals(method.getName())
                    || !Modifier.isPublic(method.getModifiers())) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length != 2) {
                continue;
            }
            if (params[0] != String.class && params[0] != VersionedPackage.class) {
                continue;
            }
            try {
                if (FPAHook.doHook(method, 0, param -> {
                    param.proceed();
                    if (param.getResult() instanceof PackageInfo info
                            && isTargetPackageRequest(param.args)) {
                        replaceSignature(info);
                    }
                }) == null) {
                    FPAHook.log0("FPASignBypass", "hook " + clazz.getSimpleName() + ".getPackageInfo failed: null");
                    DiagnosticEvents.record("bypass", "hook_get_package_info", "failed",
                            "method=" + method + " reason=doHook_returned_null");
                }
            } catch (Throwable t) {
                FPAHook.log0("FPASignBypass", "hook " + clazz.getSimpleName() + ".getPackageInfo failed: " + t);
                DiagnosticEvents.record("bypass", "hook_get_package_info", "failed",
                        "method=" + method + " error=" + t.getClass().getSimpleName());
            }
        }
    }

    private static boolean isTargetPackageRequest(Object[] args) {
        if (args == null || args.length == 0 || AppEnv.packageName == null) {
            return false;
        }
        Object first = args[0];
        if (first instanceof String packageName) {
            return AppEnv.packageName.equals(packageName);
        }
        if (first instanceof VersionedPackage versioned) {
            return AppEnv.packageName.equals(versioned.getPackageName());
        }
        return false;
    }

    /**
     * getPackageArchiveInfo 读取 APK 归档里的签名；传入本包路径时换成原始包，
     * 返回结果再统一替换成官方签名快照。
     */
    private static void hookPackageArchiveInfo() {
        hookPackageArchiveInfoOn(PackageManager.class);
        try {
            hookPackageArchiveInfoOn(XClass.loadEx("android.app.ApplicationPackageManager"));
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "skip ApplicationPackageManager archive hook: " + t);
        }
    }

    private static void hookPackageArchiveInfoOn(Class<?> clazz) {
        if (clazz == null) {
            return;
        }
        for (Method method : clazz.getDeclaredMethods()) {
            if (!"getPackageArchiveInfo".equals(method.getName())
                    || !Modifier.isPublic(method.getModifiers())) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length != 2 || params[0] != String.class) {
                continue;
            }
            try {
                if (FPAHook.doHook(method, 0, param -> {
                    Object[] args = param.args;
                    String requestedPath = null;
                    if (args != null && args.length > 0 && args[0] instanceof String path
                            && AppEnv.selfApk != null && AppEnv.selfApk.equals(path)
                            && AppEnv.source_apk_path != null) {
                        requestedPath = path;
                        args[0] = AppEnv.source_apk_path;
                    }
                    param.proceed();
                    if (param.getResult() instanceof PackageInfo info
                            && AppEnv.packageName != null
                            && AppEnv.packageName.equals(info.packageName)) {
                        replaceSignature(info);
                        if (requestedPath != null && info.applicationInfo != null) {
                            // 归档信息的 sourceDir 应保持调用方传入的补丁包路径，不暴露原包副本路径。
                            info.applicationInfo.sourceDir = requestedPath;
                            info.applicationInfo.publicSourceDir = requestedPath;
                        }
                    }
                }) == null) {
                    FPAHook.log0("FPASignBypass", "hook " + clazz.getSimpleName() + ".getPackageArchiveInfo failed: null");
                    DiagnosticEvents.record("bypass", "hook_package_archive_info", "failed",
                            "method=" + method + " reason=doHook_returned_null");
                }
            } catch (Throwable t) {
                FPAHook.log0("FPASignBypass", "hook " + clazz.getSimpleName() + ".getPackageArchiveInfo failed: " + t);
                DiagnosticEvents.record("bypass", "hook_package_archive_info", "failed",
                        "method=" + method + " error=" + t.getClass().getSimpleName());
            }
        }
    }
    /**
     * 处理enableSignBypass相关逻辑。
     */
    public static void enableSignBypass() throws Exception {
        Parcelable.Creator<PackageInfo> originalCreator = PackageInfo.CREATOR;
        Parcelable.Creator<PackageInfo> proxiedCreator = new Parcelable.Creator<>() {
            /**
             * 创建FromParcel相关内容。
             */
            @Override
            public PackageInfo createFromParcel(Parcel source) {
                PackageInfo packageInfo = originalCreator.createFromParcel(source);
                if (packageInfo == null) {
                    return null;
                }
                replaceSignature(packageInfo);
                if (AppEnv.packageName.equals(packageInfo.packageName) && AppEnv.read_version_code > 0){
                    packageInfo.setLongVersionCode(AppEnv.read_version_code);
                }
                return packageInfo;
            }

            /**
             * 处理newArray相关逻辑。
             */
            @Override
            public PackageInfo[] newArray(int size) {
                return originalCreator.newArray(size);
            }
        };
        XField.clz(PackageInfo.class).name("CREATOR").set(proxiedCreator);
        try {
            XMethod.obj(XField.clz(PackageManager.class).name("sPackageInfoCache").get()).name("clear").invoke();
        }catch (Throwable ignored){ }
        try {
            Map<?, ?> mCreators = XField.clz(Parcel.class).name("mCreators").get();
            mCreators.clear();
        } catch (Throwable e) {
            FPAHook.log0("FPASignBypass", "fail to clear Parcel.mCreators" + Log.getStackTraceString(e));
        }
        try {
            Map<?, ?> sPairedCreators = XField.clz(Parcel.class).name("sPairedCreators").get();
            sPairedCreators.clear();
        } catch (Throwable e) {
            FPAHook.log0("FPASignBypass", "fail to clear Parcel.sPairedCreators" + Log.getStackTraceString(e));
        }


        if (FPAHook.doHook(XMethod.clz("android.content.pm.PackageParser").ignoreParam().name("generatePackageInfo").get(), 0, new FPAHook.FPACallback() {
            /**
             * 处理onHook相关回调。
             */
            @Override
            public void onHook(FPAHook.FPAParam param) throws Throwable {
                param.proceed();
                var packageInfo = (PackageInfo) param.getResult();
                if (packageInfo == null)return;
                replaceSignature(packageInfo);
            }
        }) == null) {
            FPAHook.log0("FPASignBypass", "hook PackageParser.generatePackageInfo failed: null");
            DiagnosticEvents.record("bypass", "hook_generate_package_info", "failed",
                    "reason=doHook_returned_null");
        }
        hookHasSigningCertificate();
    }

    /**
     * 移植自 XPatch 上游 CheckSignaturesBypass：hook checkSignatures 的
     * (String, String) 与 (int uid, int uid) 两个重载，本包参与比较时直接返回
     * SIGNATURE_MATCH，覆盖安全 SDK 用 checkSignatures 做自校验的路径。
     */
    private static void hookCheckSignatures() {
        // 接口与实现都挂：部分安全 SDK 直接持有 PackageManager 接口引用。
        hookCheckSignatures(PackageManager.class, new Class<?>[]{String.class, String.class});
        hookCheckSignatures(PackageManager.class, new Class<?>[]{int.class, int.class});
        Class<?> manager;
        try {
            manager = XClass.loadEx("android.app.ApplicationPackageManager");
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "skip checkSignatures impl hook: " + t);
            return;
        }
        if (manager == null) {
            return;
        }
        hookCheckSignatures(manager, new Class<?>[]{String.class, String.class});
        hookCheckSignatures(manager, new Class<?>[]{int.class, int.class});
    }

    private static void hookCheckSignatures(Class<?> manager, Class<?>[] params) {
        try {
            Method method = manager.getMethod("checkSignatures", params);
            FPAHook.FPAUnhook unhook = FPAHook.doHook(method, 0, new FPAHook.FPACallback() {
                @Override
                public void onHook(FPAHook.FPAParam param) throws Throwable {
                    Object[] args = param.args;
                    if (args == null || args.length < 2) {
                        param.proceed();
                        return;
                    }
                    if (isSelfCheckSignaturesArg(args[0]) || isSelfCheckSignaturesArg(args[1])) {
                        if (!checkSignaturesHitLogged) {
                            checkSignaturesHitLogged = true;
                            FPAHook.log0("FPASignBypass", "checkSignatures hit -> MATCH: (" + args[0] + ", " + args[1] + ")");
                            DiagnosticEvents.record("bypass", "check_signatures_hit", "ok",
                                    "arg0=" + args[0] + " arg1=" + args[1]);
                        }
                        param.setResult(PackageManager.SIGNATURE_MATCH);
                        return;
                    }
                    param.proceed();
                }
            });
            if (unhook == null) {
                FPAHook.log0("FPASignBypass", "hook checkSignatures failed: null " + method);
                DiagnosticEvents.record("bypass", "hook_check_signatures", "failed",
                        "method=" + method + " reason=doHook_returned_null");
                return;
            }
            FPAHook.log0("FPASignBypass", "hook checkSignatures ok: " + method);
            DiagnosticEvents.record("bypass", "hook_check_signatures", "ok", "method=" + method);
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "hook checkSignatures fail: " + Log.getStackTraceString(t));
            DiagnosticEvents.record("bypass", "hook_check_signatures", "failed",
                    "params=" + java.util.Arrays.toString(params) + " error=" + t.getClass().getSimpleName());
        }
    }

    private static boolean isSelfCheckSignaturesArg(Object value) {
        if (value instanceof String packageName) {
            return AppEnv.packageName != null && AppEnv.packageName.equals(packageName);
        }
        if (value instanceof Integer uid) {
            return uid == android.os.Process.myUid();
        }
        return false;
    }

    /**
     * 处理PackageManager.hasSigningCertificate相关逻辑。
     */
    private static void hookHasSigningCertificate() {
        hookHasSigningCertificate(PackageManager.class);
        try {
            hookHasSigningCertificate(XClass.loadEx("android.app.ApplicationPackageManager"));
        } catch (Throwable e) {
            FPAHook.log0("FPASignBypass", "skip ApplicationPackageManager.hasSigningCertificate hook: " + e);
        }
    }

    /**
     * 处理PackageManager.hasSigningCertificate相关逻辑。
     */
    private static void hookHasSigningCertificate(Class<?> clazz) {
        if (clazz == null) {
            return;
        }
        // 同时覆盖 hasSigningCertificate(String, byte[], int) 与
        // hasSigningCertificate(int uid, byte[], int) 两个重载，避免用 uid 查证书的路径漏掉。
        for (Method method : clazz.getDeclaredMethods()) {
            if (!"hasSigningCertificate".equals(method.getName())) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length != 3 || params[1] != byte[].class || params[2] != int.class
                    || (params[0] != String.class && params[0] != int.class)) {
                continue;
            }
            try {
                FPAHook.FPAUnhook unhook = FPAHook.doHook(method, 0, new FPAHook.FPACallback() {
                    /**
                     * 处理onHook相关回调。
                     */
                    @Override
                    public void onHook(FPAHook.FPAParam param) throws Throwable {
                        if (isExpectedSigningCertificateQuery(param.args)) {
                            if (!hasSigningCertificateHitLogged) {
                                hasSigningCertificateHitLogged = true;
                                Object[] args = param.args;
                                String detail = args != null && args.length >= 3
                                        ? "owner=" + args[0] + " type=" + args[2]
                                        : "args=unknown";
                                FPAHook.log0("FPASignBypass", "hasSigningCertificate hit -> true: " + detail);
                                DiagnosticEvents.record("bypass", "has_signing_certificate_hit", "ok", detail);
                            }
                            param.setResult(true);
                            return;
                        }
                        param.proceed();
                    }
                });
                if (unhook == null) {
                    FPAHook.log0("FPASignBypass", "hook hasSigningCertificate failed: null " + method);
                    DiagnosticEvents.record("bypass", "hook_has_signing_certificate", "failed",
                            "method=" + method + " reason=doHook_returned_null");
                    continue;
                }
                FPAHook.log0("FPASignBypass", "hook hasSigningCertificate ok: " + method);
                DiagnosticEvents.record("bypass", "hook_has_signing_certificate", "ok",
                        "method=" + method);
            } catch (Throwable e) {
                FPAHook.log0("FPASignBypass", "hook hasSigningCertificate fail: " + method + " " + Log.getStackTraceString(e));
                DiagnosticEvents.record("bypass", "hook_has_signing_certificate", "failed",
                        "method=" + method + " error=" + e.getClass().getSimpleName());
            }
        }
    }

    /**
     * 判断hasSigningCertificate参数是否命中当前应用预期证书。
     */
    private static boolean isExpectedSigningCertificateQuery(Object[] args) {
        if (args == null || args.length < 3) {
            return false;
        }
        Object owner = args[0];
        boolean selfQuery;
        if (owner instanceof String packageName) {
            selfQuery = AppEnv.packageName.equals(packageName);
        } else if (owner instanceof Integer uid) {
            selfQuery = uid == android.os.Process.myUid();
        } else {
            return false;
        }
        if (!selfQuery) {
            return false;
        }
        if (!(args[1] instanceof byte[]) || !(args[2] instanceof Integer)) {
            return false;
        }
        int inputType = (Integer) args[2];
        byte[] expected = (byte[]) args[1];
        if (inputType == PackageManager.CERT_INPUT_SHA256) {
            return hasSignatureSha256(expected);
        }
        if (inputType == PackageManager.CERT_INPUT_RAW_X509) {
            return hasSignatureRawX509(expected);
        }
        return false;
    }

    /**
     * 判断是否存在对应SHA-256证书。
     */
    private static boolean hasSignatureSha256(byte[] expectedSha256) {
        SignatureSnapshot snapshot = snapshot();
        return snapshot != null && snapshot.hasSha256(expectedSha256);
    }

    /**
     * 判断是否存在对应原始 X.509 证书 DER。
     */
    private static boolean hasSignatureRawX509(byte[] expectedDer) {
        SignatureSnapshot snapshot = snapshot();
        return snapshot != null && snapshot.matchesDer(expectedDer);
    }

    /**
     * 计算SHA-256。
     */
    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * InstallSourceInfo 里的 initiating 签名同样可能被应用上报做校验。
     */
    private static void hookInstallSourceInfo() {
        hookInstallSourceInfoOn(PackageManager.class);
        try {
            hookInstallSourceInfoOn(XClass.loadEx("android.app.ApplicationPackageManager"));
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "skip ApplicationPackageManager install source hook: " + t);
        }
    }

    private static void hookInstallSourceInfoOn(Class<?> clazz) {
        if (clazz == null) {
            return;
        }
        try {
            for (Method method : clazz.getDeclaredMethods()) {
                if (!"getInstallSourceInfo".equals(method.getName())) {
                    continue;
                }
                if (FPAHook.doHook(method, 0, new FPAHook.FPACallback() {
                    /**
                     * 处理onHook相关回调。
                     */
                    @Override
                    public void onHook(FPAHook.FPAParam param) throws Throwable {
                        // 只处理查询本包的 InstallSourceInfo，避免误改其它包的发起签名。
                        if (!isTargetPackageRequest(param.args)) {
                            param.proceed();
                            return;
                        }
                        param.proceed();
                        Object info = param.getResult();
                        if (info != null) {
                            replaceSigningInfoField(info, "mInitiatingPackageSigningInfo");
                        }
                    }
                }) == null) {
                    FPAHook.log0("FPASignBypass", "hook install source failed: null " + method);
                    DiagnosticEvents.record("bypass", "hook_install_source", "failed",
                            "method=" + method + " reason=doHook_returned_null");
                }
            }
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "hook install source failed: " + t);
            DiagnosticEvents.record("bypass", "hook_install_source", "failed",
                    "error=" + t.getClass().getSimpleName());
        }
    }

    /**
     * 把对象指定字段上的 SigningInfo 换成由官方签名重建的实例。
     */
    private static void replaceSigningInfoField(Object target, String fieldName) {
        Field field = null;
        Class<?> type = target.getClass();
        while (type != null && field == null) {
            try {
                field = type.getDeclaredField(fieldName);
            } catch (NoSuchFieldException ignored) {
                // Android 17 对非 SDK 字段可能直接隐藏 getDeclaredField；
                // 退回 HiddenApiBypass 遍历 ART 字段表。
                try {
                    for (Field candidate : HiddenApiBypass.getInstanceFields(type)) {
                        if (fieldName.equals(candidate.getName())) {
                            field = candidate;
                            break;
                        }
                    }
                } catch (Throwable ignoredHidden) {
                }
                if (field == null) {
                    type = type.getSuperclass();
                }
            }
        }
        if (field == null) {
            DiagnosticEvents.record("bypass", "install_source_signing_info", "failed",
                    "field=" + fieldName);
            return;
        }
        try {
            field.setAccessible(true);
            Object value = field.get(target);
            if (value instanceof SigningInfo signingInfo) {
                SigningInfo rebuilt = rebuildSigningInfo(signingInfo);
                if (rebuilt != null) {
                    field.set(target, rebuilt);
                    DiagnosticEvents.record("bypass", "install_source_signing_info", "ok",
                            "field=" + fieldName + " snapshot=" + describeSnapshot());
                }
            }
        } catch (Throwable t) {
            DiagnosticEvents.record("bypass", "install_source_signing_info", "failed",
                    "field=" + fieldName + " error=" + t.getClass().getSimpleName());
        }
    }

    /**
     * 摘要层：应用自己算签名指纹时，让结果等于官方签名的指纹。
     *
     * 有的应用不读 PackageInfo，而是直接对 APK 里的签名块算 SHA-256，
     * 再与内置值比对。光改 PackageInfo 拦不住这条路径，必须 hook 摘要本身。
     *
     * 只处理「输入正好是官方签名 DER」的情况，避免影响其它摘要运算。
     */
    private static void hookSignatureDigest() {
        SignatureSnapshot snapshot = snapshot();
        if (snapshot == null || snapshot.isEmpty()) {
            return;
        }
        try {
            if (FPAHook.doHook(
                    XMethod.clz(MessageDigest.class).name("digest").param(byte[].class).get(), 0,
                    new FPAHook.FPACallback() {
                        /**
                         * 应用对官方证书 DER 做摘要时直接返回对应算法的官方摘要。
                         * 只精确匹配 DER 字节，未命中就走原实现，避免影响普通摘要调用。
                         */
                        @Override
                        public void onHook(FPAHook.FPAParam param) throws Throwable {
                            Object thiz = param.this0;
                            Object arg = param.args != null && param.args.length > 0 ? param.args[0] : null;
                            if (thiz instanceof MessageDigest md && arg instanceof byte[] input) {
                                byte[] replacement = snapshot.matchingDigestForDer(input, md.getAlgorithm());
                                if (replacement != null) {
                                    try {
                                        md.reset();
                                    } catch (Throwable ignored) {
                                    }
                                    param.setResult(replacement);
                                    return;
                                }
                            }
                            param.proceed();
                        }
                    }) == null) {
                FPAHook.log0("FPASignBypass", "hook digest failed: null");
                DiagnosticEvents.record("bypass", "hook_digest", "failed",
                        "reason=doHook_returned_null");
            }
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "hook digest failed: " + t);
            DiagnosticEvents.record("bypass", "hook_digest", "failed",
                    "error=" + t.getClass().getSimpleName());
        }
        try {
            if (FPAHook.doHook(
                    XMethod.clz(MessageDigest.class).name("digest")
                            .param(byte[].class, int.class, int.class).get(), 0,
                    new FPAHook.FPACallback() {
                        /**
                         * 应用把签名 DER 拷进临时缓冲区后调用 digest(buf, off, len) 时，
                         * 同样替换为官方对应算法的摘要，并按原方法约定写回 buf、返回摘要长度。
                         */
                        @Override
                        public void onHook(FPAHook.FPAParam param) throws Throwable {
                            Object thiz = param.this0;
                            Object[] args = param.args;
                            if (thiz instanceof MessageDigest md && args != null && args.length >= 3
                                    && args[0] instanceof byte[] input
                                    && args[1] instanceof Integer offset
                                    && args[2] instanceof Integer length
                                    && offset >= 0 && length >= 0
                                    && offset <= input.length
                                    && length <= input.length - offset) {
                                byte[] slice = Arrays.copyOfRange(input, offset, offset + length);
                                byte[] replacement = snapshot.matchingDigestForDer(slice, md.getAlgorithm());
                                if (replacement != null) {
                                    if (length < replacement.length) {
                                        throw new java.security.DigestException("digest buffer too small");
                                    }
                                    System.arraycopy(replacement, 0, input, offset, replacement.length);
                                    try {
                                        md.reset();
                                    } catch (Throwable ignored) {
                                    }
                                    param.setResult(replacement.length);
                                    return;
                                }
                            }
                            param.proceed();
                        }
                    }) == null) {
                FPAHook.log0("FPASignBypass", "hook bulk digest failed: null");
                DiagnosticEvents.record("bypass", "hook_bulk_digest", "failed",
                        "reason=doHook_returned_null");
            }
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "hook bulk digest failed: " + t);
            DiagnosticEvents.record("bypass", "hook_bulk_digest", "failed",
                    "error=" + t.getClass().getSimpleName());
        }
    }

    /**
     * 处理native Binder getPackageInfo返回数据。
     */
    public static byte[] patchPackageInfoReply(byte[] replyBytes) {
        if (replyBytes == null || replyBytes.length < 8) {
            return null;
        }
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.unmarshall(replyBytes, 0, replyBytes.length);
            in.setDataPosition(0);

            int exceptionCode = in.readInt();
            if (exceptionCode != 0) {
                return null;
            }
            int present = in.readInt();
            if (present == 0) {
                return null;
            }

            PackageInfo packageInfo = PackageInfo.CREATOR.createFromParcel(in);
            if (packageInfo == null || !AppEnv.packageName.equals(packageInfo.packageName)) {
                return null;
            }
            replaceSignature(packageInfo);
            if (AppEnv.read_version_code > 0) {
                packageInfo.setLongVersionCode(AppEnv.read_version_code);
            }

            out.writeInt(0);
            out.writeInt(1);
            packageInfo.writeToParcel(out, Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
            return out.marshall();
        } catch (Throwable e) {
            FPAHook.log0("FPASignBypass", "patchPackageInfoReply fail: " + Log.getStackTraceString(e));
            return null;
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    /**
     * 把 PackageInfo 上的签名换成官方值。
     *
     * 应用查包时是否带签名标志位决定了 PackageInfo 里有没有签名：
     * 没请求时 signatures / signingInfo 都是 null。只替换非空字段会漏掉这类查询，
     * 所以这里非空就替换、为空就补上，保证任何一次查询看到的都是官方签名。
     */
    private static void replaceSignature(PackageInfo packageInfo) {
        if (packageInfo == null) {
            return;
        }
        if (AppEnv.packageName.equals(packageInfo.packageName)) {
            AppInfoCompatHooks.restoreFactory(packageInfo.applicationInfo);
            boolean hadSignatures = packageInfo.signatures != null && packageInfo.signatures.length > 0;
            boolean hadSigningInfo = packageInfo.signingInfo != null;
            SignatureSnapshot snapshot = snapshot();
            if (snapshot != null && !snapshot.isEmpty()) {
                snapshot.applyTo(packageInfo);
                if (!hadSigningInfo) {
                    packageInfo.signingInfo = buildSigningInfo(packageInfo.signingInfo);
                } else {
                    SigningInfo rebuilt = rebuildSigningInfo(packageInfo.signingInfo);
                    if (rebuilt != null) {
                        packageInfo.signingInfo = rebuilt;
                    }
                }
            }
            // 留痕：区分「应用没请求签名」与「替换未生效」。
            int hit = detailedLogCount.getAndIncrement();
            if (hit < 6) {
                FPAHook.log0("FPASignBypass", "replaceSignature hadSig=" + hadSignatures
                        + " hadInfo=" + hadSigningInfo
                        + " snapshot=" + describeSnapshot());
                DiagnosticEvents.record("bypass", "signature_replace", "ok",
                        "hadSig=" + hadSignatures + " hadInfo=" + hadSigningInfo
                                + " snapshot=" + describeSnapshot());
            }
        }else {
            checkAndFillTargetAppSign(packageInfo);
        }
    }

    /**
     * 原对象没有 SigningInfo 时，用官方签名新建一个。
     *
     * 签名方案版本取 V3：抖音这样声明了 v3 签名的应用，报 v1/v2 会与实际安装包对不上。
     */
    private static SigningInfo buildSigningInfo(SigningInfo original) {
        SignatureSnapshot snapshot = snapshot();
        if (snapshot == null || snapshot.isEmpty()) {
            return null;
        }
        SigningInfo built = snapshot.buildSigningInfo(original);
        if (built == null) {
            FPAHook.log0("FPASignBypass", "build SigningInfo failed: snapshot=" + snapshot.describe());
            DiagnosticEvents.record("bypass", "signing_info_build", "failed",
                    "snapshot=" + snapshot.describe());
        } else {
            DiagnosticEvents.record("bypass", "signing_info_build", "ok",
                    "snapshot=" + snapshot.describe() + " scheme=" + built.getSchemeVersion());
        }
        return built;
    }

    /**
     * 处理checkAndFillTargetAppSign相关逻辑。
     */
    private static void checkAndFillTargetAppSign(PackageInfo packageInfo){
        if (packageInfo == null || packageInfo.signatures == null || packageInfo.applicationInfo == null
                || packageInfo.applicationInfo.sourceDir == null) {
            return;
        }
        String sourceDir = packageInfo.applicationInfo.sourceDir;
        Signature[] signs = foreignSignCache.get(sourceDir);
        if (signs == null) {
            signs = new Signature[0];
            try (ZipFile zf = new ZipFile(sourceDir)) {
                var ze = zf.getEntry("fpa/config.json");
                if (ze != null) {
                    String s;
                    try (var in = zf.getInputStream(ze)) {
                        s = new String(DataUtils.readAllBytes(in));
                    }
                    JSONObject json = new JSONObject(s);
                    String sign = json.optString("sign", "");
                    if (!sign.isEmpty()) {
                        JSONArray signsArr = new JSONArray(sign);
                        Signature[] parsed = new Signature[signsArr.length()];
                        for (int i = 0; i < signsArr.length(); i++) {
                            parsed[i] = new Signature(DataUtils.hexToByteArray(signsArr.getString(i)));
                        }
                        signs = parsed;
                    }
                }
            } catch (Exception e) {
                // 目标包没打补丁/结构损坏都会走到这里，静默忽略即可，避免刷屏。
            }
            if (foreignSignCache.size() > 64) {
                foreignSignCache.clear();
            }
            foreignSignCache.put(sourceDir, signs);
        }
        if (signs.length > 0) {
            packageInfo.signatures = cloneSignatures(signs);
        }
    }

    /**
     * 处理cloneSignatures相关逻辑。
     */
    private static Signature[] cloneSignatures(Signature[] signatures) {
        if (signatures == null) {
            return null;
        }
        Signature[] result = new Signature[signatures.length];
        for (int i = 0; i < signatures.length; i++) {
            result[i] = new Signature(signatures[i].toByteArray());
        }
        return result;
    }
}
