# Serans-ATE WebView 桥接契约

页面入口是 `assets/web/index.html`，`assets/web/serans.js` 通过 `window.SeransBridge` 调用 `ProbeActivity.ShellBridge`。`WebShell` 加载 APK 内置页面，阻止 WebView 访问网络和跳转到外部页面。联网请求由原生处理，外部网页交给 Android 打开。

桥接方法从 WebView 后台线程进入。修改 View、悬浮窗或 Activity 的操作在主线程执行。需要网络或长时间 I/O 的操作应从主线程移交给工作线程。返回并不等于已完成的操作会由 `__seransRefreshStats()` 通知页面读取最新状态。

## 网页调用原生

签名中的 `int` 表示 Java 32 位整数，网页端以 Number 传入。返回 JSON 的方法仍然返回字符串，调用方需要解析 JSON。

### 状态与设置

| 签名 | 行为 |
| --- | --- |
| `getState(): string` | 返回状态快照。序列化失败时返回 `{}`。字段见下文。 |
| `setSetting(key: string, value: boolean): boolean` | 接受 `webSearch`、`deepSeekSearch`、`magicContext`、`reduceMotion`、`island`、`roundCorners`、`edgeHighlight`、`lowDisturb`。返回是否接受键名。旧版 `island` 布尔开关映射为胶囊或关闭。 |
| `setOverlayEntrance(mode: string): boolean` | 接受 `ball`、`capsule`、`notification`、`off`。返回是否接受设置值，实际选择及回退来自后续状态快照。 |
| `saveTheme(theme: string): void` | `night` 保存为夜间主题，其余值保存为白天主题。 |
| `setQuality(quality: string): void` | 保存 `renderQuality` 字符串。保留 `low`、`medium`、`high` 为约定值。 |
| `setTextZoom(zoom: int): void` | 持久化 WebView 字号比例，限制在 80% 至 200%。 |
| `openSystemSettings(screen: string): void` | `notifications` 打开应用通知，`background` 打开电池优化，`permissions` 打开应用详情，`overlay` 打开悬浮窗权限，`oemStartup` 和 `oemBackground` 打开厂商自启动和后台弹出设置，入口不可用时打开 Android 应用详情。`rootManager` 打开 Magisk。`screenCaptureMagisk` 和 `screenCaptureKernelSuNext` 从屏幕分析打开对应的 Root 管理器，返回时重新检测授权。`shizuku` 打开官方 Shizuku。Root 权限由用户在 Root 管理器授予。 |
| `openPermissionSettings(): void` | 直接打开本应用的 Android「显示在其他应用上层」授权界面。 |
| `getDiagnostics(): string` | 返回当前 Activity 会话的最多 24 条诊断事件，数组元素为 `{at, code, event}`。 |
| `getDiagnosticReport(): string` | 返回结构化诊断报告。 |
| `exportDiagnosticReport(): void` | 打开系统文件保存器，向用户选择的位置导出一次诊断报告。导出状态通过状态快照返回。 |
| `getCrashReports(): string` | 返回按时间倒序排列的崩溃记录数组。每项包含 `id`、毫秒时间戳 `at` 和已脱敏的异常首行 `summary`。 |
| `getCrashReportText(id: string): string` | 读取指定崩溃记录的全文。无法读取时返回空字符串。 |
| `exportDiagnosticBundle(): void` | 打开系统文件保存器并导出崩溃记录与设置快照的 ZIP。复用诊断导出状态。 |
| `clearCrashReports(): boolean` | 由网页二次确认后调用。清除应用内的崩溃记录和已读标记，返回操作结果。 |
| `dismissCrashNotice(): void` | 将当前崩溃提示标为已读，保留报告以便之后导出。 |
| `showToast(text: string): void` | 在 Android 中显示短提示。 |
| `goBack(): void` | 请求网页执行 `__seransShowPage(0)`，即导航到小窗设置页。 |

### 应用更新

| 签名 | 行为 |
| --- | --- |
| `getAppUpdate(): string` | 返回更新快照 `{status, version, installedVersion, size, canDownload, canInstall}`。`version` 为候选版本名，`installedVersion` 为当前版本名，`size` 为 GitHub 附件的字节数，未知时为 0。`canDownload` 表示当前有可下载的线上更新。 |
| `checkAppUpdate(): void` | 查询 SERANS-ATE 的最新正式 GitHub Release。结果通过网页刷新回调通知。 |
| `downloadAppUpdate(): void` | 下载并验证已查到的 APK。通过验证后可进入安装。 |
| `chooseAppUpdateFile(): void` | 打开 Android 文件选择器，读取并验证用户选择的 APK。 |
| `installAppUpdate(): void` | 请求安装已通过验证的 APK。若系统还未允许本应用请求安装，则先打开相应的 Android 授权页面。Android 安装器由用户确认。 |

更新状态包括 `idle`（初始）、`checking`、`current`、`available`、`downloading`、`selecting`、`verifying`、`ready`、`permission_required`、`installing`、`cancelled`、`network_error`、`no_asset`、`reading_error`、`invalid_apk` 和 `installer_error`。`canInstall` 表示已有可安装的验证包，安装权限仍由系统管理。安装包须匹配当前应用 ID 和签名证书，且版本号更高。

进入应用时会在后台检查更新。同一界面实例的自动检查间隔至少为六小时，设置页可以手动检查。正式版读取 GitHub 最新正式发布中的 `Serans-ATE-<版本>.apk`。X 版从最近 20 条公开发布中选择版本最高的 `SERANS-ATE-X-<版本>.apk`。与正式版同时发布时可使用同一条 `v<版本>` 发布，单独发布 X 时使用 `x-v<版本>` 并将其标为 GitHub 预发布。

### 访问权限、小窗与分析

| 签名 | 行为 |
| --- | --- |
| `setConversationAccess(access: string): boolean` | 接受 `web`、`workspace`、`full`、`review`。切换权限时清除待用附件、取消分析和审核、停止屏幕共享。 |
| `resetConversationAccess(): void` | 清除待用附件和审核，将本次对话的访问模式恢复为 `workspace`。 |
| `openWorkspace(): void` | 通过 Android 文件选择器管理授权目录并打开工作区。受当前对话权限控制。 |
| `openWindow(): void` | 请求使用当前选择的后端打开严格隐私小窗。通过 `getState()` 查看窗口和后端状态、失败原因。开窗流程无需屏幕共享。 |
| `showUiTree(): void` | 打开页面结构小窗，用 Root 读取前台页面的无障碍树。读取状态与错误显示在小窗内。 |
| `openCompatibilityWindow(): void` | 用户明确选择兼容小窗后调用。尚未许可兼容模式时，先走两次原生确认。 |
| `selectPrivacyBackend(backend: string): void` | 从 `wireless`、`root`、`shizuku` 中选择。窗口打开时，先确认关闭窗口再切换。 |
| `refreshPrivacyBackends(): void` | 按接口刷新发现和可用状态。 |
| `startWirelessPairing(): void` | 打开本机无线调试配对引导。配对码由系统通知回复或原生输入框收集，不经过 WebView 桥。 |
| `closeWindow(): void` | 关闭小窗，结束依附于小窗的媒体分析和字幕。 |
| `setCompatibilityWindow(enabled: boolean): void` | 调用原生确认流程。允许兼容模式须连续确认两次，关闭兼容模式即时生效。网页随后读取 `getState().compatibilityWindow` 确定选择结果。 |
| `setOverlayStyle(colorIndex: int, opacity: int): void` | 保存小窗配色索引 0–3、不透明度 25% 至 100%，并重绘。 |
| `setRoundCorners(value: boolean): void` | 设置小窗圆角。等价于 `setSetting("roundCorners", value)`。 |
| `setEdgeHighlight(value: boolean): void` | 设置小窗描边。等价于 `setSetting("edgeHighlight", value)`。 |
| `getOverlayStyle(): string` | 返回 `{color, opacity, roundCorners, edgeHighlight}`，失败时为 `{}`。 |
| `toggleProjection(): void` | 由分析页的「授权屏幕共享」或「停止屏幕共享」按钮调用。权限弹窗与共享生命周期由 Android 管理。取消结果仅用于分析页。 |
| `setScreenCaptureBackend(backend: string): void` | 接受 `projection` 和 `root`。选择 Root 时通过原生弹窗确认整屏采集。读取状态快照确认保存结果。 |
| `setImageStructure(enabled: boolean): void` | 设置识图时是否附带页面结构。 |
| `setMicrophoneFallback(enabled: boolean): void` | 保存是否允许在设备播放采集失败后提示麦克风短录。录制只由应用前台的原生确认触发。 |
| `refreshScreenRootAccess(): void` | 在 Root 采集模式下检测设备是否已为本应用授予 Root，并尝试读取 Magisk 31.1 的使用提示开关。 |
| `setScreenRootNotification(enabled: boolean): void` | 在本应用已获 Root 且已读取支持的 Magisk 提示策略时，修改本应用的 Root 使用提示。以状态快照中的回读结果为准。 |
| `runMediaMode(mode: string, question: string): void` | 支持 `vision`（识图）、`audio`（听音搜索）、`captions`（字幕开关）。识图使用所选采集方式，可附带问题。听音和字幕使用 Android 屏幕共享。 |
| `toggleSubtitles(): void` | 请求运行 `captions` 模式。 |
| `analyzeScreen(): void` | 对当前画面执行一次识图。分析状态和错误通过状态快照返回。 |
| `analyzeQuestion(question: string): void` | 对当前画面执行一次识图并附带问题。 |
| `retryAnalysis(): void` | 用户点击重试后，重新发起上一次网页流式分析。仅在流中断且状态快照显示 `analysisRetryable` 时显示入口。识图重试按当前权限重新请求画面。 |
| `shareAnalysis(revision: long, direct: boolean, language: string): void` | 按当前完成结果的版本发起文本分享。`direct` 为真时指定 DSH Go。 |
| `askTextQuestion(question: string): void` | 以空历史上下文执行一次文字问答。 |
| `askWithContext(question: string, context: string): void` | 开启 Magic Context 后可附带最多 2400 个 UTF-16 代码单元的上下文。已授权的待用文档优先。处于 `web` 权限时以问题调用浏览器搜索。 |
| `askStructureQuestion(question: string, context: string): void` | 将小窗中编辑的页面结构作为文字提问。保留普通聊天的待用文档，处于 `web` 权限时不发送。 |

### API、模型目录与搜索

| 签名 | 行为 |
| --- | --- |
| `getAnalysisConfig(): string` | 返回 `{endpoint, model, hasKey, imageInput, audioInput, balanceSupported, searchSupported}`。快照只暴露密钥是否存在。 |
| `saveAnalysisConfig(endpoint: string, apiKey: string, model: string, imageInput: boolean, audioInput: boolean, clearKey: boolean): string` | 成功返回空串，失败返回提示。密钥留空仅在协议、主机及端口相同时复用已存密钥。更换服务时需输入新密钥，或显式选择清除。 |
| `getModelCatalog(): string` | 返回 `{models, draft, loading, error}`。每项至少有 `id`，服务提供时可附 `name`、`contextWindow`、`maxTokens`、`inputModalities`。 |
| `refreshModelCatalog(endpoint: string, key: string, draft: boolean, clearKey: boolean): void` | 获取服务商模型列表。常规模式使用保存的配置。草稿模式读取传入的地址和密钥，接口地址完全一致时才可复用已存密钥。 |
| `selectCatalogModel(selected: string): string` | 通过当前已保存服务的模型目录选择模型 ID，能力信息存在时同步图片、音频开关。成功返回空串，失败返回提示。 |
| `refreshAccountBalance(): void` | 用户主动触发的 DeepSeek 官方余额查询。结果通过 `getState().accountBalance` 返回。 |
| `searchWeb(query: string): void` | 将用户输入的查询交给浏览器，受联网搜索开关控制。最多 2000 个 UTF-16 代码单元。 |
| `searchWithDeepSeek(query: string): void` | 受搜索开关、DeepSeek 搜索工具开关和服务商支持情况控制。查询最多 128 个 Unicode 码点。 |
| `getSearchState(): string` | 返回 `{results, loading, error}`。每条结果有 `title`、`url`、`snippet`。 |
| `cancelApiSearch(): void` | 取消尚在进行的搜索并清空结果。 |
| `openSearchResult(index: int): void` | 将当前结果数组中的链接交给 Android 打开，索引从 0 开始。 |

### 问答历史与 Token

| 签名 | 行为 |
| --- | --- |
| `getHistory(query: string, offset: int, limit: int): string` | 按问题、回答、应用名、服务商、模型搜索本机历史。返回 `{items, hasMore, revision}` 或 `{error}`。 |
| `getHistoryFiltered(query: string, offset: int, limit: int, filter: string): string` | 同上，支持 `all`、`images`、`audio`、`text`。 |
| `getHistoryForApp(query: string, offset: int, limit: int, filter: string, packageName: string): string` | 在来源筛选上叠加应用包名。空包名匹配全部应用。 |
| `getHistoryApps(): string` | 返回 `{apps}` 或 `{error}`。每项包含 `packageName`、`appName`、`count`，按记录数降序排列。 |
| `getHistoryItem(id: string): string` | 读取一条记录的详细内容。无记录或读取失败时返回 JSON `null`。 |
| `shareHistoryItem(id: string, direct: boolean, language: string): void` | 按 ID 读取原生记录并发起文本分享。`direct` 为真时指定 DSH Go。 |
| `copyHistoryAnswer(answer: string): void` | 通过小窗已有的本机剪贴板功能复制回答。 |
| `deleteHistoryItem(id: string): boolean` | 删除单条问答，返回是否删除了记录。已记账的 Token 和调用量保留。 |
| `getTokenUsage(): string` | 返回累计 `requestCount`、`reportedRequests`、`inputReports`、`outputReports`、`totalReports`、`inputTokens`、`outputTokens`、`totalTokens` 或 `{error}`。 |
| `getDetailedTokenUsage(): string` | 返回 `{lifetime, today, week, legacyUnattributedRequests}` 或 `{error}`。时间段按设备本地日期计算。每段包括调用数、输入、输出、总 Token、缓存输入、缓存命中率和 `byModel` 明细。 |

历史记录包含 `id`、`createdAt`、`source`、`question`、`preview`、`provider`、`model`、`usage`，以及可空的 `packageName`、`activityName`、`imageMode`。`appName` 由系统解析，缺少标签时使用包名。详情加 `answer`。来源标识为 `screen`、`window-image`、`window-audio`、`question`。识图模式为 `IMAGE_STRUCTURE`、`IMAGE_ONLY` 或 `STRUCTURE_ONLY`。

Token 数值来自服务商响应，未返回的指标以 `null` 表示。按模型的累计与分日细分依赖迁移前尚存的记录，以及迁移后单独记账的调用。计数 `legacyUnattributedRequests` 表示包含在累计中、但缺少完整时间或模型归属的旧请求。缓存命中率为 0 到 1 的比值。

## 状态快照

| 字段 | 类型与语义 |
| --- | --- |
| `theme`、`textZoom`、`quality`、`versionName` | 页面主题、字号比例、保存的渲染质量设置、当前 APK 版本名。 |
| `versionCode`、`signingFingerprintSha256` | 当前 APK 版本号和签名证书 SHA-256 指纹。 |
| `crashPending`、`pendingCrashId` | 是否有未读崩溃，以及该记录的 ID。已读或没有记录时 ID 为空字符串。 |
| `diagnosticExportStatus` | 诊断导出状态为空字符串或 `choosing`、`writing`、`saved`、`failed`、`cancelled`。 |
| `windowOpen`、`overlayAllowed`、`island` | 小窗向前台服务提交首帧且仍拥有悬浮权限时，`windowOpen` 为 `true`。窗口分离、图层销毁或权限收回后转为 `false`。前台服务的窗口状态可跨设置页重新创建。其余两项分别表示悬浮窗权限及是否选择球或胶囊入口。 |
| `overlayEntrance`、`entranceFallback` | 用户选择的入口及当前回退途径。回退为 `notification` 或 `app`，空字符串表示无需回退。诊断报告的 `overlay` 同时记录入口选择、回退和 `entranceAttachFailures` 附着失败次数。 |
| `windowProtection`、`compatibilityWindow` | `excluded` 表示已经排除小窗图层，`secure` 为系统兼容保护，`off` 为未开启。兼容权限开关初始为 `false`，两次确认成功后才保存。 |
| `privacyBackends`、`rootManagerAvailable` | 后端快照 `{selected, statuses, pending, sessionReady, failure}`。三个状态分别来自后端实现。失败是枚举名称，空字符串表示当前无失败。第二个字段表示可直接打开 Magisk。 |
| `screenCaptureBackend` | 单帧识图的采集方式，默认 `projection`，也可设为 `root`。 |
| `imageStructure` | 识图附带页面结构开关，默认开启。 |
| `audioCapability` | 听音自检状态 `status`（`unchecked`、`checking`、`available`、`degraded`、`unavailable`），原因 `reason`（空值或 `access`、`model`、`projection`、`permission`、`no_signal`、`recorder`），以及 `microphoneFallback` 和 `microphoneRecording` 布尔值。诊断可读取相同字段。 |
| `screenRootAccess` | 屏幕采集的 Root 状态。包含 `status`（`unknown`、`checking`、`authorized`、`denied`、`missing`、`error`），`notificationSupported`、`updating`、`message`，以及成功读取通知策略时的布尔值 `notificationEnabled`。 |
| `kernelSuNextAvailable` | 屏幕采集设置能否打开 KernelSU Next 管理器。 |
| `projectionActive`、`subtitleActive`、`captionPreview` | 屏幕共享状态、字幕会话状态和最多 3000 个 UTF-16 代码单元的近期字幕预览。字幕状态和预览来自屏幕共享服务，在设置页重新创建后仍可读取。 |
| `projectionConsentPending`、`projectionStatus`、`projectionError` | 等待 Android 授权时的布尔标记，屏幕共享状态（空字符串、`pending`、`starting`、`stopping`、`cancelled`、`failed`、`stopped`、`preempted`）及可选错误详情。`preempted` 表示 Android 结束了会话。共享持续到用户或系统结束会话。 |
| `status` | 当前操作提示或失败原因。 |
| `access`、`reviewingAccess`、`workspace` | 本次对话权限模式、自动审核是否进行中、是否已有工作区授权。 |
| `webSearch`、`deepSeekSearch`、`magicContext`、`reduceMotion` | 网页搜索、DeepSeek 搜索工具、上下文、减少动效开关。 |
| `notifications`、`background` | 系统通知是否启用、应用是否排除在电池优化限制外。 |
| `oemBackgroundFamily` | 用于标识厂商设置入口。厂商自启动和后台弹出授权由用户在系统设置内核对。 |
| `analysisRevision`、`analysisPending`、`analysisFailed`、`analysisIsText`、`analysisResult`、`analysisPartial`、`analysisRetryable` | 分析状态。`analysisPartial` 为真时，`analysisResult` 是截至当前的累积文本，版本号保持原值。完成、失败或取消才递增。`analysisRetryable` 表示已中断的网页请求可由用户显式重试。`analysisIsText` 区分网页文字问答和媒体分析。小窗发起的实时内容只在小窗显示。 |
| `analysisImageMode` | 已发送的识图输入模式为 `image_structure`、`image_only` 或 `structure_only`。其他结果或尚未发送时为空。 |
| `analysisInputLabels` | 屏幕分析的本地化文案。`zh-CN` 和 `en` 下各有 `source`、`reasonTitle`、`reason`。 |
| `analysisShareAvailable`、`dshGoAvailable` | 当前分析结果可分享，或设备上已启用 DSH Go。 |
| `historyRevision` | 本机历史或用量版本号。记录写入、删除或计数变更后更新。 |
| `accountBalance` | `{loading, available, balances, checkedAt, error}`。金额条目为 `{currency, amount}`。 |
| `stats` | `{blockCount, protectedMs, scanCount, lastScanAt}`。屏幕分析次数包含失败请求，时间戳为毫秒。 |
| `settings` | `{bootStart, hideIcon, riskAlert, lowDisturb, autoStart, hideStatusInfo, roundCorners, edgeHighlight}`。其中含旧版兼容字段，写入仍以 `setSetting()` 的键名为准。 |

## 诊断报告

JSON 诊断报告的 `schema` 为 2。报告包含 `app`（Android API、应用版本与签名指纹）、`overlay`（保护模式、悬浮权限、隐藏 API 状态、后端与失败代码）、`audioCapability`、最近一次 `crash` 的 `id`、`at` 和 `kind`，以及会话 `events`。没有崩溃时 `crash` 为 `null`。保护模式为 `off`、`excluded` 或 `secure`。

诊断 ZIP 包含 `crashes/*.txt` 与 `settings.json`。设置快照由应用版本、Android API、显示、采集和功能开关等固定字段组成。崩溃全文写入时脱敏，导出时再次调用 `UiTreeDigest.redact`。

## 原生调用网页

| 回调 | 行为 |
| --- | --- |
| `__seransRefreshStats()` | 重新读取桥接状态，按当前页面刷新用量、模型或搜索结果。WebView 回到可见状态时也会主动读取。 |
| `__seransSendStructure(question)` | 将小窗编辑后的页面文字作为当前对话的文本提问提交。成功提交返回 true，对话忙或仅允许网页搜索时返回 false。 |
| `__seransShowPage(target)` | 接受 `privacy`、`analysis`、`appearance`、`settings`、`account`、`history`、`ask`。也可传对应的从 0 开始的序号，0 指小窗页。 |
| `__seransGoBack()` | 优先关闭弹层和已打开的抽屉。分析、外观及账号页返回设置，其它非首页页面返回对话首页。对话首页返回 `false`，交由 Android 处理。 |
| `__seransBack()` | `__seransGoBack()` 的兼容别名。 |
| `__seransSetStatus(message)` | 更新当前页面提示或清空提示。 |
| `__seransSetTheme(theme)` | 更新网页主题。`night` 表示夜间，其余值为白天。 |

## 持久化与截图保护

- `appearance` 保存主题、`color`、`opacity`、`overlayCardSize`、`overlayPositionX`、`overlayPositionY`、`compatibilityWindow`、`note`、`web_*`、`webTextZoom`、`renderQuality`、`conversationAccess` 和旧版统计。`overlayCardSize` 使用 `SMALL`、`MEDIUM`、`LARGE`。首次读取时按旧 `widthDp` 推断档位。窗口位置按可移动范围的比例保存，工作区授权由 Android 保留。
- 分析配置单独保存在 `analysis_profile`，密钥使用 AES-GCM 与 Android Keystore。问答与用量写入 `analysis-history.db`。
- 默认使用内置无线调试为当前应用启动严格会话，再用 `SurfaceControl.Transaction#setSkipScreenshot` 排除小窗图层。任何严格后端失败都停止开窗。用户可分别选择其它后端，或明确打开已通过两次确认的 `FLAG_SECURE` 兼容模式。兼容保护可能阻止截屏或在录屏里留下黑块，窗口开启期间识图会提示先关闭兼容小窗。
- 抓帧后先在本机检查画面。近黑像素超过采样像素的三分之二时，识图返回画面不可用的提示，不提交模型请求。画面本身过暗和系统遮挡都可能触发该提示。

## 契约对账

在应用目录运行以下命令，使用现有 Python 3 标准库即可。

```powershell
python .\tests\check_bridge_contract.py
```

脚本对照文档签名、Java `@JavascriptInterface` 方法和网页导出的 `__serans*` 回调，还检查直接写在网页中的桥接调用和原生端引用的网页回调。缺失、冗余、重复或签名漂移会返回非零退出码。新增桥接时同步修改本页和实现。
