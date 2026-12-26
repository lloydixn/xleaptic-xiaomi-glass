# xleaptic fix × 小米 AI 眼镜

> 基于 [uiharuayako/xleaptic](https://github.com/uiharuayako/xleaptic) 的非官方 Leaptic 戒指 Android 客户端分支。
> 本分支新增 **小米 AI 眼镜联动**、**三场景可自定义手势方案**、**单进程低开销后台保活** 与 **戒指设置「其他设置」页**。

- 作者：**lloydixn**
- 当前版本：**0.3.8（本地待审核，未发布）**（Android `versionCode 308`）
- 基于上游版本：xLeaptic 0.3.1
- 应用名称：**xleaptic fix**（包名保持 `io.github.xleaptic`，兼容 XiaoLink 与无障碍服务）
- 原项目：[uiharuayako/xleaptic](https://github.com/uiharuayako/xleaptic)
- 本仓库：[lloydixn/xleaptic-xiaomi-glass](https://github.com/lloydixn/xleaptic-xiaomi-glass)
- 许可证：Apache License 2.0

## 功能概览

- BLE 连接 Leaptic 戒指，读取心率、HRV、睡眠、步数、血氧、压力、体温等健康记录
- 本地 SQLite 存储，按天查看和导出
- Health Connect、Intervals.icu 数据导出
- 后台健康同步（`SyncJob` 与前台手势连接共用同一 BLE 会话，不额外抢连）
- 戒指闹钟 / 手机定时震动提醒
- **小米 AI 眼镜专属触控**（配合 XiaoLink）
- **三场景独立手势方案**：眼镜专属 / 日常音乐控制 / 日常短视频控制，每个场景 6 个手势可单独自定义
- **自动场景切换**：眼镜就绪 → 眼镜专属；短视频 App 前台 → 短视频控制；音乐播放/音乐 App 前台 → 音乐控制
- **单进程保活**：前台服务 + 1×1 无障碍悬浮窗 + 60 秒心跳 + JobScheduler 低频巡检
- **自适应 BLE 连接优先级**：亮屏高优先级保证触控灵敏，息屏切回均衡优先级降低耗电
- **「其他设置」独立页**：隐藏后台卡片开关、后台保活、通知使用权、无障碍服务、无障碍自愈
- 不涉及任何 root 功能：不执行 `su`、不写 `/data/adb`、不使用 root 脚本

## 手势与动作

进入「我的戒指 → 手势与动作」，顶部有「自动切换场景」开关和 3 张场景卡片；点击任意场景卡片可编辑该场景的 6 个手势动作。

> 手势方案只保存「戒指事件 → 动作」映射，不改变戒指原始触控模式，也不干涉系统触控功能。启用前仍需点「启用自定义手势」让戒指进入事件模式。

### 1. 小米 AI 眼镜专属触控

触发条件：手机已连接小米 AI 眼镜，且 XiaoLink（`wtf.mahdi.glassesconnect`）会话心跳就绪。

| 手势 | 默认动作 |
| --- | --- |
| 单击 | 播放 / 暂停 |
| 双击 | 眼镜拍照（通知 XiaoLink 执行 `take_photo`） |
| 三击 | 眼镜开始录像（通知 XiaoLink 执行 `toggle_record`） |
| 长按 | 眼镜结束录像（通知 XiaoLink 执行 `toggle_record`） |
| 上滑 | 播放时上一首，否则向上滑屏 |
| 下滑 | 播放时下一首，否则向下滑屏 |

### 2. 日常 · 音乐控制

触发条件：非眼镜场景、自动切换开启，音乐播放中或音乐 App 在前台。

| 手势 | 默认动作 |
| --- | --- |
| 单击 | 播放 / 暂停 |
| 双击 | 下一首 |
| 三击 | 上一首 |
| 长按 | 不执行动作（可自定义） |
| 上滑 | 增大媒体音量 |
| 下滑 | 减小媒体音量 |

### 3. 日常 · 短视频控制

触发条件：非眼镜场景、自动切换开启，前台为短视频/信息流 App（抖音、快手、B 站、小红书、TikTok 等）。

| 手势 | 默认动作 |
| --- | --- |
| 单击 | 播放 / 暂停 |
| 双击 | 点赞（无障碍双击屏幕中心） |
| 三击 | 不执行动作（可自定义） |
| 长按 | 不执行动作（可自定义） |
| 上滑 | 下一个视频（向上滑屏） |
| 下滑 | 上一个视频（向下滑屏） |

- 点赞 / 上下切换依赖无障碍服务；无障碍不可用时上下滑会降级为媒体键上一首/下一首。
- 每个场景可单独选择任意动作：媒体键、音量、屏幕点按/滑动、打开应用、广播给自动化应用、相机快门、双击点赞、眼镜拍照/录像、恢复本方案默认等。
- 关闭「自动切换场景」后，使用当前选中的场景卡片作为固定方案；点击卡片可切换当前方案并编辑。

## 戒指设置 → 其他设置

从「我的戒指 → 戒指设置」进入独立「其他设置」页：

| 项目 | 说明 |
| --- | --- |
| 隐藏后台卡片 | 运行时通过 `AppTask.setExcludeFromRecents` 动态生效，默认开启；关闭后重新出现在最近任务 |
| 后台保活 | 显示当前保活状态（手势开启且有新鲜心跳时为「运行中」） |
| 通知使用权 | 显示状态；点击跳转系统通知使用权设置 |
| 无障碍服务 | 显示状态；点击跳转系统无障碍设置 |
| 无障碍自愈 | 默认关闭的独立开关；开启且已通过 ADB 授予 `WRITE_SECURE_SETTINGS` 时，才能在系统关闭无障碍后自动写回并触发重绑；下方提供 ADB 授权方法 |

手势与动作页不再放置通知使用权、无障碍等权限入口，只负责手势方案与动作映射。

## 保活与性能（0.3.0 单进程方案）

0.2.3 的独立 `:guard` 进程会使常驻内存和 CPU 偏高；0.3.0 改为单进程 P1 方案：

| 机制 | 实现 |
| --- | --- |
| 单进程 | 移除 `:guard` 进程与第二条常驻通知，只保留主进程 |
| 前台服务 | `GestureKeepAliveService`：`specialUse` 前台服务 + `START_STICKY` + `stopWithTask=false` + `onTaskRemoved` |
| 无障碍防冻结 | `RingControlService` 持有 1×1 透明 `TYPE_ACCESSIBILITY_OVERLAY` 悬浮窗 |
| 心跳 | 60 秒写一次心跳文件（0.2.3 为 20 秒） |
| 看门狗 | `GestureWatchdogJobService` 由 JobScheduler 每 15 分钟巡检一次；仅当心跳过期时尝试拉起前台服务并执行无障碍自愈 |
| 无障碍自愈 | 主进程内检查；仅在用户在「其他设置」开启开关、已通过 ADB 授予 `WRITE_SECURE_SETTINGS` 且无障碍被关闭时写回设置并触发系统重绑；默认关闭，不自动修改系统设置 |
| 触控灵敏度 | 亮屏时 BLE 使用 `CONNECTION_PRIORITY_HIGH`；息屏切回 `CONNECTION_PRIORITY_BALANCED` 降低后台耗电 |
| 前台识别 | `RingControlService` 缓存 `TYPE_WINDOW_STATE_CHANGED` 的应用包名，手势路由直接读取缓存，减少每次手势的 IPC |
| 重连 | 退避 1.5s → 3s → 6s → 10s → 30s → 60s；亮屏/解锁/蓝牙恢复/任务被划掉时立即重连 |
| 媒体状态 | 有通知使用权时优先媒体会话；会话缺失/过期时结合系统音频与前台包名做混合兜底 |

说明：

- 非 root 下无法阻止用户手动「强行停止」应用或系统彻底禁用无障碍服务；这时只能重新打开应用或在系统设置中开启无障碍。
- 如希望系统关闭无障碍后自动写回，可在电脑执行一次（不需要 root）：

```bash
adb shell pm grant io.github.xleaptic android.permission.WRITE_SECURE_SETTINGS
```

- 后台耗电和触控灵敏度存在权衡：亮屏高优先级会略增功耗，但保证戒指触控响应；息屏切回均衡优先级降低功耗。

## 使用配置

1. 安装 APK，打开 xLeaptic，授予蓝牙权限并连接戒指
2. 进入「我的戒指 → 手势与动作」→「启用自定义手势」
3. 进入「戒指设置 → 其他设置」：
   - 按需开启/关闭「隐藏后台卡片」
   - 开启「通知使用权」（识别音乐/视频播放状态）
   - 开启「无障碍服务」xLeaptic Service
   - 可选：用 ADB 授予安全设置权限后，在「其他设置」手动打开「无障碍自愈」开关；未授权时打开开关会弹出 ADB 授权提示并保持关闭
4. 将 xLeaptic 省电策略设为「无限制」
5. 若使用眼镜联动：安装修改版 XiaoLink，连接眼镜并在 XiaoLink 保持后台运行

## XiaoLink 广播契约

- 手势 action：`io.github.xleaptic.action.RING_GESTURE`
- 接收方：`wtf.mahdi.glassesconnect`（XiaoLink）
- extra：`gesture` = `SINGLE_TAP` / `DOUBLE_TAP` / `TRIPLE_TAP` / `LONG_PRESS` / `SWIPE_UP` / `SWIPE_DOWN`
- 会话心跳 action：`wtf.mahdi.glassesconnect.action.SESSION_STATE`
- extras：`ready`（boolean）、`address`（string）

## 代码结构

```text
app/src/main/java/io/github/xleaptic/
├─ ContextRouter.java          # 三场景路由（眼镜 / 音乐 / 短视频）
├─ GestureSchemes.java         # 三场景默认映射、持久化与重置
├─ GlassesMode.java            # 眼镜蓝牙状态 + XiaoLink 心跳检测
├─ MediaState.java             # 媒体会话 / 音乐播放状态识别
├─ MediaListenerService.java   # 通知使用权监听服务
├─ GestureKeepAliveService.java# 单进程前台服务、亮屏/息屏优先级、60s 心跳
├─ GestureWatchdog.java        # JobScheduler 15 分钟巡检调度
├─ GestureWatchdogJobService.java# 低频看门狗与无障碍自愈
├─ AccessibilitySelfHeal.java  # ADB 授权后的无障碍写回
├─ RecentsPreference.java      # 隐藏最近任务卡片运行时开关
├─ OtherSettingsActivity.java  # 独立「其他设置」页
├─ RingSession.java            # 戒指会话、后台重连、手势分发
├─ RingControlService.java     # 无障碍服务：1×1 悬浮窗、点按/滑屏、双击点赞、包名缓存
├─ GestureActions.java         # 动作执行
├─ GesturePanel.java           # 场景卡片手势与动作界面
└─ ble/GattLink.java           # GATT 连接与自适应连接优先级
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

## 调试

```powershell
adb logcat -s Xleaptic
```

关键日志：

- `ring button event=...`：戒指原始按键事件
- `route scene=... action=... music=... fg=...`：当前场景、动作与媒体状态
- `schedule ring reconnect ...` / `kick ring reconnect`：后台重连
- `gesture watchdog scheduled` / `watchdog requested gesture keepalive restart`：看门狗

## 已知限制

- 手势联动需要配套修改版 XiaoLink，原版 XiaoLink 不含手势接收器与心跳
- 官方小米眼镜 App 与 XiaoLink 不能同时占用眼镜控制会话
- 屏幕点按 / 滑屏 / 点赞 / 相机快门依赖无障碍服务，且要求屏幕亮屏解锁
- 短视频点赞与上下切换依赖目标 App 的界面响应，不同 App/版本可能有差异，可在对应场景内自定义动作
- 本版本不含任何 root 功能；未通过 ADB 授予 `WRITE_SECURE_SETTINGS` 时，普通应用无法阻止用户或系统手动关闭无障碍服务
- 桌面客户端（Windows / macOS）保持上游原样，本分支的手势路由与保活优化仅针对 Android
- 隐藏最近任务卡片后，无法通过最近任务切换回应用；请使用桌面图标或常驻通知打开

## 致谢与许可

- 上游项目：[uiharuayako/xleaptic](https://github.com/uiharuayako/xleaptic)
- 协议参考：[ColorfulCSZ/leaptic-sync](https://github.com/ColorfulCSZ/leaptic-sync)
- 相关原型：[Shimizu233/Yet-Another-Xleaptic](https://github.com/Shimizu233/Yet-Another-Xleaptic)

本项目遵循 Apache License 2.0，详见 [LICENSE](LICENSE)。