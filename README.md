# xleaptic fix × 小米 AI 眼镜

> 基于 [uiharuayako/xleaptic](https://github.com/uiharuayako/xleaptic) 的非官方 Leaptic 戒指 Android 客户端分支。
> 本分支新增 **小米 AI 眼镜联动**、**上下文自动手势路由** 与 **戒指手势后台保活/低延迟优化**。

- 作者：**lloydixn**
- 当前版本：**0.2.3**（Android `versionCode 213`）
- 基于上游版本：xLeaptic 0.3.1
- 应用名称：**xleaptic fix**（包名保持 `io.github.xleaptic`，兼容 XiaoLink 与无障碍服务）
- 原项目：[uiharuayako/xleaptic](https://github.com/uiharuayako/xleaptic)
- 本仓库：[lloydixn/xleaptic-xiaomi-glass](https://github.com/lloydixn/xleaptic-xiaomi-glass)
- 分支：`feat/glasses-gesture-control`
- 许可证：Apache License 2.0

## 功能概览

### 原有功能

- BLE 连接 Leaptic 戒指，读取心率、HRV、睡眠、步数、血氧、压力、体温等健康记录
- 本地 SQLite 存储，按天查看和导出
- Health Connect、Intervals.icu 数据导出
- 后台健康同步
- 戒指闹钟 / 手机定时震动提醒
- Windows / macOS 桌面手势遥控与快捷键转发（原项目自带）

### 本分支新增

- **小米 AI 眼镜专属手势触控**（配合 XiaoLink）
- **眼镜态 / 日常态自动切换**，无需逐项手动绑定
- **音乐播放状态识别**，上下滑根据是否播放音乐自动切换「切歌 / 滑屏」
- **手势保活前台服务 + 后台自动重连 + 点击窗口防深睡**
- **BLE 高连接优先级、无障碍 IPC 精简**
- **隐藏最近任务卡片 + 1×1 透明无障碍悬浮窗防冻结**
- **亮屏 / 解锁 / 蓝牙恢复 / 任务被划掉时立即重连，重连退避上限 10 秒**
- **独立 `:guard` 后台守护进程（前台服务）：每 20 秒检查心跳与无障碍状态，手势服务掉线时自动拉起**
- **无 root 设计**：不执行 `su`、不写 `/data/adb`、不使用 root 脚本；可选通过 ADB 授予 `WRITE_SECURE_SETTINGS` 实现无障碍自动写回
- 通知使用权失效时媒体状态混合兜底：媒体会话缺失但音频仍播放时可懒查前台包名，避免短视频声音误判为音乐
- 更详细的手势路由日志：`adb logcat -s Xleaptic`

## 手势规则

启用自定义手势后，xLeaptic 每次收到戒指手势都会按当前状态自动选择动作。

### 小米 AI 眼镜专属态

触发条件：手机已通过经典蓝牙连接小米 AI 眼镜，且 XiaoLink（`wtf.mahdi.glassesconnect`）眼镜会话心跳就绪。

| 手势 | 动作 |
| --- | --- |
| 单击 | 播放 / 暂停 |
| 双击 | 拍照（通知 XiaoLink 执行） |
| 三击 | 开始录像（通知 XiaoLink 执行） |
| 长按 | 结束录像（通知 XiaoLink 执行） |
| 上滑 / 下滑 | 按下方「上下滑规则」执行 |

### 日常态

触发条件：眼镜未连接，或 XiaoLink 会话未就绪。

| 手势 | 动作 |
| --- | --- |
| 单击 | 播放 / 暂停 |
| 双击 | 点按屏幕中心 |
| 三击 | 让手机响一声 |
| 长按 | 相机快门（需先校准一次相机与坐标） |
| 上滑 / 下滑 | 按下方「上下滑规则」执行 |

### 上下滑规则（两种状态共用）

- 音乐播放中：上滑 = 上一首，下滑 = 下一首
- 音乐暂停 / 无音乐：上滑 = 屏幕上滑，下滑 = 屏幕下滑
- 息屏、锁屏或无障碍不可用时，滑屏自动降级为上一首 / 下一首

### 长按相机快门校准

日常态长按要触发快门，需要先在「手势与动作」中任选一行选择一次「相机快门」并校准：

1. 打开 xLeaptic →「手势与动作」
2. 任意一行点进去 → 选择「相机快门」
3. 选择相机应用，填写快门坐标（屏幕百分比）
4. 保存后，相机 App 在前台且屏幕亮屏解锁时，长按即可点按该快门位置

## 安装与配置

### 环境要求

- Android 8.0（API 26）及以上，支持 BLE 的手机
- 小米 AI 眼镜 + 配套修改版 XiaoLink（含 `RingGestureReceiver` 接收手势广播与 `SESSION_STATE` 心跳）
- 本版本完全不涉及 root；全部手势、跨应用控制、前台识别和后台守护均使用普通应用权限完成

### 1. 安装 APK

使用 Release 中的 APK，或按下文「构建」自行编译：

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

### 2. 连接戒指

1. 打开 xLeaptic →「我的戒指」→「扫描附近戒指」
2. 授予附近设备 / 蓝牙权限，选择 Leaptic 戒指连接
3. 连接成功后保持 xLeaptic 后台运行

### 3. 开启手势

1. 进入「我的戒指」→「手势与动作」
2. 点「启用自定义手势」
3. 开启系统无障碍服务：**xLeaptic Service**
4. 开启通知使用权：**xLeaptic 媒体识别**（用于准确判断音乐播放状态）
5. 将 xLeaptic 的省电策略设为「无限制」，允许后台运行
6. 在页面顶部确认状态：`眼镜蓝牙`、`XiaoLink 后台`、`当前方案`

> 启用自定义手势后，本分支的自动路由会接管全部六种手势；原有逐手势绑定只在需要对特定手势单独覆盖时才需要配置。

### 4. 与 XiaoLink 配合

1. 手机上安装**修改版 XiaoLink**（包名 `wtf.mahdi.glassesconnect`），并在 XiaoLink 中连接眼镜
2. XiaoLink 保持后台常驻，xLeaptic 会接收其会话心跳
3. 当 xLeaptic 显示「眼镜蓝牙：已连接 / XiaoLink 后台：运行中（会话就绪）」时，即进入**眼镜专属态**

重要：

- 官方「小米眼镜」App 与 XiaoLink 都使用眼镜的经典蓝牙控制会话，**不能同时保持连接**；使用 XiaoLink 时请强行停止或禁用官方 App
- 眼镜重置后，先在官方 App 中解绑并重新走一次添加流程，再切回 XiaoLink，避免经典蓝牙连接反复断开
- XiaoLink 广播契约：
  - 手势 action：`io.github.xleaptic.action.RING_GESTURE`（兼容 `yet.another.xleaptic.action.RING_GESTURE`）
  - extra：`gesture` = `SINGLE_TAP` / `DOUBLE_TAP` / `TRIPLE_TAP` / `LONG_PRESS` / `SWIPE_UP` / `SWIPE_DOWN`
  - 会话心跳 action：`wtf.mahdi.glassesconnect.action.SESSION_STATE`
  - extras：`ready`（boolean）、`address`（string）

## 手势延迟与保活说明

本分支针对以下现象做了优化：

| 旧问题 | 原因 | 本分支处理 |
| --- | --- | --- |
| 后台手势无反应，过一会才恢复 | `RingSession` 仅在主界面 `onStart` 时重连 BLE，后台断连后停在 `IDLE`，且最大 30 秒退避 | 新增 `GestureKeepAliveService` 前台服务 + 后台自动重连（1.5s / 3s / 6s / 10s 退避）；亮屏、解锁、蓝牙恢复或任务被划掉时立即重连 |
| 息屏后单击延迟很久才执行 | 650ms 点击归组窗口使用 `Handler.postDelayed` + `uptimeMillis`，深睡时定时器暂停 | 改用 `elapsedRealtime`，点击窗口内持有短 `PARTIAL_WAKE_LOCK` |
| 后台进程被系统冻结 | 无前台服务保护 | `specialUse` 前台服务 + 低优先级静默常驻通知 + 1×1 透明 `TYPE_ACCESSIBILITY_OVERLAY` 悬浮窗（GKD 同款思路） |
| 手动划掉后台任务后服务丢失 | 应用出现在最近任务中，可能被随手划掉 | 主界面 `excludeFromRecents=true` 隐藏最近任务卡片；`GestureKeepAliveService` 设置 `stopWithTask=false` + `START_STICKY`，`onTaskRemoved` 时保持服务并触发重连 |
| 进程被系统彻底杀掉 | 无障碍服务被关闭后无人恢复 | 独立 `:guard` 前台服务守护进程每 20 秒检查心跳；主进程/FGS 掉线超过 50 秒时跨进程拉起 `GestureKeepAliveService`；无障碍被关闭时优先通过 ADB 授权的 `WRITE_SECURE_SETTINGS` 写回，未授权则通知提示手动开启 |
| 通知使用权已授权但媒体会话为空/过期 | `classify(activeSessions)` 返回 NONE，实际音频仍在播放 | `MediaState.resolve()` 混合兜底：先懒查前台包名，非短视频/信息流时按播放中处理 |
| BLE 通知延迟 | 默认连接间隔较慢 | 连接后请求 `CONNECTION_PRIORITY_HIGH` |
| 每次手势多一次无障碍 IPC | `currentPackage()` 总在主线程调用 `getRootInActiveWindow()` | 已授予通知使用权时跳过该 IPC |

说明：

- 单击/双击仍有约 650ms 的连击归组等待，这是为了稳定识别双击和三击；三击在第 3 下时立即触发
- Leaptic 戒指连续约 5 分钟无触控会进入智能触控休眠，**先双击戒指触控区唤醒，再做手势**
- 后台保活服务仅在手势开启且戒指连接/重连期间运行，关闭手势或手动断开后自动停止
- **最近任务卡片默认隐藏**：主界面不会出现在最近任务列表中，可通过桌面图标或常驻通知重新打开
- **通知使用权不需要 App 后台常驻**：系统按需绑定 `MediaListenerService`，权限本身在进程重启后仍有效；真正需要常驻的是承载戒指 BLE 与手势处理的无障碍/前台服务进程
- **本版本不包含任何 root 相关内容**：没有 `su` 调用、没有 `service.d` 脚本、没有 root 授权按钮
- **无障碍自愈（可选，ADB 授权）**：Android 不允许普通应用自行重新启用无障碍服务。若系统仍关闭无障碍，可在电脑执行一次：
  ```bash
  adb shell pm grant io.github.xleaptic android.permission.WRITE_SECURE_SETTINGS
  ```
  授权后 `:guard` 守护进程会在检测到无障碍被关闭时自动写回 `enabled_accessibility_services` 并设置 `accessibility_enabled=1`，触发系统重新绑定；未授权时守护进程只能继续保活主服务，并通过通知提示手动重新开启无障碍。
- **独立守护进程开销**：`:guard` 是单独的普通 Android 进程和前台服务，每 20 秒只做一次心跳文件 mtime 检查 + 一次无障碍启用状态查询；不轮询广播、不持 WakeLock、不调用系统命令。内存主要为 Android 进程共享内存，常驻私有内存很小，CPU 几乎为 0；代价是通知栏会多一条低优先级“xLeaptic 后台守护”常驻通知。
- **通知使用权不需要 App 后台常驻**：通知监听服务由系统按需绑定，权限在进程重启后仍有效；真正需要常驻的是承载戒指 BLE 与手势处理的前台/无障碍服务进程。

## 隐藏后台卡片、保活与无障碍自愈

| 机制 | 作用 | 代价 / 说明 |
| --- | --- | --- |
| `excludeFromRecents=true` + `singleTask` | 不在最近任务中显示卡片，避免被手动划掉 | 需要从桌面图标或通知重新打开；不影响服务运行 |
| 无障碍服务 + 1×1 透明悬浮窗 | 让主进程拥有可见窗口，降低 HyperOS 息屏冻结概率 | 随无障碍服务连接/断开自动添加/移除 |
| `specialUse` 前台服务 | 低优先级常驻通知 + `START_STICKY` + `stopWithTask=false` + 20 秒心跳文件 | 手势关闭或手动断开戒指后自动停止 |
| 独立 `:guard` 守护进程 | 主进程被划掉/回收后重新拉起手势前台服务；检查并提示无障碍状态 | 同样是前台服务，会多一条静默常驻通知；每 20 秒一次轻量检查 |
| 亮屏/解锁/蓝牙恢复立即重连 | 消除长时间休眠后的重连真空期 | 重连退避缩短到最大 10 秒 |
| ADB 授予 `WRITE_SECURE_SETTINGS`（可选） | 系统关闭无障碍时自动写回设置并触发重新绑定 | 非 root；需电脑 USB 调试执行一次 `pm grant`；不授权也可正常使用 |
| 通知使用权 | 读取媒体会话的播放状态 | 不需要单独的后台常驻；它是权限而非保活手段 |
| 媒体状态混合兜底 | 通知使用权已授权但媒体会话为空/过期时懒查前台包名，非短视频/信息流则按播放处理 | 减少长时间休眠后切换上下曲失效、避免短视频声音误判 |

## 权限说明

| 权限 / 服务 | 用途 |
| --- | --- |
| 蓝牙扫描 / 连接 | 连接 Leaptic 戒指 |
| 无障碍服务（xLeaptic Service） | 点按屏幕、滑屏、相机快门、判断前台应用 |
| 通知使用权（xLeaptic 媒体识别） | 读取系统媒体会话，准确判断音乐是否播放 |
| 通知权限 | 显示手势保活前台服务通知 |
| 精确闹钟 | 戒指闹钟 / 手机定时震动提醒（原有功能） |
| 前台服务 | 保持后台手势 BLE 连接与重连；独立 `:guard` 进程守护 |
| 安全设置写入（可选，ADB 授予） | 仅用于系统关闭无障碍时自动写回 `enabled_accessibility_services`，不需要 root |

应用不包含统计或遥测；手势广播仅发送给指定的 XiaoLink 包名。

## 代码结构

```text
app/src/main/java/io/github/xleaptic/
├─ ContextRouter.java          # 眼镜态 / 日常态自动手势路由
├─ GlassesMode.java            # 眼镜蓝牙状态 + XiaoLink 心跳检测
├─ MediaState.java             # 媒体会话 / 音乐播放状态识别
├─ MediaListenerService.java   # 通知使用权监听服务
├─ GestureKeepAliveService.java# 手势保活前台服务、亮屏/解锁重连、心跳文件
├─ GestureGuardService.java    # 独立 :guard 进程守护、跨进程拉起主服务、无障碍自愈
├─ RingSession.java            # 戒指会话、后台重连、手势分发
├─ RingControlService.java     # 无障碍服务：1×1 透明悬浮窗、点按 / 滑屏 / 相机快门
├─ GestureActions.java         # 手势动作执行与媒体键
├─ GesturePanel.java           # 手势与动作界面
├─ ble/RingClient.java         # BLE 命令队列与按键事件解析
├─ ble/GattLink.java           # GATT 连接与通知订阅
└─ protocol/RingTouch.java     # 戒指按键帧解析与连击归组
```

## 构建

要求：

- JDK 17
- Android SDK Platform 37.0
- Android Build Tools 36.0.0

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

APK 输出：

```text
app/build/outputs/apk/debug/app-debug.apk
```

单元测试：

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

## 调试

查看手势事件与路由日志：

```powershell
adb logcat -s Xleaptic
```

关键日志：

- `ring button event=...`：戒指原始按键事件（1 下滑、2 上滑、3 点击、4 长按）
- `ring gesture ...`：归组后的手势
- `route mode=... music=... fg=... notify=...`：当前路由方案与媒体状态
- `schedule ring reconnect ...` / `background ring reconnect`：后台重连

## 已知限制

- 眼镜联动需要配套修改版 XiaoLink，原版 XiaoLink 不含手势接收器与心跳
- 官方小米眼镜 App 与 XiaoLink 不能同时占用眼镜控制会话
- 屏幕点按 / 滑屏 / 相机快门依赖无障碍服务，且要求屏幕亮屏解锁；锁屏或息屏时上下滑会降级为媒体切歌
- 相机快门坐标需按实际相机界面校准，更换相机或横竖屏后可能需要重新校准
- XiaoLink 依赖眼镜蓝牙保持连接；眼镜重启或系统蓝牙异常后需重新建立连接
- 桌面客户端（Windows / macOS）保持上游原样，本分支的手势路由与保活优化仅针对 Android
- 隐藏最近任务卡片后，无法通过最近任务切换回应用；请使用桌面图标或常驻通知打开
- 本版本不含任何 root 功能；在没有通过 ADB 授予 `WRITE_SECURE_SETTINGS` 的情况下，普通应用无法阻止用户/系统手动关闭无障碍服务，只能保持进程存活、由系统重新绑定并通过通知提示手动开启

## 致谢与许可

- 上游项目：[uiharuayako/xleaptic](https://github.com/uiharuayako/xleaptic)
- 协议参考：[ColorfulCSZ/leaptic-sync](https://github.com/ColorfulCSZ/leaptic-sync)
- 相关原型：[Shimizu233/Yet-Another-Xleaptic](https://github.com/Shimizu233/Yet-Another-Xleaptic)

本项目遵循 Apache License 2.0，详见 [LICENSE](LICENSE)。