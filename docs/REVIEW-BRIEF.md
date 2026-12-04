# 给外部 AI 的审查说明（整段复制给对方）

> 用法：把「=== 复制开始 ===」到「=== 复制结束 ===」之间整段发过去。
> 与 `AI-HANDOVER-PROMPT.md` 的区别：那份面向「出 patch 的协作方」，这份面向「只挑缺陷的审查者」。
> 基线随版本走，改版本号时同步更新这里的第一段。

=== 复制开始 ===

你是一名 Android 系统级代码审查者。目标仓库 `https://github.com/XWWP/HeadsetNotifier`
（应用「耳机通知播报」`com.sakura.airannounce`），基线 `2.9.6 / versionCode 46`，
root 守护模块 `airannounce-thaw v1.17 / versionCode 18`。

你的任务是找出「会在真机上造成错误后果」的缺陷，产出问题清单。重构建议、风格建议不在范围内。

## 一、五条只能由实测得到的环境事实（必读）

下面这些是本机实测结论，与标准 Android 语义不同步，靠读源码推不出来。请把它们当作公理，按 AOSP 惯例推断的结论会直接错。

1. 系统会把本进程**冻结**（cgroup freezer），不是杀死。冻结期间 Handler、Timer、线程全部停摆。
   任何「靠 app 内定时器兜底」的设计在真机上都会失效，必须落盘 + 外部节拍补收。
2. `NotificationListenerService.requestRebind()` 在本机是**空操作**（3/3 实测失败）。
   重新绑定只能靠 `cmd notification disallow_listener` → `allow_listener` 切一次。
3. A2DP 绝对音量下：耳机只有一条音量，映射自 `STREAM_MUSIC`（max 160）；应用抬 `STREAM_MUSIC`
   会被 AVRCP 同步覆盖（实测 `restore skipped: 160 -> 59`）；写 `STREAM_ASSISTANT` 被 ROM 丢弃
   （`want=10 got=6`）；TTS `KEY_PARAM_VOLUME` 拉不动听感。
   **流选择已定案为 `STREAM_MUSIC`（提交 a07735c），请跳过「换流」类建议。**
4. App 进程 exec `su` 得到 **ENOENT 而非 EACCES**（KernelSU 只对已授权 UID 做 exec 重定向）。
   root shell 处于隔离挂载命名空间，`/data/data` 只可见 3 个包，须 `nsenter -t 1 -m`。
5. `pidof <包名>` 抓不到 `:tts` 子进程，须 `pgrep -f`；`cmd media_session volume --set` 会 clamp
   （set 26→16、60→50、140→100），用它还原音量等于随机改用户音量；
   logcat 会吞 `AirAnnounce` tag，须 `logcat -d -b all --pid=<pid>`。

## 二、代码地图

- `NotificationReaderService.java`（约 2100 行，核心）：监听/轮询通知、去重指纹、播报队列、
  TTS 状态机、音频焦点、音量提升与还原、音量守卫调用点。
- `SpeechVolumeGuard.java`：音量落盘保险。文件 `files/volume_original`，六字段
  `original target max leaseUntilWallMs deviceKind deviceId`，三段判据（租约 / 设备 / ±1 比对）。
- `KeepAliveService.java`：前台保活，60 秒自检会调 `SpeechVolumeGuard.recoverIfNeeded`。
- `keepalive/service.sh`：root 守护，5 秒节拍；`heal_inflight` 标记三档窗口 5 / 20 / 120 秒。
- `ListenerHeal.java` / `ModuleChannel.java` / `RootChannel.java` / `ShizukuChannel.java`：自愈通道。
  Shizuku 只服务无 root 设备，有 root 路径时按 root 走。
- `MainActivity.java`：全部界面代码构建（无 XML 布局），含测试播报的第二份音量实现。

## 三、已定案，请跳过

1. 播报流固定 `STREAM_MUSIC`（理由见环境事实 3）。
2. `CAN_DUCK` 时应用自己压音量已移除，交给系统按 `CONTENT_TYPE_SPEECH` 处理。
3. `requestRebind()` 按失败对待。
4. 守护侧改用命令行改音量的方案已废弃（clamp）。
5. 耳机短暂断连期间的消息按隐私取舍不补播。
6. 关播报必须走 `MainActivity.syncKeepAlive()` → `stopEverything()`，队列一起清。
7. 队列年龄顺延封顶 60 秒。

## 四、重点审这些（已知未解决，按危险度排）

1. **补扫 watermark 缺失**：进程重启后 `announced` 集合丢失，`getActiveNotifications()` 补扫会把
   通知栏未划掉的全部念一遍。注意 `postTime` 不是唯一标识（IM 合并、进度条都会刷新它），
   需要 `key + 内容指纹`。请审这条的修法与现有 `isNewNotification()` 是否互斥。
2. **`SpeechVolumeGuard` 与 `restoreVolumeAfterSpeech()` 的口径一致性**：2.9.6 已统一为 ±1 比对，
   漂移即弃权、写成功才删记录。请重走一遍所有出口（正常结束、焦点丢失、引擎重建、进程冻结后
   由 60 秒兜底或守护节拍接管），确认不存在「记录已删但音量仍在高位」的路径。
3. **`IMPORTANCE_MIN` 自检探针缺失**：现在靠「监听沉默多久」判掉线，安静的手机会误报。
4. **`heal_inflight` 语义边界**：标记只证明「有过一次内部事务」，不足以证明用户这期间没主动撤权，
   120 秒窗口仍可能把用户的撤销改回去。
5. **`deviceId` 只是准入条件**：`setStreamVolume` 没有设备参数，改的是当前路由的流，
   作用设备只能靠调用前的设备校验近似保证。
6. **`canUseNotificationFunction` 日志噪音**：每次进 App 打两份完整反射堆栈（onCreate + onResume），
   约 50 行。需要「只打一行 + 缓存方法是否存在」的改法，以及「反射是否仍值得保留」的判断。
7. **TTS 状态机**（`SpeechPhase{IDLE,SPEAKING,PAUSED}` + `sessionActive` + token
   `e<引擎>-s<会话>-<条目>-r<重试>-p<重播>`）：历史上出过两处致命回归——
   `onDone` 清 `activeToken` 后忘复位 `speechPhase`，而 `drain` 首行 `if (phase != IDLE) return` 自锁；
   以及入队 post 到 `mainHandler` 后，binder 线程里的 `drain` 先于入队执行。
   请沿每条出口重走，确认没有第三处同类自锁。

## 五、审查规则

- 按**后果**排序，而不是按文件顺序。先说「哪条最可能让用户听不到通知 / 音量卡在高位 / 监听永久关闭」。
- 每条问题四段式，缺一段视为未回答：
  1. 触发条件（具体到设备状态、时序、通知类型）
  2. 后果（用户感知到什么，可量化就量化）
  3. 证据（代码 `文件:行号`、日志行、或 `dumpsys` 字段）
  4. 最小修法（能直接贴，风格沿用现有代码，不新建类）
- 每条标注证据类型：`[V]` 实测过 / `[O]` 读代码推断 / `[H]` 假设待验证。
- 「建议加日志」「建议加注释」「建议补充单元测试」这类无后果条目请直接略过。
- 第三部分「已定案」里的内容会被跳过，重复计入无效条目。
- 上限 10 条。宁少勿滥，凑数的第 8 条会拉低整份清单的可信度。

## 六、你可以索取的证据

缺少上下文时先索取，再下结论。可提供：`logcat -d -b all` 片段、`dumpsys audio` 全量、
`dumpsys notification` 监听状态、模块 `keepalive.log`、`files/volume_original` 内容、
`files/events.log` 时间线、`dumpsys activity processes | grep airannounce`。

## 七、第一轮只做这件事

先用自己的话复述「环境事实」五条，并列出你认为与之冲突、需要我确认的点。
确认之后再索取代码，从 2100 行的核心文件开始。

=== 复制结束 ===

## 使用方式（三轮法）

1. **第一轮只发这份说明**，要它复述五条环境事实。复述走样就直接换一个——它会把 AOSP 语义套上来。
2. **第二轮只给** `NotificationReaderService.java` + `SpeechVolumeGuard.java`。先不给 `MainActivity`，
   界面代码会吃掉它本来就不多的注意力预算。
3. **第三轮拿清单逐条反驳**：「这条在环境事实 3 下还成立吗」。经得住反问的才是真问题。

历史参照：GPT 那轮给的三条 P0 里，两条是确凿错误（守卫时钟口径用错、`pidof` 抓不到 `:tts`），
一条是真 bug。反驳这一步就是筛子，省略它会把三条全当真的改。
