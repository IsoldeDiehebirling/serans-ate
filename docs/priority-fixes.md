# 0.20.3 优先修复与验收

基线为 K50G 上的 SERANS-ATE 0.20.2（versionCode 25）。本批验收覆盖 Magisk 首次授权引导和屏幕共享的独立触发与取消。0.20.2 的严格小窗由 Root 会话和图层排除提供，团队把用户已经验收的 655×237 覆盖区截图与录屏数据作为基线。

## 两个独立动作

1. **打开严格隐私小窗。** 在普通进程缺少图层排除能力时，按照小窗页提示打开 Magisk，在「超级用户」点「＋」，查找并允许 `serans-ate`，回到应用后重试。Magisk 31.1 改为提前授权，调用 `su` 时的交互式授权弹窗已移除。 [Magisk 31.1 发布说明](https://github.com/topjohnwu/Magisk/releases/tag/v31.1) · [「＋」入口源码](https://github.com/topjohnwu/Magisk/blob/v31.1/app/apk/src/main/java/com/topjohnwu/magisk/ui/superuser/SuperuserScreen.kt#L63-L90) · [应用选择源码](https://github.com/topjohnwu/Magisk/blob/v31.1/app/apk/src/main/java/com/topjohnwu/magisk/ui/superuser/SuperuserGrantScreen.kt#L219-L235)
2. **授权屏幕共享。** 需要识图、听音或字幕时，在「分析」页主动点「授权屏幕共享」，再处理 Android 系统确认。共享授权被取消时，反馈留在「分析」页，小窗继续按当前保护方式显示。Android 会为每次新的采集会话要求授权，另一个共享会话启动时，系统可能终止已有会话。 [Android MediaProjection 文档](https://developer.android.com/media/grow/media-projection#resource-recovery)

## 真机验证矩阵

| 编号 | 操作 | 通过标准 | 留存证据 |
| --- | --- | --- | --- |
| K50-01 | 使用一个尚未获 Magisk 授权的隔离测试包，打开小窗页，查看引导，再点打开或重试 | 首次可直接找到授权步骤。无授权的 `su` 尝试返回后，仍显示具体处理说明与重试入口 | 首次和未授权后的界面，窗口未开启状态 |
| K50-02 | 在未发起本应用屏幕共享的情况下打开严格小窗。若需要授权，由设备所有者在 Magisk 界面完成 | 小窗保护显示为 `excluded`，窗口已绘制。屏幕共享仍未授权，前台没有系统共享确认弹窗，现有投影的持有者保持原状 | 严格小窗状态，窗口列表和投影持有者的筛选输出 |
| K50-03 | 保持严格小窗开启，在「分析」页点「授权屏幕共享」，见到系统确认后按 HOME。系统若保留确认页，按返回完成取消，再回到应用 | 点明确按钮时才出现系统确认。取消提示只在分析页。小窗仍已开启，未追加共享授权，未自动再弹确认 | 系统确认前台记录、取消分析页、小窗状态与投影持有者记录 |
| K50-04 | 从首页分别选择识图、听音、实时字幕，观察尚未授权时的导航 | 模式入口只引导到共享设置，或展示明确的下一步入口。系统确认等待用户继续操作 | 三个入口的界面或桥接调用记录 |

如设备正在使用 Xiaomi 镜像，K50-03 到系统确认后的取消为止，原镜像会话继续运行。若需要验证实际开始共享，待设备所有者结束原镜像会话后单独验证。

可用以下只读命令记录两个会话状态。输出只保留与本批有关的行。

```powershell
adb -s <device-serial> shell dumpsys media_projection |
    Select-String 'TYPE_SCREEN_CAPTURE|com\.xiaomi\.mirror|local\.seransate'
adb -s <device-serial> shell dumpsys activity activities |
    Select-String 'topResumedActivity|MediaProjectionPermissionActivity'
adb -s <device-serial> shell dumpsys window windows |
    Select-String 'serans-ate|isOnScreen|isVisible|HAS_DRAWN'
```

## 代码与回归证据

- [`AndroidManifest.xml`](../AndroidManifest.xml) 更新版本，并为直接打开官方 Magisk App 声明包可见性。
- [`ProbeActivity.java`](../src/local/seransate/ProbeActivity.java) 提供首次和失败后的 Magisk 授权步骤、直接打开 Magisk 的入口，并将共享状态及授权结果留在独立的桥接字段里。
- [`index.html`](../assets/web/index.html)、[`serans.js`](../assets/web/serans.js) 和 [`serans.css`](../assets/web/serans.css) 接入授权引导、明确的共享入口与分析页单独的取消反馈。
- [桥接契约](bridge-contract.md) 记录前端所用的授权阶段、共享状态及入口。
- 静态核对已通过。0.20.3 的 `RootPrivacySession.java`、`RootPrivacyInstrumentation.java` 与图层排除方法和 0.20.2 一致。系统共享确认只由明确的共享入口发起。可在验证工作区运行 `node work/serans-0203-priority-source-check.cjs` 查看源码核对与哈希。
- 桥接检查已通过，匹配 44 个原生方法与 6 个网页回调。运行 `python tests/check_bridge_contract.py` 可复核。
- 浏览器夹具覆盖 Magisk 引导及失败后的反馈、打开 Magisk 的桥接动作、媒体模式导航、独立共享按钮和取消提示的页面归属。隔离包用于补齐原生权限对话框及 HOME 行为。
- 源码归档保留本说明。真机输出记录版本、包名、测试场景和当次通过或待验证的项目，以便区分浏览器夹具、隔离包测试和正式版运行结果。

## 本次验收记录

| 证据 | 实测结果 | 文件 |
| --- | --- | --- |
| K50G 隔离包 | Magisk 31.1 首次可看到授权步骤。实际静默拒绝后引导继续可用，可直接打开 Magisk。 | 工作区 `work/serans-0203-k50g-qa.txt` |
| K50G 严格小窗 | 用隔离包 instrumentation 验证严格小窗恢复及打开时的共享状态。打开小窗时未启动本应用的共享。Magisk 正式授权仍由设备所有者完成。 | 同一真机记录 |
| K50G 屏幕共享取消 | 只在点明确的共享入口后出现 Android 确认。按 HOME 取消后，反馈留在「分析」页，严格小窗保持打开，原外部投影持有者保持一致。 | 同一真机记录 |
| 浏览器界面 | 320 px 和 393 px 截图留存了首次授权指引、静默拒绝后的手动指引，以及分析页中的独立取消反馈。 | 工作区 `work/serans-0203-priority-web-evidence/` |
| 源码核对 | Root 会话和图层排除代码与 0.20.2 一致。系统共享确认限于显式入口。 | 工作区 `work/serans-0203-priority-source-check.txt` |
