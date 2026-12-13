# 第三方代码声明

Serans 的侧栏、会话分组、页面进场和分析详情展开控制器改编自 ccch1mneyyy 和贡献者的 DSH Go，固定上游提交为 `17a677a78713d7f3e1a3f82024466d369383e2e0`。

- [DSH Go 上游](https://github.com/ccch1mneyyy/dsh-Go/tree/17a677a78713d7f3e1a3f82024466d369383e2e0)
- [drawer_drag.dart](https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/shell/drawer_drag.dart)
- [home_shell.dart](https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/shell/home_shell.dart)
- [sessions_drawer.dart](https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/shell/sessions_drawer.dart#L81-L291)
- [drawer_view_state.dart](https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/state/drawer_view_state.dart#L664-L727)
- [page_transitions.dart](https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/theme/page_transitions.dart#L253-L335)
- [expand_reveal.dart](https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/common/expand_reveal.dart#L32-L92)
- [DSH Go 的 GNU Affero General Public License v3](https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/LICENSE)
- [上游素材使用条件](https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/ASSETS.md)

2026-12-03 将上游动效、手势、抽屉定位和日期分组从 Flutter 移植到 WebView，改编文件为 `assets/web/dsh-motion.js`、`assets/web/dsh-drawer.js`、`assets/web/side-console.css` 和 `assets/web/dsh-history-groups.js`。会话侧栏布局在 Serans 的 HTML 和 CSS 中实现。GNU AGPL v3 全文在 `assets/DSH-Go-AGPL-3.0.txt`。抽屉与动效常数的 PiPilot 实现归 CikeSeven 所有，MIT 许可见 `assets/PiPilot-MIT.txt`。Serans 界面使用自有名称、图形和视觉素材。此 APK 随完整对应源文件一起提供。

0.20.0 继续从同一个 DSH Go 提交移植设置搜索、模型目录解析和 Token 统计。对应来源如下。

- [empty_state.dart](https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/chat/empty_state.dart)
- [fade_in.dart](https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/common/fade_in.dart)
- [settings_search.dart](https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/settings/search/settings_search.dart)
- [providers_api.dart](https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/packages/dsh_client/lib/src/providers_api.dart)
- [用量插件的统计实现](https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/examples/plugins/dsh-go-example-usage/lib/tally.js)

## Shizuku

Shizuku 的相关源码由 RikkaApps 及贡献者提供，采用 Apache License 2.0。0.20.2 将 Shizuku 的 `EnvironmentUtils.isRooted` 移植到 `RootPrivacySession.findSu`，限定系统目录并保留检测到的绝对可执行路径。使用的上游提交为 `b844bc491f1790c72328e1a8e5b2349f8978f0ea`。完整许可证位于 `assets/Shizuku-Apache-2.0.txt` 和应用的「关于 SERANS-ATE → 开源代码说明」。

- [Shizuku 原始检测代码](https://github.com/RikkaApps/Shizuku/blob/b844bc491f1790c72328e1a8e5b2349f8978f0ea/manager/src/main/java/moe/shizuku/manager/utils/EnvironmentUtils.kt)
- [Shizuku 上游许可证](https://github.com/RikkaApps/Shizuku/blob/b844bc491f1790c72328e1a8e5b2349f8978f0ea/LICENSE)

0.20.4 从同一提交的 `manager/adb` 包移植无线调试配对、TLS 和 ADB 协议。配对使用 Shizuku 官方 v13.6.0 APK 中的 `libadb.so`，对应源码提交 `2650830c5b099ae0dd34fedf614d4f592ca05d65`。APK 附上 BoringSSL 许可。

- [Shizuku 的无线调试源码](https://github.com/RikkaApps/Shizuku/tree/b844bc491f1790c72328e1a8e5b2349f8978f0ea/manager/src/main/java/moe/shizuku/manager/adb)
- [Shizuku v13.6.0](https://github.com/RikkaApps/Shizuku/releases/tag/v13.6.0)

Shizuku 后端使用 Shizuku-API 13.1.5 的 AIDL、API、Provider 和 Shared 四项，采用 MIT 许可，版权所有者为 RikkaW（2021）。许可证在 `assets/Shizuku-API-LICENSE.txt` 和应用的开源代码说明中。无线调试的 TLS 依赖 Conscrypt Android 2.8.0，使用上游 Maven AAR 中的 Java 类和各架构 JNI 库。Conscrypt、Apache Harmony、Netty 和 BoringSSL 的许可证随 APK 和源码提供。

- [Shizuku-API](https://github.com/RikkaApps/Shizuku-API)
- [Conscrypt Android 2.8.0](https://repo.maven.apache.org/maven2/org/conscrypt/conscrypt-android/2.8.0/)
- [Conscrypt 许可证和声明](https://github.com/google/conscrypt/tree/2.8.0)
- [BoringSSL 许可](https://boringssl.googlesource.com/boringssl/+/HEAD/LICENSE)

