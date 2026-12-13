# Android 兼容性验证

[Android compatibility 工作流](../.github/workflows/android-compatibility.yml)在 GitHub Actions 运行主机回归并生成两个隔离 QA 包，然后在 Android API 31、33、34、35 的 x86_64 模拟器上分别执行同一套安装检查。每个 API 独立保留结果。模拟器使用 GitHub 托管 Ubuntu 的 KVM 加速。 [模拟器运行器说明](https://github.com/ReactiveCircus/android-emulator-runner)

## 每组检查

- 主机用 JDK 17 跑 Python 和 Java 回归、JavaScript 语法检查及模拟 ADB 场景。Android SDK 平台和 Build Tools 固定为 34。
- QA 包使用包名 `local.seransate.ci` 和测试密钥。签名、提供者名和启动入口与正式包隔离。正式包构建继续验证发布证书指纹。
- 驱动先核对两个 APK 的包名、可调试标记、启动类、签名和递增版本号，再启动新装流程。成功打开 WebView 后，通过一次性应用内文件标记验证覆盖时保留数据，结果写为 JSON。
- 这两个 APK 由同一提交构建。测试覆盖安装通道、启动以及数据保留。应用内下载、真实旧版数据库迁移、严格小窗图层排除、真实音频和 OEM 权限另有真机用例。

## 本机或物理设备

先跑主机检查。以下命令中 `<设备序列号>` 取自 `adb devices -l`。

```powershell
python tests/check_all.py --jdk <JDK 路径>
node --test tests/android_compat_smoke.test.cjs
node tests/android_compat_smoke.cjs --serial <设备序列号> --preflight-only --evidence ci-evidence/preflight.json
```

物理机需显式指定序列号，并停在启动器。检测到屏幕共享、其他前台应用、可见悬浮窗或已有 QA 包时会拦截，退出码为 2。预检只用 ADB 查询。脚本仅在通过预检后安装隔离测试包。

```powershell
node tests/android_compat_smoke.cjs --sdk <Android SDK 路径> --serial <设备序列号> --api 34 --apk base.apk --upgrade-apk upgrade.apk --evidence ci-evidence/android.json
```

正式发版仍需在目标 ROM 核对权限、数据迁移与更新路径。
