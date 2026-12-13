/*
 * Settings query normalization and ranking ported from DSH Go
 * app/lib/ui/settings/search/settings_search.dart (AGPL-3.0, see bundled notice).
 * Token formatting adapted from examples/plugins/dsh-go-example-usage/lib/tally.js.
 * Upstream: https://github.com/ccch1mneyyy/dsh-Go/tree/17a677a78713d7f3e1a3f82024466d369383e2e0
 *
 * MIT License
 * Copyright (c) 2026 DSH-TUI (ccch1mneyyy)
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
(() => {
  "use strict";

  const groups = [
    { label: ["账号与模型", "Account and models"], tone: "blue", entries: [
      { id: "apiConfig", icon: "key", label: ["API 密钥", "API key"], keywords: ["服务地址", "provider", "endpoint"], state: "key" },
      { id: "balance", icon: "usage-bars", label: ["余额", "Balance"], keywords: ["DeepSeek", "账号"], page: "account" },
      { id: "modelPicker", icon: "scan", label: ["模型", "Model"], keywords: ["模型列表", "provider models"], state: "model" },
      { id: "access", icon: "shield", label: ["权限", "Conversation permissions"], keywords: ["自动审查", "工作区内查看", "access"], state: "access" },
      { id: "personalization", icon: "compose", label: ["个性化", "Personalization"], keywords: ["字号", "文字大小", "font size"] },
      { id: "magicContext", icon: "threads", label: ["Magic Context", "Magic Context"], keywords: ["上下文", "历史对话", "context", "previous chats"], state: "magicContext" },
    ] },
    { label: ["能力", "Tools"], tone: "gold", entries: [
      { id: "analysis", icon: "scan", label: ["识图、听音与字幕", "Screen, audio and captions"], keywords: ["分析", "语音", "投屏", "识图模式", "听音搜索模式", "字幕模式", "capture"], page: "analysis" },
      { id: "webSearch", icon: "search", label: ["联网搜索", "Web search"], keywords: ["联网", "网络", "浏览器", "browser", "search engine"], state: "webSearch" },
      { id: "workspace", icon: "threads", label: ["工作区", "Workspace"], keywords: ["文件", "目录", "授权", "file", "folder"], state: "workspace" },
      { id: "plugins", icon: "quick", label: ["插件", "Plugins"], keywords: ["工具", "内置", "token", "扩展", "extension"] },
    ] },
    { label: ["隐私小窗", "Privacy window"], tone: "gold", entries: [
      { id: "privacy", icon: "window", label: ["隐私小窗", "Privacy window"], keywords: ["开启", "隐私", "overlay"], page: "window" },
      { id: "privacyBackends", icon: "shield", label: ["严格小窗后端", "Strict window backend"], keywords: ["无线调试", "配对", "Root", "Shizuku", "wireless debugging"], state: "privacyBackendName" },
      { id: "compatibilityWindowSettings", icon: "shield", label: ["小窗兼容模式", "Window compatibility mode"], keywords: ["截屏", "双确认", "截图保护", "capture", "compatibility"], state: "compatibilityWindow" },
      { id: "entranceSettings", icon: "window", label: ["悬浮入口", "Floating window shortcut"], keywords: ["悬浮球", "胶囊", "通知", "capsule", "shortcut"], state: "overlayEntrance" },
    ] },
    { label: ["权限", "Permissions"], tone: "green", entries: [
      { id: "overlayPermissions", icon: "window", label: ["悬浮窗", "Floating window"], keywords: ["悬浮窗权限", "浮窗", "draw over apps", "overlay"], state: "overlayAllowed" },
      { id: "notifications", icon: "mark", label: ["通知", "Notifications"], keywords: ["提醒", "通知权限", "alerts"], state: "notifications" },
      { id: "performance", icon: "mark", label: ["性能", "Performance"], keywords: ["动画", "减少动态效果", "低功耗", "motion", "animation"] },
      { id: "background", icon: "window", label: ["后台运行", "Background activity"], keywords: ["电池", "省电", "battery"], state: "background" },
      { id: "systemPermissions", icon: "shield", label: ["系统权限", "System permissions"], keywords: ["麦克风", "屏幕共享", "安卓", "Android", "microphone"] },
      { id: "backendAccess", icon: "shield", label: ["Shizuku / Magisk 状态", "Shizuku / Magisk status"], keywords: ["Root", "后端"], state: "backendAccess" },
    ] },
    { label: ["通用", "General"], tone: "gold", entries: [
      { id: "theme", icon: "palette", label: ["主题", "Theme"], keywords: ["浅色", "深色", "light", "dark"] },
      { id: "language", icon: "threads", label: ["语言", "Language"], keywords: ["中文", "英文", "English"] },
      { id: "appearance", icon: "palette", label: ["外观", "Appearance"], keywords: ["小窗外观", "配色", "透明度", "边框", "color", "opacity"] },
      { id: "usage", icon: "usage-bars", label: ["Token 用量", "Token usage"], keywords: ["统计", "用量", "cache", "usage", "cost"] },
      { id: "appUpdate", icon: "arrow", label: ["应用更新", "App updates"], keywords: ["版本", "安装", "下载", "APK", "version", "install", "download"], state: "appUpdate" },
      { id: "logs", icon: "threads", label: ["日志", "Logs"], keywords: ["诊断", "错误", "diagnostics", "errors"] },
    ] },
    { label: ["关于", "About"], tone: "violet", entries: [
      { id: "about", icon: "ate-brand", label: ["关于 SERANS-ATE", "About SERANS-ATE"], keywords: ["版本", "开源", "责任", "license", "version"], state: "version" },
      { id: "version", icon: "ate-brand", label: ["版本", "Version"], keywords: ["签名", "证书", "signature", "certificate"], state: "version" },
      { id: "license", icon: "threads", label: ["开源代码说明", "Open-source notice"], keywords: ["许可", "源码", "license", "source"] },
      { id: "responsibleUse", icon: "shield", label: ["使用边界", "Responsible use"], keywords: ["责任", "policy"] },
    ] },
  ];

  const detailTitle = {
    personalization: ["个性化", "Personalization"], magicContext: ["Magic Context", "Magic Context"],
    notifications: ["通知", "Notifications"], background: ["后台运行", "Background activity"],
    systemPermissions: ["系统权限", "System permissions"], version: ["版本", "Version"],
    performance: ["性能", "Performance"], webSearch: ["联网搜索", "Web search"],
    plugins: ["插件", "Plugins"], about: ["关于 SERANS-ATE", "About SERANS-ATE"],
  };

  const entranceModes = {
    ball: { label: ["悬浮球", "Floating ball"], note: ["拖动可贴边，长按打开动作菜单。", "Drag to snap to an edge. Touch and hold for actions."] },
    capsule: { label: ["悬浮胶囊", "Floating capsule"], note: ["点按胶囊打开隐私小窗。", "Tap the capsule to open the privacy window."] },
    notification: { label: ["仅通知", "Notification only"], note: ["从系统通知打开小窗。需要允许 SERANS-ATE 的通知。", "Open the window from an Android notification. Allow notifications for SERANS-ATE first."] },
    off: { label: ["关闭", "Off"], note: ["仍可通过桌面快捷方式、控制中心磁贴或应用内按钮打开小窗。", "Open the window from a home screen shortcut, Quick Settings tile, or the app."] },
  };

  const detailRows = {
    personalization: [
      { id: "theme", icon: "palette", label: ["界面主题", "Theme"] },
      { id: "language", icon: "threads", label: ["界面语言", "Language"] },
      { id: "reduceMotion", icon: "mark", label: ["减少界面动效", "Reduce interface motion"], note: ["减弱页面与控件的过渡动画", "Reduce page and control animations"], toggle: true, state: "reduceMotion" },
    ],
    magicContext: [
      { id: "magicContext", icon: "threads", label: ["使用对话上下文", "Use conversation context"], note: ["发送问题时使用本次对话的近期内容", "Include recent turns from this conversation in model requests"], toggle: true, state: "magicContext" },
    ],
    webSearch: [
      { id: "webSearch", icon: "search", label: ["启用联网搜索", "Enable web search"], note: ["在浏览器中打开搜索结果", "Open search results in the browser"], toggle: true, state: "webSearch" },
      { id: "openSearch", icon: "search", label: ["搜索网页", "Search the web"] },
    ],
    plugins: [
      { id: "deepSeekSearch", icon: "search", label: ["DeepSeek 搜索工具", "DeepSeek search tool"], note: ["在联网搜索中提供 API 结果入口", "Offer API results in Web search"], toggle: true, state: "deepSeekSearch" },
      { id: "usage", icon: "mark", label: ["Token 用量", "Token usage"], note: ["按时段和模型查看本机记录", "Review local usage by model and period"] },
      { id: "analysis", icon: "scan", label: ["屏幕、音频与字幕", "Screen, audio and captions"], note: ["管理内置的分析工具", "Manage the built-in analysis tools"], page: "analysis" },
    ],
    performance: [
      { id: "reduceMotion", icon: "mark", label: ["减少界面动效", "Reduce interface motion"], note: ["减弱页面与控件的过渡动画", "Reduce page and control animations"], toggle: true, state: "reduceMotion" },
    ],
    about: [
      { id: "license", icon: "threads", label: ["开源代码说明", "Open-source notice"] },
      { id: "responsibleUse", icon: "shield", label: ["使用边界", "Responsible use"] },
    ],
    notifications: [
      { id: "notificationSettings", icon: "mark", label: ["Android 通知设置", "Android notification settings"], note: ["设置 SERANS-ATE 的通知权限与显示方式", "Manage Android notifications for SERANS-ATE"] },
    ],
    background: [
      { id: "backgroundSettings", icon: "window", label: ["电池优化", "Battery optimization"], note: ["检查 Android 对后台运行的限制", "Review Android background activity restrictions"], state: "batteryStatus" },
    ],
    systemPermissions: [
      { id: "overlayPermissions", icon: "window", label: ["悬浮窗权限", "Draw over other apps"], note: ["允许隐私小窗叠加显示", "Allow the privacy window to appear over other apps"], state: "overlayAllowed" },
      { id: "notificationSettings", icon: "mark", label: ["系统通知", "System notifications"], note: ["允许在后台显示运行状态和快捷入口", "Allow notifications for running state and shortcuts"], state: "notifications" },
      { id: "backgroundSettings", icon: "window", label: ["电池优化", "Battery optimization"], note: ["核对系统是否限制应用后台运行", "Review Android battery restrictions"], state: "batteryStatus" },
      { id: "oemStartup", icon: "window", label: ["自启动", "Auto-start"], note: ["在厂商的系统设置中核对", "Review in your device manufacturer's settings"], state: "oemSettingsStatus" },
      { id: "oemBackground", icon: "window", label: ["后台弹出", "Background pop-ups"], note: ["在厂商的应用权限设置中核对", "Review in your device manufacturer's app settings"], state: "oemSettingsStatus" },
      { id: "analysis", icon: "scan", label: ["屏幕共享", "Screen sharing"], note: ["需要识图、听音或字幕时，在分析设置中授权", "Grant access for screen, audio or captions in Analysis settings"], page: "analysis", state: "screenSharingStatus" },
      { id: "appPermissions", icon: "shield", label: ["Android 应用权限", "Android app permissions"], note: ["查看系统分配给应用的权限", "Review permissions granted by Android"] },
      { id: "workspace", icon: "threads", label: ["工作区文件访问", "Workspace file access"], note: ["选择可供应用访问的目录", "Choose an accessible folder"] },
    ],
  };

  function normalizeQuery(text) {
    let result = "";
    for (const character of text) {
      let code = character.codePointAt(0);
      if (code === 0x3000) continue;
      if (code >= 0xff01 && code <= 0xff5e) code -= 0xfee0;
      const folded = String.fromCodePoint(code);
      if (folded.trim()) result += folded.toLowerCase();
    }
    return result;
  }

  function searchScore(query, entry) {
    let score = 0;
    for (const title of entry.titles) {
      if (title === query) score = Math.max(score, 100);
      else if (title.startsWith(query)) score = Math.max(score, 80);
      else if (title.includes(query)) score = Math.max(score, 60);
    }
    for (const word of entry.keywords) {
      if (word === query) score = Math.max(score, 50);
      else if (word.includes(query)) score = Math.max(score, 40);
    }
    if (entry.path.some(path => path.includes(query))) score = Math.max(score, 20);
    return score;
  }

  const searchIndex = groups.flatMap(group => group.entries.map(entry => ({
    entry, path: group.label.map(normalizeQuery),
    titles: entry.label.map(normalizeQuery), keywords: entry.keywords.map(normalizeQuery),
  })));

  function node(tag, className, content) {
    const result = document.createElement(tag);
    if (className) result.className = className;
    if (content != null) result.textContent = content;
    return result;
  }

  function icon(name, className) {
    const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    const use = document.createElementNS(svg.namespaceURI, "use");
    svg.setAttribute("aria-hidden", "true");
    if (className) svg.setAttribute("class", className);
    use.setAttribute("href", `#i-${name}`);
    svg.append(use);
    return svg;
  }

  function english(lang) {
    return typeof lang === "string" && lang.toLowerCase().startsWith("en");
  }

  function mount(root, { go, action, displayPanel, aboutPanel, entranceHost, entranceNotice }) {
    let state = {};
    let detail = "";
    const rows = [];
    const t = words => words[english(state.lang) ? 1 : 0];
    const searchLabel = ["搜索设置", "Search settings"];
    const searchWrap = node("label", "hub-search");
    const search = node("input");
    search.id = "settingsSearch";
    search.type = "search";
    search.autocomplete = "off";
    searchWrap.append(icon("search"), search);
    const contents = node("div", "hub-groups");
    const resultCount = node("p", "hub-search-status");
    resultCount.setAttribute("role", "status");

    const sheet = node("dialog", "hub-sheet");
    const sheetHead = node("header", "hub-sheet-head");
    const sheetTitle = node("h2");
    sheetTitle.id = `${root.id || "settingsHub"}Title`;
    sheet.setAttribute("aria-labelledby", sheetTitle.id);
    const dismiss = node("button", "hub-dismiss");
    dismiss.type = "button";
    dismiss.autofocus = true;
    dismiss.append(icon("close"));
    const body = node("div", "hub-sheet-body");
    const fixedPanels = node("div", "hub-fixed-panels");
    fixedPanels.hidden = true;
    if (displayPanel) fixedPanels.append(displayPanel);
    if (aboutPanel) fixedPanels.append(aboutPanel);
    sheetHead.append(sheetTitle, dismiss);
    sheet.append(sheetHead, body);
    root.classList.add("settings-hub");
    root.append(searchWrap, resultCount, contents, fixedPanels, sheet);

    function stateText(key) {
      const stored = state[key];
      const value = key === "model" && typeof stored === "object" ? stored?.model : stored;
      if (typeof value === "boolean") return value ? t(["已开启", "On"]) : t(["已关闭", "Off"]);
      if (typeof value !== "string") return "";
      if (key === "overlayEntrance") return entranceModes[value]?.label ? t(entranceModes[value].label) : "";
      return value;
    }

    function closeDetail() {
      if (!sheet.open) return false;
      sheet.close();
      return true;
    }

    function row(entry, tone, handler, inDetail = false) {
      const control = node("button", "hub-row");
      control.type = "button";
      control.dataset.settingEntry = entry.id;
      control.id = inDetail ? "setting-detail-" + entry.id : "setting-" + entry.id;
      const pictogram = node("span", `hub-icon hub-tone-${tone}`);
      pictogram.append(icon(entry.icon));
      const copy = node("span", "hub-row-copy");
      copy.append(node("span", "hub-row-title", t(entry.label)));
      if (entry.note) copy.append(node("small", "hub-row-note", t(entry.note)));
      const value = node("span", "hub-row-value");
      value.classList.toggle("hub-switch", Boolean(entry.toggle));
      if (entry.toggle) {
        value.setAttribute("aria-hidden", "true");
        control.setAttribute("role", "switch");
      }
      control.append(pictogram, copy, value);
      if (!entry.toggle) control.append(icon("chevron", "hub-chevron"));
      control.addEventListener("click", () => handler(control));
      rows.push({ entry, control, value });
      return control;
    }

    function refreshValues() {
      for (let i = rows.length - 1; i >= 0; i -= 1) {
        const { entry, control, value } = rows[i];
        if (!root.contains(control)) {
          rows.splice(i, 1);
          continue;
        }
        if (entry.toggle) control.setAttribute("aria-checked", String(Boolean(state[entry.state])));
        else {
          value.textContent = stateText(entry.state);
          value.hidden = value.textContent === "";
        }
      }
    }

    function refreshEntrance() {
      if (entranceHost) {
        for (const input of entranceHost.querySelectorAll('input[name="overlayEntrance"]')) {
          input.checked = input.value === state.overlayEntrance;
          input.disabled = Boolean(state.legacyOverlayEntrance &&
            input.value !== "off" && input.value !== "capsule");
        }
        const notice = entranceNotice;
        const fallbackText = {
          notification: ["悬浮入口暂不可用。可从系统通知打开小窗。", "The floating shortcut is unavailable. Use the Android notification to open the window."],
          app: ["所选入口暂不可用。可从应用内打开小窗。", "The selected shortcut is unavailable. Open the window from within the app."],
        }[state.entranceFallback];
        notice.hidden = !fallbackText;
        const message = fallbackText ? t(fallbackText) : "";
        if (notice.textContent !== message) notice.textContent = message;
      }
    }

    function group(entries, tone, heading) {
      const section = node("section", "hub-group");
      if (heading) section.append(node("h2", "hub-group-label", heading));
      const list = node("div", "hub-row-group");
      for (const entry of entries) list.append(row(entry, tone, () => open(entry)));
      section.append(list);
      return section;
    }

    function perform(entry) {
      if (entry.toggle) {
        action(entry.id, !state[entry.state]);
        return;
      }
      closeDetail();
      if (entry.page) go(entry.page);
      else action(entry.id);
    }

    function renderEntrance() {
      if (!entranceHost) return;
      const fieldset = node("fieldset", "privacy-backend-options");
      fieldset.setAttribute("aria-labelledby", "windowEntranceTitle");
      for (const [mode, { label, note }] of Object.entries(entranceModes)) {
        const option = node("label", "privacy-backend-option");
        const input = node("input");
        input.type = "radio";
        input.name = "overlayEntrance";
        input.value = mode;
        input.id = `windowEntrance-${mode}`;
        const copy = node("span", "privacy-backend-copy");
        const heading = node("strong", "", t(label));
        const description = node("small", "hub-row-note", t(note));
        heading.id = `${input.id}-label`;
        description.id = `${input.id}-description`;
        input.setAttribute("aria-labelledby", heading.id);
        input.setAttribute("aria-describedby", description.id);
        input.addEventListener("change", () => {
          if (input.checked) action("overlayEntrance", mode);
          refreshEntrance();
        });
        copy.append(heading, description);
        option.append(input, copy);
        fieldset.append(option);
      }
      entranceHost.replaceChildren(fieldset);
    }

    function renderDetail() {
      sheetTitle.textContent = t(detailTitle[detail]);
      dismiss.setAttribute("aria-label", t(["关闭", "Close"]));
      const panel = detail === "personalization" ? displayPanel : ["version", "about"].includes(detail) ? aboutPanel : null;
      const list = node("div", "hub-row-group");
      for (const entry of detailRows[detail] || []) list.append(row(entry, "gold", () => perform(entry), true));
      if (panel) body.replaceChildren(panel, list);
      else body.replaceChildren(list);
      refreshValues();
    }

    function open(entry) {
      if (!detailTitle[entry.id] || (entry.id === "personalization" && !displayPanel) || (entry.id === "version" && !aboutPanel)) {
        perform(entry);
        return;
      }
      detail = entry.id;
      renderDetail();
      sheet.showModal();
    }

    function renderContents() {
      const query = normalizeQuery(search.value);
      contents.replaceChildren();
      search.placeholder = t(searchLabel);
      search.setAttribute("aria-label", t(searchLabel));
      resultCount.hidden = !query;
      resultCount.textContent = "";
      if (query) {
        const hits = searchIndex.map(item => ({ item, score: searchScore(query, item) }))
          .filter(hit => hit.score > 0).sort((a, b) => b.score - a.score).slice(0, 20);
        if (hits.length) {
          resultCount.textContent = t([`${hits.length} 项设置`, `${hits.length} ${hits.length === 1 ? "setting" : "settings"}`]);
          contents.append(group(hits.map(hit => hit.item.entry), "blue"));
        } else {
          resultCount.textContent = t(["没有找到匹配的设置", "No matching settings"]);
        }
      } else {
        for (const section of groups) contents.append(group(section.entries, section.tone, t(section.label)));
      }
      refreshValues();
    }

    search.addEventListener("input", renderContents);
    search.addEventListener("keydown", event => {
      if (event.key === "Enter") {
        const result = contents.querySelector("button");
        if (result && normalizeQuery(search.value)) {
          event.preventDefault();
          result.focus();
          result.click();
        }
      }
    });
    dismiss.addEventListener("click", closeDetail);
    sheet.addEventListener("click", event => {
      if (event.target === sheet) closeDetail();
    });
    sheet.addEventListener("close", () => {
      if (sheet.open) return;
      if (displayPanel && body.contains(displayPanel)) fixedPanels.append(displayPanel);
      if (aboutPanel && body.contains(aboutPanel)) fixedPanels.append(aboutPanel);
      body.replaceChildren();
      detail = "";
    });
    renderContents();
    renderEntrance();

    return {
      closeDetail,
      update(next) {
        const changedLanguage = english(next.lang ?? state.lang) !== english(state.lang);
        state = { ...state, ...next };
        if (changedLanguage) {
          renderContents();
          renderEntrance();
          if (sheet.open) renderDetail();
        } else refreshValues();
        refreshEntrance();
      },
    };
  }

  // Compact display from the upstream usage plugin. This usage ledger's input
  // includes cache hits, so reported server totals are used directly.
  function compact(value) {
    if (!Number.isFinite(value) || value < 0) return "—";
    if (value < 1000) return String(Math.round(value));
    if (value < 1e5) return `${(value / 1e3).toFixed(1).replace(/\.0$/, "")}k`;
    if (value < 1e6) return `${Math.round(value / 1e3)}k`;
    return `${(value / 1e6).toFixed(2).replace(/\.?0+$/, "")}M`;
  }

  const renderedUsage = new WeakMap();
  function renderUsage(root, report, lang) {
    if (!root) return;
    const en = english(lang);
    const t = (zh, translated) => en ? translated : zh;
    const signature = JSON.stringify([en, report]);
    if (signature === renderedUsage.get(root)) return;
    renderedUsage.set(root, signature);
    const openPeriods = new Set([...root.querySelectorAll("details[open]")].map(element => element.dataset.period));
    root.classList.add("hub-usage");
    root.replaceChildren();
    if (report?.error) {
      const error = node("p", "hub-usage-meta", t("暂时无法读取本机用量。", "Local usage is temporarily unavailable."));
      error.setAttribute("role", "status");
      root.append(error);
      return;
    }

    const formatted = new Intl.NumberFormat(en ? "en" : "zh-CN");
    const percent = new Intl.NumberFormat(en ? "en" : "zh-CN", { style: "percent", maximumFractionDigits: 1 });
    const count = n => Number.isFinite(n) && n >= 0 ? formatted.format(n) : "—";
    function appendMetrics(host, metrics) {
      for (const [key, value] of metrics) {
        const pair = node("div", "hub-usage-metric");
        pair.append(node("dt", "", key), node("dd", "", value));
        host.append(pair);
      }
    }
    const periods = [
      ["lifetime", t("累计", "Lifetime")],
      ["today", t("今日", "Today")],
      ["week", t("近 7 天", "Last 7 days")],
    ];
    for (const [period, label] of periods) {
      const summary = report?.[period];
      if (!summary) continue;
      const card = node("section", `hub-usage-card hub-usage-${period}`);
      const top = node("div", "hub-usage-top");
      const amount = node("strong", "hub-usage-total", compact(summary.totalTokens));
      if (Number.isFinite(summary.totalTokens)) amount.title = count(summary.totalTokens);
      amount.append(node("small", "", "tokens"));
      top.append(node("h3", "", label), amount);
      const list = node("dl", "hub-usage-metrics");
      const rate = summary.cacheHitRate;
      appendMetrics(list, [
        [t("缓存命中率", "Cache hit rate"), Number.isFinite(rate) && rate >= 0 && rate <= 1 ? percent.format(rate) : "—"],
        [t("调用次数", "Requests"), count(summary.requestCount)],
        [t("输入合计", "Input tokens"), count(summary.inputTokens)],
        [t("输出", "Output tokens"), count(summary.outputTokens)],
      ]);
      card.append(top, list);
      if (Array.isArray(summary.byModel) && summary.byModel.length) {
        const models = node("details", "hub-usage-models");
        models.dataset.period = period;
        models.open = openPeriods.has(period);
        models.append(node("summary", "", t("按模型查看", "By model")));
        const breakdown = node("ul", "hub-usage-breakdown");
        for (const model of summary.byModel) {
          const item = node("li");
          const name = node("span", "hub-usage-model-name", model.model || t("未知模型", "Unknown model"));
          if (model.provider) name.append(node("small", "hub-usage-provider", model.provider));
          const tokens = node("span", "hub-usage-model-value", count(model.totalTokens));
          const metrics = node("dl", "hub-usage-metrics");
          const modelRate = model.cacheHitRate;
          appendMetrics(metrics, [
            [t("调用", "Requests"), count(model.requestCount)],
            [t("输入", "Input"), count(model.inputTokens)],
            [t("输出", "Output"), count(model.outputTokens)],
            [t("缓存命中", "Cache hits"), Number.isFinite(modelRate) && modelRate >= 0 && modelRate <= 1 ? percent.format(modelRate) : "—"],
          ]);
          item.append(name, tokens, metrics);
          breakdown.append(item);
        }
        models.append(breakdown);
        card.append(models);
      }
      root.append(card);
    }
    root.append(node("p", "hub-usage-meta", root.children.length
      ? t("用量来自此设备的服务响应。— 表示服务商未返回该项。", "Usage is reported for this device. A dash means the provider omitted a metric.")
      : t("成功请求后会显示服务商返回的用量。", "Reported usage appears after a successful request.")));
    if (report?.legacyUnattributedRequests > 0) {
      const requests = count(report.legacyUnattributedRequests);
      root.append(node("p", "hub-usage-meta", t(
        `累计用量包含 ${requests} 次旧请求。这些请求的时间和模型未保留。`,
        `Lifetime usage includes ${requests} earlier requests with no retained dates or model names.`,
      )));
    }
  }

  window.SeransSettingsHub = { mount, renderUsage };
})();
