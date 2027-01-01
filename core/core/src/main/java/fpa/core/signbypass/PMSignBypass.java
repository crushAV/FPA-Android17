package fpa.core.signbypass;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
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
    /** checkSignatures 首次命中日志标记。 */
    private static volatile boolean checkSignaturesHitLogged;
    /**
     * 处理enableSignBypassByHook相关逻辑。
     */
    public static void enableSignBypassByHook() throws Exception {
        if (!hooksInstalled.compareAndSet(false, true)) {
            return;
        }
        try {
            FPAHook.doHook(XClass.getInit(PackageInfo.class, Parcel.class), 0, new FPAHook.FPACallback() {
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
            });
            hookHasSigningCertificate();
            hookCheckSignatures();
            // 与 3.8 发布包对齐：只装上面两个 hook。
            // 4.0 曾额外 hook PackageManager 上全部 getPackageInfo 重载，
            // 实测会让部分应用（com.snda.wifilocating）在 Android 17 上启动卡死，
            // 已改回 3.8 的做法。
            // 摘要/InstallSourceInfo 两个 hook 处理高频路径，默认不装，
            // 仅在 config.json 显式开启 bypass_sign_enhance 时生效。
            if (AppEnv.sign_bypass_enhance) {
                hookPackageManagerGetPackageInfo();
                hookSignatureDigest();
                hookInstallSourceInfo();
            }
            // 确认 hook 真的装上了；成功时也必须留一条记录，
            // 否则无法从日志区分「hook 未生效」与「应用没调用」。
            FPAHook.log0("FPASignBypass", "bypass hooks installed");
            DiagnosticEvents.record("bypass", "signature_hooks_installed", "ok",
                    "mode=hook snapshot=" + describeSnapshot());
        }catch (Exception e){
            // 安装失败时回滚标记，允许后续重试。
            hooksInstalled.set(false);
            FPAHook.log0("FPASignBypass", "signBypassByHooker fail: " + Log.getStackTraceString(e));
            DiagnosticEvents.record("bypass", "signature_hooks_installed", "failed",
                    "error=" + e.getClass().getName() + ": " + e.getMessage());
            enableSignBypass();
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
        hookGetPackageInfoOn(PackageManager.class);
        try {
            hookGetPackageInfoOn(XClass.loadEx("android.app.ApplicationPackageManager"));
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "skip ApplicationPackageManager hook: " + t);
        }
    }

    private static void hookGetPackageInfoOn(Class<?> clazz) {
        if (clazz == null) {
            return;
        }
        for (Method method : clazz.getDeclaredMethods()) {
            String name = method.getName();
            if (!"getPackageInfo".equals(name) && !"getPackageArchiveInfo".equals(name)) {
                continue;
            }
            try {
                FPAHook.doHook(method, 0, param -> {
                    param.proceed();
                    if (param.getResult() instanceof PackageInfo info) {
                        replaceSignature(info);
                    }
                });
            } catch (Throwable t) {
                FPAHook.log0("FPASignBypass", "hook " + clazz.getSimpleName() + "." + name + " failed: " + t);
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


        FPAHook.doHook(XMethod.clz("android.content.pm.PackageParser").ignoreParam().name("generatePackageInfo").get(), 0, new FPAHook.FPACallback() {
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
        });
        hookHasSigningCertificate();
    }

    /**
     * 移植自 XPatch 上游 CheckSignaturesBypass：hook checkSignatures 的
     * (String, String) 与 (int uid, int uid) 两个重载，本包参与比较时直接返回
     * SIGNATURE_MATCH，覆盖安全 SDK 用 checkSignatures 做自校验的路径。
     */
    private static void hookCheckSignatures() {
        Class<?> manager;
        try {
            manager = XClass.loadEx("android.app.ApplicationPackageManager");
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "skip checkSignatures hook: " + t);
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
            FPAHook.doHook(method, 0, new FPAHook.FPACallback() {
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
                FPAHook.doHook(method, 0, new FPAHook.FPACallback() {
                    /**
                     * 处理onHook相关回调。
                     */
                    @Override
                    public void onHook(FPAHook.FPAParam param) throws Throwable {
                        if (isExpectedSigningCertificateQuery(param.args)) {
                            param.setResult(true);
                            return;
                        }
                        param.proceed();
                    }
                });
                FPAHook.log0("FPASignBypass", "hook hasSigningCertificate ok: " + method);
            } catch (Throwable e) {
                FPAHook.log0("FPASignBypass", "hook hasSigningCertificate fail: " + method + " " + Log.getStackTraceString(e));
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
        if ((Integer) args[2] != PackageManager.CERT_INPUT_SHA256) {
            return false;
        }
        return hasSignatureSha256((byte[]) args[1]);
    }

    /**
     * 判断是否存在对应SHA-256证书。
     */
    private static boolean hasSignatureSha256(byte[] expectedSha256) {
        SignatureSnapshot snapshot = snapshot();
        return snapshot != null && snapshot.hasSha256(expectedSha256);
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
        try {
            for (Method method : PackageManager.class.getDeclaredMethods()) {
                if (!"getInstallSourceInfo".equals(method.getName())) {
                    continue;
                }
                FPAHook.doHook(method, 0, new FPAHook.FPACallback() {
                    /**
                     * 处理onHook相关回调。
                     */
                    @Override
                    public void onHook(FPAHook.FPAParam param) throws Throwable {
                        param.proceed();
                        Object info = param.getResult();
                        if (info != null) {
                            replaceSigningInfoField(info, "mInitiatingPackageSigningInfo");
                        }
                    }
                });
            }
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "hook install source failed: " + t);
        }
    }

    /**
     * 把对象指定字段上的 SigningInfo 换成由官方签名重建的实例。
     */
    private static void replaceSigningInfoField(Object target, String fieldName) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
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
        } catch (Throwable ignored) {
            DiagnosticEvents.record("bypass", "install_source_signing_info", "failed",
                    "field=" + fieldName);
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
            // 快照一次性预计算官方签名 DER 与 SHA-256
            final byte[] official = snapshot.firstDer();
            final byte[] officialSha256 = snapshot.firstSha256();
            if (official == null || officialSha256 == null) {
                return;
            }

            FPAHook.doHook(
                    XMethod.clz(MessageDigest.class).name("digest").param(byte[].class).get(), 0,
                    new FPAHook.FPACallback() {
                        /**
                         * 处理onHook相关回调。
                         */
                        @Override
                        public void onHook(FPAHook.FPAParam param) throws Throwable {
                            Object thiz = param.this0;
                            byte[] input = (byte[]) param.args[0];
                            if (thiz instanceof MessageDigest md
                                    && snapshot.matchesDer(input)
                                    && isOfficialSignatureInput(input, official, md)) {
                                // 应用算的是官方签名的指纹，直接返回官方值。
                                param.setResult(officialSha256.clone());
                                return;
                            }
                            param.proceed();
                        }
                    });
        } catch (Throwable t) {
            FPAHook.log0("FPASignBypass", "hook digest failed: " + t);
        }
    }

    /**
     * 判断输入是否为官方签名 DER：长度一致且 ASN.1 SEQUENCE 头特征匹配。
     */
    private static boolean isOfficialSignatureInput(byte[] input, byte[] official, MessageDigest md) {
        if (input == null || official == null) {
            return false;
        }
        String algorithm = md.getAlgorithm();
        if (algorithm == null) {
            return false;
        }
        // 不同 Provider 可能返回 "SHA-256" 或 "SHA256"，统一去掉连字符再判断。
        String normalized = algorithm.toUpperCase(java.util.Locale.ROOT).replace("-", "");
        if (!normalized.contains("SHA256")) {
            return false;
        }
        return input.length == official.length
                && input.length > 4
                && input[0] == 0x30
                && input[1] == official[1]
                && input[3] == official[3];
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
        try (ZipFile zf = new ZipFile(packageInfo.applicationInfo.sourceDir)) {
            var ze = zf.getEntry("fpa/config.json");
            if (ze == null) {
                return;
            }
            String s;
            try (var in = zf.getInputStream(ze)) {
                s = new String(DataUtils.readAllBytes(in));
            }
            JSONObject json = new JSONObject(s);
            String sign = json.optString("sign", "");
            if (sign.isEmpty()) {
                return;
            }
            JSONArray signsArr = new JSONArray(sign);
            Signature[] signs = new Signature[signsArr.length()];
            for (int i = 0; i < signsArr.length(); i++) {
                signs[i] = new Signature(DataUtils.hexToByteArray(signsArr.getString(i)));
            }
            packageInfo.signatures = cloneSignatures(signs);
        } catch (Exception e) {
            // 目标包没打补丁/结构损坏都会走到这里，静默忽略即可，避免刷屏。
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
