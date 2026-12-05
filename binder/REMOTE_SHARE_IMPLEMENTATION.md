# `getRemotePreferences` / `listRemoteFiles` / `openRemoteFile` 多进程共享实现说明

本文基于当前仓库代码实现梳理：

- `xposed/libxposed/api/src/main/java/io/github/libxposed/api/XposedInterface.java`
- `xposed/src/main/kotlin/org/matrix/vector/impl/VectorContext.kt`
- `xposed/src/main/kotlin/org/matrix/vector/impl/VectorRemotePreferences.kt`
- `services/libxposed/interface/src/main/aidl/io/github/libxposed/service/IXposedService.aidl`
- `services/libxposed/service/src/main/java/io/github/libxposed/service/XposedService.java`
- `services/libxposed/service/src/main/java/io/github/libxposed/service/RemotePreferences.java`
- `services/libxposed/service/src/main/java/io/github/libxposed/service/XposedProvider.java`
- `services/libxposed/service/src/main/java/io/github/libxposed/service/XposedServiceHelper.java`
- `daemon/src/main/java/org/lsposed/lspd/service/LSPModuleService.java`
- `daemon/src/main/java/org/lsposed/lspd/service/LSPInjectedModuleService.java`
- `daemon/src/main/java/org/lsposed/lspd/service/LSPApplicationService.java`
- `daemon/src/main/java/org/lsposed/lspd/service/ConfigManager.java`
- `daemon/src/main/java/org/lsposed/lspd/service/ConfigFileManager.java`
- `xposed/src/main/kotlin/org/matrix/vector/impl/core/VectorModuleManager.kt`

---

## 1. 先说结论

这 3 个 API 的“多进程共享”**不是**靠 Android 普通 `SharedPreferences` 文件直接跨进程访问实现的，也**不是**靠 world-readable 文件实现的。

它的核心机制其实是两层：

1. **中心化存储**
   - 远程 Preferences：统一存到 daemon 侧 SQLite 数据库 `modules_config.db`
   - 远程文件：统一存到 daemon 管理的目录 `/data/adb/lspd/modules/<userId>/<packageName>/files/`

2. **通过 Binder 把同一份数据暴露给多个进程**
   - 模块自己的进程，走 `IXposedService -> LSPModuleService`
   - 被注入的目标进程，走 `ILSPInjectedModuleService -> LSPInjectedModuleService`

也就是说：

- **共享的本质** = “多个进程访问 daemon 维护的同一份状态”
- **不是**“多个进程各自打开同一个 XML/普通私有文件”

---

## 2. 这里其实有两条访问链路

虽然 API 名字看起来一样，但代码里实际分成两条链路。

### 2.1 模块自身进程：可读写

模块 APK 自己的进程拿到的是 `XposedService`，底层接口是：

- `IXposedService.aidl`
- daemon 实现：`LSPModuleService`

这条链路支持：

- `getRemotePreferences()`：可读写
- `listRemoteFiles()`：可列出文件
- `openRemoteFile()`：可创建并读写文件
- 还有删除接口：`deleteRemotePreferences()` / `deleteRemoteFile()`

### 2.2 被 Hook/被注入的目标进程：只读访问

被注入的 app 进程或 `system_server` 里，模块拿到的是 `VectorContext`（实现了 `XposedInterface`），底层接口是：

- `ILSPInjectedModuleService.aidl`
- daemon 实现：`LSPInjectedModuleService`

这条链路的特点：

- `getRemotePreferences()`：**只读**
- `listRemoteFiles()`：可列出文件
- `openRemoteFile()`：**只读打开**

这也和 `XposedInterface.java` 里的注释一致：

- remote preferences 在 hooked apps 中是只读的
- `openRemoteFile()` 在 `XposedInterface` 语义上也是只读打开

---

## 3. Binder 是怎么发到各个进程里的

要理解“多进程共享”，先要理解各进程拿到的 service binder 从哪里来。

## 3.1 模块自身进程怎么拿到 `IXposedService`

调用链：

1. daemon 侧 `LSPModuleService.uidStarts(uid)` 检测到模块进程启动
2. `LSPModuleService.sendBinder(uid)` 通过模块 app 暴露的 `ContentProvider` 发 Binder
3. 这个 provider 就是 `XposedProvider`
4. `XposedProvider.call()` 收到 `SEND_BINDER` 后调用 `XposedServiceHelper.onBinderReceived()`
5. `XposedServiceHelper` 把原始 Binder 包装成 `XposedService`

所以模块自己的 app/service 进程里，调用 `XposedService.getRemotePreferences()` / `listRemoteFiles()` / `openRemoteFile()`，最终都会落到 daemon 里的 `LSPModuleService`。

### 关键点

- 这是 **daemon 主动把 Binder 发进模块进程**
- 模块 app 侧并不直接接触数据库或实际文件目录
- 所有操作都统一走 daemon 仲裁

---

## 3.2 被注入进程怎么拿到 `ILSPInjectedModuleService`

调用链：

1. 目标进程通过 `LSPApplicationService.getModulesList()` 拿到需要加载的模块列表
2. `Module` Parcelable 里直接带了一个字段：`ILSPInjectedModuleService service`
3. `VectorModuleManager.loadModule()` 创建 `VectorContext(packageName, applicationInfo, service)`
4. 模块代码在目标进程里调用 `XposedInterface`，实际就是走 `VectorContext`

所以在被注入进程里：

- `getRemotePreferences()` 实际调用的是 `VectorRemotePreferences(service, group)`
- `listRemoteFiles()` 实际调用的是 `service.getRemoteFileList()`
- `openRemoteFile()` 实际调用的是 `service.openRemoteFile(name)`

### 关键点

- 这是 **daemon 在下发模块元数据时，把注入态专用 Binder 一并带进去**
- 这条 Binder 和模块 app 自己拿到的 `IXposedService` 不是同一套接口
- 注入态只有只读能力，没有写接口

---

## 3.3 `LSPApplicationService` 又是怎么传递给被注入进程的

这个链路和 `ILSPInjectedModuleService` 不太一样。

`ILSPInjectedModuleService` 是 **包含在模块列表 `Module` 里一起下发** 的；
而 `LSPApplicationService` 是 **目标进程自己在注入时主动向 bridge 请求** 的。

可以分成 5 步看：

### 第 1 步：daemon 启动时先创建全局 `LSPApplicationService`

在 `ServiceManager.start()` 里：

- `mainService = new LSPosedService()`
- `applicationService = new LSPApplicationService()`

也就是说，`LSPApplicationService` 不是按进程临时 new 的，而是 daemon 里维护的一个全局 Binder 服务对象。

对外真正暴露给其他进程请求它的入口并不是 `LSPApplicationService` 自己，而是：

- `LSPosedService.requestApplicationService(...)`

它内部最终调用：

- `ServiceManager.requestApplicationService(uid, pid, processName, heartBeat)`

再返回全局的 `applicationService`。

### 第 2 步：daemon 先把 `LSPosedService` 发给 system_server 的 bridge

daemon 启动后会调用：

- `BridgeService.send(mainService, listener)`

这里的 `mainService` 就是 `LSPosedService`。

daemon 侧 `BridgeService.sendToBridge()` 会：

1. 取到系统服务 `activity` 的 Binder
2. 用自定义事务码 `('_' << 24) | ('V' << 16) | ('E' << 8) | 'C'`
3. 发送 `ACTION_SEND_BINDER`
4. 把 `LSPosedService` 的 Binder 写进 Parcel

这个事务会被 system_server 里注入后的 Kotlin `BridgeService` 接住。

### 第 3 步：system_server 里的 `BridgeService` 保存 `LSPosedService`

system_server 中，`zygisk/src/main/kotlin/org/matrix/vector/service/BridgeService.kt` 的
`onTransact()` 收到 `Action.SEND_BINDER` 后，会调用：

- `receiveFromBridge(data.readStrongBinder())`

`receiveFromBridge()` 会做两件事：

1. 把这个 Binder 包装成 `ILSPosedService`
2. 调 `service.dispatchSystemServerContext(...)` 把 system_server 上下文回传给 daemon

所以到这里为止，**system_server 进程里已经缓存了一份 `ILSPosedService` Binder**。

这相当于 system_server 成了一个“中转站”。

### 第 4 步：目标 app 进程注入后，主动向 bridge 请求自己的 `ILSPApplicationService`

普通 app 进程被 Zygisk 注入后，在 `module.cpp` 里会执行：

- `IPCBridge::RequestAppBinder(env, args->nice_name)`

这个函数会：

1. 通过 `ServiceManager.getService("activity")` 拿到 rendezvous Binder
2. 构造一个普通 `Binder()` 作为 `heartBeat`
3. 用同一个自定义事务码发起事务
4. 写入：
   - `kActionGetBinder`
   - `processName`
   - `heartBeat`

这次事务同样会被注入在 system_server 里的 Kotlin `BridgeService.onTransact()` 拦住。

在 `Action.GET_BINDER` 分支中，它会调用：

- `service?.requestApplicationService(Binder.getCallingUid(), Binder.getCallingPid(), processName, heartBeat)`

注意这里的 `service` 就是上一步缓存下来的 `ILSPosedService`。

也就是说，**app 进程不是直接找 daemon，而是先打到 system_server 里的 bridge，再由 bridge 转给 daemon 的 `LSPosedService`**。

### 第 5 步：daemon 校验后把全局 `LSPApplicationService` 返回给目标进程

daemon 侧 `LSPosedService.requestApplicationService(...)` 收到请求后会：

1. 校验调用者必须是 `system_server`（`Binder.getCallingUid() == 1000`）
2. 防止重复注册同一个 `(uid, pid)`
3. 根据 `processName` 和 scope 决定这个进程是否需要注入
4. 调用 `ServiceManager.requestApplicationService(uid, pid, processName, heartBeat)`

而 `ServiceManager.requestApplicationService(...)` 会：

1. `applicationService.registerHeartBeat(uid, pid, processName, heartBeat)`
2. 如果注册成功，返回全局 `applicationService`

所以返回给目标进程的 Binder，实际就是 daemon 中那个全局单例：

- `LSPApplicationService`

不是 per-process new 出来的对象。

---

### `heartBeat` 是干什么的

这里的 `heartBeat` 很关键。

app 进程请求 `LSPApplicationService` 时，会顺手传一个本地新建的 `Binder()` 给 daemon。

daemon 侧 `LSPApplicationService.registerHeartBeat(...)` 会：

- 用 `(uid, pid)` 记录该进程
- 对这个 `heartBeat` 调 `linkToDeath()`

这样一来：

- 目标进程活着，daemon 就认为这条注册有效
- 目标进程死了，这个 `Binder` 也会死
- daemon 就能在 `binderDied()` 里自动把这个进程从 `processes` 表里移除

所以 `heartBeat` 的作用不是业务调用，而是 **生命周期绑定 / 死亡回收**。

---

### 目标进程拿到 `LSPApplicationService` 后怎么用

`module.cpp` 拿到返回 Binder 后，会把它传给 Java 入口：

- `Main.forkCommon(..., binder)`

然后：

1. `Main.forkCommon()` 里把它转成
   - `ILSPApplicationService.Stub.asInterface(binder)`
2. 再调用
   - `Startup.initXposed(...)`
3. 最后到
   - `VectorStartup.init(..., service)`
4. `VectorStartup.init()` 再调用
   - `VectorServiceClient.init(service, processName)`

到这里，目标进程就把 `LSPApplicationService` 保存成自己的 IPC 客户端了。

后续它就通过这个接口拿：

- `getModulesList()` / `getLegacyModulesList()`：获取要加载的模块列表
- `getPrefsPath()`：老接口兼容路径
- `requestInjectedManagerBinder()`：管理器注入相关能力

也正是通过 `getModulesList()`，后面每个 `Module` 里才会带上 `ILSPInjectedModuleService`。

---

### 一句话概括这条传递链

`LSPApplicationService` 的传递路径是：

`daemon.ServiceManager` 创建全局 `LSPApplicationService`
→ `daemon.BridgeService` 把 `LSPosedService` 发给 system_server bridge
→ app 进程注入后通过 `activity` Binder 发 `GET_BINDER`
→ system_server bridge 转调 `LSPosedService.requestApplicationService(...)`
→ daemon 返回全局 `LSPApplicationService`
→ app 进程在 `forkCommon()` 中把它包装成 `ILSPApplicationService`

所以它不是“daemon 主动推送到 app 进程”的，而是：

> daemon 先把总入口 `LSPosedService` 放到 system_server bridge，
> 然后每个被注入进程在启动时主动申请自己的 `LSPApplicationService` Binder。

---

## 4. `getRemotePreferences` 的实现原理

## 4.1 真正存在哪里

Preferences 并不是存在普通 `shared_prefs/*.xml` 里，而是存在 daemon 的 SQLite 数据库：

- DB 路径：`/data/adb/lspd/config/modules_config.db`
- 表：`configs`

表结构定义在 `ConfigManager`：

- `module_pkg_name`
- `user_id`
- `group`
- `key`
- `data`（blob）

也就是说逻辑主键是：

`(module_pkg_name, user_id, group, key)`

value 会通过 `SerializationUtilsX.serialize(...)` 序列化成 blob 保存。

### 这意味着什么

- 同一个模块、同一个 Android 用户、同一个 group，在所有进程里看到的是同一份配置
- 不同用户之间是隔离的
- 它本质上是一个“daemon 托管 KV 存储”，只是对外包装成 `SharedPreferences`

---

## 4.2 读路径：模块自身进程

模块自身进程调用：

`XposedService.getRemotePreferences(group)`

过程：

1. `XposedService` 按 group 缓存一个 `RemotePreferences` 实例
2. 首次创建时 `RemotePreferences.newInstance()` 调用
   - `IXposedService.requestRemotePreferences(group)`
3. daemon 侧 `LSPModuleService.requestRemotePreferences(group)`：
   - 先校验调用者是不是当前模块 UID（`ensureModule()`）
   - 再调用 `ConfigManager.getModulePrefs(packageName, userId, group)`
4. `ConfigManager.getModulePrefs(...)` 从缓存或 DB 读取该 group 的整张 map
5. 通过 `Bundle.putSerializable("map", ...)` 回传给模块进程
6. `RemotePreferences` 把它变成自己的本地只读快照 `mMap`

### 这一层的同步模型

模块进程拿到的是一份 **本地缓存快照**。

后续 `getString()/getInt()/...` 都读本地 `mMap`，不会每次 IPC。

---

## 4.3 写路径：模块自身进程

模块进程的 `RemotePreferences.edit()` 返回的是自定义 `Editor`，不是系统实现。

它的写入流程：

1. `put/remove/clear` 先暂存在内存里：
   - `mPut`
   - `mDelete`
   - `mClear`
2. `commit()` / `apply()` 时先构造一个 diff `Bundle`
   - `clear`
   - `delete`
   - `put`
3. 先更新当前进程本地缓存 `mMap`
4. 再调用 `IXposedService.updateRemotePreferences(group, diff)`
5. daemon 侧 `LSPModuleService.updateRemotePreferences()` 将 diff 转成 `Map<String, Object>`
6. `ConfigManager.updateModulePrefs(...)` 把变更写回数据库
7. 然后再调用 `((LSPInjectedModuleService) loadedModule.service).onUpdateRemotePreferences(group, diff)`
   把本次 diff 推送给注入态监听者

### 关键点

Preferences 的跨进程同步不是“多个进程同时写同一个 `SharedPreferencesImpl`”，而是：

- 写端把变更提交给 daemon
- daemon 更新中心数据库
- daemon 再把变更 diff 广播给注入态订阅者

---

## 4.4 读路径：被注入进程

被注入进程里调用：

`VectorContext.getRemotePreferences(group)`

过程：

1. `VectorContext` 按 group 缓存 `VectorRemotePreferences`
2. `VectorRemotePreferences` 初始化时调用
   - `ILSPInjectedModuleService.requestRemotePreferences(group, callback)`
3. daemon 侧 `LSPInjectedModuleService.requestRemotePreferences(...)`
   - 根据 `Binder.getCallingUid() / PER_USER_RANGE` 算出当前 userId
   - 调 `ConfigManager.getModulePrefs(mPackageName, userId, group)` 取当前快照
   - 如果传入了 callback，则把 callback 注册到 `callbacks[group]`
   - 并对 callback 做 `linkToDeath()`，进程死掉就自动移除
4. 初始 map 通过 `Bundle` 返回给 `VectorRemotePreferences`
5. 之后这个进程内所有读操作都走本地 `ConcurrentHashMap`

### 关键点

这里并不是每次 `getString()` 都 IPC，而是：

- **第一次拿快照**
- **后续靠 callback 收增量更新**

这就是它支持多进程同步的关键。

---

## 4.5 注入态的增量同步机制

`IRemotePreferenceCallback.aidl` 只有一个方法：

- `oneway void onUpdate(in Bundle map)`

也就是异步单向回调。

当模块自身进程调用 `updateRemotePreferences()` 写入后：

1. daemon 更新 DB
2. daemon 调 `LSPInjectedModuleService.onUpdateRemotePreferences(group, diff)`
3. 遍历该 group 下所有 callback
4. 对每个 callback 调 `onUpdate(diff)`
5. 注入进程里的 `VectorRemotePreferences.callback.onUpdate()`：
   - 应用 `delete`
   - 应用 `put`
   - 通知本地 listener

### 这意味着什么

- 同一模块被注入到多个目标进程时，它们看到的是同一份 per-user/group 数据
- 某个进程写入后，其他已订阅的目标进程会收到增量变更
- 同步方向是 **daemon -> 各注入进程**

---

## 4.6 一个很重要的实现细节：`clear()` 看起来没有真正跨进程落地

从当前代码实现看，`clear()` 的处理存在一个明显边界：

### 模块侧 `RemotePreferences.Editor`

构造 diff 时会写入：

- `clear = true`
- `delete = ...`
- `put = ...`

### 但 daemon 侧 `LSPModuleService.updateRemotePreferences()`

只处理了：

- `delete`
- `put`

**没有处理 `clear`**。

### 注入侧 `VectorRemotePreferences.callback.onUpdate()`

也只处理了：

- `delete`
- `put`

**同样没有处理 `clear`**。

### 结论

按当前实现推断：

- `edit().clear().commit()/apply()` 会清掉当前进程本地缓存
- 但不一定会真正清空 daemon 数据库里的整组数据
- 也不会把“整组清空”正确同步到注入进程

如果要彻底删除整个 group，当前更可靠的路径反而是：

- `IXposedService.deleteRemotePreferences(group)`

也就是说，**当前实现里“整组删除”与“clear 编辑器语义”并不完全等价**。

这个点值得你后续特别注意。

---

## 5. `listRemoteFiles` / `openRemoteFile` 的实现原理

## 5.1 文件真正存在哪里

远程文件的根目录在 `ConfigFileManager` 里定义：

- 基础目录：`/data/adb/lspd/modules`

实际每个模块、每个用户的 files 目录是：

`/data/adb/lspd/modules/<userId>/<packageName>/files/`

这里的 `files` 就是 `LSPModuleService.FILES_DIR` 常量。

### 这意味着什么

- 同一模块、同一 userId 下，所有相关进程共享同一目录
- 不同 Android 用户之间是隔离目录
- 共享本质是“daemon 统一管理并打开同一个真实文件目录”

---

## 5.2 路径安全限制

不管读还是写，调用前都会先走：

`ConfigFileManager.ensureModuleFilePath(path)`

它禁止以下情况：

- `null`
- 包含路径分隔符 `/` 或 `\\`
- `.`
- `..`

### 结论

这个 API 只允许 **单层文件名**，不允许子目录和路径穿越。

也就是说：

- 允许：`config.json`
- 不允许：`subdir/config.json`
- 不允许：`../xxx`

---

## 5.3 `listRemoteFiles()`：模块自身进程

模块 app 进程调用 `XposedService.listRemoteFiles()` 时：

1. 走 `IXposedService.listRemoteFiles()`
2. daemon 侧 `LSPModuleService.listRemoteFiles()`
3. `ensureModule()` 校验调用者确实是该模块自己的 UID
4. `ConfigFileManager.resolveModuleDir(packageName, "files", userId, Binder.getCallingUid())`
5. 列出目录内容并返回字符串数组

`resolveModuleDir(...)` 会：

- 生成目录路径
- `mkdirs()` 确保目录存在
- 尝试修正 SELinux label 到 `u:object_r:xposed_data:s0`
- `chown(uid, uid)`
- `chmod(0755)`

### 关键点

真正共享的是同一个文件系统目录；Binder 只负责把“列目录”和“打开文件”这两个动作代理出去。

---

## 5.4 `openRemoteFile()`：模块自身进程

模块 app 进程调用 `XposedService.openRemoteFile(name)` 时：

1. 走 `IXposedService.openRemoteFile(name)`
2. daemon 侧 `LSPModuleService.openRemoteFile(path)`
3. 校验模块身份 + 校验文件名合法性
4. `resolveModuleDir(...)` 找到目录
5. 使用
   `ParcelFileDescriptor.open(file, MODE_CREATE | MODE_READ_WRITE)`
6. 把 FD 通过 Binder 返回给模块进程

### 关键点

- 模块自己的进程拿到的是 **可读写 FD**
- 文件不存在会自动创建
- 共享不是“把宿主目录直接暴露给 app”，而是 daemon 代开文件后把 FD 传回去

---

## 5.5 注入态 `listRemoteFiles()` / `openRemoteFile()`

在被注入进程里，`VectorContext` 走的是 `ILSPInjectedModuleService`：

### `listRemoteFiles()`

- `VectorContext.listRemoteFiles()` -> `service.getRemoteFileList()`
- daemon 侧 `LSPInjectedModuleService.getRemoteFileList()`
- 根据调用者 UID 推出 userId
- 打开同一个 `/data/adb/lspd/modules/<userId>/<packageName>/files/` 目录并列出文件

### `openRemoteFile()`

- `VectorContext.openRemoteFile(name)` -> `service.openRemoteFile(name)`
- daemon 侧 `LSPInjectedModuleService.openRemoteFile(path)`
- 同样校验文件名
- 打开同一个目录下的文件
- 使用的是 `ParcelFileDescriptor.MODE_READ_ONLY`

### 关键点

注入态与模块自身进程访问的是 **同一批文件**，差别只是权限：

- 模块自身进程：读写 + 创建
- 注入态目标进程：只读

这就是 remote file 多进程共享的核心。

---

## 5.6 一个细节：注入态不会修改目录 owner

`LSPInjectedModuleService.openRemoteFile()` / `getRemoteFileList()` 调用：

`resolveModuleDir(mPackageName, FILES_DIR, userId, -1)`

而模块进程那条链路传的是 `Binder.getCallingUid()`。

这说明：

- 模块自身进程访问时，daemon 可以顺便把目录 chown 给模块 uid
- 注入态访问时传 `-1`，语义上等于“不改 owner”

所以注入态只是读取 daemon 管理好的目录，不会改变目录所有权。

---

## 6. 多用户 / 多进程是如何隔离又共享的

这里的关键计算是：

- `userId = callingUid / PER_USER_RANGE`
- `appId = callingUid % PER_USER_RANGE`

### 6.1 为什么同一模块多个进程能共享

因为最终访问的 key 都是：

- `packageName`
- `userId`
- `group`（Preferences）或固定 `files/` 目录（文件）

所以同一个模块在同一 Android 用户下，不管注入到多少个进程：

- 读到的都是同一份偏好设置
- 看到的都是同一目录下的文件

### 6.2 为什么不同用户不会串数据

因为：

- Preferences 存储时带 `user_id`
- 文件路径也带 `<userId>` 目录层级

所以 Work Profile / 多用户环境天然隔离。

---

## 7. 这套方案相对传统方案的本质区别

如果你以前接触的是老 Xposed 常见方案（比如 world-readable preferences 或 `XSharedPreferences`），这套实现的思路完全不一样。

新方案的特点是：

1. **不依赖 app 私有目录直接跨进程读取**
2. **不依赖 XML 文件轮询刷新**
3. **由 daemon 统一做鉴权、存储和分发**
4. **Preferences 用“快照 + diff callback”同步**
5. **文件用“中心目录 + Binder 传 FD”共享**

所以它更像一个：

- daemon 托管的 KV 存储服务 + 文件服务

而不是 Android 原生 `SharedPreferences` 的跨进程模式。

---

## 8. 三个 API 分别对应的真实行为

## 8.1 `getRemotePreferences(group)`

### 在模块自身进程

- 通过 `IXposedService.requestRemotePreferences(group)` 读初始快照
- 本地缓存为 `RemotePreferences`
- `edit().commit/apply()` 通过 `updateRemotePreferences(group, diff)` 写回 daemon
- daemon 写 DB，并把 diff 推给注入态进程

### 在被注入进程

- 通过 `ILSPInjectedModuleService.requestRemotePreferences(group, callback)` 读初始快照
- 本地缓存为 `VectorRemotePreferences`
- 不能 `edit()`，只读
- 后续靠 callback 收增量同步

### 多进程共享本质

- 中心存储：SQLite `configs`
- 多进程同步：Binder 回调推 diff

---

## 8.2 `listRemoteFiles()`

### 在模块自身进程

- 调 `IXposedService.listRemoteFiles()`
- daemon 列 `/data/adb/lspd/modules/<userId>/<packageName>/files/`

### 在被注入进程

- 调 `ILSPInjectedModuleService.getRemoteFileList()`
- daemon 列同一个目录

### 多进程共享本质

- 中心存储：同一个真实目录
- 多进程访问：daemon 统一代理列目录

---

## 8.3 `openRemoteFile(name)`

### 在模块自身进程

- daemon 用 `MODE_CREATE | MODE_READ_WRITE` 打开
- 可创建、可读写

### 在被注入进程

- daemon 用 `MODE_READ_ONLY` 打开
- 只能读

### 多进程共享本质

- 中心存储：同一个真实文件
- 多进程访问：daemon 统一代开，然后用 Binder 回传 `ParcelFileDescriptor`

---

## 9. 一句话总结这 3 个 API 的设计哲学

可以把这三者理解成：

- `getRemotePreferences()`：一个 **daemon 托管的、按模块/用户隔离的 KV 配置中心**
- `listRemoteFiles()` / `openRemoteFile()`：一个 **daemon 托管的、按模块/用户隔离的共享文件区**

它们的“多进程共享”都不是进程之间直接互相共享，而是：

> 所有进程都访问 daemon 维护的同一份状态。

---

## 10. 当前实现里最值得记住的几个点

1. `XposedInterface` 注入态只读，真正写 Preferences / 文件的是模块自身进程那条 `XposedService` 链路。  
2. Preferences 存在 SQLite，不是 XML。  
3. 文件存在 `/data/adb/lspd/modules/<userId>/<packageName>/files/`。  
4. Preferences 同步是“初始快照 + Binder diff 回调”。  
5. 文件共享是“daemon 统一开 FD + 回传 `ParcelFileDescriptor`”。  
6. 路径只允许单层文件名，不支持子目录。  
7. 多用户通过 `userId` 做硬隔离。  
8. 从当前代码看，`Editor.clear()` 的跨进程落地/同步语义并不完整，删除整组建议走 `deleteRemotePreferences(group)`。  

---

## 11. 如果你后面还要继续深入，建议继续看这几个点

- `LSPModuleService.ensureModule()`：模块 app 进程调用时的身份校验
- `LSPInjectedModuleService.callbacks`：注入态 callback 注册与死亡回收
- `ConfigManager.cachedConfig`：daemon 对配置的内存缓存
- `ConfigFileManager.resolveModuleDir()`：目录创建、SELinux label、owner/权限修正
- `VectorModuleManager.loadModule()`：为什么注入态能直接拿到 `ILSPInjectedModuleService`

如果你愿意，我下一步可以继续帮你把这份文档再补成一张“时序图版”，把 **模块进程写入 -> daemon 落库 -> 注入进程收到回调** 画成更直观的流程图。
