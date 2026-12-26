# xleaptic fix × 小米 AI 眼镜

> 基于 [uiharuayako/xleaptic](https://github.com/uiharuayako/xleaptic) 的非官方 Leaptic 戒指 Android 客户端分支。  
> 在保留上游戒指连接、健康数据、同步与导出能力的基础上，重点增强 **小米 AI 眼镜联动、四方案手势路由、方案作用域自定义、后台保活与媒体控制兼容性**。

- 作者：**lloydixn**
- 当前版本：**0.3.9**（Android `versionCode 309`）
- 基于上游版本：xLeaptic 0.3.1
- 应用名称：**xleaptic fix**（包名保持 `io.github.xleaptic`，兼容 XiaoLink、无障碍服务与历史数据）
- 原项目：[uiharuayako/xleaptic](https://github.com/uiharuayako/xleaptic)
- 本仓库：[lloydixn/xleaptic-xiaomi-glass](https://github.com/lloydixn/xleaptic-xiaomi-glass)
- 许可证：Apache License 2.0

## 核心特性

- BLE 连接 Leaptic 戒指，读取心率、HRV、睡眠、步数、血氧、压力、体温等健康记录
- 本地 SQLite 按天存储与查询，支持 Health Connect、Intervals.icu 导出
- 后台健康同步与手势连接复用同一 BLE 会话，不额外抢连
- 戒指闹钟 / 手机定时震动提醒
- **小米 AI 眼镜专属触控**：配合 XiaoLink 实现拍照、开始/结束录像
- **四套独立手势方案**：小米 AI 眼镜专属 / 日常音乐 / 日常短视频 / 桌面方案，每套 6 个手势独立保存
- **方案作用域**：用户可自定义音乐 / 视频 / 桌面方案适用的 App，支持搜索、勾选、确认保存与恢复默认
- **自动场景切换**：根据眼镜状态、前台 App、用户作用域与音乐会话自动选择方案
- **桌面方案**：系统桌面且没有音乐会话（播放或暂停）时生效，6 个手势均可绑定打开指定应用
- **单进程低开销保活**：前台服务 + 1×1 无障碍悬浮窗 + 60 秒心跳 + JobScheduler 15 分钟低频巡检
- **媒体控制兼容优化**：MediaController 直控 + 动作声明校验 + 系统媒体键回退 + 冷启动/首次打开重试
- **「其他设置」独立页**：隐藏后台卡片开关、后台保活状态、通知使用权、无障碍服务、无障碍自愈、授权应用列表
- 不涉及任何 root 功能：不执行 `su`、不写 `/data/adb`、不使用 root 脚本

## 与原版 / 上游的主要区别

| 能力 | 上游 / 原版 | xleaptic fix |
| --- | --- | --- |
| 手势方案 | 单一套动作映射 | 眼镜专属 / 音乐 / 短视频 / 桌面 四套独立方案 |
| 场景切换 | 无 | 按眼镜连接、前台 App、用户作用域、音乐会话自动切换 |
| 作用域 | 无 | 音乐 / 视频 / 桌面三个方案均可自定义适用 App |
| 桌面场景 | 无 | 桌面无音乐会话时启用独立桌面方案，避免与音乐/视频方案手势冲突 |
| 眼镜联动 | 无 | 通过 XiaoLink 广播实现眼镜拍照、录像开始/结束 |
| 后台保活 | 无 | 单进程前台服务 + 无障碍悬浮窗 + 心跳 + JobScheduler 巡检 |
| 无障碍自愈 | 无 | 默认关闭的用户开关；开启且 ADB 授权后自动写回无障碍设置 |
| 媒体控制 | 系统媒体键 | MediaController 直控优先、动作能力校验、前台/播放/最近权重、重试与媒体键回退 |
| 应用选择 | 简单列表 | 应用名/包名搜索、选中高亮、取消/确认显式生效 |
| 应用列表权限 | 未声明 | 声明 `QUERY_ALL_PACKAGES`，其他设置页提供授权入口与状态 |

## 四套手势方案

进入「我的戒指 → 手势与动作」，顶部有「自动切换场景」开关和 4 张方案卡片；点击任意卡片可编辑该方案的 6 个手势动作。

> 手势方案只保存「戒指事件 → 动作」映射，不改变戒指原始触控模式，也不干涉系统触控功能。启用前仍需点击「启用自定义手势」让戒指进入事件模式。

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

「播放时上一首/否则上滑屏幕」「播放时下一首/否则下滑屏幕」仅在眼镜专属方案中提供；日常方案隐藏并自动忽略旧配置残留。

### 2. 日常 · 音乐控制

触发条件：非眼镜场景、自动切换开启，且：

- 前台 App 在音乐作用域名单中；或
- 后台存在音乐会话（正在播放或暂停）；或
- 前台是系统桌面但存在音乐会话

| 手势 | 默认动作 |
| --- | --- |
| 单击 | 播放 / 暂停 |
| 双击 | 下一首 |
| 三击 | 上一首 |
| 长按 | 不执行动作（可自定义） |
| 上滑 | 增大媒体音量 |
| 下滑 | 减小媒体音量 |

### 3. 日常 · 短视频控制

触发条件：非眼镜场景、自动切换开启，前台 App 在视频作用域名单中。

| 手势 | 默认动作 |
| --- | --- |
| 单击 | 播放 / 暂停 |
| 双击 | 点赞（无障碍双击屏幕中心） |
| 三击 | 不执行动作（可自定义） |
| 长按 | 不执行动作（可自定义） |
| 上滑 | 下一个视频（优先向上滑屏，失败回退下一首） |
| 下滑 | 上一个视频（优先向下滑屏，失败回退上一首） |

### 4. 桌面方案

触发条件：**前台处于系统桌面（Launcher），且不存在音乐会话（播放或暂停）**。

- 默认 6 个手势均为「不执行动作」，每个手势都可以绑定「打开指定应用」
- 解决了桌面场景下音乐方案和视频方案同手势绑定不同启动 App 的歧义
- 当后台存在音乐会话（包括暂停）时，桌面让位给音乐方案，保证暂停后仍可单击恢复播放
- 要回到桌面方案，需要滑掉音乐通知或清理音乐 App 后台，使其 MediaSession 消失

## 方案作用域

从「我的戒指 → 戒指设置 → 方案作用域」进入，页面分为三个子页：

- 音乐方案作用域
- 视频方案作用域
- 桌面方案作用域

功能：

- 展示手机已安装应用列表（应用名 + 包名）
- 支持按应用名或包名实时搜索
- 点击应用后整行深绿色高亮，顶部/计数提示当前选中数量
- 底部「取消」放弃草稿，「确认」保存并立即生效
- 「恢复默认名单（确认后生效）」恢复后仍需点击确认
- 未自定义时自动沿用内置识别名单；自定义后以用户名单为准

默认作用域：

- 音乐方案：内置音乐 App 识别名单（网易云、QQ 音乐、小米音乐、Apple Music、汽水音乐、Spotify 等）
- 视频方案：内置短视频/短剧/信息流/视频 App 识别名单（抖音系、快手系、B 站系、红果短剧、小红书、酷安、微博、贴吧、知乎、头条、微视、YouTube、Instagram、TikTok、Kwai 等及其常见变体）
- 桌面方案：系统桌面 / 默认 Launcher

路由优先级：

```text
小米 AI 眼镜专属触控
  > 自动切换关闭时的当前手动方案
  > 系统桌面（无音乐会话）
  > 音乐作用域
  > 视频作用域
  > 桌面自定义作用域（无音乐会话）
  > 后台音乐会话
  > 视频方案回退
```

同一 App 同时加入多个作用域时按以上优先级生效，建议只加入一个方案作用域。

## 手势动作列表

| 分类 | 动作 | 说明 |
| --- | --- | --- |
| 媒体 | 播放 / 暂停、下一首、上一首 | 优先 MediaController 直控，失败回退系统媒体键 |
| 媒体 | 增大媒体音量、减小媒体音量 | 调整 `STREAM_MUSIC` 并显示系统音量条 |
| 媒体 | 播放时上一首 / 否则上滑屏幕、播放时下一首 / 否则下滑屏幕 | 仅眼镜方案可用，结合音乐播放状态自适应 |
| 系统 | 让手机响一声 | ToneGenerator 提示音 |
| 戒指 | 让戒指震动、同步今天 | 需要戒指 READY |
| 应用 | 打开指定应用 | 选择列表支持应用名/包名搜索、选中高亮、取消/确认 |
| 自动化 | 通知自动化应用 | 向指定包名发送 `io.github.xleaptic.action.RING_GESTURE` 广播 |
| 触控 | 点按屏幕、向上/下/左/右滑屏 | 无障碍手势注入，默认使用屏幕中段坐标 |
| 触控 | 点赞 | 屏幕中心双击 |
| 触控 | 相机快门 | 指定相机包名前台时点按快门坐标 |
| 视频 | 下一个视频、上一个视频 | 优先滑屏，失败回退下一首/上一首 |
| 眼镜 | 眼镜拍照、眼镜开始录像、眼镜结束录像 | 向 XiaoLink 广播对应手势 |

触控类动作依赖无障碍服务且要求亮屏解锁。

## 媒体识别与控制优化

主要优化点：

1. **前台 App 识别更可靠**
   - 优先按窗口 Z-order 遍历：`focused` 应用窗口 > `active` 应用窗口 > 首个应用窗口
   - 无障碍事件包名为空时主动失效缓存，下一次手势强制重新查询
   - 通过手势启动任意 App 后立即写入前台包名提示，避免窗口切换过渡期按旧 App 判定
   - 缓存 TTL 800ms，既避免频繁 IPC，也能在事件丢失时纠正
2. **音乐 App 打开即可控制**
   - 前台命中音乐 App / 音乐作用域时立即进入音乐方案，不依赖是否已经开始播放
   - 打开或切换到音乐 App 后开启 15 秒会话预热窗口，控制器未就绪时按 350ms / 750ms / 1400ms 自动重试
   - 重试结束仍未成功则回退系统媒体键
3. **MediaController 选择策略**
   - 优先级：前台音乐 App > 正在播放的音乐会话 > 最近打开的音乐 App
   - 只有 `PlaybackState.actions` 明确声明支持目标动作时才调用 `TransportControls`，避免调用成功但实际无效果
   - 不支持或状态缺失时回退 `AudioManager.dispatchMediaKeyEvent`
4. **Apple Music 兼容**
   - Apple Music 安卓版部分版本对 `TransportControls.skipToNext()/skipToPrevious()` 无响应
   - 对 Apple Music 切歌优先发送系统媒体键并带 `FLAG_FROM_SYSTEM`
   - 保留 `media key skip` / `media transport` 日志便于排查
5. **暂停会话识别**
   - 区分 `PLAYING`、`PAUSED`、`NONE`
   - 桌面存在暂停音乐会话时保持音乐方案：桌面单击暂停后可再次单击恢复播放
   - 音乐播放时打开抖音等视频 App，视频作用域仍优先；返回桌面后检测到暂停会话，继续音乐方案，单击即可恢复播放
   - 不依赖播放状态的场景（已知音乐/视频作用域）跳过每手势 MediaSession 查询

## 后台保活与性能

| 机制 | 实现 |
| --- | --- |
| 单进程 | 移除旧 `:guard` 独立进程与第二条常驻通知，只保留主进程 |
| 前台服务 | `GestureKeepAliveService`：`specialUse` 前台服务 + `START_STICKY` + `stopWithTask=false` + `onTaskRemoved` |
| 无障碍防冻结 | `RingControlService` 持有 1×1 透明 `TYPE_ACCESSIBILITY_OVERLAY` 悬浮窗 |
| 心跳 | 60 秒写一次心跳文件；看门狗仅心跳过期时尝试拉起 |
| 看门狗 | `GestureWatchdogJobService` 由 JobScheduler 每 15 分钟低频巡检 |
| 无障碍自愈 | 默认关闭；仅用户在「其他设置」开启、且已通过 ADB 授予 `WRITE_SECURE_SETTINGS`、且无障碍被关闭时写回设置；无 root |
| 触控与功耗 | 亮屏 `CONNECTION_PRIORITY_HIGH` 保证触控响应；息屏 `BALANCED` 降低耗电 |
| 手势关键路径 | 已知作用域跳过媒体查询；作用域匹配一次读取快照；默认桌面包名进程内缓存；滑屏注入进行中保护避免重叠动画 |
| 后台线程 | 无常驻轮询线程；网络/同步线程仅在对应功能启用时存在；新作用域页面只在前台打开时加载应用列表 |

高优先级连接会略增亮屏功耗，息屏会切回均衡优先级；进程占用主要由 Android 运行时、BLE 协议栈、无障碍与前台服务决定，应用内无持续增长的后台循环或轮询。

## 戒指设置 → 其他设置

| 项目 | 说明 |
| --- | --- |
| 隐藏后台卡片 | 运行时通过 `AppTask.setExcludeFromRecents` 动态生效，默认开启；关闭后重新出现在最近任务 |
| 后台保活 | 显示当前保活状态（手势开启且有新鲜心跳时为「运行中」） |
| 通知使用权 | 显示状态；点击跳转系统通知使用权设置，用于读取媒体会话与暂停状态 |
| 无障碍服务 | 显示状态；点击跳转系统无障碍设置 |
| 授权应用列表 | 显示 `QUERY_ALL_PACKAGES` 状态；点击说明并跳转应用信息/权限管理，便于 MIUI/HyperOS 检查「获取应用列表」权限 |
| 无障碍自愈 | 默认关闭的独立开关；开启且 ADB 授权后才能在无障碍被关闭时自动写回；下方提供 ADB 授权方法 |

## 使用配置

1. 安装 APK，打开 xLeaptic，授予蓝牙权限并连接戒指
2. 进入「我的戒指 → 手势与动作」→「启用自定义手势」
3. 进入「戒指设置 → 其他设置」：
   - 按需开启/关闭「隐藏后台卡片」
   - 开启「通知使用权」（识别音乐/视频播放状态、暂停会话）
   - 开启「无障碍服务」xLeaptic Service
   - 在「授权应用列表」确认状态；若作用域列表为空，按提示打开应用信息允许读取已安装应用
   - 可选：ADB 授予安全设置权限后手动打开「无障碍自愈」开关
4. 进入「戒指设置 → 方案作用域」按需自定义音乐 / 视频 / 桌面方案适用 App
5. 将 xLeaptic 省电策略设为「无限制」
6. 若使用眼镜联动：安装修改版 XiaoLink，连接眼镜并在 XiaoLink 保持后台运行

ADB 授权无障碍自愈（不需要 root）：

```bash
adb shell pm grant io.github.xleaptic android.permission.WRITE_SECURE_SETTINGS
```

## XiaoLink 广播契约

- 手势 action：`io.github.xleaptic.action.RING_GESTURE`
- 接收方：`wtf.mahdi.glassesconnect`（XiaoLink）
- extra：`gesture` = `SINGLE_TAP` / `DOUBLE_TAP` / `TRIPLE_TAP` / `LONG_PRESS` / `SWIPE_UP` / `SWIPE_DOWN`
- 会话心跳 action：`wtf.mahdi.glassesconnect.action.SESSION_STATE`
- extras：`ready`（boolean）、`address`（string）

## 代码结构

```text
app/src/main/java/io/github/xleaptic/
├─ ContextRouter.java            # 四方案路由与媒体状态需求判断
├─ SchemeScope.java              # 用户自定义方案作用域与默认名单匹配
├─ SchemeScopeActivity.java      # 戒指设置 → 方案作用域主页
├─ SchemeScopeAppsActivity.java  # 单个作用域 App 搜索勾选子页（取消/确认）
├─ InstalledApps.java            # 已安装应用列表与搜索数据源
├─ GestureSchemes.java           # 四方案默认映射、持久化与重置
├─ GlassesMode.java              # 眼镜蓝牙状态 + XiaoLink 心跳检测
├─ MediaState.java               # 媒体会话、播放/暂停状态、控制器选择与动作校验
├─ MediaListenerService.java     # 通知使用权监听服务
├─ GestureKeepAliveService.java  # 单进程前台服务、屏幕事件、60s 心跳
├─ GestureWatchdog.java          # JobScheduler 15 分钟巡检调度
├─ GestureWatchdogJobService.java# 低频看门狗与无障碍自愈
├─ AccessibilitySelfHeal.java    # ADB 授权后的无障碍写回
├─ RecentsPreference.java        # 隐藏最近任务卡片运行时开关
├─ OtherSettingsActivity.java    # 独立「其他设置」页
├─ MainActivity.java             # 我的戒指页面与戒指设置入口
├─ RingSession.java              # 戒指会话、后台重连、手势分发
├─ RingControlService.java       # 无障碍服务：1×1 悬浮窗、点按/滑屏、双击点赞、包名缓存
├─ GestureActions.java           # 动作执行与媒体键/媒体控制器回退
├─ GesturePanel.java             # 场景卡片手势与动作界面（含应用搜索/选中高亮/确认）
└─ ble/GattLink.java             # GATT 连接与自适应连接优先级
```

## 构建

要求：

- JDK 17+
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
- `media transport pkg=... actions=...`：MediaController 直控与动作能力
- `media key skip pkg=...`：Apple Music 等回退系统媒体键切歌
- `schedule ring reconnect ...` / `kick ring reconnect`：后台重连
- `gesture watchdog scheduled` / `watchdog requested gesture keepalive restart`：看门狗

## 版本更新亮点

### 0.3.9
- 桌面方案条件升级为「桌面且无音乐会话（播放或暂停）」
- 修复桌面单击暂停后无法再次单击恢复播放
- 修复音乐播放时打开抖音自动暂停，返回桌面后仍是桌面方案的问题
- 打开指定应用 / 方案作用域选择交互优化：点击高亮、显示已选项、取消/确认显式生效

### 0.3.8
- 新增桌面方案，6 个手势均可绑定打开指定应用
- 戒指设置新增「方案作用域」，音乐 / 视频 / 桌面三个子页自定义适用 App
- 应用列表与打开应用选择列表支持按应用名/包名搜索
- 其他设置新增「授权应用列表」与 `QUERY_ALL_PACKAGES`

### 0.3.7
- Apple Music 切歌改为优先系统媒体键并带 `FLAG_FROM_SYSTEM`
- 控制器选择先按前台/播放状态选主会话，再检查动作声明
- 新增媒体控制日志便于定位播放器兼容问题

### 0.3.6
- 扩展国内外短视频、短剧、信息流、视频 App 及其变体识别，仅增加包名字符串，APK 体积增量极小
- 打开/切换到音乐 App 后增加 15 秒会话预热重试窗口
- 红果短剧相关包名与变体识别增强

### 0.3.5
- 前台窗口遍历改为 `focused > active > 首个应用窗口`
- 窗口事件包名为空时失效缓存并强制重查
- 手势启动 App 后立即写入前台包名提示
- 媒体控制器动作声明校验与系统媒体键回退

### 0.3.4
- 「播放时上一首/否则上滑」「播放时下一首/否则下滑」仅保留眼镜场景
- 连击归组窗口 650ms → 400ms，三击仍在第 3 下立即触发
- 滑屏注入 150ms → 220ms，增加滑屏重叠保护
- 已知音乐/短视频/桌面场景跳过 MediaSession 查询

### 0.3.3
- 桌面 Launcher 识别与场景路由适配

### 0.3.2
- 扩展短视频/信息流包名识别
- 音乐控制改为 MediaController 直控 + 动作校验 + 重试/媒体键回退
- 前台包名缓存增加 800ms TTL、`TYPE_WINDOWS_CHANGED` 监听与主动窗口查询

### 0.3.1
- 无障碍自愈从自动执行改为用户独立开关，默认关闭
- 未授权时打开开关弹出 ADB 授权说明并保持关闭

### 0.3.0
- 三场景独立手势方案
- 独立「其他设置」页
- P1 单进程保活，降低后台内存与 CPU 开销

### 0.2.1 – 0.2.3
- `xleaptic fix` 品牌化、隐藏后台卡片、无障碍保活、无 root 守护、媒体状态混合兜底

## 已知限制

- 手势联动需要配套修改版 XiaoLink，原版 XiaoLink 不含手势接收器与心跳
- 官方小米眼镜 App 与 XiaoLink 不能同时占用眼镜控制会话
- 屏幕点按 / 滑屏 / 点赞 / 相机快门依赖无障碍服务，且要求屏幕亮屏解锁
- 短视频点赞与上下切换依赖目标 App 的界面响应，不同 App/版本可能有差异，可在对应场景内自定义动作
- 桌面方案依赖通知使用权识别暂停音乐会话；关闭通知使用权后无法识别暂停状态
- 音乐 App 保留暂停通知/后台会话时，桌面保持音乐方案；需要滑掉音乐通知或清理后台后才会进入桌面方案
- Apple Music 安卓版不同版本媒体控制实现存在差异；已提供系统媒体键优先路径，如何仍不响应可通过日志定位
- 本版本不含任何 root 功能；未通过 ADB 授予 `WRITE_SECURE_SETTINGS` 时，普通应用无法阻止用户或系统手动关闭无障碍服务
- 隐藏最近任务卡片后，无法通过最近任务切换回应用；请使用桌面图标或常驻通知打开
- `QUERY_ALL_PACKAGES` 在侧载安装时正常生效；如上架应用商店需按商店政策说明用途

## 致谢与许可

- 上游项目：[uiharuayako/xleaptic](https://github.com/uiharuayako/xleaptic)
- 协议参考：[ColorfulCSZ/leaptic-sync](https://github.com/ColorfulCSZ/leaptic-sync)
- 相关原型：[Shimizu233/Yet-Another-Xleaptic](https://github.com/Shimizu233/Yet-Another-Xleaptic)

本项目遵循 Apache License 2.0，详见 [LICENSE](LICENSE)。