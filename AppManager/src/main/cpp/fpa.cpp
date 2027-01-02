#include <jni.h>
#include <sys/stat.h>
#include <unistd.h>
#include <time.h>
#include <string>

static bool isSceneOrRootBinaryPresent() {
    struct stat st{};
    return stat("/dev/cpuset/scene-daemon", &st) == 0
            || stat("/system/bin/su", &st) == 0
            || stat("/system/bin/suu", &st) == 0;
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_fun_fpa_utils_SimpleDetect_detect(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    if (isSceneOrRootBinaryPresent()) {
        return true;
    }
    struct stat scratch{};
    for (int i = 0; i < 8; ++i) {
        for (int n = 0; n < 1024; ++n) {
            stat("/system/bin/su", &scratch);
        }

        struct timespec time_start{}, time_end{};
        clock_gettime(CLOCK_MONOTONIC, &time_start);
        for (int n = 0; n < 16; ++n) {
            stat("/system/bin/su", &scratch);
        }
        clock_gettime(CLOCK_MONOTONIC, &time_end);
        long diff_ns = (time_end.tv_sec - time_start.tv_sec) * 1000000000L
                + (time_end.tv_nsec - time_start.tv_nsec);

        clock_gettime(CLOCK_MONOTONIC, &time_start);
        for (int n = 0; n < 16; ++n) {
            stat("/system/bin/sh", &scratch);
        }
        clock_gettime(CLOCK_MONOTONIC, &time_end);
        long diff_ns2 = (time_end.tv_sec - time_start.tv_sec) * 1000000000L
                + (time_end.tv_nsec - time_start.tv_nsec);

        if (diff_ns <= diff_ns2) {
            break;
        }
        if (i == 7) {
            return true;
        }
    }
    return false;
}

extern "C"
JNIEXPORT void JNICALL
Java_fun_fpa_utils_SimpleDetect_doStat(JNIEnv *env, jclass clazz, jint ppid) {
    (void) env;
    (void) clazz;
    struct stat st{};
    stat((std::string("/proc/").append(std::to_string(ppid + 1))).c_str(), &st);
    stat((std::string("/proc/").append(std::to_string(ppid + 2))).c_str(), &st);
    stat((std::string("/proc/").append(std::to_string(ppid + 3))).c_str(), &st);
    stat((std::string("/proc/").append(std::to_string(ppid - 4))).c_str(), &st);
    stat((std::string("/proc/").append(std::to_string(ppid - 3))).c_str(), &st);
    stat((std::string("/proc/").append(std::to_string(ppid - 2))).c_str(), &st);
    stat((std::string("/proc/").append(std::to_string(ppid - 1))).c_str(), &st);
}
