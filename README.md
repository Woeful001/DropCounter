# 摔机计数器（DropCounter）

> 开源地址：<https://github.com/Woeful001/DropCounter>
> 下载安装包：<https://github.com/Woeful001/DropCounter/releases/latest>

用手机的加速度计判断"手机是不是摔了"，自动累计次数。两种模式：

- **静默模式**：识别到摔落就计数 +1，不打扰你。
- **确认模式**：识别到摔落后弹卡片/通知问你"刚才是摔了吗？"，你点「是，+1」才会计数，并显示当前累计次数。

APK 已构建好：`dist/DropCounter-1.8.apk`（已签名，可直接侧载）。

## 1.8 变更

- 修复"开源项目"链接：文本改为纯地址，点击固定打开 `https://github.com/Woeful001/DropCounter`（此前 `autoLink` 把中文描述一起当成 URL）。

## 1.7 变更

- **息屏也能记录**：服务持有 `PARTIAL_WAKE_LOCK`，避免 CPU 挂起后加速度计停回调；主页可关（耗电增加）。
- **重启三级连补**：划掉任务后 +1s / +20s / +2min 各补一次重启闹钟，`onTaskRemoved` 里立即 `startForegroundService`。
- **隐藏通知不再闪现**：隐藏状态下不再调用 `notify()`，通知内容改短并静默。
- **自检新增采样中断统计**：心跳断档超过 90 秒记一次，能直接看出息屏期间有没有被冻结。

## 1.6 变更

- 新增 `JobScheduler` 持久化周期守护（15 分钟），与闹钟互为备份。
- 自检显示最近一次恢复来源（系统任务调度 / 巡检闹钟 / 划掉后即时重启）。

## 1.5 变更

- **后台被清理后可自诊断**：指引页新增「后台自检」，显示服务是否在跑、上次采样距今多久、被系统清理后自动重启了几次、后台启动被拒几次。
- **启动被拒不再静默**：`startForegroundService` 抛 `ForegroundServiceStartNotAllowedException` 时记数并弹「摔落监听已停止，点一下恢复」通知。
- **看门狗改为 10 分钟链式一次性闹钟**（`setAndAllowWhileIdle`），比 `setInexactRepeating` 更准时；每次触发后自动续订。
- **主页状态行可点击恢复**：显示"监听已停止（点这里恢复）"时点一下即可重启；App 回到前台也会自动自愈。
- 从最近任务划掉时先重新确认前台状态，再补重启闹钟。

## 1.4 变更

- 安全加固：关闭云备份（`allowBackup=false`）、移除可被第三方应用伪造的 `QUICKBOOT_POWERON` 广播。
- 界面与指引页标注开源地址。

## 1.3 变更

- 指引页删掉了机型专属文案与「无障碍服务」条目，改为通用系统路径。

## 1.2 新增

- **清零计数**：主页「清零计数」按钮，或**长按大数字**，二次确认后清空次数 / 历史 / 待确认。
- **划掉后台也在工作**：`android:stopWithTask="false"` + `onTaskRemoved` 立即重启 + 15 分钟看门狗闹钟 + `START_STICKY`。
  从最近任务划掉、被系统回收后会自动拉回来（Android 12+ 后台启动前台服务需要"显示悬浮窗"权限做豁免，所以第 2 节那一步别省）。
- **常驻通知可关**：新增开关「显示状态栏常驻通知」。关掉后通知走 `IMPORTANCE_NONE` 通道，状态栏不再显示，
  服务依旧是前台服务、计数照常；主页状态行会标注"通知已隐藏"。确认弹窗/通知不受影响。

---

## 1. 安装

1. 把 `dist/DropCounter-1.1.apk` 传到手机（微信文件传输 / 数据线 / 网盘都行）。
2. 用「文件管理」点开 APK → 允许「安装未知应用」→ 安装。
3. 打开 App，会请求**通知权限**，允许。
4. 进入 App 里的「权限与保活指引」，按里面的步骤把后台权限放行（下面第 2 节也写了）。

> 这个 APK 用本地自签名证书签的，所以安装时系统会提示"来源未知"，正常。

## 2. 必须做的后台设置

| 项目 | 路径 | 为什么 |
|---|---|---|
| 通知 | 设置 → 通知 → 应用通知 → 摔机计数器 → 允许通知 + 悬浮通知 | 确认模式靠它提醒；前台服务必须有常驻通知 |
| 显示悬浮窗 | 设置 → 应用管理 → 摔机计数器 → 其他权限 → 显示悬浮窗 / 后台弹出界面 → 允许 | App 在后台时，确认卡片才能直接浮到屏幕上 |
| 省电策略 | 同上 → 省电策略 / 电池 → **无限制** | 系统冻结后台后传感器不采样，会漏记 |
| 自启动 | 同上 → 自启动 → 允许 | 重启后自动恢复监听，不用手动开一次 App |
| 多任务锁定 | 多任务界面长按/下拉本 App 卡片 → 锁图标 | 「一键清理」不会清掉它，最省事的一招 |

## 3. 判定算法

一次真实的摔机，在加速度计上是"两段式"信号，缺一不可：

```
手持静置  →  |a| ≈ 1.0 g
自由落体  →  |a| 掉到 ≈ 0 g，持续 0.2 s 以上
落地冲击  →  |a| 瞬间冲到 3~60 g
静止      →  回到 1.0 g
```

因此状态机做法是：

1. **失重段**：`|a| < 0.32 g` 连续 ≥ 200 ms → 记下失重起点和持续时长。
2. **冲击窗口**：失重结束后 1.5 s 内，`|a| ≥ 3.4 g` → 判定为一次摔落，并收集 260 ms 内的峰值。
3. **冷却**：判定后 4 s 内不再判定 → 落地弹跳、连摔两下只记一次。
4. **下落高度**：由失重时长反推 `h = ½gt²`，一起记进历史。
5. **量程保护**：如果机型加速度计量程只有 ±2g（冲击会削顶），自动把冲击阈值下调到量程的 75%。

灵敏度预设（主页可切）：

| 预设 | 失重阈值 | 最短失重 | 冲击阈值 | 冲击窗口 |
|---|---|---|---|---|
| 谨慎 | < 0.25 g | 260 ms | 4.2 g | 1.2 s |
| 默认 | < 0.32 g | 200 ms | 3.4 g | 1.5 s |
| 灵敏 | < 0.38 g | 150 ms | 2.6 g | 1.8 s |

另有可选项「硬撞击也算」：没有失重、但瞬时 ≥ 6.5 g 的尖峰也算一次（默认关闭，误报多）。

### 已用合成信号验证过（`tools/DetectorSim.java`）

```
[PASS] 走路 60s                    期望=0 实际=0
[PASS] 跑步 60s                    期望=0 实际=0
[PASS] 公交颠簸 120s               期望=0 实际=0
[PASS] 拍桌子 8g 无失重            期望=0 实际=0
[PASS] 口袋被撞 5g 无失重          期望=0 实际=0
[PASS] 1m 摔落 (0.45s自由落体)     期望=1 实际=1  ff=460ms peak=32.0g h=1.04m
[PASS] 0.5m 摔落 (0.32s)           期望=1 实际=1  ff=320ms peak=18.0g h=0.50m
[PASS] 软垫摔落 (0.4s, 低冲击 4g)  期望=1 实际=1
[PASS] 落地弹跳两次                期望=1 实际=1
[PASS] 磕碰失重仅 120ms            期望=0 实际=0
[PASS] 抛起接住(已知误判)          期望=1 实际=1
[PASS] 硬撞击分支开+拍桌 8g        期望=1 实际=1
```

复跑：`javac -encoding UTF-8 -d out app/src/main/java/com/yg/dropcounter/DropDetector.java tools/DetectorSim.java && java -cp out DetectorSim`

### 已知局限

- **会误判**：把手机抛起来再接住（有失重也有冲击）；用力把手机拍到硬桌面上（只有开了"硬撞击"分支才会）。→ 用确认模式人工把关。
- **会漏判**：从很低的地方滑落（失重不足 200 ms）；掉在很软的床上（冲击不到 3.4 g）。→ 调高灵敏度。
- 传感器在深度休眠时可能降频；把省电策略设为"无限制"基本能避免。

## 4. 界面

- 大数字：累计次数；上方状态行显示"监听中 · 静默/确认模式"
- 模式、灵敏度、震动、硬撞击开关
- 实时状态：当前 `|a|`、判定阶段（正常/失重中/冲击中/冷却中）、采样率
- 「模拟一次摔落」：往检测器注入一段合成信号（0.36 s 失重 + 22 g 冲击），把整条链路（检测 → 计数/弹窗 → 通知/悬浮窗）跑通，不用真摔手机
- 「清零」：清空次数、历史、待确认
- 最近记录：时间、冲击峰值、估算落高，标注 `[硬撞击]` / `[模拟]`

## 5. 代码结构

```
app/src/main/java/com/yg/dropcounter/
  DropDetector.java     纯逻辑状态机（无 Android 依赖，可单测）
  DetectService.java    前台服务，50Hz 采样，分发判定结果
  AppState.java         SharedPreferences + JSON：次数/模式/待确认/历史
  Notif.java            常驻通知 + 带「是/不是」按钮的确认通知
  OverlayPrompt.java    悬浮窗确认卡片（后台弹窗）
  ConfirmReceiver.java  通知按钮 / 悬浮窗确认的落库逻辑
  BootReceiver.java     开机自启
  UiBridge.java         服务 → 界面 的即时回调
  MainActivity.java     主界面
  GuideActivity.java    权限与保活指引（通用系统路径）
app/src/main/res/       布局、颜色、图标（图标由 tools/make_icons.py 纯标准库生成）
.sdk/                   编译工具链（build-tools 34 + android.jar 35 + R8，约 405MB，可随时删掉再用 fetch_sdk.sh 拉回）
tools/
  DetectorSim.java      合成信号用例
  build_apk.sh          无 Gradle 的最小构建脚本
  make_icons.py         生成启动图标与通知小图标
  pack_apk.py           把 classes.dex 塞进 APK
```

数据只存在本地 SharedPreferences（`/data/data/com.yg.dropcounter/shared_prefs/drop_counter.xml`），不联网、无第三方 SDK、无广告。

## 安全与隐私

自查结论（1.4）：

| 项 | 结果 |
|---|---|
| 网络 | 没有 `INTERNET` 权限；源码里没有 `java.net` / OkHttp / WebView / 动态加载，装上后物理上无法联网上报 |
| 第三方 SDK | 无（无统计、无广告、无崩溃上报） |
| 本地数据 | 只有 SharedPreferences：累计次数、模式、灵敏度、历史（时间戳 / 峰值 g / 估算落高）。没有设备 ID、位置、通讯录、应用列表 |
| 云备份 | `android:allowBackup="false"`，数据不进入系统云备份 |
| 导出组件 | 只有 `MainActivity`（launcher，必需）和 `BootReceiver`；后者只接受 `BOOT_COMPLETED`、`MY_PACKAGE_REPLACED` 两个受系统保护的广播 |
| PendingIntent | 全部带 `FLAG_IMMUTABLE`，第三方无法改写目标或填充 extras |
| 签名私钥 | 不入库（`.gitignore` 排除 `*.jks`），重新构建时脚本会自动生成本地密钥 |
| 代码加载 | 无 `DexClassLoader`、无反射调用、无 `Runtime.exec` |

需要用户主动授权的能力（可拒绝，功能降级）：

- `SYSTEM_ALERT_WINDOW`：后台确认卡片；拒绝后退化成通知栏确认。
- `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`：后台存活；不授予则系统可能冻结采样。
- 通知在锁屏可见（`VISIBILITY_PUBLIC`），内容只有计数与"是否摔落"，不含个人信息；介意可改成 `VISIBILITY_PRIVATE`。

审计未发现可利用的攻击面：没有网络入口、没有导出的写操作组件、没有文件路径拼接、没有动态注册的导出组件。

## 6. 重新构建

**方式一：Android Studio**（推荐日常改代码）
用 Android Studio 打开本目录（含 `settings.gradle.kts` / `app/build.gradle.kts`，AGP 8.7，compileSdk 35 / minSdk 24 / targetSdk 34），直接 Run。

**方式二：命令行（本机已验证）**
```bash
bash tools/fetch_sdk.sh     # 首次：拉齐 build-tools 34 + platform 35 + 独立 R8（约 120MB）
bash tools/build_apk.sh     # 出 APK
```
脚本做的事：`aapt2 compile` → `aapt2 link`（生成 R.java）→ `javac`（`-source 8 -target 8`）→ 独立 R8 出 dex → 打包 → `zipalign` → `apksigner` 签名，产物在 `dist/`。

工具链就放在项目内的 `DropCounter/.sdk/`（含 `bt/android-14` build-tools 34、`plat/android-35` android.jar、`r8.jar`），不需要任何环境变量；想放别处可以设 `ANDROID_SDK_DEMO` 覆盖。

签名用的是 `tools/dropcounter.jks`（口令 `dropcounter`），固定不变，所以以后重新构建的 APK 可以直接覆盖安装、数据不丢。

> 踩坑记录：build-tools 34 自带的 d8 在 JDK 25 的 class 文件上会抛 `NullPointerException: String.length() ... is null`，所以脚本改用 Google Maven 上的独立 R8（9.5.34）。另外 `aapt2 link` 用 `-R` 传入编译产物时必须加 `--auto-add-overlay`。
