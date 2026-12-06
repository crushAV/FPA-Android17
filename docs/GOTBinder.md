# GOTBinder 引擎设计文档（修正版）

## 0. 修订说明

本文档**推翻了初版第 4.4 节的结论**。初版认为「应用侧无法安全改写 binder 应答数据」，该结论错误。本文档基于内核源码与框架源码给出正确方案。

错误原因：把「不能换 buffer 指针」误判成「不能改 buffer 内容」。实际 `BR_REPLY` 的数据就在应用自己的 mmap 区，**原地改写内容是安全的**。

## 1. 背景

### 1.1 现状

FPA 的 mix 档包含一条 binder 层过签路径：改写 `libbinder.so` 的 `ioctl` GOT 槽位，拦截 `BINDER_WRITE_READ`，试图修改 `getPackageInfo` / `hasSigningCertificate` / `checkSignatures` 的应答。

实现位于 `core/core/src/main/cpp/sign_bypass_binder.cpp`（下称 binder 模块）。

### 1.2 用户实测现象

| 版本 | binder 改写 | GOT hook | 实际执行路径 |
| --- | --- | --- | --- |
| 3.8（有源码） | 有 | 一直失败（指针 bug） | seccomp + PM hook，**正常** |
| 3.8 适配 17 | 有 | 一直失败 | seccomp + PM hook，**正常** |
| 4.0 原始 | 有 | 扫到错地址，hook 到无关函数 | **崩** |
| 4.0 修指针 | 有 | 成功 | 执行残缺的改写 → **崩** |

结论：**GOT hook 失败时系统稳定；一旦成功反而崩。** 说明 binder 改写实现存在缺陷，此前被「GOT hook 从不生效」掩盖。

## 2. 权威依据

### 2.1 binder 数据在谁的地址空间

内核 `drivers/android/binder.c`，`binder_thread_read()`：

```c
trd->data_size = t->buffer->data_size;
trd->offsets_size = t->buffer->offsets_size;
trd->data.ptr.buffer = t->buffer->user_data;
trd->data.ptr.offsets = trd->data.ptr.buffer +
            ALIGN(t->buffer->data_size, sizeof(void *));
```

`user_data` 是 `binder_alloc_new_buf()` 在**接收进程自己的 mmap 区**中分配的地址（通过 `proc->user_buffer_offset` 映射）。

**结论：`BR_REPLY` 的 `data.ptr.buffer` 指向应用自己地址空间内的可写内存。原地改写内容完全安全。**

### 2.2 框架层如何使用这块内存

`frameworks/native/libs/binder/IPCThreadState.cpp`，`waitForResponse()`：

```cpp
case BR_REPLY: {
    binder_transaction_data tr;
    err = mIn.read(&tr, sizeof(tr));
    if ((tr.flags & TF_STATUS_CODE) == 0) {
        reply->ipcSetDataReference(
            reinterpret_cast<const uint8_t*>(tr.data.ptr.buffer),
            tr.data_size,
            reinterpret_cast<const binder_size_t*>(tr.data.ptr.offsets),
            tr.offsets_size/sizeof(binder_size_t),
            freeBuffer);
    }
}
```

框架直接读 `tr.data.ptr.buffer`，结束时调用 `freeBuffer(tr.data.ptr.buffer, tr.data_size)`，最终发 `BC_FREE_BUFFER` 给驱动。

**关键推论：**
- 只改**内容**、不改**指针**、不改 `data_size` → 框架和驱动看到的一切引用都不变，**完全安全**
- 改**指针**（指向自己 malloc 的地址）→ `BC_FREE_BUFFER` 传的是 malloc 地址，驱动查不到对应 buffer → `binder_free_buf` 异常 → **崩溃**

这正是现有实现 `mix_binder_replace_reply_data` 的致命错误：

```cpp
auto *new_data = static_cast<uint8_t *>(malloc(size));
txn->data.ptr.buffer = 新 malloc 地址;      // ← 换指针，错误
mix_track_replaced_buffer(新地址, 原地址);
```

### 2.3 AIDL 应答格式

`frameworks/native/libs/binder/Status.cpp`，`writeToParcel()`：

```cpp
status_t status = parcel->writeInt32(mException);   // 先写 exception code
if (mException == EX_NONE) {
    return status;                                   // EX_NONE 时后面直接跟方法返回值
}
```

Java 侧 `Parcel.writeException()` 同样先写 exception code。所以 int32 应答的布局是：

```
偏移 0        : int32  exception code（EX_NONE = 0 表示无异常）
偏移 4        : int32  方法返回值
```

**对于 `hasSigningCertificate`（返回 boolean）、`checkSignatures`（返回 int）这类固定长度应答，原地写偏移 4 的 4 字节即可。**

注意两种特殊 header（`Status::Exception` 枚举）：
- `EX_HAS_REPLY_HEADER = -128`
- `EX_HAS_NOTED_APPOPS_REPLY_HEADER = -127`

出现这两种时，`ints[1]` 不是方法返回值而是 header 长度，**必须跳过改写**。

## 3. 缺陷清单

### 缺陷 A：`BR_REPLY` 换指针（致命，导致崩溃）

见 2.2 分析。`mix_binder_replace_reply_data` 把 `data.ptr.buffer` 换成 malloc 地址，破坏驱动侧的 buffer 归属。

**这是「修好指针后反而崩」的直接原因。**

### 缺陷 B：transaction 与 reply 无配对

`mix_binder_transaction_data` 有 `cookie` 字段（客户端分配、服务端原样带回，唯一标识一次调用），但**全文件无任何 cookie 引用**。现有代码用 `thread_local std::vector` 压栈弹栈配对，顺序错位就会把无关应答改写掉。

### 缺陷 C：异步事务未排除

`TF_ONE_WAY = 0x01` 表示单向调用，**没有 reply**。现有代码把异步 transaction 也入栈（未检查 `txn->flags & TF_ONE_WAY`），导致栈永久残留。

### 缺陷 D：终止路径未清理

`BR_DEAD_REPLY`(5)、`BR_TRANSACTION_COMPLETE`(6)、`BR_FAILED_REPLY`(17)、`BR_FROZEN_REPLY`(18) 均无参数，是事务的终止信号。现有代码**全部未处理**，栈无法出栈。

### 缺陷 E：基址解析不可靠

`mix_get_library_base` 取 `/proc/self/maps` 第一条匹配行作为 base，且用 `strstr` 子串匹配（会把 `libbinder_ndk.so` 误判）。叠加「`d_ptr` 是绝对地址却又加 base」，算出的地址无效。

### 缺陷 F：日志全部被编译掉

`#define MIX_BINDER_LOG_ENABLED 0`，所有诊断日志在编译期被消除。这是「失败却查不到原因」的根源。

## 4. 方案

### 4.1 核心原则

1. **只改内容，不动指针、不动长度、不动 offsets**
2. **按 cookie 精确配对**，单向事务不入栈
3. **所有终止路径清理**
4. **任何不确定的情况直接跳过**，绝不猜测

### 4.2 GOT 定位（解决缺陷 E）

用 `dl_iterate_phdr` 取代自解析 maps：

```cpp
// dlpi_addr 是动态链接器给出的权威基址
// dynamic segment = dlpi_addr + p_vaddr
```

模块匹配用 `dlpi_name` 的文件名部分精确比较：

```cpp
const char *leaf = strrchr(info->dlpi_name, '/');
leaf = leaf ? leaf + 1 : info->dlpi_name;
if (strcmp(leaf, "libbinder.so") != 0) return 0;
```

沿用 `xp_plt_redirect.cpp` 已验证的 `fix_ptr` / `module_ptr` 模式。

### 4.3 事务配对（解决缺陷 B / C / D）

```cpp
struct PendingTxn {
    uint32_t code;
    uint8_t method;
};
// thread_local std::map<binder_uintptr_t, PendingTxn> g_pending_txn;
```

写入方向（`BC_TRANSACTION`）：

```cpp
if (txn->flags & TF_ONE_WAY) {
    continue;                        // 单向调用没有 reply，不入栈
}
PendingTxn pending{txn->code, method};
g_pending_txn[txn->cookie] = pending;
```

读取方向（`BR_REPLY`）：

```cpp
auto it = g_pending_txn.find(txn->cookie);
if (it == g_pending_txn.end()) {
    return;                          // 与本模块无关，透传
}
PendingTxn pending = it->second;
g_pending_txn.erase(it);             // 取出即擦除
```

终止路径（全部无参数，清理最早的条目）：

```cpp
case BR_DEAD_REPLY:
case BR_FAILED_REPLY:
case BR_FROZEN_REPLY:
case BR_TRANSACTION_COMPLETE:
    if (!g_pending_txn.empty()) {
        g_pending_txn.erase(g_pending_txn.begin());
    }
    break;
```

### 4.4 应答原地改写（解决缺陷 A）

```cpp
static bool patch_int32_reply_inplace(const mix_binder_transaction_data *txn, int32_t value) {
    // 前提校验
    if (txn->data_size < 8) return false;           // 至少要 exception + result
    uintptr_t base = txn->data.ptr.buffer;
    if (!range_writable(base, 8)) return false;     // 必须可写

    auto *ints = reinterpret_cast<int32_t *>(base);
    int32_t exception = ints[0];

    // EX_HAS_REPLY_HEADER(-128) / EX_HAS_NOTED_APPOPS_REPLY_HEADER(-127)
    // 出现时 ints[1] 是 header 长度而非返回值，不能改
    if (exception == -128 || exception == -127) return false;
    if (exception != 0) return false;               // 有异常，不碰

    if (txn->offsets_size != 0) return false;       // 含 binder 对象，保守跳过

    ints[1] = value;                                // 原地写，指针不动
    return true;
}
```

**与现有实现的差别：**
- 不 `malloc`、不 `memcpy`、不换指针、不改 `data_size`、不改 `offsets`
- 没有任何 buffer 追踪与 `BC_FREE_BUFFER` 还原，因为压根不需要

### 4.5 与 mix 档的关系

GOTBinder 是 **FPA mix 档的修复版**，只有**一个档位**，能力与 mix 档一致：

| 步骤 | mix 档 | GOTBinder |
| --- | --- | --- |
| Java 层 `PMSignBypass` | 有 | 有 |
| mmap 原包准备 | 有 | 有 |
| status 基线采集 | 有 | 有 |
| proc/fd 处理 | 有 | 有 |
| seccomp 重定向 + 监听线程 | 有 | 有 |
| binder GOT 改写 | 换指针（会崩） | **原地改写 4 字节** |

复用的入口是 `mix_io_redirect_impl(env, source, target, with_binder)`：
- `with_binder = true` → mix 档原有行为
- `with_binder = false` → 跳过旧的换指针实现，由 `got_binder.cpp` 接管 binder 层

`getPackageInfo` 的变长应答不在 binder 层改写，签名替换由 Java 层
`PackageInfo(Parcel)` hook 完成——这正是 3.8 实际生效的路径。

## 5. 实现

### 5.1 新增文件

| 文件 | 内容 |
| --- | --- |
| `core/core/src/main/cpp/got_binder.cpp` | GOT 定位、ioctl 代理、cookie 配对、原地改写 |
| `core/core/src/main/java/fpa/core/signbypass/GotBinderSignBypass.java` | 引擎入口 |

### 5.2 修改文件

| 文件 | 改动 |
| --- | --- |
| `sign_bypass.h` | 新增 `fpa_got_binder_enable` 声明 |
| `fpacore.cpp` | 注册 JNI 方法 |
| `CMakeLists.txt` | 加入 `got_binder.cpp` |
| `AppEnv.java` | `BYPASS_ENGINE_GOTBINDER = 3` |
| `SignBypass.java` | 引擎分派分支 |
| `PatchConfig.java` | 引擎常量、档位校验、UI 联动 |
| `AppPatchConfigActivity.java` | 引擎芯片 + 档位表 |
| `strings.xml` / `values-en/strings.xml` | 文案 |

### 5.3 安全约束

| 约束 | 原因 |
| --- | --- |
| 不分配内存 | 避免任何 buffer 归属问题 |
| 不改 `data.ptr.buffer` / `data_size` / `offsets_size` | 驱动与框架的引用必须保持一致 |
| 改写前校验 `range_writable` | 防止对只读或未映射区写入 |
| 任何异常值直接跳过 | 猜错格式比不做事更危险 |
| 日志不受编译开关控制 | 缺陷 F 的教训 |

## 6. 验证

### 6.1 静态验证

1. 无 `malloc` / `memcpy` / 指针替换
2. 所有 ELF 解引用前有 `module_ptr` 校验
3. `TF_ONE_WAY` 分支存在
4. 四个终止命令都有清理
5. 每条失败路径都有 WARN 日志

### 6.2 真机验证

| 场景 | 预期 |
| --- | --- |
| 档位 1 + WiFi 万能钥匙 | 启动正常，日志显示 hook 成功或明确失败原因 |
| 档位 1 + 自校验应用 | hasSigningCertificate 返回 1，应用不再拒绝 |
| 切回 mix 档 | 与 3.8 行为一致 |

**核心验证点：不应出现任何新的崩溃。** 因为不换指针，最坏情况只是「改写没生效」，不会破坏 binder buffer。

## 7. 当前已知限制

1. 只覆盖 `libbinder.so`，不含 `libbinder_ndk.so`
2. 只改固定长度 int32 应答；变长 Parcel 需要 Java 层配合
3. `binder_transaction_data` 布局在 Android 8+ 稳定，但需在目标机型确认
4. 无法修改 `system_server` 侧产生的数据，只能在客户端读取后改写
