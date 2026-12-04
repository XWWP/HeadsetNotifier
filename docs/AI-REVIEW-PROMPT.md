# 给外部 AI 的审查提示词（整段复制给对方）

> 用法：把「=== 复制开始 ===」到「=== 复制结束 ===」之间整段发过去。
> 与 `AI-HANDOVER-PROMPT.md` 的分工：那份面向「出 patch 的协作方」，这份面向「只挑缺陷的审查者」。
> **版本号刻意不写死**：基线以 `app/build.gradle.kts` 与 `keepalive/module.prop` 为准，
> 写进提示词就会随发版过期（`AI-HANDOVER-PROMPT.md` 就是这么过期的）。

=== 复制开始 ===

你是一名 Android 系统级代码审查者。目标仓库 `https://github.com/XWWP/HeadsetNotifier`
（应用「耳机通知播报」`com.sakura.airannounce`），基线以 `app/build.gradle.kts` 的
`versionCode` / `versionName` 与 `keepalive/module.prop` 为准，请自己读这两处，本文不写数字。

你的任务是找出「会在真机上造成错误后果」的缺陷，产出问题清单。重构建议、风格建议不在范围内。

## 一、五条只能由实测得到的环境事实（必读）

下面这些是本机实测结论，与标准 Android 语义不同步，靠读源码推不出来。请把它们当作公理。

1. 系统会把本进程**冻结**（cgroup freezer），不是杀死。冻结期间 Handler、Timer、线程全部停摆。
   任何「靠 app 内定时器兜底」的设计在真机上都会失效，必须落盘 + 外部节拍补收。
2. `NotificationListenerService.requestRebind()` 在本机是**空操作**（3/3 实测失败）。
   重新绑定只能靠 `cmd notification disallow_listener` → `allow_listener` 切一次。
3. A2DP 绝对音量下：耳机只有一条音量，映射自 `STREAM_MUSIC`（max 160）；应用抬 `STREAM_MUSIC`
   会被 AVRCP 同步覆盖（实测 `restore skipped: 160 -> 59`）；写 `STREAM_ASSISTANT` 被 ROM 丢弃
   （`want=10 got=6`）；TTS `KEY_PARAM_VOLUME` 拉不动听感。
   **流选择已定案为 `STREAM_MUSIC`（提交 a07735c），请跳过「换流」类建议。**
4. **隔离挂载命名空间只影响手动起的 shell**：在工具 App 里手动执行 `su` 拿到的 shell，
   `ls /data/data` 只列出它自己、GMS 这类极少数条目（本机实测 2~3 项，随启动方式变化），
   须 `nsenter -t 1 -m` 才能看到全部应用私有目录。开机由模块执行的 `service.sh` 在**正常命名空间**里，
   能看到全部——拿 `/data/data` 条目数当证据前，先确认这个 shell 是怎么起来的。
   另：App 进程 exec `su` 得到 **ENOENT 而非 EACCES**（KernelSU 只对已授权 UID 做 exec 重定向），
   据此推断「没有授权」会判错。
5. `pidof` 与 `pgrep -f` 各管一段，两者都对：`keepalive/service.sh:131` 用 `pidof "$PKG"`
   找**主进程**（进程名等于包名）；`service.sh:546` 用 `pgrep -f "$TTS_PKG"`
   找 `:tts` 合成子进程（`pidof` 按进程名精确匹配，会漏掉带冒号后缀的）。
   把 `:131` 判成 bug 属于误报。
   另：`cmd media_session volume --set` 会 clamp（26→16、60→50、140→100），
   拿它还原音量等于随机改用户音量；logcat 会吞 `AirAnnounce` tag，须 `logcat -d -b all --pid=<pid>`。

## 二、代码地图

- `NotificationReaderService.java`：核心。监听/轮询通知、去重指纹（`recentNotifications` +
  `lastFingerprints`）、播报队列、TTS 状态机、音频焦点、音量提升与还原、轮询基线。
- `SpeechVolumeGuard.java`：音量落盘保险。文件 `files/volume_original`，六字段
  `original target max leaseUntilWallMs deviceKind deviceId`，三段判据（租约 / 设备 / ±1 比对）。
- `KeepAliveService.java`：前台保活，60 秒自检会调 `SpeechVolumeGuard.recoverIfNeeded`，
  并用 `isListenerBound()` 判绑定状态。
- `keepalive/service.sh`：root 守护，5 秒节拍；`heal_inflight` 标记三档窗口 5 / 20 / 120 秒，
  `fix_listener` 30 秒节流；绑定状态靠 `dumpsys notification` 读 `Live notification listeners`。
- `ListenerHeal.java` / `ModuleChannel.java` / `RootChannel.java` / `ShizukuChannel.java`：自愈通道。
  Shizuku 只服务无 root 设备，有 root 路径时按 root 走。
- `WakeReceiver.java` / `AnnounceTileService.java` / `ListenerAlert.java`：广播拉起、通知磁贴、监听告警。
- `MainActivity.java`：全部界面代码构建（无 XML 布局），含测试播报的第二份音量实现。

## 三、已定案，请跳过

1. 播报流固定 `STREAM_MUSIC`（理由见环境事实 3）。
2. `CAN_DUCK` 时应用自己压音量已移除，交给系统按 `CONTENT_TYPE_SPEECH` 处理。
3. `requestRebind()` 按失败对待。
4. 守护侧改用命令行改音量的方案已废弃（clamp）。
5. 耳机短暂断连期间的消息按隐私取舍不补播。
6. 关播报必须走 `MainActivity.syncKeepAlive()` → `stopEverything()`，队列一起清。
7. 队列年龄顺延封顶 60 秒。
8. `heal_inflight` 的 120 秒窗口**不缩短**：切一次绑定本身要十几秒，`fix_listener` 还有 30 秒节流，
   窗口与节流是互锁的。压窗口会出现「一边正在切、一边判超时再切一次」，这个互锁是实测踩出来的。
9. app 侧标记（`files/` 下）与模块侧标记（`$MODDIR` 下）是两份**独立文件，互不读取**，
   阈值也各自定义在 `SpeechVolumeGuard` / `ListenerHeal` / `service.sh` 三处。
   FBE 解锁前应用目录对守护侧是看不见的，所以刻意分置。
10. `isNewNotification()` 必须看 `postTime` 是否前进：只看文本会吞掉同一人连发的相同消息。
11. `KeepAliveService.stop()` 先置 `running = false` 是有意的，用来挡 stop 与蓝牙重连广播之间的
    check-then-act 竞态（`onDestroy` 要等系统调度）。
12. `pauseSpeechSession()` **本身**不还原音量：会话还要续播，还原会让声音掉一下再抬回去。
13. 暂停态的两条边界已定（2.9.9）：音量兜底从 120 秒收紧到 45 秒（`PAUSE_VOLUME_HOLD_MS`，
    不是「暂停就不还」）；`resumeFromPause()` 重试上限 `MAX_RESUME_ATTEMPTS = 8`（≈2 分钟），
    超限走与永久 LOSS 同一条出口（清积压 + `endSpeechSessionNow()`）。
    注意 `cancelGuards()` 只撤 TTS 的 start/finish 守卫，**不撤 `volumeSafetyRestore`**。
    重试链是单条（字段 `resumeFromPauseTask`，投递前先 remove），不会并出多条链。
14. `WakeReceiver` 的准入与判据（2.9.10）：导出广播靠
    `android:permission="android.permission.DUMP"` 做门槛（shell 持有，第三方没有）；
    提醒判据是 `isListenerBound()` 而不是「服务实例在」；`healAsync` 在已绑定时直接返回。
    这三处都被评审提过并已修，重复提会记为无效条目。

## 四、重点审这些（已知未解决，按危险度排）

1. **轮询基线只漏一种场景：耳机一直连着、进程被杀后重启**。`pollActiveNotifications()` 首次轮询
   只建基线（`pollInitialized`），把当时的通知登记成「已存在、不播报」。基线复位只发生在
   `stopPolling()`（耳机断开、关掉开关）与门禁分支（`resetPollingState`），`onListenerConnected`
   不碰它——它调 `syncPollingWithBluetooth()` 把轮询拉回最快档并立刻补跑一轮，所以重绑窗口里
   到达的通知，在进程没死时是能被补上的。冻结也不丢基线：只是停摆，`lastFingerprints` 还在内存里，
   解冻后下一轮轮询就补。
   耳机断开期间的旧通知不补是第三部分第 5 条，属于有意取舍，本身不算缺口。
   所以真正缺的只有一种：**耳机一直连着，进程被杀（OOM、崩溃、覆盖安装）后重启重建基线，
   死掉那段时间到达的通知被吞**。用户感知是「刚才那几条没念」，不是「全念了一遍」。
   待审：重启时如何区分「本来就躺着的老通知」与「本应用不在时新来的」。难点是 `postTime`
   并非唯一标识（IM 合并、进度条都会刷新它），需要 `key + 内容指纹` 与进程启动时刻的组合判据；
   同时评估它与 `isNewNotification()` 是否互斥。
2. **`SpeechVolumeGuard` 与 `restoreVolumeAfterSpeech()` 的口径一致性**：两者已统一为 ±1 比对，
   漂移即弃权、写成功才删记录。请重走一遍所有出口（正常结束、焦点丢失、引擎重建、进程冻结后
   由 60 秒兜底或守护节拍接管），确认不存在「记录已删但音量仍在高位」的路径。
3. **「已绑定但回调静默」缺少判据，请对比候选信号并给出取舍**。绑定状态由 `isListenerBound()`
   标志加守护侧 `dumpsys` 判，`lastCallbackMs` 只用于诊断页 `describeRuntime()`，不参与判定。
   所以「掉绑定」能被发现，「还绑着、但一条回调都不再来」发现不了——安静的手机和死掉的回调
   在日志上一样安静。候选信号各有代价，请逐条评估风险后给结论：
   - `IMPORTANCE_MIN` 自检通知：能正面证明回调通道通，代价是留一条常驻通知，且依赖
     `POST_NOTIFICATIONS` 授权，用户一关就整条判据失效；
   - ColorOS 息屏与待机延迟：息屏后本就可能长时间没有回调，判据必须带屏态与时段上下文，
     否则夜里必然误报；
   - 守护侧 `dumpsys notification`：只反映「绑定」状态，反映不出「回调还来不来」；
   - 轮询补获本身就是下行信号：回调不来而 `pollActiveNotifications()` 一直补到东西，
     说明回调通道断了、轮询还活着，两者的差值比任何自检探针都便宜。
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
- 每条标注证据类型：`[V]` 已被我提供的日志或 `dumpsys` 印证 / `[O]` 读代码推断 / `[H]` 假设待验证。
  你自己做不了实测，所以 `[V]` 只用于我给你的材料里已经存在的事实。
- 「建议加日志」「建议加注释」「建议补充单元测试」这类无后果条目请直接略过。
- 第三部分「已定案」里的内容会被跳过，重复计入无效条目，并让整份清单失去可比性。
- 上限 10 条。宁少勿滥，凑数的第 8 条会拉低整份清单的可信度。

## 六、你可以索取的证据

缺少上下文时先索取，再下结论。可提供：`logcat -d -b all` 片段、`dumpsys audio` 全量、
`dumpsys notification` 的 `Live notification listeners` 段、模块 `keepalive.log`、
`files/volume_original` 内容、`files/events.log` 时间线、
`dumpsys activity processes | grep airannounce`。

## 七、第一轮只做这件事

先用自己的话复述「环境事实」五条，再指出你认为与代码或代码注释冲突的点——文档过期比代码 bug
更容易把你带偏。确认之后再索取源码。

=== 复制结束 ===

## 使用方式（三轮法）

1. **第一轮只发这份提示词**，要它复述五条环境事实并指出可疑之处。复述走样就直接换一个——
   它会把 AOSP 语义套上来。
2. **第二轮只给** `NotificationReaderService.java` + `SpeechVolumeGuard.java`。先不给 `MainActivity`，
   界面代码会吃掉它本来就不多的注意力预算。
3. **第三轮拿清单逐条反驳**：「这条在环境事实 3 下还成立吗」。经得住反问的才是真问题。

## 修订记录

- 2026-12-04 首版（原 `REVIEW-BRIEF.md`）。
- 2026-12-04 Claude 交叉审查后修订：四.1 的「补扫会把通知栏全念一遍」与源码不符
  （`pollActiveNotifications()` 首次轮询只建基线，代码里也没有 `announced` 集合，
  实际字段是 `recentNotifications` + `lastFingerprints`），改为真实缺口「基线吞掉不在场期间的通知」；
  四.3 的「靠沉默多久判掉线」与源码不符（判定用 `isListenerBound()` 加守护 `dumpsys`，
  `lastCallbackMs` 只在诊断页），改为「已绑定但回调静默」；事实 4 补「隔离命名空间只影响手动起的 shell」；
  事实 5 补 `pidof` 在 `service.sh:131` 是正确用法，避免审查方误报；
  代码地图去掉行数（会随改动漂移）并补 `WakeReceiver` / `AnnounceTileService` / `ListenerAlert`；
  「已定案」补 5 条（`heal_inflight` 窗口、两份标记分置、`postTime` 前进、`stop()` 先落标志、
  暂停不还原音量）；`[V]` 改为「已被我提供的材料印证」。
- 2026-12-04 二轮（Claude 再核）：四.1 收敛为唯一缺口「耳机一直连着 + 进程被杀后重启」，
  删掉「onListenerConnected 复位基线」（实际不碰 `pollInitialized`，还会立刻补跑一轮）、
  「耳机断开重连」（是已定案第 5 条的隐私取舍，列成缺口会前后矛盾）、
  「被冻结」（只是停摆，`lastFingerprints` 仍在内存）；四.3 由「排除 `IMPORTANCE_MIN`」
  改为「对比四种候选信号各自的风险」；已定案第 12 条只定死 `pauseSpeechSession()` 本身，
  暂停期音量兜底与 `resumeFromPause()` 无上限重试另立第 8 条。
- 2026-12-04 四轮（2.9.10）：补 2.9.10 修掉的四处进「已定案」第 14 条
  （`WakeReceiver` 的 DUMP 门槛、`maybeAlert` 判据、`healAsync` 绑定守卫、续播单链）。
- 2026-12-04 三轮（2.9.9）：第 8 条落地并从待审移除——先纠正一处误判（`cancelGuards()`
  撤的是 TTS 守卫，暂停期音量本来就有 120 秒兜底，并非永久卡高位），再把窗口收紧到 45 秒、
  给 `resumeFromPause()` 加上限，并入「已定案」第 13 条。
