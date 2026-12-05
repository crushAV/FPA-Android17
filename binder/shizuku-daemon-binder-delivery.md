# Shizuku 项目分析：shell/root 环境下 daemon 如何把 Binder 传递给声明了 Provider 的 App

## 1. 问题范围

这份说明聚焦于当前仓库里 **Shizuku server（daemon）在 shell 或 root 身份下运行时**，是如何把自身的 `IBinder` 发送到一个 **声明了 `ShizukuProvider`（或兼容 Provider）** 的普通 App 进程中的。

本文重点覆盖：

- daemon 是如何启动的
- server 何时判断“某个 app 需要接收 binder”
- server 如何跨进程调用目标 app 的 `ContentProvider`
- app 侧如何接收 binder 并完成握手
- 这一机制的权限约束、时序、边界与特殊情况

> 结论先行：
>
> Shizuku 的核心做法不是让 app 主动去 `bindService`，而是让 **运行在 root/adb(shell) 身份下的 Shizuku server 主动监听 app/uid 启动事件**，然后通过目标 app 暴露的 `content://<package>.shizuku` Provider 执行 `call("sendBinder")`，把 server 自己的 binder 封装进 `BinderContainer` 发给 app。app 收到后再反向调用 `attachApplication` 完成注册与能力同步。

---

## 2. 相关模块总览

这条链路主要涉及下面几个模块：

### 2.1 daemon 启动入口

- `manager/src/main/jni/starter.cpp`
- `manager/src/main/java/moe/shizuku/manager/starter/Starter.kt`

作用：

- 确保 Shizuku server 只能在 **uid 0（root）** 或 **uid 2000（shell/adb）** 下启动
- 通过 `/system/bin/app_process` 启动 Java 主类
- 最终进入 `rikka.shizuku.server.ShizukuService`

### 2.2 server 主体

- `server/src/main/java/rikka/shizuku/server/ShizukuService.java`

作用：

- 作为 daemon 主服务运行
- 注册 app/uid 观察器
- 在启动时和后续 app 启动时，把 binder 下发给目标 app
- 响应 app 侧的 `attachApplication`

### 2.3 发送逻辑

- `server/src/main/java/rikka/shizuku/server/BinderSender.java`

作用：

- 监听进程启动/uid 活跃
- 判断某个 uid 下的包是否是 Shizuku 客户端或 manager
- 调用 `ShizukuService.sendBinderToUserApp(...)`

### 2.4 app 侧 Provider 接收入口

- `api/provider/src/main/java/rikka/shizuku/ShizukuProvider.java`
- `api/provider/src/main/AndroidManifest.xml`

作用：

- 对外暴露 `content://<applicationId>.shizuku`
- 接收 server 的 `call("sendBinder")`
- 把收到的 binder 交给 `Shizuku.onBinderReceived(...)`

### 2.5 app 侧握手与状态维护

- `api/api/src/main/java/rikka/shizuku/Shizuku.java`

作用：

- 保存收到的 server binder
- `linkToDeath`
- 调用服务端 `attachApplication`
- 收到 `bindApplication(...)` 回调后，标记 binder 可用并唤醒监听器

### 2.6 辅助类

- `api/provider/src/main/java/moe/shizuku/api/BinderContainer.java`
- `server/src/main/java/rikka/shizuku/server/api/IContentProviderUtils.java`

作用：

- `BinderContainer`：把 `IBinder` 包成 `Parcelable` 通过 `Bundle` 传输
- `IContentProviderUtils.callCompat(...)`：兼容不同 Android 版本的 `IContentProvider.call(...)` 签名

---

## 3. daemon 是如何以 shell/root 身份启动的

### 3.1 启动命令来源

`Starter.kt` 中定义了：

- `userCommand = <nativeLibraryDir>/libshizuku.so`
- `internalCommand = "$userCommand --apk=<manager apk path>"`

也就是说，Shizuku manager 最终会让用户在 shell/root 环境执行 `libshizuku.so` 这个 native starter。

### 3.2 starter 的关键行为

`starter.cpp` 的流程可以概括为：

1. 检查当前 uid，必须是 `0` 或 `2000`
2. root 场景下切换 cgroup / mount namespace
3. root 场景下额外检查 SELinux：确认普通 app 能对当前 su 上下文执行 binder `call/transfer`
4. 杀掉旧的 `shizuku_server`
5. 找到 manager APK 路径
6. 通过 `/system/bin/app_process` 启动：
   - 主类：`rikka.shizuku.server.ShizukuService`
   - 进程名：`shizuku_server`
   - `CLASSPATH`：manager APK

所以，**shell/root 的差别主要体现在 server 进程的运行 uid、SELinux context 和它拥有的系统权限**；但一旦 `ShizukuService` 启动完成，后续“把 binder 发给 app”的主链路是同一套。

---

## 4. 哪些 app 会被认为是“应该接收 binder 的目标”

Shizuku 不是把 binder 广播给所有 app，而是只发给满足条件的包。

### 4.1 普通客户端 app 的识别条件

在 `BinderSender.sendBinder(int uid, int pid)` 中，server 会：

1. 根据 uid 取得这个 uid 对应的全部 package
2. 逐个读取 `PackageInfo.requestedPermissions`
3. 如果包声明了：
   - `moe.shizuku.manager.permission.API_V23`
   则认为它是普通 Shizuku 客户端候选

而 `api/provider/src/main/AndroidManifest.xml` 里又自动声明了：

- `<uses-permission android:name="moe.shizuku.manager.permission.API_V23" />`
- `<meta-data android:name="moe.shizuku.client.V3_SUPPORT" android:value="true" />`

因此，**正常接入 `provider` 依赖的 app，会自动满足“我是 Shizuku V3 客户端”的识别条件**。

### 4.2 manager 的识别条件

如果包声明的是：

- `moe.shizuku.manager.permission.MANAGER`

则走 manager 分支。此时 server 还会再次校验该权限是否真的授予给当前 pid/uid，然后调用：

- `ShizukuService.sendBinderToManger(...)`

manager 本质上也还是通过自己的 Provider 接收 binder，只是权限和后续能力更高。

---

## 5. server 在什么时机触发“发送 binder”

Shizuku 有两类触发时机：**启动后的全量补发** 和 **app 启动时的实时发送**。

### 5.1 server 启动后的全量补发

`ShizukuService` 构造函数里：

- 先 `BinderSender.register(this)`
- 再在主线程 `post`：
  - `sendBinderToClient()`
  - `sendBinderToManager()`

`sendBinderToClient()` 会遍历所有用户下的已安装包：

- 只要包声明了 `API_V23`，就直接调用 `sendBinderToUserApp(...)`

这一步的意义是：

- 如果某些目标 app 此时已经安装，甚至已经在运行，server 启动后也能主动补发 binder
- 不完全依赖后续的“进程启动事件”

### 5.2 app 启动时的实时发送

`BinderSender.register(...)` 里做了两件事：

1. 注册 `ProcessObserver`
2. Android 8.0+ 再注册 `UidObserver`

#### ProcessObserver

主要处理：

- `onForegroundActivitiesChanged(...)`
- `onProcessStateChanged(...)`
- `onProcessDied(...)`

它用 `PID_LIST` 避免重复处理同一个 pid。一旦识别到新进程，就调用：

- `sendBinder(uid, pid)`

#### UidObserver

主要处理：

- `onUidActive(...)`
- `onUidCachedChanged(uid, false)`
- `onUidIdle(...)`
- `onUidGone(...)`

它用 `UID_LIST` 避免重复处理同一个 uid。识别到 uid“开始活跃”时会调用：

- `sendBinder(uid, -1)`

这里 `pid = -1` 表示当前只知道 uid，不针对具体 pid 做权限检查。

### 5.3 为什么要同时监听进程和 uid

这是一种“尽量稳妥”的设计：

- `ProcessObserver` 更偏向具体进程
- `UidObserver` 更偏向 app 整体活跃状态

两者结合，可以提高“app 刚启动就收到 binder”的成功率。

> 项目根目录 `README.md` 还特别提到：
>
> 在 Android 8.0 上，ADB 身份对 `registerUidObserver` 的权限受限，因此一些**不是由 Activity 拉起的进程**可能无法稳定触发；这也是 shell/adb 模式与 root 模式在兼容性上的一个差异点。

---

## 6. 真正的下发动作：server 如何把 Binder 送进 app

核心实现位于：

- `ShizukuService.sendBinderToUserApp(Binder binder, String packageName, int userId, boolean retry)`

这一步是整条链路最关键的部分。

### 6.1 先临时加入省电白名单

发送前会先调用：

- `DeviceIdleControllerApis.addPowerSaveTempWhitelistApp(packageName, 30 * 1000, userId, ..., "shell")`

意思是：

- 临时把目标 app 加进省电白名单 30 秒
- 减少后台限制、冻结、Doze 等因素导致的 Provider 拉起失败

这说明 Shizuku 不只是“发一个 Binder”，还显式考虑了 Android 现代系统对后台组件拉起的限制。

### 6.2 目标 Provider 的 authority 是固定规则拼出来的

代码直接使用：

- `name = packageName + ".shizuku"`

所以对于一个包 `com.example.app`，server 会访问：

- `content://com.example.app.shizuku`

这与 `ShizukuProvider` 在清单里的标准声明完全一致：

```xml
<provider
    android:name="rikka.shizuku.ShizukuProvider"
    android:authorities="${applicationId}.shizuku"
    android:exported="true"
    android:multiprocess="false"
    android:permission="android.permission.INTERACT_ACROSS_USERS_FULL" />
```

### 6.3 server 通过 system_server 取得目标 Provider

Shizuku server 调用：

- `ActivityManagerApis.getContentProviderExternal(name, userId, token, name)`

这里有几个关键点：

#### 1）不是普通 app 侧 `ContentResolver.call`

这里发起调用的是 **运行在 shell/root 的 server**，并且是通过 ActivityManager 向 `system_server` 请求“拿到某个 app 的外部 Provider 引用”。

#### 2）会在需要时拉起目标 app 进程

`getContentProviderExternal(...)` 的语义相当于：

- 向系统请求 authority 对应的 `IContentProvider`
- 如果目标进程没起来，系统会拉起对应进程/Provider

所以，**Shizuku 并不要求目标 app 自己先主动连接 server**；相反，是 server 主动把 Provider 拉起来，然后往里塞 binder。

#### 3）`token` 故意传 `null`

源码里有一段非常关键的注释：

- `getContentProviderExternal` / `removeContentProviderExternal` 内部把 `IBinder` token 当作 `HashMap` key
- 跨进程后 token 会变成 `BinderProxy`
- `BinderProxy` 的 `hashCode()` 不适合作为这个 key
- 因此这里直接传 `null`，避免后续 `removeContentProviderExternal` 失效

这是一个很典型的 Android binder 细节坑，Shizuku 已经在代码里规避了。

### 6.4 检查 Provider 是否可用，不行就重试一次

拿到 provider 后，server 会先执行：

- `provider.asBinder().pingBinder()`

如果 provider 已经是死的：

1. 记录日志
2. 若允许重试：
   - `forceStopPackageNoThrow(packageName, userId)`
   - 等 1 秒
   - 递归调用一次 `sendBinderToUserApp(..., retry = false)`

说明 Shizuku 在实际设备兼容性上做了兜底：

- Provider 偶发拉起但 binder 不可用时，尝试杀进程再拉一次
- 只重试一次，避免死循环

### 6.5 用 `Bundle + BinderContainer` 把 binder 发过去

server 构造：

- `extra.putParcelable("moe.shizuku.privileged.api.intent.extra.BINDER", new BinderContainer(binder))`

然后执行：

- `IContentProviderUtils.callCompat(provider, null, name, "sendBinder", null, extra)`

也就是最终对 app Provider 发起：

- `call("sendBinder", null, extras)`

其中 `extras` 里包含的是 **Shizuku server 自己的 binder**。

### 6.6 调用结束后释放外部 Provider 引用

最后在 `finally` 中调用：

- `ActivityManagerApis.removeContentProviderExternal(name, token)`

避免外部引用泄漏。

---

## 7. app 侧 Provider 是如何接收 binder 的

目标 app 接收入口在：

- `ShizukuProvider.call(...)`

### 7.1 Provider 的约束条件

`ShizukuProvider.attachInfo(...)` 中强制要求：

- `android:multiprocess` 必须是 `false`
- `android:exported` 必须是 `true`

原因分别是：

- `multiprocess=false`：server 识别的是 app/uid 启动，不是每个独立进程都精准感知；Provider 固定在单一进程能减少复杂度
- `exported=true`：shell/root 身份的 server 才能从 app 外部访问这个 Provider

### 7.2 `call("sendBinder")` 的处理逻辑

`ShizukuProvider.call(...)` 收到请求后：

1. 设置 `extras` 的 classloader 为 `BinderContainer` 的 classloader
2. 根据 method 分发
3. 当 `method == "sendBinder"` 时，进入 `handleSendBinder(...)`

`handleSendBinder(...)` 的核心逻辑：

1. 如果当前已经有一个活着的 Shizuku binder：
   - 直接忽略，避免重复覆盖
2. 否则从 `extras` 里取出 `BinderContainer`
3. 如果拿到了 binder：
   - 调用 `Shizuku.onBinderReceived(container.binder, getContext().getPackageName())`
4. 如果启用了多进程支持：
   - 再发一个 app 内广播 `ACTION_BINDER_RECEIVED`
   - 让同 app 的其它进程也能同步得到 binder

所以，**Provider 本身只负责“接收并转交”，真正的初始化在 `Shizuku.onBinderReceived(...)` 里完成。**

---

## 8. app 收到 binder 后如何完成握手

app 侧真正的状态建立发生在：

- `Shizuku.onBinderReceived(@Nullable IBinder newBinder, String packageName)`

### 8.1 本地保存 binder，并监听死亡

收到新 binder 后，`Shizuku` 会：

1. 保存到静态字段 `binder`
2. 转成 `IShizukuService`
3. `linkToDeath(DEATH_RECIPIENT, 0)`

这样在 server 重启或死亡时，app 能收到 binder dead 事件并清理状态。

### 8.2 反向调用 server 的 `attachApplication`

接下来它会立刻尝试：

1. `attachApplicationV13(...)`
2. 如果失败，再回退 `attachApplicationV11(...)`

这两个方法本质上都是直接对 server binder 执行原始 `transact(...)`，把下面这些信息传回 server：

- app 侧的 `IShizukuApplication` 回调 binder
- 当前包名 `packageName`
- API 版本信息

也就是说：

- **`sendBinder` 只是把 server 的 binder 送到 app 手里**
- **`attachApplication` 才是 app 向 server 正式“报到注册”的握手**

### 8.3 server 侧 `attachApplication(...)` 做了什么

`ShizukuService.attachApplication(...)` 中，server 会：

1. 检查 `application` 和 `args`
2. 取出请求的包名 `ATTACH_APPLICATION_PACKAGE_NAME`
3. 读取 binder 调用方的真实 `callingUid/callingPid`
4. 校验：该包名必须属于这个 `callingUid`
5. 为这个调用方建立 `ClientRecord`
6. 生成返回 `Bundle`，内容包括：
   - server uid
   - server version
   - server patch version
   - server SELinux context
   - 对普通 app 来说，还包括是否已授权 `API_V23`

最后 server 回调 app 侧的：

- `IShizukuApplication.bindApplication(reply)`

### 8.4 app 什么时候才算“binder ready”

app 侧 `IShizukuApplication.bindApplication(...)` 回调收到后，会：

- 更新 `serverUid/serverApiVersion/serverContext/permissionGranted` 等状态
- 调用 `scheduleBinderReceivedListeners()`
- 将 `binderReady = true`

从这里开始，业务代码才能稳定使用：

- `Shizuku.getUid()`
- `Shizuku.checkSelfPermission()`
- `Shizuku.bindUserService(...)`
- `Shizuku.transactRemote(...)`

所以完整语义是：

1. Provider 收到 server binder
2. `Shizuku.onBinderReceived(...)`
3. app 调用 `attachApplication`
4. server 校验并回调 `bindApplication`
5. app 标记 binder ready

---

## 9. 一条完整时序图

```mermaid
sequenceDiagram
    participant User as 用户/启动脚本
    participant Starter as libshizuku.so starter
    participant Server as ShizukuService (root/shell)
    participant AMS as system_server / ActivityManager
    participant App as 目标 App 进程
    participant Provider as <pkg>.shizuku Provider
    participant Client as rikka.shizuku.Shizuku

    User->>Starter: 在 root 或 adb shell 下执行 starter
    Starter->>Server: 通过 app_process 启动 ShizukuService
    Server->>Server: registerProcessObserver/registerUidObserver
    Server->>Server: 启动后全量 sendBinderToClient()

    App->>AMS: 进程启动 / UID 活跃
    AMS-->>Server: ProcessObserver / UidObserver 回调
    Server->>Server: BinderSender.sendBinder(uid, pid)
    Server->>AMS: getContentProviderExternal("<pkg>.shizuku")
    AMS->>Provider: 拉起目标 Provider（必要时启动 App）
    AMS-->>Server: 返回 IContentProvider
    Server->>Provider: call("sendBinder", extras{BinderContainer(serverBinder)})
    Provider->>Client: Shizuku.onBinderReceived(serverBinder, packageName)
    Client->>Server: attachApplication(appCallbackBinder, packageName, apiVersion)
    Server->>Server: 校验 callingUid 与 packageName；建立 ClientRecord
    Server-->>Client: bindApplication(reply)
    Client->>Client: binderReady = true；通知监听器
```

---

## 10. 为什么这个设计能工作

### 10.1 Binder 天然保留调用方身份

app 后续拿着 server binder 发起调用时，server 可以通过 binder 调用链拿到：

- `callingUid`
- `callingPid`

因此 Shizuku server 可以像系统服务一样，针对调用者做权限和身份判断。

### 10.2 Provider 是 Android 中“最容易被外部稳定拉起的入口之一”

相比让 app 主动连接一个 shell/root 进程，Provider 路线有几个优点：

- authority 可预测：`${package}.shizuku`
- system_server 能负责组件拉起
- `Bundle` 可直接传 `IBinder`
- 支持按 userId 定位到正确用户空间里的 app

### 10.3 握手是双向的，不只是单向注入

server 虽然先把 binder 送给 app，但 app 还需要反向执行 `attachApplication`：

- 这样 server 能建立客户端记录
- 能确认包名确实属于调用 uid
- 能把权限状态与 server 信息同步回 app

所以它不是“偷偷塞一个 binder 完事”，而是一套**注入 + 注册 + 回调确认** 的完整协议。

---

## 11. 权限与安全边界

### 11.1 为什么 Provider 要求 `INTERACT_ACROSS_USERS_FULL`

`ShizukuProvider` 文档与示例清单都要求：

- `android:permission="android.permission.INTERACT_ACROSS_USERS_FULL"`

目的不是让普通 app 获得跨用户能力，而是为了**限制谁可以从 app 外部访问这个 Provider**：

- 普通第三方 app 通常拿不到这个权限
- shell / system / 高权限环境可以访问
- 同 app 内部访问自身 Provider 不受这个限制影响

这就让 Provider 成为一个“只对自己和 Shizuku server 开放”的入口。

### 11.2 为什么 server 还要检查请求权限声明

`BinderSender.sendBinder(...)` 在真正发 binder 前，会先检查目标包是否声明了：

- `API_V23`（普通客户端）
- 或 `MANAGER`（manager）

这意味着 Shizuku 并不会向无关 app 盲目尝试注入 binder。

### 11.3 为什么 `attachApplication` 还要再次校验包名归属

即便 app 已经拿到了 binder，server 仍要求：

- `requestPackageName` 必须属于 `Binder.getCallingUid()` 对应的包列表

这一步避免了“一个进程拿着 binder 伪装成另一个包名注册”。

---

## 12. shell 模式与 root 模式的共同点和差异

### 12.1 共同点

两种模式下，**binder 下发主链路完全一致**：

1. `starter` 启动 `ShizukuService`
2. `BinderSender` 监听 app/uid 启动
3. `sendBinderToUserApp` 获取 Provider
4. `call("sendBinder")` 发送 `BinderContainer`
5. app 侧 `attachApplication`

### 12.2 差异点

### 权限能力不同

- `root` 模式：server 运行在 uid 0，通常权限更强
- `shell` 模式：server 运行在 uid 2000，能力取决于 Android 版本给 shell 的系统权限

### SELinux 限制不同

- `root` 模式下，starter 会显式检查当前 su 上下文是否允许 app 与其进行 binder `call/transfer`
- 如果不允许，启动直接失败

### app 发现/触发的兼容性不同

根目录 `README.md` 明确提到：

- Android 8.0 上，ADB 对 `registerUidObserver` 权限有限
- 因此某些不是由 Activity 拉起的进程，可能无法及时触发 binder 下发

所以在一些老系统上：

- `root` 模式通常比 `adb shell` 模式更稳定

---

## 13. 多进程 app 的补充机制

Shizuku 的主发送目标其实是 **Provider 所在进程**。

如果 app 是多进程应用，`ShizukuProvider` 提供了第二层分发：

### 13.1 Provider 进程收到 binder 后广播给同 app 其它进程

当调用了：

- `ShizukuProvider.enableMultiProcessSupport(...)`

并且 Provider 进程收到 binder 后，会发送：

- `ACTION_BINDER_RECEIVED`

其它进程可通过：

- `requestBinderForNonProviderProcess(context)`

尝试：

1. 先注册接收广播
2. 再对自身 Provider 调 `call("getBinder")`
3. 如果 Provider 进程里已经缓存了活着的 binder，则直接返回

这说明 **server 不需要分别给 app 的每个进程都发一次 binder**；Shizuku 优先保证 Provider 所在主进程先拿到 binder，然后 app 内部自己做二次共享。

---

## 14. 与 legacy `REQUEST_BINDER` 路径的关系

仓库里还有一条历史路径：

- `shell/src/main/java/rikka/shizuku/shell/ShizukuShellLoader.java`
- `manager/src/main/java/moe/shizuku/manager/shell/ShellBinderRequestHandler.kt`
- action: `rikka.shizuku.intent.action.REQUEST_BINDER`

这条链路是：

- shell loader 主动向 manager 发广播/启动 Activity 请求 binder
- manager 再把 binder 回传给 shell loader 提供的接收 binder

它主要服务于 shell loader / 兼容老方案，不是本文所讨论的 **“server 主动把 binder 发给声明了 Provider 的普通 app”** 的主路径。

换句话说：

- **普通 Shizuku app：主路径是 Provider `sendBinder`**
- **shell loader / legacy 场景：主路径是 `REQUEST_BINDER`**

---

## 15. 回答原问题：daemon 到底是怎么把 binder 传给 app 的？

可以浓缩成下面 8 步：

1. 用户通过 root 或 adb shell 启动 `libshizuku.so`
2. `libshizuku.so` 用 `app_process` 拉起 `rikka.shizuku.server.ShizukuService`
3. `ShizukuService` 注册 `ProcessObserver` / `UidObserver`
4. 当目标 app 启动或 server 启动后全量扫描到该 app 时，`BinderSender` 发现该包声明了 `API_V23` 或 `MANAGER`
5. server 通过 `ActivityManager.getContentProviderExternal("<pkg>.shizuku", userId, ...)` 拿到目标 Provider
6. server 调用该 Provider 的 `call("sendBinder")`，把自己的 binder 作为 `BinderContainer` 放进 `Bundle`
7. app 侧 `ShizukuProvider` 收到后，调用 `Shizuku.onBinderReceived(...)`
8. `Shizuku` 再反向调用 server 的 `attachApplication`，完成客户端注册、权限同步和 binder ready

所以最核心的一句话是：

> **Shizuku daemon 通过“监听 app 启动 + 调用 app 的 exported Provider + 在 Bundle 中传递 BinderContainer”来完成 binder 下发。**

---

## 16. 对开发者最有价值的落地点

如果你是在看这个项目并想确认“我的 app 为什么能收到/收不到 binder”，优先检查以下几点：

### 16.1 Provider 是否正确声明

必须满足：

- authority 是 `${applicationId}.shizuku`
- `android:exported="true"`
- `android:multiprocess="false"`
- 最好使用 `android.permission.INTERACT_ACROSS_USERS_FULL` 保护 Provider

### 16.2 是否声明了 Shizuku 权限

普通 app 必须声明：

- `moe.shizuku.manager.permission.API_V23`

否则 `BinderSender.sendBinder(...)` 根本不会把它当作目标客户端。

### 16.3 app 是否真的启动到了 Provider 所在进程

Shizuku 主要观察的是：

- 进程状态
- uid 活跃状态

如果你的场景是特殊后台进程、冷门组件启动路径，尤其在老系统和 adb 模式下，可能不会像 Activity 启动那样稳定触发。

### 16.4 是否被系统后台限制影响

虽然 server 已经做了 30 秒临时白名单，但厂商系统仍可能额外限制 Provider 拉起或广播分发。

### 16.5 是否已经收到了 binder 但尚未完成 `attachApplication`

app 真正可用的时机不是“收到了 binder 对象”那一刻，而是：

- `bindApplication(...)` 回调完成后
- `Shizuku` 内部监听器被触发后

业务代码应通过 `Shizuku.addBinderReceivedListener(...)` 等方式等待，而不是过早调用 API。

---

## 17. 总结

Shizuku 在 shell/root 环境下把 binder 传给 app 的机制，本质上是一个 **由高权限 daemon 主动驱动的 Provider 注入协议**：

- **启动层**：native starter 用 root/adb 身份拉起 `ShizukuService`
- **发现层**：`BinderSender` 监听进程/uid 启动，并筛选声明了 Shizuku 权限的包
- **投递层**：`ShizukuService.sendBinderToUserApp` 借助 `getContentProviderExternal` 找到 `${package}.shizuku`，再执行 `call("sendBinder")`
- **接收层**：`ShizukuProvider` 从 `Bundle` 中取出 `BinderContainer`
- **握手层**：`Shizuku.onBinderReceived` 反向 `attachApplication`
- **完成层**：server 校验身份并回调 `bindApplication`，app 进入 binder-ready 状态

因此，Shizuku 的设计非常接近 Android 系统服务的工作方式：

- 用 Binder 保留调用方身份
- 用 Provider 完成初始 binder 引导
- 用后续握手建立正式的客户端记录与权限模型

如果只记一句话，可以记成：

> **Shizuku 不是让 app 去“找 server”，而是让 server 发现 app 后，主动调用 app 的 Provider，把自己的 binder 注入进去。**

