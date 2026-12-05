# v3.4.1 ripple 统一 — 真机验收记录（2026-12-05）

**对象**：`airannounce-v3.4.1-ripple-unify.zip` 内的 `modified_files/MainActivity.java`
**做法**：只覆盖 `MainActivity.java`，`NotificationReaderService.java` 不动；构建后装真机，逐控件按住取证。
**结论**：`applyRipple` 已彻底不再使用 `selectableItemBackground`，四类点击区在浅色/深色下均为圆角蒙版水波纹，四角内缩量对称 33px（12dp），无任何直角灰/黑框。

## 一、源码与产物指纹

| 项 | 值 |
| --- | --- |
| MainActivity.java | 3020 行，md5 `c31bf2880d9ba308ca317d3bb1dfc2f6`（相对 v3.4 的 `a3c66ea1…` 仅 56 行差异） |
| NotificationReaderService.java | md5 `4f9252b40e127ce1a0a7c55e0f847c61`，未动 |
| 构建链 | Gradle 8.10.2 + AGP 8.8.2 + JDK 21 + compileSdk 35 |
| 结果 | `BUILD SUCCESSFUL in 9s`，31 tasks / 4 executed，0 error / 10 warning（均为既有噪音） |
| APK | 277,504 B，md5 `96cb497e76841e48347666bf1ebb4b69` |
| 装机 | `pm install -r -d` → Success，`lastUpdateTime=2026-12-05 12:40:39` |
| 版本号 | versionCode 51 / versionName 2.9.10（本次未升，装后仍显示 2.9.10） |

## 二、改动点

1. `applyRipple(View)` → `applyRipple(View, int)` → `wrapRipple(null, dp(12))`，删除 `resolveAttribute(selectableItemBackground)`。旧实现的矩形主题背景就是直角灰/黑框的根因。
2. 系统权限卡：整卡 `GradientDrawable`（圆角 16 + 1dp stroke）包 `wrapRipple(cardBg, dp(16))`，`setClickable(true)` + `onClick{ haptic; runPermissionAudit() }`。
3. 关于本应用：同上，整卡圆角 16 ripple，`onClick{ haptic; showAboutDialog() }`。
4. 外观三态：每段独立 `GradientDrawable`（未选中透明 / 选中卡片色）+ 圆角 9 + `wrapRipple`，取代「选中才 setBackground、未选中无背景」。
5. haptic 补齐：权限卡、权限行、TTS 行、诊断按钮、展开按钮、关于卡。

## 三、验收矩阵

| 控件 | 浅色 | 深色 | 备注 |
| --- | --- | --- | --- |
| 系统权限已就绪 | 通过：整卡 16dp 圆角按下态 | 通过 | 长按抬起弹出权限审计弹窗 → 整卡 click 生效 |
| 系统 TTS 语音引擎设置 | 通过：行内 12dp 圆角 | 通过 | 点击跳转系统「文字转语音设置」正常 |
| 关于本应用 | 通过：整卡 16dp 圆角 | 通过 | 点击弹出关于对话框正常 |
| 外观模式三态 | 通过：「浅色」段 9dp | 通过：「深色」段 9dp | 切换后整页重建，`theme_mode` 落盘正确 |

## 四、像素级复核（可复现）

方法：按住不放截一帧（press）、常态截一帧（clean），逐像素差分，差异 > 18 的像素即水波纹蒙版；比较首/末行相对峰值行的左右内缩量。

```bash
screencap -p /data/local/tmp/clean.png              # 常态帧
input swipe 720 2046 720 2046 25000 &               # 同点按住 25 秒
sleep 2; screencap -p /data/local/tmp/press.png     # 按住期间再截一帧
python3 png_diff.py press.png clean.png 1940 2150 100 1340
```

| 模式 | 顶行 | 峰值行 | 末行 | 四角内缩 | 判定 |
| --- | --- | --- | --- | --- | --- |
| 深色 | L=152 R=1287 | L=119 R=1320 | L=152 R=1287 | 33 / 33 / 33 / 33 | ROUNDED |
| 浅色 | L=152 R=1287 | L=119 R=1320 | L=152 R=1287 | 33 / 33 / 33 / 33 | ROUNDED |

33px 在该机密度下 ≈ 12dp，与 `dp(12)` 一致。
早期用「单帧找高亮像素」的粗测曾报「顶部直角」，是把相邻行文字像素计入高亮区所致；**差分法可排除，不要按粗测结论改代码**。

脚本与原始帧可另存（本轮曾放在 `/sdcard/airannounce-handoff/v3.4.1/`：`png_diff.py`、`press-dark.png`、`clean-dark.png`、`press-light.png`、`clean-light.png`）。

## 五、限制与未覆盖

1. 未做逐帧动画捕获，不证明「扩散时间曲线」；只证明蒙版形状与按下填充形状，扩散本身是 `RippleDrawable` 框架行为。
2. 权限卡/关于卡的 16dp 圆角为视觉 + 按下态截图确认，未单独跑差分（方法与 TTS 行相同，可复跑）。
3. 版本号未升；若要按版本区分 v3.4.1，需改 `versionCode 52` / `versionName "3.4.1"`。

## 六、真机侧环境坑

1. `pm install` 直接读 `/storage/emulated/0/...` 会报 `System server has no access to read file context ... u:object_r:fuse:s0`，必须先 `cp` 到 `/data/local/tmp/` 再装。
2. ColorOS 会把 `cmd uimode night yes` 在数分钟内改回 `no`；深色验收请用 App 内「外观模式 → 深色」，不要依赖系统夜间开关。
3. 长按取证会连带触发 click（本轮弹窗/跳转均由此产生），属预期行为，不是缺陷。