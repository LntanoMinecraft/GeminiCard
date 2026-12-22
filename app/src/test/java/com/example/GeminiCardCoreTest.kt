package com.example

import com.example.export.SmartPaginator
import com.example.export.TiledBitmapExporter
import com.example.model.BlockBound
import com.example.model.BlockType
import com.example.model.ChatDocument
import com.example.model.ExportConfig
import com.example.model.Role
import com.example.model.ThemePreset
import com.example.model.isPureImageDocument
import com.example.model.isShortQuoteCandidate
import com.example.parser.MarkdownBlockParser
import com.example.parser.SentenceSplitter
import com.example.parser.ShareLinkExtractor
import com.example.renderer.ThemeTokenMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiCardCoreTest {

  @Test
  fun sentenceSplitter_preservesMathAndDecimals() {
    val input =
      "质能方程写作 \$E = mc^2\$，圆周率约为 3.14159。第二句说明它不会误切 https://example.com/v1.2.3 链接！最后一句结束。"
    val sentences = SentenceSplitter.split(input)

    assertEquals(3, sentences.size)
    assertTrue(sentences[0].contains("\$E = mc^2\$"))
    assertTrue(sentences[0].contains("3.14159"))
    assertTrue(sentences[1].contains("https://example.com/v1.2.3"))
  }

  @Test
  fun markdownParser_extractsTurnsAndAtomicBlocks() {
    val md = """
      Q: 请写一段 Kotlin 示例
      A: 这是一段简介。包含两句话。

      ```kotlin
      fun hello() = println("hi")
      ```

      $$
      \int_0^\infty e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}
      $$

      | 列A | 列B |
      | :--- | ---: |
      | 1 | 2 |

      > 引用说明
    """.trimIndent()

    val doc = MarkdownBlockParser.parseMarkdown(md, title = "测试卡片")
    assertEquals(2, doc.turns.size)
    assertEquals(Role.USER, doc.turns[0].role)
    assertEquals(Role.MODEL, doc.turns[1].role)

    val modelBlocks = doc.turns[1].blocks
    assertEquals(
      listOf(BlockType.PARAGRAPH, BlockType.CODE, BlockType.MATH, BlockType.TABLE, BlockType.QUOTE),
      modelBlocks.map { it.type }
    )
    assertEquals("kotlin", modelBlocks[1].language)

    // Lossless sentence selection does not destroy rawMarkdown
    val clipped = modelBlocks[0].copy(selectedSentences = listOf(0))
    assertEquals("这是一段简介。", clipped.effectiveMarkdown())
    assertTrue(clipped.rawMarkdown.contains("包含两句话"))
  }

  @Test
  fun smartPaginator_neverCutsThroughAnyBlock() {
    // Construct 12 blocks totaling 11,200 px (exceeds 10,000 px threshold)
    val blocks = (0 until 12).map { i ->
      val top = i * 940 + 40
      BlockBound(id = "b$i", topPx = top, bottomPx = top + 860)
    }
    val totalHeight = 11_320

    val pages = SmartPaginator.computePages(
      totalHeightPx = totalHeight,
      blocks = blocks,
      thresholdPx = 10_000,
      maxPageHeightPx = 4_000,
    )

    assertTrue("Expected multiple pages", pages.size >= 3)
    for (page in pages.dropLast(1)) {
      val cutY = page.endY
      for (block in blocks) {
        val cutsInside = cutY > block.topPx && cutY < block.bottomPx
        assertFalse("Cut line $cutY must not slice block ${block.id} [${block.topPx}, ${block.bottomPx}]", cutsInside)
      }
    }
  }

  @Test
  fun quoteCandidate_triggersOnlyForShortExcerpts() {
    val doc = MarkdownBlockParser.parseMarkdown("A: 好的设计保持克制。让思想本身发声。")
    assertTrue(doc.isShortQuoteCandidate(hideUserTurns = false))

    val longDoc = MarkdownBlockParser.buildSampleDocument(isEnglish = false)
    assertFalse(longDoc.isShortQuoteCandidate(hideUserTurns = false))
  }

  @Test
  fun shareLinkExtractor_detectsGeminiShareUrls() {
    assertEquals(
      "https://share.gemini.google/abc123XYZ",
      ShareLinkExtractor.extractShareUrl("来看看这段对话 https://share.gemini.google/abc123XYZ。")
    )
    assertEquals(
      "https://share.gemini.google/abc123XYZ",
      ShareLinkExtractor.extractStandaloneShareUrl("https://share.gemini.google/abc123XYZ")
    )
    assertEquals(
      "https://g.co/gemini/share/abc123XYZ",
      ShareLinkExtractor.extractShareUrl("看看这个对话 https://g.co/gemini/share/abc123XYZ")
    )
    assertEquals(
      "https://gemini.google.com/share/deadbeef99",
      ShareLinkExtractor.extractShareUrl("https://gemini.google.com/share/deadbeef99")
    )
    assertEquals(null, ShareLinkExtractor.extractShareUrl("普通 Markdown 文本"))
  }

  @Test
  fun shareLinkExtractor_parseExtractedJson_rejectsEmptyOrTooShortBody() {
    val emptyJson = """{"title":"共享对话","turns":[]}"""
    assertEquals(
      null,
      ShareLinkExtractor.parseExtractedJson(emptyJson, "https://share.gemini.google/abc", "Fallback")
    )

    val tooShortJson = """{"title":"标题","turns":[{"role":"MODEL","markdown":"短文本"}]}"""
    assertEquals(
      null,
      ShareLinkExtractor.parseExtractedJson(tooShortJson, "https://share.gemini.google/abc", "Fallback")
    )
  }

  @Test
  fun shareLinkExtractor_parseExtractedJson_preservesTurnsCodeAndMath() {
    val payload = """
      {
        "title": "高斯积分推导",
        "turns": [
          {"role": "USER", "markdown": "请给出高斯积分的公式以及一段 Kotlin 示例代码。"},
          {"role": "MODEL", "markdown": "高斯积分的核心结果如下：\n\n$$\n\\int_0^\\infty e^{-x^2}\\,dx = \\frac{\\sqrt{\\pi}}{2}\n$$\n\n```kotlin\nfun gaussian() = kotlin.math.sqrt(kotlin.math.PI) / 2.0\n```"}
        ]
      }
    """.trimIndent()

    val doc = ShareLinkExtractor.parseExtractedJson(
      payloadJson = payload,
      sourceUrl = "https://share.gemini.google/xyz789",
      fallbackTitle = "Fallback"
    )
    assertTrue("Expected non-null ChatDocument", doc != null)
    requireNotNull(doc)
    assertEquals("高斯积分推导", doc.title)
    assertEquals("https://share.gemini.google/xyz789", doc.sourceUrl)
    assertEquals(2, doc.turns.size)
    assertEquals(Role.USER, doc.turns[0].role)
    assertEquals(Role.MODEL, doc.turns[1].role)
    assertEquals(
      listOf(BlockType.PARAGRAPH, BlockType.MATH, BlockType.CODE),
      doc.turns[1].blocks.map { it.type }
    )
    assertEquals("kotlin", doc.turns[1].blocks[2].language)
  }

  @Test
  fun shareLinkExtractor_cleansUserPrefixAndDuplicatePrompt() {
    assertEquals(
      "请帮我解释量子纠缠的核心概念",
      ShareLinkExtractor.cleanUserPromptText("你说\n请帮我解释量子纠缠的核心概念\n请帮我解释量子纠缠的核心概念")
    )
    assertEquals(
      "Explain Kotlin coroutines cleanly",
      ShareLinkExtractor.cleanUserPromptText("You said: Explain Kotlin coroutines cleanly  Explain Kotlin coroutines cleanly")
    )
    assertEquals(
      "测试去重",
      ShareLinkExtractor.cleanUserPromptText("你说：测试去重\n你说：测试去重")
    )
    assertEquals(
      "无空格重复",
      ShareLinkExtractor.cleanUserPromptText("无空格重复无空格重复")
    )
  }

  @Test
  fun shareLinkExtractor_replacesGenericTitleAndPreservesImages() {
    val payload = """
      {
        "title": "Gemini - 直接体验 Google AI",
        "turns": [
          {"role": "USER", "markdown": "你说：请帮我生成一张极简风格的山脉日出插画用于壁纸\n请帮我生成一张极简风格的山脉日出插画用于壁纸"},
          {"role": "MODEL", "markdown": "好的，这是为你生成的极简风格山脉日出插画：\n\n![](data:image/jpeg;base64,/9j/4AAQSkZJRgABAQAAAQABAAD/)"}
        ]
      }
    """.trimIndent()

    val doc = ShareLinkExtractor.parseExtractedJson(
      payloadJson = payload,
      sourceUrl = "https://share.gemini.google/img123",
      fallbackTitle = "Gemini 对话摘录"
    )
    requireNotNull(doc)
    assertEquals("请帮我生成一张极简风格的山脉日出插画", doc.title)
    assertEquals("请帮我生成一张极简风格的山脉日出插画用于壁纸", doc.turns[0].blocks[0].rawMarkdown)
    assertTrue(doc.turns[1].blocks.any { it.rawMarkdown.contains("data:image/jpeg;base64,") })
  }

  @Test
  fun shareLinkExtractor_regression_exactScreenshotTitleAndUnicodePrompt() {
    // Exact pattern from screenshot with invisible bidi markers and NBSP
    val rawPrompt = "\u200E你说\u00A0笑点解析：\u00A0笑点解析："
    assertEquals("笑点解析：", ShareLinkExtractor.cleanUserPromptText(rawPrompt))
    assertEquals("笑点解析：", ShareLinkExtractor.cleanUserPromptText("你说 笑点解析： 笑点解析："))

    val payload = """
      {
        "title": "Gemini - 直接体验\u00A0Google\u00A0AI\u00A0黑科技",
        "turns": [
          {"role": "USER", "markdown": "\u200B你说\u00A0笑点解析：\u00A0笑点解析："},
          {"role": "MODEL", "markdown": "这张图借用经典的“智商正态分布图（IQ Bell Curve）”梗，调侃了当前国内开发者在使用海外 AI 编程工具时的荒诞现状。"}
        ]
      }
    """.trimIndent()

    val doc = ShareLinkExtractor.parseExtractedJson(
      payloadJson = payload,
      sourceUrl = "https://share.gemini.google/test",
      fallbackTitle = "Gemini - 直接体验 Google AI 黑科技"
    )
    requireNotNull(doc)
    assertEquals("笑点解析：", doc.title)
    assertEquals("笑点解析：", doc.turns[0].blocks[0].rawMarkdown)
  }

  @Test
  fun shareLinkExtractor_preservesGenuineUserPromptsStartingWithYouSaidChinese() {
    // Genuine user sentences starting with "你说" must NEVER be stripped
    assertEquals("你说的对", ShareLinkExtractor.cleanUserPromptText("你说的对"))
    assertEquals("你说得很有道理，请继续展开", ShareLinkExtractor.cleanUserPromptText("你说得很有道理，请继续展开"))
    assertEquals("你说，这个方案可行吗？", ShareLinkExtractor.cleanUserPromptText("你说，这个方案可行吗？"))
    assertEquals("你说", ShareLinkExtractor.cleanUserPromptText("你说"))
    assertEquals("谢谢", ShareLinkExtractor.cleanUserPromptText("谢谢"))

    // If Gemini injected an accessibility label before "你说的对", only the injected label is removed
    assertEquals("你说的对", ShareLinkExtractor.cleanUserPromptText("你说\n你说的对"))
    assertEquals("你说的对", ShareLinkExtractor.cleanUserPromptText("你说 你说的对"))
    assertEquals("你说的对", ShareLinkExtractor.cleanUserPromptText("你说\n你说的对\n你说的对"))
    assertEquals("笑点解析：", ShareLinkExtractor.cleanUserPromptText("你说 笑点解析： 笑点解析： 笑点解析："))

    // When extracted directly from .query-text / .query-text-line (fromQueryContainer = true),
    // even user prompts with a space or colon after "你说" are preserved 100% verbatim while still folding repeats.
    val fromContainerPayload = """
      {
        "title": "Gemini - 直接体验 Google AI 黑科技",
        "turns": [
          {"role": "USER", "markdown": "你说 AI 会取代程序员吗？", "fromQueryContainer": true},
          {"role": "MODEL", "markdown": "短期内 AI 更多是作为工程效率倍增器，而不会完全取代具备系统架构能力的工程师。"},
          {"role": "USER", "markdown": "你说的对\n你说的对", "fromQueryContainer": true},
          {"role": "MODEL", "markdown": "是的，人机协同在复杂软件工程中依然是长期主流。"}
        ]
      }
    """.trimIndent()

    val doc = ShareLinkExtractor.parseExtractedJson(
      payloadJson = fromContainerPayload,
      sourceUrl = "https://share.gemini.google/preserve",
      fallbackTitle = "Gemini 对话摘录"
    )
    requireNotNull(doc)
    assertEquals("你说 AI 会取代程序员吗？", doc.turns[0].blocks[0].rawMarkdown)
    assertEquals("你说的对", doc.turns[2].blocks[0].rawMarkdown)

    // Manual Markdown parsing also preserves user's own "你说的对" verbatim
    val manualDoc = MarkdownBlockParser.parseMarkdown("Q: 你说的对\nA: 感谢认可。")
    assertEquals(Role.USER, manualDoc.turns[0].role)
    assertEquals("你说的对", manualDoc.turns[0].blocks[0].rawMarkdown)
  }

  @Test
  fun markdownParser_preservesOrderedListNumbersAcrossBlocks() {
    val md = """
      A: 识别步骤如下：

      1. 先看尾标布局
         - 居中大众标
      2. 再看尾灯造型

      ```text
      Santana 2013-2021
      ```

      3. 最后看后保险杠特征
    """.trimIndent()

    val doc = MarkdownBlockParser.parseMarkdown(md)
    val blocks = doc.turns[0].blocks
    assertEquals(
      listOf(BlockType.PARAGRAPH, BlockType.LIST, BlockType.CODE, BlockType.LIST),
      blocks.map { it.type }
    )
    assertTrue(blocks[1].rawMarkdown.startsWith("1. 先看尾标布局"))
    assertTrue(blocks[1].rawMarkdown.contains("2. 再看尾灯造型"))
    assertTrue(blocks[3].rawMarkdown.startsWith("3. 最后看后保险杠特征"))
  }

  @Test
  fun shareLinkExtractor_detectsPrivateAppAndInvalidRedirects() {
    assertEquals(
      "https://gemini.google.com/app/abcdef123456",
      ShareLinkExtractor.extractPrivateAppUrl("看看这个 https://gemini.google.com/app/abcdef123456。")
    )
    assertEquals(
      "https://gemini.google.com/u/1/app/abcdef123456",
      ShareLinkExtractor.extractStandalonePrivateAppUrl("https://gemini.google.com/u/1/app/abcdef123456")
    )
    assertTrue(ShareLinkExtractor.isPrivateGeminiAppUrl("https://gemini.google.com/app/xyz"))
    assertFalse(ShareLinkExtractor.isPrivateGeminiAppUrl("https://gemini.google.com/share/xyz"))

    // Redirected away from /share/ on gemini.google.com -> invalid / expired share link
    assertTrue(ShareLinkExtractor.isRedirectedAwayFromShare("https://gemini.google.com/app"))
    assertTrue(ShareLinkExtractor.isRedirectedAwayFromShare("https://gemini.google.com/app/12345"))
    assertTrue(ShareLinkExtractor.isRedirectedAwayFromShare("https://gemini.google.com/"))

    // Valid public share pages and intermediate redirect/consent/auth gates must NOT be flagged as invalid
    assertFalse(ShareLinkExtractor.isRedirectedAwayFromShare("https://gemini.google.com/share/deadbeef99"))
    assertFalse(ShareLinkExtractor.isRedirectedAwayFromShare("https://share.gemini.google/abc123"))
    assertFalse(ShareLinkExtractor.isRedirectedAwayFromShare("https://g.co/gemini/share/abc123"))
    assertFalse(ShareLinkExtractor.isRedirectedAwayFromShare("https://consent.google.com/m?continue=https://gemini.google.com/share/abc"))
    assertFalse(ShareLinkExtractor.isRedirectedAwayFromShare("https://accounts.google.com/v3/signin"))

    assertTrue(ShareLinkExtractor.isGateRedirectUrl("https://consent.google.com/m?continue=https://gemini.google.com/share/abc"))
    assertTrue(ShareLinkExtractor.isGateRedirectUrl("https://accounts.google.com/ServiceLogin"))
    assertFalse(ShareLinkExtractor.isGateRedirectUrl("https://gemini.google.com/share/abc"))
  }

  @Test
  fun markdownParser_parsesStandaloneImagesAsAtomicImageBlocks() {
    val md = """
      A: 这是为你绘制的清晨山脉插画：

      ![山脉日出](/cache/card_images/sunrise.jpg)

      画面采用了低饱和的暖杏与冷雾色调。
    """.trimIndent()

    val doc = MarkdownBlockParser.parseMarkdown(md)
    assertEquals(1, doc.turns.size)
    val blocks = doc.turns[0].blocks
    assertEquals(listOf(BlockType.PARAGRAPH, BlockType.IMAGE, BlockType.PARAGRAPH), blocks.map { it.type })
    assertEquals("/cache/card_images/sunrise.jpg", blocks[1].imageUri)
    assertEquals("山脉日出", blocks[1].imageCaption)
  }

  @Test
  fun shareLinkExtractor_acceptsPureImageAndMixedImageTextShares() {
    // Pure image share (no prompt, no text) must succeed as a MODEL turn with BlockType.IMAGE
    val pureImgPayload = """
      {
        "title": "Gemini - 直接体验 Google AI",
        "turns": [
          {"role": "MODEL", "markdown": "![](https://lh3.googleusercontent.com/rd-gg-dl/sample_art.png)"}
        ]
      }
    """.trimIndent()

    val pureDoc = ShareLinkExtractor.parseExtractedJson(
      payloadJson = pureImgPayload,
      sourceUrl = "https://share.gemini.google/pureimg",
      fallbackTitle = "Gemini 对话摘录"
    )
    requireNotNull(pureDoc)
    assertEquals(1, pureDoc.turns.size)
    assertEquals(Role.MODEL, pureDoc.turns[0].role)
    assertEquals(1, pureDoc.turns[0].blocks.size)
    assertEquals(BlockType.IMAGE, pureDoc.turns[0].blocks[0].type)
    assertEquals("https://lh3.googleusercontent.com/rd-gg-dl/sample_art.png", pureDoc.turns[0].blocks[0].imageUri)
    assertTrue("Pure image share should be detected as pure-image document", pureDoc.isPureImageDocument())

    // Mixed image + companion text in a single turn must preserve both in DOM order
    val mixedPayload = """
      {
        "title": "水彩插画",
        "turns": [
          {"role": "USER", "markdown": "画一张极简水彩书房", "fromQueryContainer": true},
          {"role": "MODEL", "markdown": "好的，已为你生成极简风格的水彩书房插画：\n\n![](https://lh3.googleusercontent.com/rd-gg-dl/study.png)\n\n你可以告诉我是否需要调整光线。"}
        ]
      }
    """.trimIndent()
    val mixedDoc = ShareLinkExtractor.parseExtractedJson(
      payloadJson = mixedPayload,
      sourceUrl = "https://share.gemini.google/mixed",
      fallbackTitle = "Gemini 对话摘录"
    )
    requireNotNull(mixedDoc)
    assertFalse("Mixed text+image document must not be flagged as pure-image", mixedDoc.isPureImageDocument())
    assertEquals(2, mixedDoc.turns.size)
    assertEquals(
      listOf(BlockType.PARAGRAPH, BlockType.IMAGE, BlockType.PARAGRAPH),
      mixedDoc.turns[1].blocks.map { it.type }
    )
  }

  @Test
  fun themeTokenMapper_decouplesLightCanvasFromAppDarkMode() {
    val lightPresets = listOf(
      ThemePreset.M3_LIGHT,
      ThemePreset.PAPER,
      ThemePreset.MIST_EDITORIAL,
      ThemePreset.WARM_PARCHMENT,
    )
    for (preset in lightPresets) {
      assertFalse(
        "Light preset $preset must stay light even when App is in dark mode",
        ThemeTokenMapper.resolveIsDarkCanvas(ExportConfig(theme = preset), appIsDark = true)
      )
      assertFalse(
        "Light preset $preset must stay light in light mode",
        ThemeTokenMapper.resolveIsDarkCanvas(ExportConfig(theme = preset), appIsDark = false)
      )
    }

    val darkPresets = listOf(
      ThemePreset.M3_DARK,
      ThemePreset.MONO_DARK,
      ThemePreset.FOREST_INK,
      ThemePreset.MIDNIGHT_SLATE,
    )
    for (preset in darkPresets) {
      assertTrue(
        "Dark preset $preset must stay dark even when App is in light mode",
        ThemeTokenMapper.resolveIsDarkCanvas(ExportConfig(theme = preset), appIsDark = false)
      )
      assertTrue(
        "Dark preset $preset must stay dark in dark mode",
        ThemeTokenMapper.resolveIsDarkCanvas(ExportConfig(theme = preset), appIsDark = true)
      )
    }

    // ONLY DYNAMIC_AUTO follows app light/dark polarity
    assertEquals(ThemePreset.DYNAMIC_AUTO, ThemePreset.entries.first())
    assertTrue(ThemeTokenMapper.resolveIsDarkCanvas(ExportConfig(theme = ThemePreset.DYNAMIC_AUTO), appIsDark = true))
    assertFalse(ThemeTokenMapper.resolveIsDarkCanvas(ExportConfig(theme = ThemePreset.DYNAMIC_AUTO), appIsDark = false))
  }

  @Test
  fun themeTokenMapper_customThemeDerivesHighContrastInk() {
    assertEquals("#AABBCC", ThemeTokenMapper.normalizeHexOrNull("aabbcc"))
    assertEquals("#1A73E8", ThemeTokenMapper.normalizeHexOrNull(" #1a73e8 "))
    assertEquals(null, ThemeTokenMapper.normalizeHexOrNull("#12345"))

    val lightCustom = ThemeTokenMapper.buildCustomCardTheme(
      canvasHex = "#EEF1F6",
      cardHex = "#FFFFFF",
      accentHex = "#1A73E8",
    )
    assertFalse(lightCustom.isDarkCanvas)
    assertTrue(lightCustom.cssVariablesJson.contains("\"--card-text\":\"#1A1C20\""))
    assertTrue(ThemeTokenMapper.contrastRatio(0x1A1C20, 0xFFFFFF) >= 12.0)

    val darkCustom = ThemeTokenMapper.buildCustomCardTheme(
      canvasHex = "#0F1420",
      cardHex = "#12161E",
      accentHex = "#243447",
    )
    assertTrue(darkCustom.isDarkCanvas)
    assertTrue(darkCustom.cssVariablesJson.contains("\"--card-text\":\"#EDEFF4\""))
    assertTrue(ThemeTokenMapper.contrastRatio(0xEDEFF4, 0x12161E) >= 12.0)
  }

  @Test
  fun shareLinkExtractor_extractsUserPromptImagesInOrderAndSupportsImageOnlyUserTurn() {
    // 1. Multi-image USER prompt followed by text (images precede text in DOM)
    val mixedUserPayload = """
      {
        "title": "Gemini - 直接体验 Google AI",
        "turns": [
          {
            "role": "USER",
            "markdown": "![](https://lh3.googleusercontent.com/u/prompt_a.jpg)\n\n![](https://lh3.googleusercontent.com/u/prompt_b.jpg)\n\n对比这两张建筑照片的构图差异",
            "fromQueryContainer": true
          },
          {
            "role": "MODEL",
            "markdown": "第一张采用对称中轴构图，第二张则利用前景框架引导视线。"
          }
        ]
      }
    """.trimIndent()

    val mixedDoc = ShareLinkExtractor.parseExtractedJson(
      payloadJson = mixedUserPayload,
      sourceUrl = "https://share.gemini.google/userimg",
      fallbackTitle = "Gemini 对话摘录"
    )
    requireNotNull(mixedDoc)
    assertEquals(2, mixedDoc.turns.size)
    assertEquals(Role.USER, mixedDoc.turns[0].role)
    assertEquals(
      listOf(BlockType.IMAGE, BlockType.IMAGE, BlockType.PARAGRAPH),
      mixedDoc.turns[0].blocks.map { it.type }
    )
    assertEquals("https://lh3.googleusercontent.com/u/prompt_a.jpg", mixedDoc.turns[0].blocks[0].imageUri)
    assertEquals("https://lh3.googleusercontent.com/u/prompt_b.jpg", mixedDoc.turns[0].blocks[1].imageUri)
    assertEquals("对比这两张建筑照片的构图差异", mixedDoc.turns[0].blocks[2].rawMarkdown)

    // 2. Pure-image USER prompt (no prompt text) + MODEL reply
    val imageOnlyUserPayload = """
      {
        "title": "图片识别",
        "turns": [
          {"role": "USER", "markdown": "![](https://lh3.googleusercontent.com/u/only_img.png)", "fromQueryContainer": true},
          {"role": "MODEL", "markdown": "这是一张手绘风格的城市街景速写，画面主体为转角咖啡馆。"}
        ]
      }
    """.trimIndent()

    val imgOnlyDoc = ShareLinkExtractor.parseExtractedJson(
      payloadJson = imageOnlyUserPayload,
      sourceUrl = "https://share.gemini.google/userimgonly",
      fallbackTitle = "Gemini 对话摘录"
    )
    requireNotNull(imgOnlyDoc)
    assertEquals(Role.USER, imgOnlyDoc.turns[0].role)
    assertEquals(listOf(BlockType.IMAGE), imgOnlyDoc.turns[0].blocks.map { it.type })
    assertEquals("https://lh3.googleusercontent.com/u/only_img.png", imgOnlyDoc.turns[0].blocks[0].imageUri)
    assertFalse(imgOnlyDoc.isPureImageDocument())
  }

  @Test
  fun smartPaginator_neverSlicesThroughUserImageGridRow() {
    // Simulate a long card (> 10,000px) with a 2-column USER image grid row spanning [3820, 4120]
    // right across the 4,000px page boundary (left cell slightly shorter than right cell).
    val blocks = listOf(
      BlockBound("header", 0, 120),
      BlockBound("m0", 160, 1900),
      BlockBound("m1", 1940, 3760),
      BlockBound("u_img_left", 3820, 4080),
      BlockBound("u_img_right", 3820, 4120),
      BlockBound("u_text", 4140, 4300),
      BlockBound("m2", 4360, 7400),
      BlockBound("m3", 7460, 10400),
    )

    val pages = SmartPaginator.computePages(
      totalHeightPx = 10_500,
      blocks = blocks,
      thresholdPx = 10_000,
      maxPageHeightPx = 4_000,
    )

    assertTrue("Expected multi-page split", pages.size >= 3)
    for (page in pages.dropLast(1)) {
      val cutY = page.endY
      for (block in blocks) {
        val cutsInside = cutY > block.topPx && cutY < block.bottomPx
        assertFalse("Cut line $cutY must not slice block ${block.id} [${block.topPx}, ${block.bottomPx}]", cutsInside)
      }
    }
  }

  @Test
  fun chatDocument_preservesOriginalTitleAndResolvesEffectiveTitle() {
    val doc = MarkdownBlockParser.parseMarkdown(
      rawInput = "Q: 组合数学题\nA: 结果为 $\\binom{10-k}{4}$。",
      title = "组合数学笔记",
    )
    assertEquals("组合数学笔记", doc.title)
    assertEquals("组合数学笔记", doc.originalTitle)
    assertEquals("组合数学笔记", doc.effectiveTitle)
    assertFalse(doc.isTitleModified)

    val renamed = doc.copy(title = "  新标题  ")
    assertEquals("新标题", renamed.effectiveTitle)
    assertEquals("组合数学笔记", renamed.originalTitle)
    assertTrue(renamed.isTitleModified)

    val blank = doc.copy(title = "   ")
    assertEquals("", blank.effectiveTitle)
    assertTrue(blank.isTitleModified)

    val hidden = doc.copy(title = "仍有文字", hideTitle = true)
    assertEquals("", hidden.effectiveTitle)
    assertTrue(hidden.isTitleModified)
  }

  @Test
  fun tiledBitmapExporter_sanitizesCustomTitleAndFallsBackWhenEmptyOrHidden() {
    assertEquals(
      "组合数学_推导_1700000000000.png",
      TiledBitmapExporter.buildExportFileName("组合数学: 推导 / ?*", 1700000000000L, 1, 1)
    )
    assertEquals(
      "组合数学_推导_1700000000000_p2_of_3.png",
      TiledBitmapExporter.buildExportFileName("组合数学 推导", 1700000000000L, 2, 3)
    )
    // 空标题或隐藏标题（effectiveTitle == ""）统一回退为 GeminiCard_<时间戳>.png
    assertEquals(
      "GeminiCard_1700000000000.png",
      TiledBitmapExporter.buildExportFileName("", 1700000000000L, 1, 1)
    )
    assertEquals(
      "GeminiCard_1700000000000_p1_of_2.png",
      TiledBitmapExporter.buildExportFileName("   ", 1700000000000L, 1, 2)
    )
    assertEquals(
      "GeminiCard_1700000000000.png",
      TiledBitmapExporter.buildExportFileName("///:***?...", 1700000000000L, 1, 1)
    )
    val hiddenDoc = ChatDocument(
      id = "d1",
      title = "不应泄露的标题",
      hideTitle = true,
      createdAtText = "2026-12-22",
      turns = emptyList(),
    )
    assertEquals(
      "GeminiCard_1700000000000.png",
      TiledBitmapExporter.buildExportFileName(hiddenDoc.effectiveTitle, 1700000000000L, 1, 1)
    )
    // 超长标题安全截断
    val longTitle = "超长自定义对话标题测试".repeat(8)
    val sanitized = TiledBitmapExporter.sanitizeExportTitle(longTitle)
    assertTrue(sanitized.length <= 40)
    assertTrue(sanitized.isNotEmpty())
  }

  @Test
  fun latexBinomAndChinese_preservedInSentenceSplitterAndBlockParser() {
    val paragraph =
      """考虑组合公式 \(\sum_{k=0}^{6} \binom{10-k}{4} = \text{总方案数，即 } 210\)。第二句继续说明 \[P(\text{中文事件}) = \frac{\binom{10-k}{4}}{\binom{10}{4}}\]！"""
    val sentences = SentenceSplitter.split(paragraph)
    assertEquals(2, sentences.size)
    assertTrue(sentences[0].contains("""\binom{10-k}{4}"""))
    assertTrue(sentences[0].contains("""\text{总方案数，即 }"""))
    assertTrue(sentences[1].contains("""P(\text{中文事件})"""))

    val md = """
      A: 下面给出完整组合推导：

      \[
      \text{总方案数} = \sum_{k=0}^{6} \binom{10-k}{4} \cdot \text{权重}(k) = \binom{10}{4} + \binom{9}{4} + \binom{8}{4} + \binom{7}{4} + \binom{6}{4} + \binom{5}{4} + \binom{4}{4}
      \]
    """.trimIndent()
    val doc = MarkdownBlockParser.parseMarkdown(md)
    val blocks = doc.turns[0].blocks
    assertEquals(listOf(BlockType.PARAGRAPH, BlockType.MATH), blocks.map { it.type })
    assertTrue(blocks[1].rawMarkdown.contains("""\binom{10-k}{4}"""))
    assertTrue(blocks[1].rawMarkdown.contains("""\text{总方案数}"""))
  }
}
