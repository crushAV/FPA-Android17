#include <jni.h>
#include <sys/stat.h>

#include <string>
#include <unistd.h>
#include "sys/mman.h"
#include <sys/prctl.h>
#include <asm/unistd.h>
#include <sys/stat.h>
#include <asm-generic/fcntl.h>
#include <fcntl.h>

extern "C"
JNIEXPORT jboolean JNICALL
Java_fun_fpa_utils_SimpleDetect_detect(JNIEnv *env, jclass clazz) {

    {
        auto *ss = new struct stat();
        auto stat_scene = stat("/dev/cpuset/scene-daemon", ss);
        if (stat_scene == 0) {
            return true;
        }

        auto *ss22 = new struct stat();
        auto stat_su = stat("/system/bin/su", ss22);
        if (stat_su == 0) {
            return true;
        }

        stat_su = stat("/system/bin/suu", ss22);
        if (stat_su == 0) {
            return true;
        }
    }
    for (int i = 0; i < 8; ++i) {

        for (int i = 0; i < 1024; ++i) {
            stat("/system/bin/su", nullptr);
        }

        struct timespec time_start{}, time_end{};

        // 统计 /system/bin/su 的 stat 时间
        clock_gettime(CLOCK_MONOTONIC, &time_start);
        for (int i = 0; i < 16; ++i) {
            stat("/system/bin/su", nullptr);
        }

        clock_gettime(CLOCK_MONOTONIC, &time_end);

        long diff_ns = (time_end.tv_sec - time_start.tv_sec) * 1000000000L +
                       (time_end.tv_nsec - time_start.tv_nsec);

        // 统计 /system/bin/sh 的 stat 时间
        clock_gettime(CLOCK_MONOTONIC, &time_start);

        for (int i = 0; i < 16; ++i) {
            chmod("/system/bin/su", S_IXOTH);
        }

        clock_gettime(CLOCK_MONOTONIC, &time_end);


        long diff_ns2 = (time_end.tv_sec - time_start.tv_sec) * 1000000000L +
                        (time_end.tv_nsec - time_start.tv_nsec);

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
    auto *stat_proc = new struct stat();
    stat((std::string("/proc/").append(std::to_string(ppid + 1))).c_str(), stat_proc);
    stat((std::string("/proc/").append(std::to_string(ppid + 2))).c_str(), stat_proc);
    stat((std::string("/proc/").append(std::to_string(ppid + 3))).c_str(), stat_proc);
    stat((std::string("/proc/").append(std::to_string(ppid - 4))).c_str(), stat_proc);
    stat((std::string("/proc/").append(std::to_string(ppid - 3))).c_str(), stat_proc);
    stat((std::string("/proc/").append(std::to_string(ppid - 2))).c_str(), stat_proc);
    stat((std::string("/proc/").append(std::to_string(ppid - 1))).c_str(), stat_proc);
}