# SERANS-ATE 灰度发布与回滚

## 确定包与渠道

| 渠道 | Android 包名 | 安装与更新 |
| --- | --- | --- |
| 正式版 | `local.seransate` | 用官方发布证书签名。应用更新读取公开正式 Release 的 `/releases/latest`。 |
| X 测试版 | `local.seransate.b1qa` | 使用 X 的包名和既有签名。应用从最近 20 条 Release 中查找 `serans-ate-x-<版名>.apk`，预发行也在查找范围内。 |
| CI 演练 | `local.seransate.ci` | 使用独立测试签名和可调试 APK。生产 APK 无法通过同包名和同签名校验。 |

正式版证书 SHA-256 以[仓库发布证书](../README.md#构建)为准。应用内更新会核对 APK 包名、与现装应用相同的签名证书集合，以及更高的 `versionCode`。Android 也会检查更新签名和版本代码。 [Android 版本规则](https://developer.android.com/studio/publish/versioning) · [Android 应用签名](https://developer.android.com/studio/publish/app-signing)

公开正式 Release 使用三段数字版名，如 `0.20.36`。Tag 可加 `v` 前缀，附件名使用 `serans-ate-0.20.36.apk`。安装版名、Release 版名和附件内的版名按对应规则一致。应用先按版名逐段比较数字，找到候选后再核对 APK。因此线上更新同时需要更高的 `versionName` 和 `versionCode`。 [Release 选择](../src/local/seransate/UpdateReleases.java) · [本地与下载包校验](../src/local/seransate/AppUpdates.java)

## 从候选包到公开发布

1. 从确定的源码提交构建候选。记录提交、版名、版本代码、APK SHA-256 和签名证书 SHA-256。用 `aapt2 dump badging`、`apksigner verify --print-certs` 和 `Get-FileHash -Algorithm SHA256` 核对同一份文件。
2. 用[隔离兼容性测试](compatibility-ci.md)覆盖冷启动和原地更新。另在可用的目标真机上从**实际已安装的正式旧版本**覆盖到正式签名候选。保留安装前后的版本、错误信息、设置及业务数据核对记录。
3. 将正式签名候选仅交给明确选定的试装用户，保持公开正式 Release 指向旧稳定版。试装用户可在「设置 → 应用更新 → 选择本地 APK」进行覆盖，核对 Android 安装器显示的包与版本。X 试装结果可提前发现兼容问题。正式包的覆盖和数据验收需使用正式包名、证书和旧数据。
4. 扩大前复核新装与升级、首次及二次启动、已有设置、历史和字幕记录。再检查用户实际依赖的屏幕授权、录音、悬浮入口及应用内更新。按同一套用例把试装范围逐步扩大，确认安装和数据稳定后再把通过验收的原 APK 设为公开正式 Release。公开前核对附件 SHA-256，公开后从一个真实旧版核对「检查更新 → 下载 → 校验 → Android 安装器 → 更新后复核」。

正式应用整体读取同一个 `latest`，仓库更新器没有按用户比例分发的逻辑。设为正式 `latest` 后，能够访问该端点的正式版本都可能获得更新提示。预发行适合公开测试，草稿适合准备发布。正式候选的限定试装走指定用户的本地 APK。 [GitHub Release 规则](https://docs.github.com/en/repositories/releasing-projects-on-github/managing-releases-in-a-repository)

## 停发与向前回滚

发现冷启动失败、数据不可读或更新链路异常时先暂停试装和分发，保存出错 APK 的校验值、发布元数据及日志。如果坏版本已经进入正式 `latest`，将上一可用版本恢复为正式最新并验证公开端点实际返回的 Tag 与附件。已安装的坏版本不会因此自动回退，已下载的坏包也可能仍存于设备，需要单独通知试装用户暂停安装。 [GitHub Release API](https://docs.github.com/en/rest/releases/releases#get-the-latest-release)

对已经升级的设备，使用上一可用源码或包含必要兼容修复的维护分支，保持官方包名和签名，提升 `versionCode` 到高于已经分发的版本。要从正式应用的线上更新入口送达，`versionName` 也使用高于已分发版本的新三段数字版名，Tag 和资产名随新版本生成。用 `build.ps1 -VersionCode <新代码> -VersionName <新版名>` 注入两项版本值。示例为 0.20.36 出现故障后，以 0.20.35 的可用实现重建 0.20.37，并使用高于故障版的代码。旧 APK 原文件通常会因较低的代码遭拒绝。 [Android 版本规则](https://developer.android.com/studio/publish/versioning)

确认旧实现能打开新版本写入的 SQLite、设置和新增数据。用经过故障版运行和写入的样本核对历史、字幕、模型设置和需要的授权状态。如果新版本改过数据格式或执行不可逆迁移，先给回滚源码保留必要的兼容写法，或从新版修复后继续向前发布。单个私有文件保持只能证明安装通道保留了该文件。

## 隔离演练

| 顺序 | 源码版本 | CI 版本代码 | 验收动作 |
| --- | --- | --- | --- |
| 1 | 0.20.35 | 101 | 新装，启动应用首页并生成私有文件标记。 |
| 2 | 0.20.36 | 102 | 用同一 CI 签名向前覆盖，重启并核对标记。 |
| 3 | 0.20.35 | 103 | 用旧源码重新构建向前回滚包，同一签名覆盖并再次核对标记、首页及版本。 |

三包使用 `local.seransate.ci` 和同一临时测试证书。可将回滚包版名设为新的数字版名 0.20.37，以区分回滚后的发布编号与重建所用旧源码。请将设备 API、三包元数据、每次覆盖结果及最终标记校验保存在验收记录。正式 GitHub 发布、真实用户数据迁移及正式应用内更新各需对应的验收证据。
