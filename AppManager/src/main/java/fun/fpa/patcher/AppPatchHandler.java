package fun.fpa.patcher;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.text.TextUtils;
import android.util.Log;

import com.android.apksig.ApkSigner;
import com.android.apksig.DefaultApkSignerEngine;
import com.android.tools.build.apkzlib.sign.SigningExtension;
import com.android.tools.build.apkzlib.sign.SigningOptions;
import com.android.tools.build.apkzlib.zip.AlignmentRules;
import com.android.tools.build.apkzlib.zip.NestedZip;
import com.android.tools.build.apkzlib.zip.StoredEntry;
import com.android.tools.build.apkzlib.zip.ZFile;
import com.android.tools.build.apkzlib.zip.ZFileOptions;
import com.android.tools.build.apkzlib.utils.SigningBlockUtils;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;

import org.json.JSONArray;
import org.json.JSONObject;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import fun.fpa.BuildConfig;
import fun.fpa.FPAApp;
import fun.fpa.utils.DataUtils;
import fun.fpa.utils.SigningUtils;
import fun.fpa.utils.DocumentHelper;
import fun.fpa.utils.FileUtils;
import fun.fpa.utils.PMUtils;

/**
 * 负责AppPatchHandler相关逻辑。
 */
public class AppPatchHandler {
    private static final String TAG = "AppPatchHandler";
    private static final String[] WRAPPER_NAMES = {"xp89", "xp100", "xp101", "xp102"};
    public static final int STAGE_PREPARE_APK = 1;
    public static final int STAGE_PATCH_MANIFEST = 2;
    public static final int STAGE_READ_SIGNATURE = 3;
    public static final int STAGE_BUILD_TARGET_APK = 4;
    public static final int STAGE_SIGN_SPLIT_APK = 5;

    public static final int STAGE_STATUS_PENDING = 0;
    public static final int STAGE_STATUS_RUNNING = 1;
    public static final int STAGE_STATUS_SUCCESS = 2;
    public static final int STAGE_STATUS_FAILED = 3;

    /**
     * 定义PatchProgressListener相关能力约束。
     */
    public interface PatchProgressListener {
        /**
         * 处理onStageChanged相关回调。
         */
        void onStageChanged(int stage, int status, String detail);
    }

    PatchConfig config;
    private PrintWriter log_print;
    private final PatchProgressListener progressListener;
    private ZipFile zf;
    private int currentStage = STAGE_PREPARE_APK;
    /** 同一个 APK 只解析一次 PackageInfo，避免修补时重复解析整包。 */
    private PackageInfo archiveInfoCache;
    private String archiveInfoPath;
    /** 从旧产物里提取出的临时原始 APK，由调用方在保存导出产物后清理。 */
    private File extractedSourceTmp;

    private PackageInfo getArchiveInfo(String path) {
        if (TextUtils.isEmpty(path)) {
            return null;
        }
        if (archiveInfoCache != null && path.equals(archiveInfoPath)) {
            return archiveInfoCache;
        }
        try {
            PackageManager manager = FPAApp.appContext.getPackageManager();
            PackageInfo info = manager.getPackageArchiveInfo(
                    path,
                    PackageManager.GET_SIGNATURES | PackageManager.GET_SIGNING_CERTIFICATES
            );
            if (info != null) {
                archiveInfoCache = info;
                archiveInfoPath = path;
            }
            return info;
        } catch (Throwable t) {
            Log.w(TAG, "getArchiveInfo failed: " + t);
            return null;
        }
    }

    /**
     * 初始化AppPatchHandler实例。
     */
    public AppPatchHandler(PatchConfig config, PrintWriter log_writer) {
        this(config, log_writer, null);
    }

    /**
     * 初始化AppPatchHandler实例。
     */
    public AppPatchHandler(PatchConfig config, PrintWriter log_writer, PatchProgressListener progressListener) {
        this.log_print = log_writer;
        this.config = config;
        this.progressListener = progressListener;
    }

    /**
     * 启动Patch相关流程。
     */
    public boolean startPatch(){
        log_print.println("开始执行Patch");
        try {
            FPAApp.awaitBackgroundInit();
            // 打包阶段静态校验 engine + type 合法组合，非法直接报错而不是静默改写。
            PatchConfig.validateBypassCombination(config.bypass_sign_engine, config.bypass_sign_type);
            config.bypass_sign_engine = PatchConfig.normalizeBypassEngine(config.bypass_sign_engine);
            log_print.println("过签引擎: " + PatchConfig.describeBypassEngine(config.bypass_sign_engine)
                    + " / " + PatchConfig.describeBypassAlias(config.bypass_sign_engine, config.bypass_sign_type)
                    + " (" + config.bypass_sign_type + ")");
            updateStage(STAGE_PREPARE_APK, STAGE_STATUS_RUNNING, "正在准备 apk");
            reloadSourceApk();
            PackageInfo sourceInfo = getArchiveInfo(config.sourceApkPath);
            if (sourceInfo != null) {
                if (!TextUtils.isEmpty(sourceInfo.packageName)) {
                    config.packageName = sourceInfo.packageName;
                }
                long r_version_code = sourceInfo.getLongVersionCode();
                if (r_version_code > 0) {
                    config.real_version_code = r_version_code;
                }
                logAndroid17LargeScreenWarning(sourceInfo);
            }
            if (TextUtils.isEmpty(config.packageName)) {
                config.packageName = PMUtils.getApkPackageName(FPAApp.appContext, config.sourceApkPath);
            }
            updateStage(STAGE_PREPARE_APK, STAGE_STATUS_SUCCESS, "准备完成");
            zf = new ZipFile(config.sourceApkPath);

            updateStage(STAGE_PATCH_MANIFEST, STAGE_STATUS_RUNNING, "正在修改 AndroidManifest");
            patchAXML();
            updateStage(STAGE_PATCH_MANIFEST, STAGE_STATUS_SUCCESS, "Manifest 修改完成");

            updateStage(STAGE_READ_SIGNATURE, STAGE_STATUS_RUNNING, "正在读取签名信息");
            get_signature();
            updateStage(STAGE_READ_SIGNATURE, STAGE_STATUS_SUCCESS, "签名信息读取完成");

            updateStage(STAGE_BUILD_TARGET_APK, STAGE_STATUS_RUNNING, "正在生成目标 apk");
            if (!config.needsOriginApk()) {
                // 不内嵌原包时无法做嵌套链接，逐条复制。
                writeTargetApkNoNested();
            } else if (checkZipFileIsBase()){
                writeTargetApk();
            }else {
                log_print.println("apk文件不符合预期，将使用整体复制打包方式(文件较大)");
                writeTargetApkNoNested();
            }
            verifyPreservedCustomBlocks();
            updateStage(STAGE_BUILD_TARGET_APK, STAGE_STATUS_SUCCESS, "目标 apk 生成完成");

            if (config.splitApkPaths != null && !config.splitApkPaths.isEmpty()){
                updateStage(STAGE_SIGN_SPLIT_APK, STAGE_STATUS_RUNNING, "正在签名 split apk");
                rebuild_split_apk_signature();
                updateStage(STAGE_SIGN_SPLIT_APK, STAGE_STATUS_SUCCESS, "split apk 签名完成");
            }

            log_print.println("Patch完成");
            return true;
        } catch (Throwable e) {
            markFailure(e);
            logError("Patch失败", e);
            return false;
        } finally {
            // 失败时原实现不会走到 zf.close()，每次失败都泄漏一个打开的 zip。
            if (zf != null) {
                try {
                    zf.close();
                } catch (Exception ignored) {
                }
                zf = null;
            }
        }

    }

    /**
     * 处理reloadSourceApk相关逻辑。
     */
    private void reloadSourceApk() throws IOException {
        log_print.println("正在准备apk...");

        try (ZipFile zf = new ZipFile(config.sourceApkPath)) {
            if(zf.getEntry("fpa/source.apk") == null && zf.getEntry("fpa/core.so") != null){
                // 旧产物或不需要原包副本的档位打的包，里面没有原包，
                // 这种情况下直接用当前这份 APK 作为源，不再要求用户另选原包。
                log_print.println("产物未包含原包副本，将直接在其基础上重新打包");
                return;
            }

            ZipEntry ze = zf.getEntry("fpa/source.apk");
            if (ze != null){
                log_print.println("发现FPA打包过的APP,正在提取原始apk...");
                extractSourceApk(zf, ze);
                log_print.println("原始apk提取完成");
                return;
            }
            ze = zf.getEntry("assets/opatch/origin.apk");
            if (ze != null){
                log_print.println("发现OPatch打包过的APP,正在提取原始apk...");
                extractSourceApk(zf, ze);
                log_print.println("原始apk提取完成");
                return;
            }

            ze = zf.getEntry("assets/lspatch/origin.apk");
            if (ze != null){
                log_print.println("发现lspatch打包过的APP,正在提取原始apk...");
                extractSourceApk(zf, ze);
                log_print.println("原始apk提取完成");
                return;
            }
        }
    }

    /**
     * 把包内嵌的原始 APK 解到缓存并更新源路径（输入输出流都在这里关闭，失败清理半截文件）。
     */
    private void extractSourceApk(ZipFile zf, ZipEntry ze) throws IOException {
        cleanupExtractedSource();
        File tmpFile = File.createTempFile("fpa_source_", ".apk", FPAApp.appContext.getCacheDir());
        try (InputStream in = zf.getInputStream(ze);
             OutputStream out = new FileOutputStream(tmpFile)) {
            DataUtils.copyStream(in, out);
        } catch (Throwable e) {
            //noinspection ResultOfMethodCallIgnored
            tmpFile.delete();
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException(e);
        }
        extractedSourceTmp = tmpFile;
        config.sourceApkPath = tmpFile.getAbsolutePath();
    }

    /** 清理从旧产物提取的临时原始 APK；可在导出成功后重复调用。 */
    public void cleanupExtractedSource() {
        File tmp = extractedSourceTmp;
        extractedSourceTmp = null;
        if (tmp != null) {
            FileUtils.delete(tmp);
        }
    }

    /**
     * 处理rebuild_split_apk_signature相关逻辑。
     */
    private void rebuild_split_apk_signature(){
        log_print.println("正在对split apk进行签名...");
        ArrayList<String> new_split_apk_paths = new ArrayList<>();
        ArrayList<String> failedSplitNames = new ArrayList<>();
        File splitCacheDir = new File(FPAApp.appContext.getCacheDir(), "split_cache");
        if (!splitCacheDir.exists() && !splitCacheDir.mkdirs() && !splitCacheDir.isDirectory()) {
            throw new IllegalStateException("无法创建 split 缓存目录: " + splitCacheDir);
        }
        // 每次签名使用独立目录，保留原 split 文件名（安装器和导出逻辑都依赖文件名），
        // 同时避免输入 split 恰好位于 cache/split_cache 时同路径读写截断，以及并行同名冲突。
        File splitRunDir = new File(splitCacheDir,
                "run_" + System.currentTimeMillis() + "_"
                        + java.util.UUID.randomUUID().toString().substring(0, 8));
        if (!splitRunDir.mkdirs() && !splitRunDir.isDirectory()) {
            throw new IllegalStateException("无法创建 split 输出目录: " + splitRunDir);
        }
        // 密钥库只加载一次；旧实现每个 split 都重新解析一次密钥库。
        final PrivateKey privateKey;
        final X509Certificate certificate;
        try {
            KeyStore keyStore = loadSignatureKeyStore(config.signaturePath);
            KeyStore.PrivateKeyEntry privateKeyEntry = (KeyStore.PrivateKeyEntry) keyStore.getEntry(
                    config.signaturePath.alias,
                    new KeyStore.PasswordProtection(config.signaturePath.aliasKey.toCharArray())
            );
            if (privateKeyEntry == null || privateKeyEntry.getPrivateKey() == null
                    || !(privateKeyEntry.getCertificate() instanceof X509Certificate cert)) {
                throw new IllegalStateException("签名别名不存在或密钥无效: " + config.signaturePath.alias);
            }
            privateKey = privateKeyEntry.getPrivateKey();
            certificate = cert;
        } catch (Exception e) {
            throw new IllegalStateException("读取签名密钥失败: " + e.getMessage(), e);
        }

        List<String> splits = new ArrayList<>(config.splitApkPaths);
        if (splits.size() <= 1) {
            for (String splitPath : splits) {
                try {
                    log_print.println("正在签名 " + new File(splitPath).getName());
                    new_split_apk_paths.add(signSplitApk(splitPath, splitRunDir, privateKey, certificate).getAbsolutePath());
                } catch (Exception e) {
                    failedSplitNames.add(new File(splitPath).getName());
                    logError("对split apk签名失败:" + splitPath, e);
                }
            }
        } else {
            // split 之间互不依赖，最多 4 路并行签名，缩短多 split 应用的修补耗时。
            int threads = Math.min(4, splits.size());
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            List<Future<String>> futures = new ArrayList<>(splits.size());
            try {
                for (String splitPath : splits) {
                    log_print.println("正在签名 " + new File(splitPath).getName());
                    futures.add(pool.submit(() ->
                            signSplitApk(splitPath, splitRunDir, privateKey, certificate).getAbsolutePath()));
                }
                for (int i = 0; i < futures.size(); i++) {
                    String splitPath = splits.get(i);
                    try {
                        new_split_apk_paths.add(futures.get(i).get());
                    } catch (ExecutionException e) {
                        failedSplitNames.add(new File(splitPath).getName());
                        Throwable cause = e.getCause() != null ? e.getCause() : e;
                        logError("对split apk签名失败:" + splitPath,
                                cause instanceof Exception ex ? ex : new Exception(cause));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("split apk 签名被中断", e);
                    }
                }
            } finally {
                pool.shutdownNow();
            }
        }

        if (!failedSplitNames.isEmpty()) {
            throw new IllegalStateException("以下 split apk 签名失败: " + TextUtils.join(", ", failedSplitNames));
        }

        config.splitApkPaths = new_split_apk_paths;
        log_print.println("split apk签名完成");
    }

    private File signSplitApk(String splitApkPath, File splitCacheDir,
                              PrivateKey privateKey, X509Certificate certificate) throws Exception {
        File inputApk = new File(splitApkPath);
        File tempSignedApk = new File(splitCacheDir, inputApk.getName());
        if (inputApk.getCanonicalFile().equals(tempSignedApk.getCanonicalFile())) {
            throw new IOException("split 签名输入输出路径相同: " + splitApkPath);
        }
        DefaultApkSignerEngine.SignerConfig signerConfig =
                new DefaultApkSignerEngine.SignerConfig.Builder(
                        "CERT", privateKey, Collections.singletonList(certificate))
                        .build();
        ApkSigner signer = new ApkSigner.Builder(
                new DefaultApkSignerEngine.Builder(ImmutableList.of(signerConfig), 29)
                        .setOtherSignersSignaturesPreserved(false)
                        .setV1SigningEnabled(true)
                        .setV2SigningEnabled(true)
                        .setV3SigningEnabled(true)
                        .setCreatedBy("1.0 (Android)")
                        .build())
                .setInputApk(new File(splitApkPath))
                .setOutputApk(tempSignedApk)
                .build();
        signer.sign();
        return tempSignedApk;
    }

    private static final ZFileOptions Z_FILE_OPTIONS = new ZFileOptions().setAlignmentRule(AlignmentRules.compose(
            // resources.arsc 在 R+ 上要求 4 字节对齐（配合 STORED 才能被直接映射）
            AlignmentRules.constantForSuffix("resources.arsc", 4),
            AlignmentRules.constantForSuffix(".so", 4096),
            AlignmentRules.constantForSuffix("fpa/source.apk", 4096)
    ));

    /**
     * 处理checkZipFileIsBase相关逻辑。
     */
    private boolean checkZipFileIsBase(){
        log_print.println("正在检测原始apk文件...");
        try (var result = ZFile.openReadOnly(new File(config.sourceApkPath))){
            return true;
        }catch (Exception e){
            return false;
        }
    }

    /**
     * 打开RequiredExtraResource相关内容。
     */
    private InputStream openRequiredExtraResource(String relativePath) throws IOException {
        InputStream inputStream = AppPatchHandler.class.getClassLoader().getResourceAsStream(relativePath);
        if (inputStream == null) {
            throw new IOException("缺少内置打包资源: " + relativePath);
        }
        return inputStream;
    }

    /**
     * 判断是否为原 APK 里的旧签名文件，重签时需要剔除。
     */
    private boolean isOldSignatureEntry(String entryName) {
        if (!entryName.startsWith("META-INF/")) {
            return false;
        }
        return entryName.endsWith(".SF")
                || entryName.endsWith(".MF")
                || entryName.endsWith(".RSA")
                || entryName.endsWith(".DSA")
                || entryName.endsWith(".EC");
    }

    /**
     * 处理addBundledWrapperPayloads相关逻辑。
     */
    private void addBundledWrapperPayloads(ZFile target) throws IOException {
        for (String wrapperName : WRAPPER_NAMES) {
            String entryName = "extra/" + wrapperName + ".dex";
            String targetName = "fpa/" + wrapperName + ".dex";
            try (InputStream inputStream = openRequiredExtraResource(entryName)) {
                target.add(targetName, inputStream);
            }
        }
    }

    /**
     * 写入TargetApkNoNested相关内容。
     */
    private void writeTargetApkNoNested() throws Exception {
        log_print.println("正在加载原始apk中...");
        FileUtils.delete(new File(config.targetApkPath));
        ZFile target = ZFile.openReadWrite(new File(config.targetApkPath),Z_FILE_OPTIONS);
        boolean closed = false;
        try {
        //获取key签名
        var keyStore = loadSignatureKeyStore(config.signaturePath);

        var privateKeyEntry =  (KeyStore.PrivateKeyEntry) keyStore.getEntry(config.signaturePath.alias, new KeyStore.PasswordProtection(config.signaturePath.aliasKey.toCharArray()));
        new SigningExtension(SigningOptions.builder()
                .setMinSdkVersion(29)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setExtraSigningBlocks(ImmutableMap.copyOf(
                        SigningBlockUtils.extractCustomBlocks(new File(config.sourceApkPath))))
                .setCertificates((X509Certificate) privateKeyEntry.getCertificate())
                .setKey(privateKeyEntry.getPrivateKey())
                .build()).register(target);

        log_print.println("写出FPA加载组件中...");
        String configJson = generateConfigJson();
        target.add("fpa/config.json", new ByteArrayInputStream(configJson.getBytes()));

        addHookCorePayloads(target);

        if (!TextUtils.isEmpty(config.extra_app_apk_path)){
            try (InputStream ins = new FileInputStream(config.extra_app_apk_path)) {
                target.add("fpa/o_app.apk", ins);
            }
        }

        try (InputStream ins = openRequiredExtraResource("extra/core.dex")) {
            target.add("fpa/core.dex", ins);
        }
        try (InputStream ins = openRequiredExtraResource("extra/core.so")) {
            target.add("fpa/core.so", ins);
        }

        addBundledWrapperPayloads(target);

        try (InputStream ins = new ByteArrayInputStream(config.packageName.getBytes())) {
            target.add("fpa/pkg", ins);
        }

        addEmbeddedModules(target);

        log_print.println("正在写出目标apk...");
        target.add("AndroidManifest.xml", new ByteArrayInputStream(config.patched_axml));

        try (ZipFile zf = new ZipFile(config.sourceApkPath)) {
            var zes = zf.entries();
            while (zes.hasMoreElements()){
                ZipEntry ze = zes.nextElement();
                String name = ze.getName();
                if (target.get(name) != null) continue;
                if (name.equals("AndroidManifest.xml")) continue;
                if (isOldSignatureEntry(name)) continue;
                try (InputStream source_in = zf.getInputStream(ze)) {
                    // 必须保持原条目的存储方式：resources.arsc 等条目在 R+ 上
                    // 要求 STORED 且 4 字节对齐，重压缩会导致安装被拒。
                    target.add(ze.getName(), source_in, ze.getMethod() != ZipEntry.STORED);
                }
            }
        }

        if (config.needsOriginApk()) {
            try (InputStream source_ins = new FileInputStream(config.sourceApkPath)) {
                target.add("fpa/source.apk", source_ins);
            }
        }

        try (InputStream stub = openRequiredExtraResource("extra/app_stub.dex")) {
            addDexAtFirstFreeSlot(target, null, stub);
        }
        if (config.inject_file_provider){
            try (InputStream fpDex = new FileInputStream(FPAApp.fp_path)) {
                addDexAtFirstFreeSlot(target, null, fpDex);
            }
            try (InputStream fp = new FileInputStream(FPAApp.fp_path)) {
                target.add("fpa/fp", fp);
            }
        }

        target.realign();
        target.close();
        closed = true;
        log_print.println("成功写出apk");
        } finally {
            if (!closed) {
                try {
                    target.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }
    /**
     * 写入TargetApk相关内容。
     */
    private void writeTargetApk() throws Exception {
        log_print.println("正在加载原始apk中...");
        FileUtils.delete(new File(config.targetApkPath));
        ZFile target = null;
        NestedZip source = null;
        boolean targetClosed = false;
        try {
            target = ZFile.openReadWrite(new File(config.targetApkPath), Z_FILE_OPTIONS);
            source = target.addNestedZip(file -> "fpa/source.apk", new File(config.sourceApkPath), false);

            //获取key签名
            KeyStore keyStore = loadSignatureKeyStore(config.signaturePath);
            var privateKeyEntry = (KeyStore.PrivateKeyEntry) keyStore.getEntry(config.signaturePath.alias, new KeyStore.PasswordProtection(config.signaturePath.aliasKey.toCharArray()));
            new SigningExtension(SigningOptions.builder()
                    .setMinSdkVersion(29)
                    .setV1SigningEnabled(true)
                    .setV2SigningEnabled(true)
                    .setV3SigningEnabled(true)
                    .setExtraSigningBlocks(ImmutableMap.copyOf(
                            SigningBlockUtils.extractCustomBlocks(new File(config.sourceApkPath))))
                    .setCertificates((X509Certificate) privateKeyEntry.getCertificate())
                    .setKey(privateKeyEntry.getPrivateKey())
                    .build()).register(target);

            log_print.println("写出FPA加载组件中...");
            String configJson = generateConfigJson();
            target.add("fpa/config.json", new ByteArrayInputStream(configJson.getBytes()));

            addHookCorePayloads(target);

            try (InputStream ins = openRequiredExtraResource("extra/core.dex")) {
                target.add("fpa/core.dex", ins);
            }
            try (InputStream ins = openRequiredExtraResource("extra/core.so")) {
                target.add("fpa/core.so", ins);
            }

            addBundledWrapperPayloads(target);

            try (InputStream ins = new ByteArrayInputStream(config.packageName.getBytes())) {
                target.add("fpa/pkg", ins);
            }

            addEmbeddedModules(target);

            if (!TextUtils.isEmpty(config.extra_app_apk_path)){
                try (InputStream ins = new FileInputStream(config.extra_app_apk_path)) {
                    target.add("fpa/o_app.apk", ins);
                }
            }

            log_print.println("正在写出目标apk...");
            target.add("AndroidManifest.xml", new ByteArrayInputStream(config.patched_axml));

            for (StoredEntry entry : source.entries()) {
                String name = entry.getCentralDirectoryHeader().getName();
                if (target.get(name) != null) continue;
                if (name.equals("AndroidManifest.xml")) continue;
                if (isOldSignatureEntry(name)) continue;
                source.addFileLink(name, name);
            }

            try (InputStream stub = openRequiredExtraResource("extra/app_stub.dex")) {
                addDexAtFirstFreeSlot(target, source, stub);
            }
            if (config.inject_file_provider){
                try (InputStream fpDex = new FileInputStream(FPAApp.fp_path)) {
                    addDexAtFirstFreeSlot(target, source, fpDex);
                }
                try (InputStream fp = new FileInputStream(FPAApp.fp_path)) {
                    target.add("fpa/fp", fp);
                }
            }
            target.realign();
            target.close();
            targetClosed = true;
            source.close();
            source = null;
            log_print.println("成功写出apk");
        } finally {
            if (source != null) {
                try {
                    source.close();
                } catch (Throwable ignored) {
                }
            }
            if (target != null && !targetClosed) {
                try {
                    target.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }
    /**
     * 处理patchAXML相关逻辑。
     */
    private void patchAXML() throws Exception {
        log_print.println("正在patch axml");

        ZipEntry ze = zf.getEntry("AndroidManifest.xml");
        if(ze == null){
            throw new IllegalArgumentException("AndroidManifest.xml 不存在");
        }

        Document doc = DocumentHelper.fromBytes(DataUtils.readAllBytes(zf.getInputStream(ze)));

        // Android 17 大屏：检查目标应用是否还声明了被 API 37 忽略的开发者 opt-out。
        checkManifestLargeScreenOptOut(doc);

        //修改appComponentFactory以实现数据初始化
        Element root = doc.getDocumentElement();
        root.setAttribute("android:versionCode", String.valueOf(config.patch_version_code));

        NodeList nodeList = root.getElementsByTagName("application");
        Element applicationElement = (Element) nodeList.item(0);

        // 所有档位都走 AppEntry 工厂注入，再由它委派回目标应用原本的工厂。
        config.old_appComponentName = applicationElement.getAttribute("android:appComponentFactory");
        applicationElement.setAttribute("android:appComponentFactory", "fpa.AppEntry");

        // 独立模式不声明 fun.fpa 的可见性：补丁包要能装在没有管理器的设备上，
        // 也不必让系统/Q 过滤逻辑知道它和框架有关系。
        if (!config.standalone) {
            NodeList queriesList = root.getElementsByTagName("queries");
            Element queriesElement;
            if (queriesList.getLength() > 0) {
                queriesElement = (Element) queriesList.item(0);
            } else {
                queriesElement = doc.createElement("queries");
                root.appendChild(queriesElement);
            }
            // 重复声明同一个 package 会让部分系统的包解析器报错，先查重。
            boolean alreadyDeclared = false;
            NodeList declared = queriesElement.getElementsByTagName("package");
            for (int i = 0; i < declared.getLength(); i++) {
                Element p = (Element) declared.item(i);
                if (BuildConfig.APPLICATION_ID.equals(p.getAttribute("android:name"))) {
                    alreadyDeclared = true;
                    break;
                }
            }
            if (!alreadyDeclared) {
                Element packageElement = doc.createElement("package");
                packageElement.setAttribute("android:name", BuildConfig.APPLICATION_ID);
                queriesElement.appendChild(packageElement);
            }
        }

        //注入文件提供器需要的XML数据
        if (config.inject_file_provider){
            Element mt_wakeup = doc.createElement("activity");
            mt_wakeup.setAttribute("android:name", "bin.mt.file.content.MTDataFilesWakeUpActivity");
            mt_wakeup.setAttribute("android:exported", "true");
            mt_wakeup.setAttribute("android:taskAffinity", config.packageName+".MTDataFilesWakeUp");
            mt_wakeup.setAttribute("android:excludeFromRecents", "true");
            mt_wakeup.setAttribute("android:noHistory", "true");
            applicationElement.appendChild(mt_wakeup);

            Element provider = doc.createElement("provider");
            provider.setAttribute("android:name", "bin.mt.file.content.MTDataFilesProvider");
            provider.setAttribute("android:permission", "android.permission.MANAGE_DOCUMENTS");
            provider.setAttribute("android:exported", "true");
            provider.setAttribute("android:authorities", config.packageName+".MTDataFilesProvider");
            provider.setAttribute("android:grantUriPermissions", "true");
            Element intentFilter = doc.createElement("intent-filter");
            Element action = doc.createElement("action");
            action.setAttribute("android:name", "android.content.action.DOCUMENTS_PROVIDER");
            intentFilter.appendChild(action);
            provider.appendChild(intentFilter);
            applicationElement.appendChild(provider);
        }


        //写出XML数据
        config.patched_axml = DocumentHelper.toBytes(doc);

        log_print.println("patch axml完成");
    }
    /**
     * 获取_signature相关信息。
     */
    private void get_signature() throws IOException {
        if (config.bypass_sign_type == 0) {
            return;
        }
        String apkPath = TextUtils.isEmpty(config.extra_app_apk_path)
                ? config.sourceApkPath : config.extra_app_apk_path;
        log_print.println("正在获取App签名信息...");

        PackageInfo info = getArchiveInfo(apkPath);
        if (info == null) {
            throw new IOException("无法解析 APK 以读取签名: " + apkPath);
        }
        Signature[] signs = collectApkSignatures(info);
        if (signs.length == 0) {
            throw new IOException("未能读取 APK 签名: " + apkPath);
        }

        JSONArray signArr = new JSONArray();
        for (Signature sign : signs) {
            log_print.println("Signature对象签名字节长度:" + sign.toByteArray().length);
            signArr.put(DataUtils.byteArrayToHex(sign.toByteArray()));
        }
        config.old_sign = signArr.toString();
    }

    /**
     * 优先用 SigningInfo，读不到再回退旧的 signatures 字段；
     * 原实现直接取 info.signatures，Android 14+ 上可能为 null 导致 NPE。
     */
    private static Signature[] collectApkSignatures(PackageInfo info) {
        Signature[] signs = null;
        if (info.signingInfo != null) {
            // 只取当前 APK 实际签名者；getSigningCertificateHistory() 会包含密钥轮换前的旧证书，
            // 写进 config.old_sign 会让过签签名集合混入历史证书。
            signs = info.signingInfo.getApkContentsSigners();
        }
        if ((signs == null || signs.length == 0) && info.signatures != null) {
            signs = info.signatures;
        }
        return signs == null ? new Signature[0] : signs;
    }
    /**
     * 按 JKS → PKCS12 → BKS 依次尝试加载签名密钥库，兼容用户导入的各种格式与内置的 PKCS12。
     */
    private static KeyStore loadSignatureKeyStore(SignConfig signature) throws Exception {
        return SigningUtils.loadKeyStore(signature.path, signature.key);
    }

    /**
     * 写入 hook core 的 native 库与 dex。流用 try-with-resources 成对关闭，
     * 避免 dex 流泄漏（原实现只关了 so 的流）。
     */
    private void addHookCorePayloads(ZFile target) throws IOException {
        String soName;
        String dexName;
        if (config.hook_core == PatchConfig.HOOK_CORE_LSPLANT){
            soName = "extra/lsplant.so";
            dexName = "extra/lsplant.dex";
        }else if (config.hook_core == PatchConfig.HOOK_CORE_PINE){
            soName = "extra/pine.so";
            dexName = "extra/pine.dex";
        }else if (config.hook_core == PatchConfig.HOOK_CORE_LSPLANT_NOINLINE){
            soName = "extra/lsplantnoline.so";
            dexName = "extra/lsplantnoline.dex";
        }else {
            throw new IllegalStateException("不应该执行到这里");
        }
        try (InputStream so = openRequiredExtraResource(soName);
             InputStream dex = openRequiredExtraResource(dexName)) {
            target.add("fpa/hook_core.so", so);
            target.add("fpa/hook_core.dex", dex);
        }
    }

    /**
     * 把 dex 追加到第一个空闲的 classesN.dex 槽位。
     * 注意必须连续占位：中间留空会让 ART 只加载到空缺前一个 dex。
     */
    private static void addDexAtFirstFreeSlot(ZFile target, NestedZip source, InputStream input) throws IOException {
        for (int i = 2; i < 99; i++) {
            String name = "classes" + i + ".dex";
            if (target.get(name) == null && (source == null || source.get(name) == null)) {
                target.add(name, input);
                return;
            }
        }
        throw new IOException("没有空闲的 classesN.dex 槽位");
    }

    /**
     * 处理generateConfigJson相关逻辑。
     */
    /**
     * 把选中的模块打进补丁包：模块 APK 放 fpa/modules/，清单写 fpa/modules.json。
     * 运行时由 EmbeddedModuleProvider 解包后加载，不再依赖管理器的外部文件。
     */
    private void addEmbeddedModules(ZFile target) throws Exception {
        List<PatchConfig.EmbeddedModule> modules = config.embeddedModules;
        // 内置模块只对独立模式有意义：管理器模式下模块由管理器下发，写进来纯属让包变大。
        if (!config.standalone || modules == null || modules.isEmpty()) {
            return;
        }
        JSONArray manifest = new JSONArray();
        for (PatchConfig.EmbeddedModule module : modules) {
            if (module == null || TextUtils.isEmpty(module.packageName) || TextUtils.isEmpty(module.apkPath)) {
                continue;
            }
            File moduleApk = new File(module.apkPath);
            if (!moduleApk.isFile()) {
                // 模块被卸载或路径变了就跳过，不让整次更新失败
                log_print.println("内置模块不存在，已跳过: " + module.packageName);
                continue;
            }
            String entryName = "fpa/modules/" + module.packageName + ".apk";
            try (InputStream moduleIn = new FileInputStream(moduleApk)) {
                target.add(entryName, moduleIn);
            }
            JSONObject item = new JSONObject();
            item.put("packageName", module.packageName);
            item.put("entry", entryName);
            item.put("useApiLevel", module.apiLevel);
            item.put("versionName", "");
            manifest.put(item);
            log_print.println("内置模块: " + module.packageName);
        }
        if (manifest.length() > 0) {
            target.add("fpa/modules.json", new ByteArrayInputStream(manifest.toString().getBytes()));
            log_print.println("已内置模块 " + manifest.length() + " 个");
        }
    }

    private String generateConfigJson(){
        try {
            JSONObject configJson = new JSONObject();
            configJson.put("hook_core", config.hook_core);
            configJson.put("app_component_name", config.old_appComponentName);
            configJson.put("sign", config.old_sign);
            configJson.put("ver", BuildConfig.VERSION_CODE);
            configJson.put("build_nonce", BuildConfig.BUILD_NONCE);
            configJson.put("bypass_sign_engine", config.bypass_sign_engine);
            configJson.put("bypass_sign_type", config.bypass_sign_type);
            configJson.put("bypass_sign_alias",
                    PatchConfig.describeBypassAlias(config.bypass_sign_engine, config.bypass_sign_type));
            configJson.put("bypass_sign_enhance_mode",
                    PatchConfig.normalizeBypassEnhanceMode(config.bypass_sign_enhance_mode));
            configJson.put("app_application_name", config.old_application_name);
            configJson.put("dynamic_mode", config.useDynamicLoader);
            configJson.put("fp", config.inject_file_provider);
            configJson.put("real_version_code", config.real_version_code);
            configJson.put("standalone", config.standalone);
            return configJson.toString();
        }catch (Exception ignored){ }
        throw new IllegalStateException("不应该执行到这里");
    }

    /**
     * 更新Stage相关状态。
     */
    private void updateStage(int stage, int status, String detail) {
        if (status == STAGE_STATUS_RUNNING) {
            currentStage = stage;
        }
        if (progressListener != null) {
            progressListener.onStageChanged(stage, status, detail);
        }
    }

    /**
     * 处理markFailure相关逻辑。
     */
    private void markFailure(Throwable exception) {
        String detail = exception == null ? "未知错误" : exception.getMessage();
        if (TextUtils.isEmpty(detail) && exception != null) {
            detail = exception.getClass().getSimpleName();
        }
        updateStage(currentStage, STAGE_STATUS_FAILED, detail);
    }

    /**
     * 同时输出错误到界面日志和 logcat。
     */
    private void logError(String message, Throwable exception) {
        if (exception == null) {
            log_print.println(message);
            Log.e(TAG, message);
            return;
        }
        log_print.println(message + ":\n" + Log.getStackTraceString(exception));
        Log.e(TAG, message, exception);
    }

    /**
     * Android 17 大屏检测：目标应用 targetSdk >= 37 或在 Manifest 中保留了
     * screenOrientation / resizeableActivity / minAspectRatio / maxAspectRatio 时，
     * 在修补日志中给出明确提示（API 37 起这些开发者 opt-out 在大屏上被忽略）。
     */
    private void logAndroid17LargeScreenWarning(PackageInfo sourceInfo) {
        if (sourceInfo == null || sourceInfo.applicationInfo == null) {
            return;
        }
        int targetSdk = sourceInfo.applicationInfo.targetSdkVersion;
        if (targetSdk >= 37) {
            log_print.println("Android 17 大屏提示: 目标应用 targetSdk=" + targetSdk
                    + "，系统会忽略固定方向/不可调整大小等 opt-out；如在大屏或折叠屏出现布局异常，属于目标应用自身未完成 API 37 大屏适配。");
        }
    }

    /** 解析 AndroidManifest 检查被 API 37 忽略的开发者 opt-out 属性。 */
    private void checkManifestLargeScreenOptOut(Document doc) {
        try {
            String[] attrs = {
                    "android:screenOrientation", "android:resizeableActivity",
                    "android:minAspectRatio", "android:maxAspectRatio"
            };
            List<String> found = new ArrayList<>();
            NodeList activities = doc.getElementsByTagName("activity");
            for (int i = 0; i < activities.getLength(); i++) {
                if (!(activities.item(i) instanceof Element activity)) continue;
                for (String attr : attrs) {
                    String value = activity.getAttribute(attr);
                    if (!TextUtils.isEmpty(value)) {
                        String name = activity.getAttribute("android:name");
                        String item = name + ":" + attr.replace("android:", "") + "=" + value;
                        if (!found.contains(item)) found.add(item);
                        if (found.size() >= 12) break;
                    }
                }
                if (found.size() >= 12) break;
            }
            NodeList apps = doc.getElementsByTagName("application");
            if (apps.getLength() > 0 && apps.item(0) instanceof Element app) {
                for (String attr : attrs) {
                    String value = app.getAttribute(attr);
                    if (!TextUtils.isEmpty(value)) {
                        String item = "application:" + attr.replace("android:", "") + "=" + value;
                        if (!found.contains(item)) found.add(item);
                    }
                }
            }
            if (!found.isEmpty()) {
                log_print.println("Android 17 大屏提示: 目标 Manifest 包含 API 37 将忽略的开发者 opt-out -> "
                        + String.join(", ", found)
                        + "；大屏/折叠屏可能按系统强制 resize 显示，属于预期行为。");
            }
        } catch (Throwable t) {
            log_print.println("Android 17 大屏检查跳过: " + t);
        }
    }

    /**
     * 打包完成后校验 APK Signing Block 中的渠道块（0x71777777 / 0x71777775）是否原样保留。
     * 原包没有这些块时视为正常；原包有而产物丢失/变化则直接判定打包失败。
     */
    private void verifyPreservedCustomBlocks() throws IOException {
        try {
            File source = new File(config.sourceApkPath);
            File target = new File(config.targetApkPath);
            Map<Integer, byte[]> expected = SigningBlockUtils.extractCustomBlocks(source);
            if (expected.isEmpty()) {
                log_print.println("签名块校验: 原包无 0x71777777/0x71777775 渠道块，跳过");
                return;
            }
            Map<Integer, byte[]> actual = SigningBlockUtils.extractCustomBlocks(target);
            for (Map.Entry<Integer, byte[]> entry : expected.entrySet()) {
                byte[] got = actual.get(entry.getKey());
                if (got == null || !java.util.Arrays.equals(entry.getValue(), got)) {
                    throw new IOException("APK Signing Block 渠道块丢失或被改写: id=0x"
                            + Integer.toHexString(entry.getKey()));
                }
            }
            log_print.println("签名块校验通过: 保留渠道块 " + expected.size() + " 个");
        } catch (IOException e) {
            throw e;
        } catch (Throwable t) {
            // 没有 Signing Block / 旧包解析失败不阻断；只记录。
            log_print.println("签名块校验跳过: " + t);
        }
    }
}
