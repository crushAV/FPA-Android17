module;

#include "logging.hpp"

export module thread_list;

import hook_helper;

namespace lsplant::art::thread_list {

export class ScopedSuspendAll {
    inline static MemberFunction<"_ZN3art16ScopedSuspendAllC2EPKcb", ScopedSuspendAll,
                                 void(const char *, bool)>
        constructor_;
    inline static MemberFunction<"_ZN3art16ScopedSuspendAllD2Ev", ScopedSuspendAll, void()>
        destructor_;

    inline static Function<"_ZN3art3Dbg9SuspendVMEv", void()> SuspendVM_;
    inline static Function<"_ZN3art3Dbg8ResumeVMEv", void()> ResumeVM_;

public:
    ScopedSuspendAll(const char *cause, bool long_suspend) {
        if (constructor_) {
            constructor_(this, cause, long_suspend);
        } else if (SuspendVM_) {
            SuspendVM_();
        }
    }

    ~ScopedSuspendAll() {
        if (destructor_) {
            destructor_(this);
        } else if (ResumeVM_) {
            ResumeVM_();
        }
    }

    static bool Init(const HookHandler &handler) {
        // Android 17 的 libart 裁掉了大量内部符号；挂起 VM 只是安装 hook 时的保护措施，
        // 缺失时降级为不挂起，不能因此让整个 LSPlant 初始化失败。
        if (!handler.dlsym(constructor_) && !handler.dlsym(SuspendVM_)) [[unlikely]] {
            LOGW("ScopedSuspendAll constructor unavailable, suspend all disabled");
        }
        if (!handler.dlsym(destructor_) && !handler.dlsym(ResumeVM_)) [[unlikely]] {
            LOGW("ScopedSuspendAll destructor unavailable, resume all disabled");
        }
        return true;
    }
};

}  // namespace lsplant::art::thread_list
