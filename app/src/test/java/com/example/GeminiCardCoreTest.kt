package com.example

import com.example.export.SmartPaginator
import com.example.model.BlockBound
import com.example.model.BlockType
import com.example.model.Role
import com.example.model.isShortQuoteCandidate
import com.example.parser.MarkdownBlockParser
import com.example.parser.SentenceSplitter
import com.example.parser.ShareLinkExtractor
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
}
