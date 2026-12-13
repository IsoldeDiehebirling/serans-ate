# Serans-ATE · 隐私小窗

在手机上开一扇「截图和录屏里都看不见」的小窗，用它遮挡画面、读屏分析、听音和实时字幕。
识别走你自己的 API Key，不经过第三方服务端。

当前候选版本 **0.20.36**（`local.seransate`，versionCode 64，Android 12+ / minSdk 31 / target 34）。

> 第一次用？先看 [使用指引](docs/使用指引.md)：安装、接 API、选模型、小窗后端都写清楚了。

## 隐私小窗：三种形态

| 形态 | 尺寸 | 用途 |
|---|---|---|
| 球 | 40×40dp | 只表示「在工作」，贴边半隐藏，可拖动吸附 |
| 胶囊 | 96×40dp | 一行状态：分析中 / 已读屏 / 失败 |
| 卡片 | 240×124dp | 三层：状态与标题 / 两行结果 / 复制·再问·⋯ |

小窗开启后**不出现在截图与录屏里，底层画面完整保留、没有黑块**。
实现方式是通过系统图层排除（`setSkipScreenshot`），因此需要一台能拿到特权会话的设备 —— 见下面的「严格小窗后端」。

## 严格小窗后端（三选一，默认内置无线调试）

| 后端 | 依赖 | 重启后 |
|---|---|---|
| 内置无线调试（默认） | 开发者选项里的「无线调试」，首次配对一次 | 需重新配对 |
| Root | 自行刷入 Magisk 等 | 永久有效 |
| Shizuku | 另装 Shizuku 服务 | 需重新拉起服务 |

设置 → 严格小窗后端 里可随时切换，界面会显示每个后端的真实状态。
三者都不可用时，App 会明确报错并给出处理入口，**不会静默降级**；兼容模式（`FLAG_SECURE`，截图里是黑块）需要你主动开启并确认两次。

## 安装

```bash
adb install -r SERANS-ATE-0.20.36-candidate.apk
```

首次打开严格小窗时：

- 默认后端：按页面提示打开「开发者选项 → 无线调试」，用配对码完成一次配对；
- Root 后端：在 Root 管理器里给 `serans-ate` 授权（Magisk 31.1 起不再弹授权框，需在「超级用户」页手动添加）；
- Shizuku 后端：保持 Shizuku 服务在运行并授权本应用。

## 功能

- **屏幕识图**：抓一帧交给 OpenAI 兼容的视觉模型，结果留在本机记录。
- **听音搜索**：识别正在播放的声音。
- **实时字幕**：随声音在小窗显示。
- 屏幕共享与开窗是**两个独立动作**：开小窗不会触发录屏授权，只有真正分析/听音/字幕时才申请。
- 密钥用 AES-GCM + AndroidKeyStore 加密保存在本机，绑定设备，界面不回显。

识图配置：设置 → API 账号，默认适配阿里云百炼（`https://dashscope.aliyuncs.com/compatible-mode/v1`）。

## 构建

无需 Gradle，`build.ps1` 直接调用 aapt2 / javac / d8 / apksigner。需要 JDK 17、Android SDK Platform 34、Build Tools 34.0.0、Python 3。

```powershell
# 在当前进程设置 SERANS_STORE_PASS。钥匙密码不同时再设置 SERANS_KEY_PASS。
pwsh -NoProfile -File ./build.ps1 `
  -AndroidSdk "$env:ANDROID_HOME" -JdkPath "$env:JAVA_HOME" `
  -Keystore ../your-release.jks -KeystoreAlias serans
```

**签名密钥不入库。** 仓库不包含任何私钥，官方包使用独立发布密钥：

```
CN=Serans-ATE, O=Serans, C=CN
SHA-256: 8E:3A:BA:82:2C:14:BF:28:F2:78:6A:AE:B6:0A:CE:23:30:71:A5:97:63:BA:68:EE:1E:D3:FC:A4:D7:74:F0:27
```

自建版本请用自己的 keystore，并注意：**覆盖升级必须使用同一把 keystore**，否则会因签名不一致而必须卸载重装、清空数据。

### 渠道构建

`-X` 构建 X 测试版：包名改成 `local.seransate.b1qa`、label 改成 `serans-ate X`、组件与 provider authority 自动改写，产物是 `build/serans-ate-x.apk`。必须用 X 的既有密钥（`probe.jks`，别名 `captureprobe`），否则手机上已有的 X 版无法覆盖升级。

```powershell
pwsh -NoProfile -File ./build.ps1 `
  -AndroidSdk "$env:ANDROID_HOME" -JdkPath "$env:JAVA_HOME" `
  -Keystore ../probe.jks -KeystoreAlias captureprobe `
  -VersionCode 76 -VersionName 0.20.46.2 -X
```

`-Ci`（`local.seransate.ci`）与 `-X` 互斥；不带参数时构建正式版，并强制校验发布证书指纹。

## 兼容性验证

CI 在 API 31、33、34、35 模拟器运行同一套安装与覆盖检查。测试使用 `local.seransate.ci` 独立包，真机可用同一脚本预检。 [工作流与本机用法](docs/compatibility-ci.md)

## 灰度发布与回滚

按 [灰度发布与回滚说明](docs/release-rollout.md)核对正式签名、限定试装、应用内更新和向前回滚。

## 结构

```
src/local/seransate/     Java 源码（30 个文件）
  ProbeActivity.java         窗口宿主 + Canvas 绘制（球 / 胶囊 / 卡片）
  PrivacyBackend*.java       三后端抽象、控制器与状态
  WirelessBackend.java       内置无线调试（adb 客户端 + 配对）
  RootBackend.java           su 启动的仪器化会话
  ShizukuBackend.java        Shizuku 服务
  AnalysisProvider.java      识图请求
  ScreenCaptureService.java  MediaProjection
assets/web/                    界面（原生 HTML/CSS/JS，无框架）
dependencies/                  adb / conscrypt / Shizuku API 的 jar 与 so
docs/                         桥接契约、设计、动效
tests/                        契约对账、触摸与后端冒烟测试
```

## 第三方与许可

本项目以 **AGPL-3.0** 发布，见 `LICENSE`。
侧栏、会话分组、页面进场等界面代码改编自 [DSH Go](https://github.com/ccch1mneyyy/dsh-Go)（AGPL-3.0）；
隐私会话启动改编自 [Shizuku](https://github.com/RikkaApps/Shizuku)（Apache-2.0）；
无线调试使用 Conscrypt（Apache-2.0）与 BoringSSL。
完整署名与版本号见 `THIRD_PARTY_NOTICES.md` 与 `assets/` 下的许可全文。

## 更新日志

### 0.20.36

- 首次听音先在本地检查是否取到设备播放音频。有信号才提交模型。分析页会显示采集状态、缺少的前置权限或本次采集失败原因。不同应用和播放器可限制设备播放音频采集。 [Android 播放音频采集说明](https://developer.android.com/media/platform/av-capture)
- 麦克风兜底默认关闭。启用后，设备播放采集失败时可在应用前台确认一次短录。短录可能收录周围人声，录音会发送给已配置的音频模型。退到后台或关闭开关会结束尚未完成的短录。实时字幕使用设备播放音频。

### 0.20.35

- 「悬浮入口」可设为悬浮球、胶囊、仅通知或关闭。已有胶囊开关继续生效，未启用过入口的安装保持关闭。
- 悬浮球支持拖动贴边、点按开窗、上滑分析和长按菜单。入口本身只显示快捷控件。悬浮入口无法显示时，使用通知、快捷设置磁贴或应用内入口。
- 已有严格会话可从入口打开受保护小窗。分析、听音和字幕仍使用现有权限与采集设置。

### 0.20.34

- 设置里的原生确认、悬浮入口、无线配对、工作区、屏幕采集和服务错误使用中英文资源。Android 系统语言为英语时显示对应英文文案。
- 小窗使用深色表面，应用主题可以独立切换。

### 0.20.33

- 屏幕共享依次显示等待 Android 授权、启动、共享和停止状态。启动或释放资源期间只处理当前会话。切换对话权限会让尚未返回的授权失效。
- 共享保留到用户主动停止或 Android 结束会话。通知栏停止动作只影响发出该通知的会话。

### 0.20.32

- 录音分段和字幕请求由屏幕共享服务的字幕会话管理。移除设置页后，活动字幕会话仍可更新小窗。关闭关联小窗、停止共享或更改模型和对话权限时结束该会话。
- 每次发出一个识别请求，等待期间保留最新待处理分段。过期响应不追加字幕。已经成功返回的响应继续记录一次用量。

### 0.20.31

- 严格小窗的识图、听音和追问在请求提交后由前台服务接管。移除设置页时服务保留请求，在小窗显示后续结果。用户关闭小窗、收回权限或更改模型配置时，服务取消相关请求。
- 一次有效的模型完成会提交一次本地历史和用量事务。仍在输入、申请权限或采集屏幕和音频的操作由设置页原流程处理。实时字幕仍由设置页编排。

### 0.20.30

- 小窗、悬浮胶囊及窗口状态由 `OverlayService` 持有。设定页退到后台或被移除后，小窗继续由前台服务维护。系统「强行停止」会结束同一应用的服务。
- 屏幕共享依照现行行为由用户主动停止。小窗相关分析和追问仍通过现有 Activity 路径处理，分析工作本身的后台续跑单独验收。

### 0.20.13
从 0.20.7 到 0.20.13 是一次结构性升级，不只是修 bug：

- **流式输出**：新增 SSE 增量解析，分析结果逐字出现，不再等整段返回
- **小窗代码拆分**：新增 `OverlayWindowHost` 和 `OverlayRenderer`，分别负责窗口挂载状态和绘制。
- **入口三件套**：桌面静态快捷方式 + 快捷设置磁贴，都直接走严格开窗，不用先进 App
- **投影会话空闲释放**：只在真正抓帧时占用，空闲自动释放
- **崩溃上报**：全局异常落盘 + 结构化诊断（保护模式、悬浮权限、最近失败原因）
- **发布身份**：关于页展示签名指纹与构建信息
- **OEM 权限矩阵**：预检悬浮窗 / 通知 / 电池优化 / 自启动 / 屏幕共享，按厂商给深链（小米实测可拉起自启动与权限编辑页）
- **应用内检查更新**
- 卡片布局与命中区审计：6 种布局、36 个命中区全部 ≥48dp、200% 字号两行可滚

### 0.20.7
- 小窗三态：球 40×40 / 胶囊 96×40 / 卡片 240×124，点标题折叠成球，从球再展开
- 卡片分「状态 / 结果 / 动作」三层，动作为复制·再问·⋯
- 连续点击不叠加、连续拖拽不误触发系统返回；位置记忆与左右吸附
- 全部命中区 ≥48dp，TalkBack 可读，200% 字号不裁切

### 0.20.6
- 小窗改中性纯色面 + 1dp 描边 + 20dp 圆角，配色只影响强调色
- 字号改用 sp 跟随系统；尺寸重设为 240×124dp

### 0.20.5
- 严格小窗后端三选一（内置无线调试 / Root / Shizuku），默认内置无线调试
- 撤销窗口权限后状态 3 秒内同步；窗口关闭可重复执行

### 0.20.3
- Magisk 首次授权引导；屏幕共享与开窗解耦
