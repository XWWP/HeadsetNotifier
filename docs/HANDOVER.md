# 交接说明（给接手的 AI / 开发者）

一个 Android 应用：连接蓝牙音频设备时，朗读新通知。纯 Java + framework API，**没有第三方 UI 库、没有 XML 布局**，所有界面在代码里 build。

- 仓库：https://github.com/XWWP/HeadsetNotifier （公开，默认分支 `main`）
- 应用包名：`com.sakura.airannounce`

## 这台设备上的位置

| 用途 | 路径 |
| --- | --- |
| 源码（Linux 环境） | `/workspace/android-build/airannounce` |
| 源码（Android 侧同一目录） | `/data/local/tmp/eta/android-build/airannounce` |
| 构建脚本 | `/workspace/build.sh` |
| 产物 APK | `/storage/emulated/0/Download/QQ/airannounce-debug.apk` |

两个路径是同一个物理目录（bind mount），不需要复制。

## 构建

```bash
# 必须在 Linux 环境（debian chroot）执行
bash /workspace/build.sh            # 等价于 gradle assembleDebug
```

脚本做三件事：

1. 注册 QEMU binfmt（设备是 arm64，官方 `aapt2` 只有 x86_64 版，靠 qemu 透明执行；重启后注册失效，脚本会重新挂）；
2. 用 JDK 21 + Gradle 8.10.2 编译；
3. 把 `app-debug.apk` 复制到 `Download/QQ/`。

本机如果需要覆盖 aapt2（ARM 设备 + QEMU），要在 `~/.gradle/gradle.properties` 里配 `android.aapt2FromMavenOverride`，不要写进仓库：仓库的 `gradle.properties` 只有一句说明注释，并没有提交该属性，CI 也不需要任何 `sed` 处理。

安装（`/storage` 有 SELinux 限制，不能直接 `pm install`）：

```bash
cp /storage/emulated/0/Download/QQ/airannounce-debug.apk /data/local/tmp/a.apk
chmod 644 /data/local/tmp/a.apk
pm install -r /data/local/tmp/a.apk
```

## 推送与发布

网络限制（实测）：`github.com` 的 HTTPS 打不开，SSH **22 端口被切断**，只有 `ssh.github.com:443` 稳定可用。因此 `~/.ssh/config` 固定成：

```
Host github.com
  HostName ssh.github.com
  Port 443
  User git
  IdentityFile ~/.ssh/id_ed25519_airannounce
```

凭据是仓库级 Deploy key（**可写**，只对这一个仓库生效）：GitHub → Settings → Deploy keys，标题 `airannounce-push`。换机器接手时，在新机器生成一对 key 并加为 deploy key 即可，不要搬运私钥。

```bash
git push origin main                 # 日常
git tag -a vX.Y.Z -m "X.Y.Z"         # 发版
git push origin vX.Y.Z               # 触发 CI，自动构建并挂到 Release
```

推送偶尔会被切断（Connection closed），**重试 2–3 次通常就过**，不要因此改配置。

## CI 结果怎么确认

GitHub API 从这台设备访问会 403（共享 IP 触顶），网页也打不开。所以 workflow 会把结果写进 `ci-status` 分支：

```bash
git fetch origin ci-status
git show origin/ci-status:ci-status.txt
# status=success / failure, sha, ref, run 链接, apk_sha256
```

`ci-status` 由 `git commit-tree` 构造的孤立提交推送，不碰工作区，每次强制覆盖。

## 版本号

`app/build.gradle.kts` 的 `versionCode` / `versionName` 与 git tag 保持一致。CI 用仓库 secret 里的固定 debug keystore 签名（`AIRANNOUNCE_DEBUG_KEYSTORE` 走显式 signingConfig），证书 SHA-256 与本机一致（`0e341371…`，见 `docs/CI.md`），可以直接覆盖安装；只有 secret 缺失、回落到 AGP 临时密钥时才会出现签名冲突。

## 代码结构

| 文件 | 职责 |
| --- | --- |
| `MainActivity.java` | 全部界面与弹窗（代码构建 UI）、权限引导、Shizuku 通道入口 |
| `NotificationReaderService.java` | 核心：监听/轮询通知、去重、队列、TTS、音频焦点与音量 |
| `AppPickerActivity.java` | 白名单应用选择 |
| `ShizukuChannel.java` | 无 root 时的降级通道（三条 shell 命令） |
| `TextFormatter.java` | 播报文本清洗、验证码逐位展开 |
| `SpeechVolumeGuard.java` | 播报音量提升的落盘保险：租约 + 设备 id + ±1 比对，供进程重启、60 秒自检、守护节拍三方补收 |
| `ListenerHeal.java` / `ModuleChannel.java` / `RootChannel.java` | 监听自愈通道：root 走模块脚本，无 root 时才用 Shizuku |
| `KeepAliveService.java` | 前台保活服务（仅连接耳机时存在） |
| `AnnounceTileService.java` / `BluetoothStateReceiver.java` / `BootReceiver.java` | 快捷磁贴、蓝牙广播、开机 |
| `keepalive/` | root 保活模块（Magisk / KernelSU / APatch），独立打包，不参与 APK 构建 |

打 tag 时 CI 会额外把 `keepalive/` 打成 `airannounce-thaw-<version>.zip` 挂到 Release；模块日志在模块目录 `keepalive.log`。

弹窗统一走 `showMiuixDialog(...)` + `createDialogButton(...)`；样式常量在 `res/values/styles.xml`（窗口透明 + 面板自绘 28dp 圆角，不要改回 windowBackground 画圆角，那会被内层直角白底盖住）。

## 改代码前必须知道的约定

- **关播报要闭嘴**：`MainActivity.syncKeepAlive()` 里包含 `NotificationReaderService.stopEverything()`，所有开关入口都必须走它，否则队列里剩下的条目会继续念。
- **去重看 postTime**：`isNewNotification()` 里「文本相同 **且** postTime 未前进」才算重复；只看文本会吞掉同一人连发的相同消息。
- **焦点分级**：`AUDIOFOCUS_LOSS` 清队列；`TRANSIENT` / `CAN_DUCK` 只停当前这句、保留队列 5 秒后续播。一刀切清队列会让一句导航语音吞掉整批消息。
- **状态刷新只有一个入口**：`buildLayout()` 末尾会调 `updateStatus()`，别在别处手拼状态文本，否则重建后会退回写死的初值。
- **保护标记 `files/active` 的语义**：只有 `KeepAliveService` 在前台时才刷新（内容写毫秒时间戳，mtime 同步更新）。不要在 `NotificationReaderService` 的心跳里刷——监听服务的线程活着不代表前台服务活着，那样模块会把「进程在」误判成「服务在」，`STALE_BLOCK` 就再也不会降频。模块 v1.12 起同时看内容时间戳与前台服务活性复核。
- **音量流固定 `STREAM_MUSIC`，这一项已经定案**：2.8.7 曾引入 `VolumeBoost` 按 `getVolumeControlStream()` 取流（`USAGE_ASSISTANT` → `STREAM_ASSISTANT`），但真机实测否掉了这条路——A2DP + LHDC 绝对音量下耳机只有一条音量、映射自 `STREAM_MUSIC`，应用抬 `STREAM_MUSIC` 会被 AVRCP 同步覆盖（`restore skipped: 160 -> 59`），写 `STREAM_ASSISTANT` 被 ROM 丢弃（`want=10 got=6`），`KEY_PARAM_VOLUME` 拉不动听感。2.9.1 固定回 `STREAM_MUSIC`，2.9.3 整体 revert 到 2.8.6 实现并删除 `VolumeBoost` / `VolumeKeyBridge` / `VolumeRestoreReceiver`（提交 `a07735c`）。两条流仍是独立 Volume Group（实测 `STREAM_MUSIC` max 160 `bt_a2dp:20`、`STREAM_ASSISTANT` max 16 `bt_a2dp:12`），换流提案按已否处理。
- **prefs 监听已注册**：快捷磁贴改 `KEY_ENABLED` 会通过监听同步首页开关，改这块注意别造成回环。

## 已知未修（有意保留）

- 通知轮询在主线程调 `getActiveNotifications()`，条目很多时有 ANR 风险（要改线程模型；2.8.7 仍在）。
- 耳机短暂断连期间到达的消息不补播（隐私取舍：宁可漏，不念旧消息）。
- 勿扰时段里「开始 = 结束」被当作不生效，界面仍显示该时段。
- 只有蓝牙音频设备会播报，3.5mm / USB-C 有线耳机不播（产品决策未定）。
- 敏感通知的 deep link 在 ColorOS 上被重定向到「应用通知」页，需用户再点「设置通知使用范围」。

## 改动后建议的实测清单

播报相关改动一律需要**真机 + 蓝牙耳机**验证，模拟器测不出来：

1. 连发两条内容完全相同的消息，是否都念；
2. 播报中来电/导航抢焦点，是否立刻闭嘴且之后能把没念的补上；
3. 播报中拔耳机，媒体音量是否回落；
4. 关闭总开关，是否立刻静默（而不是把剩余队列念完）；
5. 磁贴切开关后回首页，开关与状态胶囊是否一致。

界面相关改动至少回归：主界面、五个二级弹窗、应用选择页、高级设置里的 Shizuku 区块。

## 文档索引

| 文件 | 内容 |
| --- | --- |
| `docs/archive/POWER-REVIEW.md` | 功耗与检测策略评审（对象：2.7.4 + keepalive v1.2，commit `79bc560`） |
| `docs/archive/POWER-REVIEW-RESPONSE.md` | 上述评审的处置记录（2.7.5）：逐条采纳/不采纳、理由、尚待真机验证项 |
| `scripts/measure.sh` | 冻结采样脚本：一次跑完输出样本数、实际 vs 设定间隔、frozen=1 占比与模式切换次数，替代人工扒日志手算 |
| `docs/archive/MEASUREMENT-INTERVAL.md` | 5 秒 vs 20 秒、亮屏 vs 息屏四组对照（40 分钟 / 1100+ 样本，全部 0 次冻结），含方法学更正与局限 |

| `docs/AI-REVIEW-PROMPT.md` | 给外部 AI 的审查提示词（环境事实 / 已定案 / 重点审 + 审查规则），接手做评审时整段复制给对方 |
| `docs/VERIFY-v3.4.1-ripple.md` | v3.4.1 ripple 统一真机验收（2026-12-05）：四类点击区浅/深两态蒙版四角内缩 33px 对称，附按住帧差分法与复跑命令 |
| `docs/archive/` | 已处置的一次性报告与原始测量数据，清单见该目录 README |

接手时如果要做功耗相关改动，**先读处置记录**，里面写清了哪些提案已经被否掉、为什么否，避免重复讨论。

## 模块与 app 的约定（重要）

`keepalive/service.sh` 与 app 通过两个信号协作，改任何一侧都要同时看另一侧：

- **`files/active`**：app 在 `KeepAliveService.onCreate/onStartCommand` 创建并刷新（mtime 就是"活体信号"），`onDestroy` 删除。**模块只读不删**——模块删掉而 app 还活着，标记不会重建，会退化成永久不保护。
- **`MODE=high` 的退出条件**：前台服务连续 3 次复查失败、或播报开关关闭，模块只把自身置 `low` 并记 `STALE_BLOCK`，等 app 下次拉起刷新 mtime 自动恢复。

改这块最容易出的问题是"以为在保护、其实没有"，所以任何改动都要在真机上 `tail -f keepalive.log` 看一遍节奏。

## 手动重启守护必须进 init 命名空间（踩过坑）

很多工具类 App 的 root shell 跑在**隔离的挂载命名空间**里：`ls /data/data` 只能看到它自己和 GMS 两个条目（本机实测），看不到其他应用的私有目录。后果非常隐蔽：

- 守护脚本照常启动、照常每 20 秒循环、日志正常滚动；
- 但 `[ -f "$FLAG" ]` 恒为假（`$FLAG` 在 `/data/data/com.sakura.airannounce/files/` 下），于是**永远停在 `low` 模式、永远不进 `high`**；
- 日志里没有任何报错，只有一行行"模式=low"。这和"耳机没连好""bt_audio_active 坏了"长得一模一样。

2026-11-06 排查"耳机明明连着却长期 low、累计解冻恒为 0"时，真因就是这个，与 `bt_audio_active` 无关（`dumpsys media.audio_policy` 走 binder，不受挂载命名空间影响，一直判得很准）。

验证与正确启动方式：

```sh
# 1) 确认自己是不是在隔离命名空间：和 init 的 mnt ns 对比
readlink /proc/1/ns/mnt      # init，例如 mnt:[4026531841]
readlink /proc/self/ns/mnt   # 若不同，你就在隔离空间里

# 2) 通过 init 的根看真实文件（隔离空间里最可靠的取证方式）
ls -la /proc/1/root/data/data/com.sakura.airannounce/files/

# 3) 手动重启守护：必须用 nsenter 切进 init 命名空间
nsenter -t 1 -m sh /data/adb/modules/airannounce-thaw/service.sh

# 4) 装完确认新实例落在正确的命名空间里
readlink /proc/$(cat /data/adb/modules/airannounce-thaw/keepalive.pid)/ns/mnt
```

开机时由 KernelSU/Magisk 执行模块 `service.sh`，默认就在正常命名空间，不受影响——**只有手动重启才会踩这个坑**。脚本已内置自检：启动时若看不到 `$DATA` 会记一条明确告警，不要忽略它。
## 2026-11-06：wake_app 拉起方式修复（v1.5 / versionCode 6）

### 问题

旧 `wake_app()` 用 `am start-foreground-service -n "$PKG/.KeepAliveService"` 拉起应用。
但 `KeepAliveService` 在 manifest 里是 `exported="false"`，跨 uid（root/shell → app）启动会被拒：

```
$ am start-service -n com.sakura.airannounce/.KeepAliveService
Error: Not found; no service started.

$ logcat | grep Hans
I OplusHansManager: proxyService 10645/com.sakura.airannounce
  [com.sakura.airannounce.KeepAliveService/null] calling 0/com.android.shell
```

ColorOS 的 `OplusHansManager` 接管了启动请求后返回失败，所以这条命令**从未真正成功过**。

更糟的是判定逻辑：只要 `app_pid` 非空就记「拉起成功」。进程本来就在时，日志会写
`拉起成功 pid=xxx`，制造假阳性（10:47:46 那条就是）。

### 修复

- 改用 `am start-activity --user 0 -n "$PKG/.MainActivity"`（MainActivity 是 `exported="true"`）
- 只在 `app_pid` 确实为空时才拉，避免把界面强行切到前台打扰用户
- 判定改为检查 am 输出是否含 `error`，并区分「拉起成功」与「进程自行恢复」

### 验证（2026-11-06 10:59）

```
$ am kill --user 0 com.sakura.airannounce   # 进程消失
（20 秒内）
10:59:02 拉起成功 pid=15760
```

拉起后系统状态：

```
PID=15760 adj=50
ServiceRecord .../.KeepAliveService
  isForeground=true foregroundId=1001 types=0x00000010   # CONNECTED_DEVICE
```

`adj` 从 704（后台服务级）升到 50，前台服务真正生效。

关键区别：从 Activity 拉起时应用处于前台，`startForegroundService` 才被允许；
直接从后台启服务会被 ColorOS 拦掉。

### 遗留

- 应用侧 `KeepAliveService.start()` 在后台场景仍可能被拒，需要 Activity 作为踏板；
  这是 ROM 行为，不是代码 bug。
- 本次未改 `foregroundServiceType`、权限与电池白名单（实测都已正确）。

## 2026-11-06（追加）：v1.6 改用广播拉起，不亮屏

### 为什么再改

v1.5 用 `am start-activity` 拉起 `MainActivity`，实测会把 `mWakefulness` 从
`Dozing` 打回 `Awake`——息屏状态下会亮屏，用户体验差。

### 方案

应用侧新增 `WakeReceiver`（manifest 里 `exported="true"`、无 intent-filter，
只能被显式组件广播命中）：

```java
public void onReceive(Context context, Intent intent) {
    MainActivity.syncKeepAlive(context);              // 尊重开关 + 当前是否有蓝牙音频
    NotificationReaderService.requestRebindIfNeeded(context);
}
```

模块侧改为：

```sh
am broadcast --user 0 --include-stopped-packages \
    -a "$PKG.WAKE" -n "$PKG/.WakeReceiver"
```

`syncKeepAlive()` 内部会判断：开关关 → 停服务；开且有蓝牙音频 → 启动前台服务；
开但无音频 → 什么都不做。所以广播不会无条件拉起。

### 实测（息屏场景）

```
mWakefulness=Dozing
am force-stop --user 0 com.sakura.airannounce
（35 秒后）
PID=25998 adj=200
mWakefulness=Dozing          ← 屏幕保持熄灭
isForeground=true types=0x00000010
日志：11:12:43 拉起成功 pid=25998
```

对比 v1.5：同样操作后 `mWakefulness` 会变成 `Awake`。

### 版本

- app：2.7.6 / versionCode 23（新增 `WakeReceiver`）
- 模块：v1.6 / versionCode 7

### 注意

模块广播依赖应用 ≥ 2.7.6；旧版本没有 `WakeReceiver`，广播会失败，
日志会记「拉起失败：进程未出现（检查应用是否为 2.7.6+）」。


## 2026-11-24：音量恢复重做（2.8.7 / versionCode 37）

> **本节方案已于 2.9.3 整体回退（提交 `a07735c`），`VolumeBoost` / `VolumeKeyBridge` /
> `VolumeRestoreReceiver` 三个文件均已删除。留档目的是记录「为什么这条路走不通」，
> 不要把下面的做法当成现行实现。现行实现见文末 2.9.6 一节。**

### 问题

真机取证：`STREAM_MUSIC` 为 `Max:160`、`bt_a2dp:40`，`STREAM_ASSISTANT` 为 `Max:16`、`bt_a2dp:7`，两者是独立 Volume Group。旧实现固定改 `STREAM_MUSIC`，而 TTS 用 `USAGE_ASSISTANT` 播放，属于「改一条流、响另一条流」；再加上 `setStreamVolume` 返回 void、写回零校验、`savedMusicVolume` 无条件清零，用户体感就是「播报音量经常调不回去」。

### 修复

- 新增 `VolumeBoost`：流由 `AudioAttributes.getVolumeControlStream()` 决定，与播报输出同源。
- 每次写入读回校验；读回不符就不登记基准，避免在错误数值上“恢复”。
- 恢复前三条判据：当前值仍等于本模块写入值、`getStreamMaxVolume` 未变、输出设备集未变（反射 `getDevicesForStream`，取不到就跳过该校验）；任一不满足即放弃写回，尊重用户操作与设备切换。
- 写回失败做一次有界重试，仍失败写日志。
- 测试播报与通知播报共用 `VolumeBoost`，删掉 `MainActivity` 里第二份 `testSavedVolume` 实现。
- `DEFAULT_VOLUME_PERCENT` 80 → 60。

### 同时修掉

- `onAudioFocusLost` 未撤 `utteranceTimeoutGuard`：60 秒守卫会在 5 秒后重开的新批次上误触发，撤焦点、恢复音量，而 TTS 仍在念。现已在该路径 `removeCallbacks`。
- 日志脱敏：`queued:` 与 `speak result=` 不再打印正文，只留长度（验证码逐位展开后的文本此前会进 logcat）。

### 验证

- 构建 `BUILD SUCCESSFUL`，装机 `versionName=2.8.7 / versionCode=37`，覆盖安装成功（签名一致）。
- 广播唤醒后 `KeepAliveService is now foreground`、`TTS ready`、`onListenerConnected`。
- 现场音量保持 `STREAM_ASSISTANT=7/16`、`STREAM_MUSIC=15/160`，未播报时不产生写入。
- 待验证：下次真实播报时确认日志出现 `volume boosted X -> Y (max 16, stream 11)` 与 `volume restored to X`。

## 2026-11-24 ~ 12-04：2.9.0 → 2.9.6

### 2.9.1（41）：`4145a06`

播报前抬媒体音量恢复实际写入，流固定 `STREAM_MUSIC`；播放同时叠加 TTS `KEY_PARAM_VOLUME`。
依据真机结论：A2DP + LHDC 绝对音量下耳机只有一条音量，映射自 `STREAM_MUSIC`，用户按键调的也是它；`STREAM_ASSISTANT` 对应用不可写。

### 2.9.3（43）：`a07735c` —— 音量实现整体回退

真机四条结论（保留在提交里备查）：

- A2DP 绝对音量下播报响度最终由耳机侧音量决定；
- 应用抬起 `STREAM_MUSIC` 会被 AVRCP 同步覆盖（`restore skipped: 160 -> 59`）；
- 写 `STREAM_ASSISTANT` 被 ROM 丢弃（`want=10 got=6`）；
- TTS `KEY_PARAM_VOLUME` 拉不动听感差异。

多轮尝试后听感均不如 2.8.6 原实现，`app/` 代码回退到 `e1f8afc` 的音量逻辑，删除 `VolumeBoost` / `VolumeKeyBridge` / `VolumeRestoreReceiver`。
注意：这次回退没有同步更新本文档，导致「代码结构」表与音量约定在此后又挂了一段时间的错误描述，2.9.6 一并修正。

### 2.9.4（44）/ 2.9.5（45）

- `ef5944f`：TTS 会话状态机（`SpeechPhase` + `sessionActive` + token `e<引擎>-s<会话>-<条目>-r<重试>-p<重播>`）、
  监听自愈 `heal_inflight` 三档窗口（5 / 20 / 120 秒）、`SpeechVolumeGuard` 落盘保险首次引入（模块 v1.17）。
- `3de438a`：按 GPT 交叉审查收紧四处——守卫时钟口径改用 `uptimeMillis`、入队与投递串行化、
  引擎子进程改用 `pgrep -f`、补授权窗口。
- `a91e1b1`：修复两处致命回归（`onDone` 清 `activeToken` 后忘复位 `speechPhase` 导致 `drain` 自锁；
  入队 post 到 `mainHandler` 后 binder 线程的 `drain` 先于入队执行）。装机 2.9.5 实测连续会话 s3→s4→s5→s6 正常。

### 2.9.10（51）：监听提醒判据、导出广播门槛、续播单链、兜底写序

Claude 三轮核对提出的四处，都是真问题：

- `WakeReceiver.maybeAlert` 用 `getInstance() != null` 判绑定。进程活着但绑定掉了时它恒为真，
  `listener_down_since_ms` 被反复清掉，掉线 10 分钟的提醒永远出不来。
  改为 `NotificationReaderService.isListenerBound()`（`KeepAliveService` 早就改了，这里漏了）。
- `ListenerHeal.healAsync` 恒返回 `true`，于是 `WakeReceiver` 里那句
  `if (!healAsync(...)) requestRebindIfNeeded(...)` 永远走不到兜底。
  现在返回值不再当闸门：`WakeReceiver` 无条件兜一次（`rebindChainRunning` 自带节流，
  重复调用安全）；`healAsync` 内部加绑定守卫，已绑定时直接返回，避免每次心跳都走一遍
  `disallow / allow` 切换、自己制造断线窗口。
- `WakeReceiver` 原来是 `exported="true"` 且无权限。加
  `android:permission="android.permission.DUMP"`：本机实测 shell 持有 DUMP
  （`dumpsys package com.android.shell` 里 `android.permission.DUMP: granted=true`），
  守护的 `am broadcast` 照常到达；第三方应用没有这个权限，拿组件名硬发会被 AMS 拒。
  实测证据：`am force-stop` 之后发同一条广播，进程以
  `reason=BROADCAST startType=COLD wasForceStopped=true` 冷启动（PID 19739），
  `Broadcast completed: result=0`，没有 SecurityException。
- `resumeFromPause` 每次 `postDelayed(this::resumeFromPause, …)` 都新建 Runnable，
  `removeCallbacks` 对不上，几次短暂抢占就会并出多条重试链、共用同一个 `resumeFailStreak`，
  8 次上限被几条链一起吃掉、提前放弃。改为字段 `resumeFromPauseTask`，三个投递点都先
  remove 再 post，全程只有一条链。
- `SpeechVolumeGuard.recoverIfNeeded` 原来无条件先 `file.delete()` 再 `setStreamVolume`，
  写失败就落得「记录没了、音量还在高位」，兜底彻底失效。改为分支内删、写成功才删，
  与 `restoreVolumeAfterSpeech` 同一条原则。

遗留待办（Claude 同意「不急」）：同一副耳机重连后 `AudioDeviceInfo.getId()` 是否稳定，
尚未实测；`deviceId` 只作准入条件的语义不变。

### 2.9.9（50）：暂停态音量窗口与焦点重试上限

审查清单里「暂停期音量 + `resumeFromPause()` 无上限」这条落地。先纠正一处误判：
`cancelGuards()` 只撤 `startGuard` / `finishGuard`，**不撤 `volumeSafetyRestore`**，
所以暂停期音量本来就有 120 秒兜底，不是「永久卡在高位」。仍然收紧：

- `pauseSpeechSession()` 把音量兜底从 120 秒收紧到 45 秒（`PAUSE_VOLUME_HOLD_MS`）。
  暂停本身照旧不还原音量（会话要续播，还原会让声音掉一下再抬回去）。
- `resumeFromPause()` 加 `resumeFailStreak`，超过 `MAX_RESUME_ATTEMPTS = 8`（≈2 分钟）
  走与永久 LOSS 同一条出口：清积压 + `endSpeechSessionNow()`（撤焦点、还原音量）。
  判据是日志里的 `resume deferred (n/8)` 与 `resume gave up after 8 attempts`。

### 磁贴崩溃：无法点击时的替代证据（本机 QS 列表写不进去）

ColorOS 的控制中心磁贴列表不跟 `sysui_qs_tiles` 走：`settings put`、
`cmd statusbar add-tile`、`cmd statusbar set-tiles` 三种方式都写不进去
（`settings get` 读回仍是原值，且我们这条从未出现在列表里），
所以「撤权后手动点一次磁贴」这条复验路径在本机走不通。改用字节码 + 平台变更表：

- `framework.jar` 的 `classes4.dex` 里 `TileService.startActivityAndCollapse(Intent)`：
  `CompatChanges.isChangeEnabled(0xe691189)` 为真时
  `new UnsupportedOperationException("startActivityAndCollapse: Starting activity from
  TileService using an Intent is not allowed.")` 并 `throw`。
  非目标 SDK 走的是 `startActivity(intent)` + `mService.onStartActivity(token)`。
- `dumpsys platform_compat`：
  `ChangeId(241766793; name=START_ACTIVITY_NEEDS_PENDING_INTENT; enableSinceTargetSdk=34)`
- 本应用 `targetSdk = 34` → 该 change 启用 → 必然抛异常，而 `openMainActivity()`
  没有 try-catch → 进程崩在 `TileService`。

结论：2.9.7 的修复方向正确。`PendingIntent` 重载在字节码里是
`public final whitelist startActivityAndCollapse(Landroid/app/PendingIntent;)V`，没有异常分支。

### 2.9.8（49 / 模块 v1.19 / 20）：守护侧 32 位算术与六列读取收口

「守护脚本算术是不是 32 位」这件事我先判错过一次，实测才是准的：

- 守护进程的 `/proc/<pid>/exe` 是 **`/system/bin/sh`（MIRBSD KSH R59）**，
  算术是 **32 位有符号**：`echo $((1795435782000 + 5000))` 得 `139457272`。
  而 **busybox ash 是 64 位**：同一句得 `1795435787000`。方向与直觉相反，
  原 `:154` 的注释正好写反了，举的回绕值也算错（写 `140652272`，
  实际 `1795435782000 & 0xFFFFFFFF` = `139452272`）。两处都已改正。
- `:466-467` 的 `CUR_MS=$((NOW_S * 1000))` 与 `$((V_LEASE + 5000))` 在 mksh 下确实回绕。
  两边同模、差值只有 120 秒，比较结果**碰巧**仍然正确——属于靠巧合成立的写法。
  改为秒级截断（`${V_LEASE%???}` + `+5`），与 `flag_age` 的既有写法统一；
  在 mksh 与 busybox ash 下跑 5 个用例结果一致。
- 六列读取补一个 `_` 兜底：`read` 会把剩余整段塞给最后一个变量，
  将来文件加到 7 列时 `V_DEVID` 会变成带空格的串，设备比对又会静默失效。

应用侧没有代码改动，版本号只为与 Release tag 保持一致。

### 2.9.7（48）：磁贴崩溃与守护侧六段读取

Claude 二轮核对提出的两条，都是真缺陷：

- `AnnounceTileService.openMainActivity()` 用 `startActivityAndCollapse(Intent)`。
  Android 14（API 34）对 targetSdk >= 34 的应用在这个重载上抛 `UnsupportedOperationException`，
  而「未授权时点磁贴」是唯一会走到它的路径——撤掉通知使用权之后再点一下磁贴，进程直接崩在
  `TileService` 里。改为 34 及以上走 `startActivityAndCollapse(PendingIntent)`，低版本保留 Intent 重载。
- `keepalive/service.sh` 读音量标记时只 `read` 五段，而文件是六段：`read` 会把剩下的
  `"bt 42"` / `"other -1"` 整个塞进 `V_KIND`，于是 `[ "$V_KIND" = "bt" ]` 永远不成立，
  守护侧的设备校验静默失效（耳机已拔也会去 `wake_app`）。改为读六段，模块升 v1.18 / 19。

`resumeFromPause()` 的无限重试与暂停期音量兜底**未在本版处理**，已记入
`docs/AI-REVIEW-PROMPT.md` 第四部分第 8 条待审。

### 2.9.6（46）：`SpeechVolumeGuard` 与主路径口径对齐

`a07735c` 的实测把旧 guard 的假设否掉了：应用写得进、也读得回。改动五处：

1. boost 后读回校验，按**实际达成档位**记账并 `refresh()`（写入被 AVRCP 覆盖时，旧的 `target` 是不实之值，
   后续按它比对必然判成「用户拧过音量」而弃权）；
2. `restoreVolumeAfterSpeech()` 复用 guard 的 ±1 判据，漂移即弃权（写回 `original` 会改坏耳机侧真值）；
3. 恢复改为「写成功才 `clear()`」，与 boost 的「先落盘再改」同序，写失败把记录留给 60 秒兜底与守护节拍；
4. `target` 语义在类注释里钉死为「本应用实际达成的档位」，不是用户耳机音量真值；
5. 文件字段注释补全六段，`isPresent` / `recoverIfNeeded` 的长度校验从 5 段收紧到 6 段
   （本文件自引入起就是六段，五段只可能是半截写入），顺带去掉 `recoverIfNeeded` 里冗余的 `>= 6` 分支。

同时新增 `docs/AI-REVIEW-PROMPT.md`：给外部 AI 的审查提示词，含五条只能由实测得到的环境事实、
已定案清单（避免评审重复翻旧账）、七条已知未解决项与审查格式约束。
