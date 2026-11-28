# GeminiCard（对话长图与金句卡片工具）Android 开发规格书

> 本文档可直接作为项目开发规格书输入 Google AI Studio 生成完整 Android 工程。

## 1. 项目定位与核心原则

**GeminiCard** 是一款轻量级、纯本地离线的 Android 对话长图与金句卡片生成工具，专门解决在微信、QQ、酷安等社交平台分享 Gemini 对话时的排版、长截屏错位与隐私裁剪痛点。

* **零 Root、零敏感权限**：不注入任何第三方进程，不依赖 Root 或无障碍服务，不影响系统完整性校验。
* **极简操作路径**：通过系统分享面板（`ACTION_SEND`）或剪贴板直达，3 步内完成「导入 → 裁剪/换主题 → 保存并分享」。
* **无损三层裁剪**：支持按「对话轮次 → 内容块 → 单句/局部划词」精细筛选导出内容，随时可撤销，原始数据不被破坏。
* **全离线高精度排版**：将 `markdown-it`、`highlight.js` 与 `KaTeX` 静态打包进 `assets/`，导出高清长图或自动防截断分页图。

## 2. 技术栈与工程约束

| 配置项 | 规范要求 |
| :--- | :--- |
| **开发语言** | Kotlin 2.2+，Coroutines + `StateFlow` |
| **UI 框架** | Jetpack Compose + Material Design 3 Expressive（动态取色 + 7 色自定义主色盘） |
| **构建系统** | Gradle Kotlin DSL (`build.gradle.kts`)，AGP 9.1.1，`compileSdk = 36`，`targetSdk = 36`，`minSdk = 26`，Java 17 |
| **序列化与存储** | `kotlinx.serialization`（JSON 模型序列化）+ DataStore Preferences（主题/水印/分辨率偏好） |
| **体积优化** | 开启 `isMinifyEnabled = true` 与 `isShrinkResources = true`；清理未使用的 Firebase / Room / Retrofit 等模板冗余依赖（保留 AI Studio `metadata.json`） |
| **图标规范** | 纯白背景（`#FFFFFF`）+ 柔和蓝紫渐变前景的自适应图标 + `<monochrome>` 主题图标（46dp 安全区） |

## 3. UI 设计规范（严格去除 AI 感，对齐原生 M3 Expressive）

实现界面与卡片样式时，必须遵守以下**反模板化 / 去 AI 感红线**，整体观感对齐 Google 第一方系统应用：

* **禁止使用的视觉元素**：
  * 禁止霓虹发光阴影、玻璃拟态毛玻璃堆叠、高饱和渐变大背景、无意义的 Emoji 装饰图标。
  * 禁止首页堆砌装饰性统计卡片、虚假进度条、营销口号或过度圆角的大号彩色徽章。
  * 禁止在导出卡片的代码块顶部使用「Mac 红黄绿三色圆点」等烂大街装饰；改用极简 1px 细边框与右上角单行小写语言标识（如 `kotlin`）。
* **原生 M3 Expressive 视觉层级**：
  * 完全依托 `surface`、`surfaceContainerLowest`、`surfaceContainerLow`、`surfaceContainer` 阶梯色调与 1dp `outlineVariant` 细分割线区分层级，不使用厚重投影。
  * **底部导航栏**：采用可展开的**浮动胶囊导航栏（Expanding Floating Pill Navigation Bar）**——未选中项仅显示简洁图标，选中项通过弹簧动画展开「图标 + 标签」胶囊（3 个核心入口：`工作台`、`样式`、`关于`）。
  * **字体与数字排印**：英文与数字采用 **Google Sans Flex** 圆角可变字体（`ROND = 100`）并开启等宽数字（`tnum`）；代码块固定使用 **JetBrains Mono**；中文使用系统原生无衬线体，克制使用粗体。
  * **色彩体系**：默认启用系统 Material You 动态取色（`dynamicLightColorScheme` / `dynamicDarkColorScheme`），同时提供 7 组克制的低饱和自定义主色盘供手动覆盖。
  * **导出卡片默认观感**：默认采用干净的浅灰/纯白纸面或深灰暗夜画布（无花哨渐变），留白克制，仅保留低调的日期与来源文字注脚。
* **关于子页（About）**：
  * 简洁单列设置项风格，展示应用版本号、开源协议（GPL-3.0）、项目 GitHub 仓库入口及开发者酷安主页（`https://www.coolapk.com/u/34054336`）。

## 4. 推荐目录结构（MVVM）

```text
.github/workflows/
└── android-ci.yml                  # 自动构建、双轨版本签名与 GitHub Releases 自动发布
app/src/main/
├── assets/
│   ├── card_template.html          # 离线排版模板（多轮对话卡片 + 单句金句卡片）
│   ├── card_theme.css              # Material You CSS 变量与四套克制主题样式
│   └── vendor/
│       ├── markdown-it.min.js      # Markdown 解析器
│       ├── highlight.min.js        # 常用语言精简语法高亮包
│       ├── katex.min.js            # KaTeX 数学公式渲染
│       ├── auto-render.min.js      # KaTeX 行内/块级公式自动扫描
│       ├── katex.min.css           # KaTeX 样式
│       └── fonts/                  # KaTeX 核心 woff2 字体
└── java/com/lntano/geminicard/
    ├── GeminiCardApp.kt            # Application：最早调用 enableSlowWholeDocumentDraw()
    ├── MainActivity.kt             # 接收 ACTION_SEND Intent 与 Compose 入口
    ├── model/
    │   ├── ChatModels.kt           # ChatDocument / ChatTurn / ContentBlock
    │   └── ExportConfig.kt         # 主题、水印、分辨率、分页阈值配置
    ├── parser/
    │   ├── ShareLinkExtractor.kt   # 隐藏 WebView 解析 g.co/gemini/share 链接
    │   ├── MarkdownBlockParser.kt  # 将 Markdown 拆分为结构化 ContentBlock
    │   └── SentenceSplitter.kt     # 保护公式与小数的安全拆句器
    ├── renderer/
    │   ├── CardHtmlBridge.kt       # Kotlin <-> WebView JS 桥接与主题变量注入
    │   └── ThemeTokenMapper.kt     # Android M3 ColorScheme 转 CSS Hex 变量
    ├── export/
    │   ├── TiledBitmapExporter.kt  # 固定宽度分片绘制与单图合成
    │   ├── SmartPaginator.kt       # 按块边界防截断分页算法
    │   └── MediaShareHelper.kt     # MediaStore 保存与 FileProvider 分享
    ├── viewmodel/
    │   └── WorkbenchViewModel.kt   # 单页工作台状态管理与撤销栈
    └── ui/
        ├── AppNavShell.kt          # 浮动胶囊导航栏壳层（工作台 / 样式 / 关于）
        ├── WorkbenchScreen.kt      # WebView 实时预览 + 顶部极简操作栏
        ├── ClipEditorSheet.kt      # 三层裁剪与拆句单选弹窗
        ├── StyleScreen.kt          # 主题、7 色主色盘、水印与分页设置
        └── AboutScreen.kt          # 版本信息、GitHub 与酷安链接
```

## 5. 核心数据模型（无损裁剪树）

所有解析入口统一输出 `ChatDocument`，裁剪与编辑操作只修改状态字段，绝不破坏 `rawMarkdown`：

```kotlin
package com.lntano.geminicard.model

import kotlinx.serialization.Serializable

@Serializable
enum class Role { USER, MODEL }

@Serializable
enum class BlockType { PARAGRAPH, CODE, MATH, TABLE, LIST, QUOTE }

@Serializable
enum class CardLayout { CHAT, QUOTE }

@Serializable
enum class ThemePreset { M3_LIGHT, M3_DARK, PAPER, MONO_DARK }

@Serializable
data class ChatDocument(
    val id: String,
    val title: String = "Gemini 对话摘录",
    val sourceUrl: String? = null,
    val createdAtText: String,
    val turns: List<ChatTurn>
)

@Serializable
data class ChatTurn(
    val id: String,
    val role: Role,
    val included: Boolean = true,
    val blocks: List<ContentBlock>
)

@Serializable
data class ContentBlock(
    val id: String,
    val type: BlockType,
    val rawMarkdown: String,
    val language: String? = null,
    val included: Boolean = true,
    val selectedSentences: List<Int>? = null,
    val customText: String? = null
)

@Serializable
data class ExportConfig(
    val layout: CardLayout = CardLayout.CHAT,
    val theme: ThemePreset = ThemePreset.M3_LIGHT,
    val useDynamicColor: Boolean = true,
    val customSeedHex: String? = null,
    val hideUserTurns: Boolean = false,
    val showOmissionDivider: Boolean = true,
    val showWatermark: Boolean = false,    // 默认关闭，保持画面极简
    val watermarkText: String = "Gemini",
    val exportWidthPx: Int = 1080,
    val autoPaginateThresholdPx: Int = 10000
)
```

## 6. 双模式输入与解析引擎 (`parser/`)

### 6.1 入口 A：系统分享链接直解析 (`ShareLinkExtractor`)

在 `AndroidManifest.xml` 为 `MainActivity` 注册 `android.intent.action.SEND`（`mimeType="text/plain"`）。当接收文本包含 `g.co/gemini/share/` 或 `gemini.google.com/share/`（参考 [Google 分享对话说明](https://support.google.com/gemini/answer/13743730?hl=en&co=GENIE.Platform%3DAndroid)）时触发：

1. 启动后台不可见 `WebView`（启用 `javaScriptEnabled = true` 与 `domStorageEnabled = true`）加载目标链接。
2. 注入 `MutationObserver` 脚本等待对话容器渲染稳定（连续 600ms 节点数不再变化，超时 12 秒）。
3. 通过 `evaluateJavascript()` 遍历用户提问与模型回复节点，保留 `<pre><code>` 语言类名与公式节点，输出标准 JSON 交由 `MarkdownBlockParser` 构建 `ChatDocument`。
4. **降级容错**：若网络不可达或页面结构改版导致提取为空，立即显示简洁提示条，提供「从剪贴板粘贴 Markdown」与「内置页手动复制」两个降级入口。

### 6.2 入口 B：剪贴板 / Markdown 粘贴 (`MarkdownBlockParser` + `SentenceSplitter`)

* 支持一键读取剪贴板中的单条回复或手动拼接的多轮对话（识别 `---` 或 `Q:` / `A:` 标记自动切分轮次）。
* **按块拆分**：先提取 ` ```lang ... ``` ` 代码块与 `$$ ... $$` 块级公式，再识别表格、列表与引用块，剩余文本按空行拆分为独立 `PARAGRAPH` 块，保证代码块和公式作为原子块不被误切。
* **安全拆句 (`SentenceSplitter`)**：仅对 `PARAGRAPH` 生效。拆分前将行内公式 `$...$`、行内代码 `` `...` ``、URL 及小数（如 `3.14`）替换为占位符，按中英文句末标点切分后再还原占位符。

## 7. 三层粒度裁剪与全离线渲染 (`renderer/`)

1. **三层裁剪交互**：
   * **轮次级**：提供「隐藏提问气泡」总开关及每轮独立开关。
   * **块级与截断**：预览页开启「点选裁剪」后，单击任意 `data-block-id` 块切换隐藏；支持「从此块后截断 / 从此块前截断」；连续隐藏的中间块自动折叠为极简虚线提示条（`··· 已省略 N 段 ···`，点击可恢复，也可在样式页关闭提示条实现无缝衔接）。
   * **单句与金句卡片**：对段落点「拆句」按句勾选，当整份内容仅剩 1–2 个短句时，自动提示一键切换至 `CardLayout.QUOTE` 极简金句排版。
2. **离线 WebView 渲染**：
   * 在 `assets/vendor/` 打包 [markdown-it](https://github.com/markdown-it/markdown-it)、[highlight.js](https://www.npmjs.com/package/markdown-it-highlightjs) 与 [KaTeX](https://katex.org/docs/libs)（参考 [MarkdownViewer 架构](https://github.com/vincentlauriat/MarkdownViewer/blob/main/ARCHITECTURE_EN.md)）。
   * `ThemeTokenMapper` 将 Android `MaterialTheme.colorScheme` 转为 `#RRGGBB` 注入 `--md-sys-color-*` 变量。
   * 代码块强制 `white-space: pre-wrap; word-break: break-word; overflow-wrap: anywhere;`，禁止横向裁切。
   * JS 等待 `document.fonts.ready` 后通过 `AndroidBridge.onRenderReady(payloadJson)` 回传总高度与各块纵向边界。

## 8. 高清长图与智能分页导出 (`export/`)

* **全文档绘制前置调用**：必须在 `GeminiCardApp.onCreate()` 创建任何 `WebView` 前调用 `WebView.enableSlowWholeDocumentDraw()`（[Android WebView 文档](https://developer.android.com/reference/android/webkit/WebView)、[长图绘制说明](https://stackoverflow.com/questions/20900196/how-to-capture-a-webview-to-bitmap-in-android)）。
* **单图分片绘制 (`TiledBitmapExporter`)**：固定导出逻辑宽度对应 `1080px` 或 `1440px`，按 `2048px` 步长分片写入软件 `Canvas` 合成无损 PNG，避开单次大纹理上限与 OOM。
* **智能防截断分页 (`SmartPaginator`)**：当总高超过 `autoPaginateThresholdPx`（默认 `10000px`）时，按 JS 返回的各块 `[topPx, bottomPx]` 边界贪心聚合分页（单页上限约 `4000px`），切割线只落在块间隙中点，绝不拦腰截断代码块或公式块，并在页底追加轻量 `1 / N` 页码。
* **免权限保存与分享 (`MediaShareHelper`)**：通过 `MediaStore.Images.Media` 存入 `Pictures/GeminiCard/`，同步经 `FileProvider` 拉起 `ACTION_SEND`（单图）或 `ACTION_SEND_MULTIPLE`（分页多图）。

## 9. Gradle 双轨签名与 GitHub Actions 自动发布策略

### 9.1 `app/build.gradle.kts` 签名与双轨版本号

* **双轨版本号**：
  * `versionCode`：`10 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)`。
  * `versionName`：优先取 `System.getenv("RELEASE_VERSION")?.removePrefix("v")`，若为空则回退为 `"1.0.0-dev"`（或拼接短 commit SHA）。
* **双轨 Release 签名（无 debug 回退）**：
  * 依次读取 GitHub Actions 环境变量（`SIGNING_KEYSTORE_PATH`、`SIGNING_STORE_PASSWORD`、`SIGNING_KEY_ALIAS`、`SIGNING_KEY_PASSWORD`）与 AI Studio 环境变量（`KEYSTORE_FILE` / `KEYSTORE_PATH`、`KEYSTORE_PASSWORD` / `STORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`，文件兜底 `${rootDir}/my-upload-key.jks`）。
  * `buildTypes.release` 直接绑定 `signingConfigs.release`，配置 `lint { checkReleaseBuilds = false; abortOnError = false }`。

### 9.2 `.github/workflows/android-ci.yml` 自动构建与发布流程

1. **触发条件**：
   * `push` 到 `main` 分支：执行编译校验并上传 Release APK 作为 Workflow Artifact。
   * `push` 匹配 `v*` 的 Tag（如 `v1.0.0`）或手动 `workflow_dispatch`：执行正式签名构建并自动创建 GitHub Release。
2. **环境与构建命令（避开 AGP 9.1.1 + Gradle 9.9 已知坑）**：
   * 使用 `actions/checkout@v4`、`actions/setup-java@v5`（`distribution: 'temurin'`, `java-version: '17'`）与 `gradle/actions/setup-gradle@v4`（`gradle-version: wrapper`）。
   * 从 `SIGNING_KEYSTORE_BASE64` Secret 解码还原 keystore 文件到临时路径并写入 `SIGNING_KEYSTORE_PATH`。
   * **构建命令严格使用**：`./gradlew assembleRelease --no-configuration-cache`（**禁止**附加 `-x lintVitalAnalyzeRelease`，避免在 `lint.checkReleaseBuilds = false` 下触发任务不存在报错）。
3. **产物重命名、校验与自动发布**：
   * 将生成的 `app-release.apk` 重命名为 `GeminiCard-${RELEASE_VERSION}.apk`，同时用 `sha256sum` 生成 `GeminiCard-${RELEASE_VERSION}.apk.sha256`。
   * 当为 `v*` Tag 触发时，调用 `softprops/action-gh-release@v2` 自动发布 Release，开启 `generate_release_notes: true`，自动挂载签名 APK 与 `.sha256` 校验文件（Tag 含 `-alpha` / `-beta` / `-rc` 时自动标记为 `prerelease: true`）。

## 10. AI Studio 实现验收清单

1. 全 App 与导出卡片无霓虹投影、无毛玻璃、无装饰性 Emoji、无代码块 Mac 三色圆点，完整采用原生 M3 Expressive 阶梯 Surface 与浮动胶囊导航栏。
2. `GeminiCardApp.onCreate()` 在首个 `WebView` 实例化前调用 `WebView.enableSlowWholeDocumentDraw()`。
3. 断网状态下粘贴含代码块、表格与 `$$...$$` 公式的 Markdown，离线渲染与导出均正常。
4. 点选裁剪隐藏中间连续段落后正确显示极简省略折叠条，点击可恢复；拆句不误伤 `$E = mc^2$` 与 `3.14`，可一键切换金句卡片。
5. 超长对话自动分页切割线不穿过任何代码块或公式块，多图可直接经 `ACTION_SEND_MULTIPLE` 分享。
6. `.github/workflows/android-ci.yml` 与 `app/build.gradle.kts` 完整实现双轨签名、双轨版本号、`--no-configuration-cache` 构建与 `v*` Tag 自动发布 GitHub Releases。
