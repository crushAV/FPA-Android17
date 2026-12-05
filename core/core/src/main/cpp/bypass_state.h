// 过签重定向的共享状态。
//
// np_io_redirect 与 xp_plt_redirect 原本各自持有一份「本包路径 / 原始包路径」，
// 同时启用时两套匹配逻辑会读到不同的值。这里统一收敛为一份，
// 保证多机制叠加时判断一致。

#pragma once

#include <string>

namespace fpa_bypass {

/**
 * 写入重定向两端路径；source 是补丁包自身，target 是内嵌的原始 APK。
 */
void set_paths(const char *self, const char *target);

/** 补丁包自身的路径。 */
const std::string &self_path();

/** 与 self_path 等价的 /data/user/0 形式，可能为空。 */
const std::string &self_path_alt();

/** self_path 的文件名，用于日志与宽松匹配。 */
const std::string &self_name();

/** 原始 APK 路径。 */
const std::string &target_path();

/** 是否已写入过路径。 */
bool ready();

/**
 * 判断 path 是否指向补丁包自身。
 * 会同时处理 "/data/data" 与 "/data/user/0" 两种前缀，以及后缀 " (deleted)"。
 */
bool is_self_apk(const char *path);

/**
 * 若 path 指向补丁包自身，返回原始 APK 路径；否则原样返回。
 */
const char *redirect(const char *path);

/**
 * 记录一次 APK 访问：输出路径、调用模块、是否会被重定向。
 * 用于确认安全 SDK 读取自身 APK 时是否真的被拦截。
 */
void note_probe(const char *tag, const char *path, void *return_address);

/**
 * 记录一次命中，只在开头若干次打日志，避免刷屏。
 */
void note_hit(const char *tag);

}  // namespace fpa_bypass
