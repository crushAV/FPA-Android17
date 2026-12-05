module;

#include "logging.hpp"

export module thread;

import hook_helper;

namespace lsplant::art {
export class Thread {
    inline static Function<"_ZN3art6Thread14CurrentFromGdbEv", Thread *()> CurrentFromGdb_;

public:
    static Thread *Current() {
        if (CurrentFromGdb_) [[likely]]
            return CurrentFromGdb_();
        return nullptr;
    }

    static bool Init(const HookHandler &handler) {
        // CurrentFromGdb 只是拿当前 Thread* 的辅助符号；Android 17 可能已裁掉，
        // 缺失时 Current() 返回 nullptr，不能因此让初始化失败。
        if (!handler.dlsym(CurrentFromGdb_)) [[unlikely]] {
            LOGW("Thread::CurrentFromGdb unavailable");
        }
        return true;
    }
};
}  // namespace lsplant::art
