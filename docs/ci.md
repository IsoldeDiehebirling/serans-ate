# Android 双渠道构建

当前产物为 X `96 / 0.20.46.22` 和正式 `92 / 0.20.55.9`。版本配置在 [ci/build-local.ps1](../ci/build-local.ps1)。

## 本地运行

准备 Temurin JDK 17、Android SDK Platform 34、Build Tools 34.0.0 和 Python 3。在源码目录打开 PowerShell，把示例中的 SDK、JDK 和两个签名文件路径换成本机路径。当前工作区的工具链可从 `../tools/build-env` 指定。

```powershell
$env:ANDROID_HOME = 'C:\path\to\sdk'
$env:JAVA_HOME = 'C:\path\to\jdk-17'
$env:KEY_ALIAS = 'serans'
$env:X_KEY_ALIAS = 'captureprobe'
$passwords = 'KEYSTORE_PASSWORD', 'KEY_PASSWORD', 'X_KEYSTORE_PASSWORD', 'X_KEY_PASSWORD'
try {
    foreach ($name in $passwords) {
        $secret = Read-Host $name -AsSecureString
        [Environment]::SetEnvironmentVariable($name, [Net.NetworkCredential]::new('', $secret).Password)
    }
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\ci\build-local.ps1 -ReleaseKeystore 'C:\keys\serans-release.jks' -XKeystore 'C:\keys\probe.jks'
    if ($LASTEXITCODE -ne 0) { throw 'Android build failed.' }
} finally {
    foreach ($name in $passwords) { [Environment]::SetEnvironmentVariable($name, $null) }
}
```

如果 `python` 未加入 PATH，给脚本传入 `-PythonPath`。两包通过 `apksigner verify --print-certs` 和版本核对后，`dist/` 下会得到 `serans-ate-x.apk`、`serans-ate.apk` 和 `SHA256SUMS.txt`。可以在 `dist/` 运行 `sha256sum -c SHA256SUMS.txt` 校验下载的 APK。

## GitHub Actions

推送后自动运行。也可以在 **Actions → Android signed APKs → Run workflow** 选择分支并手动触发。Windows runner 调用同一个本地脚本。构建和校验通过后，在运行页面下载 `serans-ate-signed-apks`。

在 **Settings → Secrets and variables → Actions** 配置仓库 Secrets。JKS 项存放文件的 base64 内容。 [GitHub Actions Secrets](https://docs.github.com/en/actions/how-tos/write-workflows/choose-what-workflows-do/use-secrets)

| 用途 | 正式渠道 | X 渠道 |
| --- | --- | --- |
| JKS 文件 | `ANDROID_KEYSTORE_B64`，`serans-release.jks` | `X_KEYSTORE_B64`，`probe.jks` |
| Keystore 口令 | `KEYSTORE_PASSWORD` | `X_KEYSTORE_PASSWORD` |
| 私钥口令 | `KEY_PASSWORD` | `X_KEY_PASSWORD` |
| 私钥别名 | `KEY_ALIAS`，`serans` | `X_KEY_ALIAS`，`captureprobe` |

轮换口令后，同步更新该渠道的 JKS base64 和对应口令，再手动跑一次流水线核对证书指纹。现有安装的覆盖更新依赖现有签名证书。更换签名密钥涉及更新兼容性，构建脚本会校验渠道对应的证书指纹。runner 在临时目录解码 JKS，并在构建步骤结束时删除。
