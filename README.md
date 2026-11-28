# GeminiCard

将 Gemini 对话内容或公开分享链接离线渲染为高清长图与单句金句卡片的 Android 应用。

针对移动端分享 Gemini 对话时常见的原生滚动截屏错位、长代码与表格被裁切、超长图被社交平台压糊等问题，GeminiCard 采用本地离线排版与分片导出方案，无需 Root、无需无障碍权限、不注入任何第三方进程。

## 功能亮点

* **分享链接与剪贴板双入口**：支持从 Gemini App 直接通过系统分享面板传入 `share.gemini.google`、`g.co/gemini/share`、`gemini.google.com/share` 链接自动解析多轮对话，也支持离线粘贴 Markdown 文本；采用单例模式复用窗口，多次分享不堆积后台页面。
* **三层无损裁剪**：原始对话内容始终保留，支持按「对话轮次 → 内容块（段落 / 代码 / 公式 / 表格）→ 单句拆选」自由隐藏或头尾截断；中间连续隐藏的段落可折叠为极简省略提示条，点击即可恢复。
* **对话长图与金句卡片双布局**：支持完整多轮问答长图，也支持将单句或核心观点一键切换为留白克制的金句卡片。
* **全离线高精度排版**：内置 `markdown-it`、`highlight.js` 与 `KaTeX` 离线资产，代码块自动软换行，多列表格按内容权重自适应列宽不裁切，行内与块级 LaTeX 公式完整呈现；自动提取对话图片并在外链失效时静默隐藏。
* **高清导出与智能防截断分页**：支持 1080px / 1440px 导出宽度，以及 8000px / 10000px / 14000px / 不分页阈值切换；超长对话按内容块边界自动分页，切割线绝不穿过代码块、公式块或文本行，免存储权限保存相册并一键拉起系统分享。
* **原生 Material Design 3 Expressive**：无描边纯色阶梯 Surface、浮动胶囊导航栏、系统 Material You 动态取色、7 色自定义主色盘与多套克制画布主题；Android 16+ 自动调用系统自带圆润版 Google Sans Flex，低版本自动回退。

## 系统要求

| 项目 | 要求 |
| :--- | :--- |
| **最低版本** | Android 8.0 (API 26) |
| **推荐版本** | Android 12+（支持 Material You 动态取色）；Android 16+（支持系统圆润 Google Sans Flex） |
| **权限说明** | 无需 Root、无需无障碍服务、无需传统存储权限；网络权限仅用于解析公开分享链接 |

## 下载安装

前往 [Releases](https://github.com/LntanoMinecraft/GeminiCard/releases) 下载最新的 `GeminiCard-v*.apk`（提供正式签名 Release 版与 Debug 测试版，均附带 `.sha256` 校验文件）。

## 开源协议与作者

* **开源协议**：[GPL-3.0](https://github.com/LntanoMinecraft/GeminiCard/blob/main/LICENSE)
* **GitHub**：[LntanoMinecraft/GeminiCard](https://github.com/LntanoMinecraft/GeminiCard)
* **酷安**：[开发者主页](https://www.coolapk.com/u/34054336)
