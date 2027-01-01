#include "bypass_state.h"

#include <android/log.h>
#include <atomic>
#include <cstring>
#include <mutex>
#include <string>

#include <dlfcn.h>

namespace fpa_bypass {

namespace {

constexpr const char *kTag = "FPABypass";

std::mutex g_lock;
std::string g_self;
std::string g_self_alt;
std::string g_self_name;
std::string g_target;
std::atomic<int> g_hit{0};
std::atomic<bool> g_miss_logged{false};
std::atomic<int> g_probe_logged{0};

/**
 * 找出当前调用来自哪个已加载模块。
 *
 * 用返回地址反查 dladdr，能直接看出是不是安全 SDK 在读 APK。
 */
std::string caller_module(void *return_address) {
    if (return_address == nullptr) {
        return "?";
    }
    Dl_info info{};
    if (dladdr(return_address, &info) == 0 || info.dli_fname == nullptr) {
        return "?";
    }
    const char *name = strrchr(info.dli_fname, '/');
    return name == nullptr ? std::string(info.dli_fname) : std::string(name + 1);
}

std::string strip_deleted(const char *path) {
    std::string value(path == nullptr ? "" : path);
    const std::string suffix = " (deleted)";
    if (value.size() > suffix.size()
        && value.compare(value.size() - suffix.size(), suffix.size(), suffix) == 0) {
        value.erase(value.size() - suffix.size());
    }
    return value;
}

std::string swap_user_prefix(const std::string &path) {
    const std::string data_prefix = "/data/data/";
    const std::string user_prefix = "/data/user/0/";
    if (path.compare(0, data_prefix.size(), data_prefix) == 0) {
        return user_prefix + path.substr(data_prefix.size());
    }
    if (path.compare(0, user_prefix.size(), user_prefix) == 0) {
        return data_prefix + path.substr(user_prefix.size());
    }
    return std::string();
}

std::string base_name_of(const std::string &path) {
    size_t slash = path.find_last_of('/');
    if (slash == std::string::npos) {
        return path;
    }
    return path.substr(slash + 1);
}

}  // namespace

void set_paths(const char *self, const char *target) {
    if (self == nullptr || target == nullptr) {
        return;
    }
    std::lock_guard<std::mutex> guard(g_lock);
    g_self = self;
    g_self_alt = swap_user_prefix(g_self);
    g_self_name = base_name_of(g_self);
    g_target = target;
}

const std::string &self_path() {
    return g_self;
}

const std::string &self_path_alt() {
    return g_self_alt;
}

const std::string &self_name() {
    return g_self_name;
}

const std::string &target_path() {
    return g_target;
}

bool ready() {
    std::lock_guard<std::mutex> guard(g_lock);
    return !g_self.empty() && !g_target.empty();
}

bool is_self_apk(const char *path) {
    if (path == nullptr) {
        return false;
    }
    std::lock_guard<std::mutex> guard(g_lock);
    if (g_self.empty()) {
        return false;
    }
    if (g_self == path) {
        return true;
    }
    if (!g_self_alt.empty() && g_self_alt == path) {
        return true;
    }
    std::string normalized = strip_deleted(path);
    if (g_self == normalized) {
        return true;
    }
    return !g_self_alt.empty() && g_self_alt == normalized;
}

const char *redirect(const char *path) {
    if (path == nullptr) {
        return path;
    }
    if (!is_self_apk(path)) {
        std::lock_guard<std::mutex> guard(g_lock);
        if (!g_miss_logged.load() && !g_self_name.empty()
            && std::strstr(path, g_self_name.c_str()) != nullptr) {
            g_miss_logged.store(true);
            __android_log_print(ANDROID_LOG_INFO, kTag,
                                "redirect miss 形似本包但未匹配: %s", path);
        }
        return path;
    }
    // 返回线程局部副本，避免其他线程 set_paths 修改 std::string 时出现悬空指针
    static thread_local std::string target_copy;
    {
        std::lock_guard<std::mutex> guard(g_lock);
        target_copy = g_target;
    }
    return target_copy.c_str();
}

void note_probe(const char *tag, const char *path, void *return_address) {
    if (path == nullptr) {
        return;
    }
    // 只关心 APK 文件，过滤掉海量的资源、字体访问。
    if (strstr(path, ".apk") == nullptr) {
        return;
    }
    int index = g_probe_logged.fetch_add(1);
    if (index >= 24) {
        return;
    }
    const std::string module = caller_module(return_address);
    // 重点看两类：指向本包（应当被重定向）与其他 apk（可能是解压后的副本）。
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "probe %s #%d redirected=%d module=%s path=%s",
                        tag == nullptr ? "?" : tag, index + 1,
                        is_self_apk(path) ? 1 : 0, module.c_str(), path);
}

void note_hit(const char *tag) {
    int count = g_hit.fetch_add(1);
    if (count < 8) {
        __android_log_print(ANDROID_LOG_INFO, kTag, "%s hit #%d -> %s",
                            tag == nullptr ? "redirect" : tag, count + 1, g_target.c_str());
    } else if (count == 8) {
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "%s 命中已确认，后续不再逐条记录",
                            tag == nullptr ? "redirect" : tag);
    }
}

}  // namespace fpa_bypass
