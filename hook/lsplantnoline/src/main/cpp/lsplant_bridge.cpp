#include <print>
#include "jni.h"
#include "lsplant.hpp"
#include "android/log.h"

#include "elfutils/elf_util.h"

using namespace lsplant;

static jmethodID invoke_id;


static std::unique_ptr<const SandHook::ElfImg> &getArt(bool release){
    static std::unique_ptr<const SandHook::ElfImg> kArtImg = nullptr;
    if (release) {
        kArtImg.reset();
    } else if (!kArtImg) {
        kArtImg = std::make_unique<SandHook::ElfImg>("libart.so");
    }
    return kArtImg;
}

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved) {
    JNIEnv *env;
    if (vm->GetEnv((void **) &env, JNI_VERSION_1_6) != JNI_OK) {
        return JNI_ERR;
    }

    invoke_id = env->GetMethodID(env->FindClass("java/lang/reflect/Method"), "invoke", "(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;");

    InitInfo init_info {
            .inline_hooker = [](void *target, void *hooker) -> void * {
                return nullptr;

            },
            .inline_unhooker = [](void *func) -> bool {
                return true;
            },
            .art_symbol_resolver = [](std::string_view symbol_name) -> void * {
                return getArt(false)->getSymbAddress(symbol_name);
            },
            .art_symbol_prefix_resolver = [](std::string_view symbol_name) -> void * {
                return getArt(false)->getSymbPrefixFirstAddress(symbol_name);
            },
            .generated_class_name = "fpa",
            .generated_source_name = "fpa",
            .generated_field_name = "fpa"
    };

    if(!Init(env, init_info)){
        __android_log_print(ANDROID_LOG_ERROR, "FPA", "Failed to initialize lsplant");
        return JNI_ERR;
    }
    getArt(true);

    return JNI_VERSION_1_6;
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_fpa_core_entry_NativeHookBridge_hookMethod(JNIEnv *env, jclass clazz, jobject method,
                                                jclass callback) {
    jfieldID backup_id = env->GetFieldID(callback, "backup", "Ljava/lang/reflect/Executable;");
    jmethodID callback_method = env->GetMethodID(callback, "callback", "([Ljava/lang/Object;)Ljava/lang/Object;");
    jmethodID callback_init = env->GetMethodID(callback, "<init>", "(Ljava/lang/reflect/Executable;)V");
    jobject callback_instance = env->NewObject(callback, callback_init, method);

    auto backup = lsplant::Hook(env, method, callback_instance, env ->ToReflectedMethod(callback, callback_method, false));
    env->SetObjectField(callback_instance, backup_id, backup);
    return backup != nullptr;
}
extern "C"
JNIEXPORT jobject JNICALL
Java_fpa_core_entry_NativeHookBridge_nativeInvoke(JNIEnv *env, jclass clazz, jobject method,
                                                  jobject this_object, jobjectArray args) {
    return env->CallObjectMethod(method, invoke_id, this_object, args);
}
extern "C"
JNIEXPORT jboolean JNICALL
Java_fpa_core_entry_NativeHookBridge_deopt(JNIEnv *env, jclass clazz, jobject method) {
    return lsplant::Deoptimize(env, method);
}