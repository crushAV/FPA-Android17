#include <jni.h>
#include <android/log.h>
#include "string"


#include <unistd.h>

#include <linux/seccomp.h>
#include <linux/filter.h>
#include <sys/prctl.h>
#include <asm-generic/fcntl.h>
#include <fcntl.h>
#include <algorithm>
#include <ctime>

#include "sign_bypass.h"
#include "linux_syscall_support.h"
#include "zip_helper.h"
#include "md5.h"
#include "native_diag.h"

#define PROT_READ      0x1
#define PROT_WRITE     0x2
#define PROT_EXEC      0x4
#define PROT_NONE      0x0

#define MAP_SHARED     0x01
#define MAP_PRIVATE    0x02

#ifndef MAP_FAILED
#define MAP_FAILED     ((void*) -1)
#endif
#define MAP_FIXED      0x10
#define MAP_ANONYMOUS  0x20

#ifndef FPA_EXPECTED_SIGN_CERT_SHA256
#define FPA_EXPECTED_SIGN_CERT_SHA256 ""
#endif

// 管理器自身的包名，用于校验自身签名。诊断版等衍生包名通过编译参数注入。
#ifndef FPA_MANAGER_PACKAGE_NAME
#define FPA_MANAGER_PACKAGE_NAME "fun.fpa"
#endif

static std::string sha256Hex(JNIEnv *env, jbyteArray data) {
    jclass digestClass = env->FindClass("java/security/MessageDigest");
    if (digestClass == nullptr) {
        return {};
    }
    jmethodID getInstance = env->GetStaticMethodID(
            digestClass, "getInstance", "(Ljava/lang/String;)Ljava/security/MessageDigest;");
    if (getInstance == nullptr) {
        return {};
    }
    jstring algorithm = env->NewStringUTF("SHA-256");
    jobject digest = env->CallStaticObjectMethod(digestClass, getInstance, algorithm);
    env->DeleteLocalRef(algorithm);
    if (env->ExceptionCheck() || digest == nullptr) {
        env->ExceptionClear();
        return {};
    }
    jmethodID doDigest = env->GetMethodID(digestClass, "digest", "([B)[B");
    if (doDigest == nullptr) {
        return {};
    }
    auto digestBytes = (jbyteArray) env->CallObjectMethod(digest, doDigest, data);
    if (env->ExceptionCheck() || digestBytes == nullptr) {
        env->ExceptionClear();
        return {};
    }
    jsize length = env->GetArrayLength(digestBytes);
    jbyte *bytes = env->GetByteArrayElements(digestBytes, nullptr);
    static const char hexChars[] = "0123456789abcdef";
    std::string result;
    result.reserve(static_cast<size_t>(length) * 2);
    for (jsize i = 0; i < length; ++i) {
        auto value = static_cast<unsigned char>(bytes[i]);
        result.push_back(hexChars[value >> 4]);
        result.push_back(hexChars[value & 0x0f]);
    }
    env->ReleaseByteArrayElements(digestBytes, bytes, JNI_ABORT);
    return result;
}

__attribute__((visibility("hidden")))
bool check_fpa_signature(JNIEnv *env) {
    if (std::string(FPA_EXPECTED_SIGN_CERT_SHA256).empty()) {
        return false;
    }
    jclass appEnvClass = env->FindClass("fpa/hook/AppEnv");
    if (appEnvClass == nullptr) {
        env->ExceptionClear();
        return false;
    }

    // 独立模式的授权边界就是补丁包本身，运行设备上不要求安装管理器。
    // 原逻辑在这里查询 fun.fpa 的签名，查不到就返回 false，随后 JNI_OnLoad
    // 安装“杀掉所有系统调用”的 seccomp 过滤器，表现为启动黑屏/进程反复重启。
    jfieldID standaloneField = env->GetStaticFieldID(appEnvClass, "standalone", "Z");
    if (standaloneField != nullptr && env->GetStaticBooleanField(appEnvClass, standaloneField)) {
        __android_log_print(ANDROID_LOG_INFO, "FPA",
                            "standalone build: skip manager signature check");
        return true;
    }
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return false;
    }
    // 加固壳前阶段还没有 Context，无法读取管理器签名；此时若按失败处理会在 JNI_OnLoad
    // 安装 SECCOMP_RET_KILL 过滤器，表现为 core.so 加载后进程立即闪退。
    jfieldID preShellField = env->GetStaticFieldID(appEnvClass, "preShellActive", "Z");
    if (preShellField != nullptr && env->GetStaticBooleanField(appEnvClass, preShellField)) {
        __android_log_print(ANDROID_LOG_INFO, "FPA",
                            "pre-shell phase: skip manager signature check");
        return true;
    }
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return false;
    }

    jfieldID contextField = env->GetStaticFieldID(
            appEnvClass, "appContext", "Landroid/content/Context;");
    if (contextField == nullptr) {
        return false;
    }
    jobject appContext = env->GetStaticObjectField(appEnvClass, contextField);
    if (env->ExceptionCheck() || appContext == nullptr) {
        env->ExceptionClear();
        return false;
    }

    jclass contextClass = env->FindClass("android/content/Context");
    if (contextClass == nullptr) {
        return false;
    }
    jmethodID getPackageManager = env->GetMethodID(
            contextClass, "getPackageManager", "()Landroid/content/pm/PackageManager;");
    if (getPackageManager == nullptr) {
        return false;
    }
    jobject packageManager = env->CallObjectMethod(appContext, getPackageManager);
    if (env->ExceptionCheck() || packageManager == nullptr) {
        env->ExceptionClear();
        return false;
    }

    jclass packageManagerClass = env->FindClass("android/content/pm/PackageManager");
    if (packageManagerClass == nullptr) {
        return false;
    }
    jmethodID getPackageInfoAsUser = env->GetMethodID(
            packageManagerClass, "getPackageInfoAsUser",
            "(Ljava/lang/String;II)Landroid/content/pm/PackageInfo;");
    if (getPackageInfoAsUser == nullptr) {
        return false;
    }
    jstring packageName = env->NewStringUTF(FPA_MANAGER_PACKAGE_NAME);
    // PackageManager.GET_SIGNING_CERTIFICATES
    jobject packageInfo = env->CallObjectMethod(
            packageManager, getPackageInfoAsUser, packageName, 0x08000000, 0);
    env->DeleteLocalRef(packageName);
    if (env->ExceptionCheck() || packageInfo == nullptr) {
        env->ExceptionClear();
        return false;
    }

    jclass packageInfoClass = env->FindClass("android/content/pm/PackageInfo");
    if (packageInfoClass == nullptr) {
        return false;
    }
    jfieldID signingInfoField = env->GetFieldID(
            packageInfoClass, "signingInfo", "Landroid/content/pm/SigningInfo;");
    if (signingInfoField == nullptr) {
        return false;
    }
    jobject signingInfo = env->GetObjectField(packageInfo, signingInfoField);
    if (env->ExceptionCheck() || signingInfo == nullptr) {
        env->ExceptionClear();
        return false;
    }

    jclass signingInfoClass = env->FindClass("android/content/pm/SigningInfo");
    if (signingInfoClass == nullptr) {
        return false;
    }
    jmethodID getSigners = env->GetMethodID(
            signingInfoClass, "getApkContentsSigners", "()[Landroid/content/pm/Signature;");
    if (getSigners == nullptr) {
        return false;
    }
    auto signers = (jobjectArray) env->CallObjectMethod(signingInfo, getSigners);
    if (env->ExceptionCheck() || signers == nullptr || env->GetArrayLength(signers) == 0) {
        env->ExceptionClear();
        return false;
    }

    jobject signer = env->GetObjectArrayElement(signers, 0);
    if (env->ExceptionCheck() || signer == nullptr) {
        env->ExceptionClear();
        return false;
    }
    jclass signatureClass = env->FindClass("android/content/pm/Signature");
    if (signatureClass == nullptr) {
        return false;
    }
    jmethodID toByteArray = env->GetMethodID(signatureClass, "toByteArray", "()[B");
    if (toByteArray == nullptr) {
        return false;
    }
    auto certificate = (jbyteArray) env->CallObjectMethod(signer, toByteArray);
    if (env->ExceptionCheck() || certificate == nullptr) {
        env->ExceptionClear();
        return false;
    }

    std::string actual = sha256Hex(env, certificate);
    return !actual.empty() && actual == FPA_EXPECTED_SIGN_CERT_SHA256;
}

__attribute__((visibility("hidden")))
std::string getCurrentCmdline() {
    std::string cmdline;
    char buf[1024]{};
    auto fd = open("/proc/self/cmdline", O_RDONLY);
    if (fd < 0) {
        return cmdline;
    }
    auto len = read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (len > 0) {
        buf[len] = '\0';
        cmdline = std::string(buf);
    }
    return cmdline;
}

__attribute__((visibility("hidden")))
void crashWithSignatureVerifyCode() {
    struct sock_filter filter[] = {
            BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_KILL),
    };

    struct sock_fprog prog = {
            .len = (unsigned short)(sizeof(filter)/sizeof(filter[0])),
            .filter = filter,
    };

    prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0);
    prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &prog);
}



extern "C" jboolean do_io_redirect_np_minimal(JNIEnv*, jclass, jstring, jstring);
extern "C" jboolean fpa_refresh_seccomp_module_ranges(JNIEnv*, jclass);
extern "C" void do_set_native_log_path(JNIEnv*, jclass, jstring);

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    JNIEnv *env;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
        return -1;
    }

    jclass hooker_clz = env->FindClass("fpa/core/NativeCalls");
    if (hooker_clz == nullptr) {
        return -1;
    }
    
    JNINativeMethod methods[] = {
            {"enable_io_redirect", "(Ljava/lang/String;Ljava/lang/String;)Z", reinterpret_cast<void*>(do_io_redirect)},
            {"enable_io_redirect_mix", "(Ljava/lang/String;Ljava/lang/String;)Z", reinterpret_cast<void*>(do_io_redirect_mix)},
            {"enable_io_redirect_dobby", "(Ljava/lang/String;Ljava/lang/String;)Z", reinterpret_cast<void*>(do_io_redirect_dobby)},
            {"enable_io_redirect_xp_mix", "(Ljava/lang/String;Ljava/lang/String;)Z", reinterpret_cast<void*>(do_io_redirect_xp_mix)},
            {"enable_io_redirect_plt", "(Ljava/lang/String;Ljava/lang/String;)Z", reinterpret_cast<void*>(fpa_enable_io_redirect_plt)},
            {"enable_io_redirect_np", "(Ljava/lang/String;Ljava/lang/String;)Z", reinterpret_cast<void*>(do_io_redirect_np)},
            {"enable_io_redirect_np_minimal", "(Ljava/lang/String;Ljava/lang/String;)Z", reinterpret_cast<void*>(do_io_redirect_np_minimal)},
            {"enable_io_redirect_seccomp_np", "(Ljava/lang/String;Ljava/lang/String;)Z", reinterpret_cast<void*>(do_io_redirect_seccomp_np)},
            {"refresh_seccomp_module_ranges", "()Z", reinterpret_cast<void*>(fpa_refresh_seccomp_module_ranges)},
            {"enable_got_binder", "(Ljava/lang/String;IIIIIII)Z", reinterpret_cast<void*>(fpa_got_binder_enable)},
            {"read_pm_transaction_code", "(Ljava/lang/String;)I", reinterpret_cast<void*>(fpa_read_pm_transaction_code)},
            {"enable_binder_engine", "(Ljava/lang/String;Ljava/lang/String;)Z", reinterpret_cast<void*>(do_io_redirect_binder_engine)},
            {"self_check", "()Ljava/lang/String;", reinterpret_cast<void*>(fpa_native_self_check_jni)},
            {"install_svc_observer", "(Ljava/lang/String;Ljava/lang/String;)Z", reinterpret_cast<void*>(fpa_svc_observer_install)},
            {"set_log_path", "(Ljava/lang/String;)V", reinterpret_cast<void*>(do_set_native_log_path)},
            {"set_shell_guard", "(Z)V", reinterpret_cast<void*>(mix_set_shell_guard)},
    };
    // 主用户必须通过 FPA 管理器签名校验；多用户/工作资料下管理器可能不可见或跨用户查询受限，
    // 保留历史兼容跳过校验，避免正常修补应用在分身/工作资料中启动即被杀。
    if (getuid() / 100000 != 0 || check_fpa_signature(env)){
        if (env->RegisterNatives(hooker_clz, methods, sizeof(methods) / sizeof(methods[0])) < 0) {
            fpa_diag_log("init", "jni_register", "failed", "RegisterNatives failed");
            return -1;
        }
        // JNI_OnLoad 阶段完成 native 能力自检并落一条结构化事件，供 Java 层降级与排障。
        fpa_svc_detector_init();
        const char *caps = fpa_native_self_check();
        fpa_diag_log("init", "native_loaded", "ok", caps);
    } else{
        crashWithSignatureVerifyCode();
    }
    return JNI_VERSION_1_6;
}

