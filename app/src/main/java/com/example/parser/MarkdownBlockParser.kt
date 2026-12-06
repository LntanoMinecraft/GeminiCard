package com.example.parser

import com.example.model.BlockType
import com.example.model.ChatDocument
import com.example.model.ChatTurn
import com.example.model.ContentBlock
import com.example.model.Role
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object MarkdownBlockParser {

  private val USER_PREFIX = Regex(
    """^\s*(?:Q|Question|User|Prompt|问|提问|我|你说|You\s+said)\s*[:：]\s*(.*)$""",
    RegexOption.IGNORE_CASE,
  )
  private val MODEL_PREFIX = Regex("""^\s*(?:A|Answer|Gemini|Model|Assistant|答|回复)\s*[:：]\s*(.*)$""", RegexOption.IGNORE_CASE)
  private val HR_SEPARATOR = Regex("""^\s*-{3,}\s*$""")
  private val FENCE_START = Regex("""^\s*(`{3,}|~{3,})(.*)$""")
  private val TABLE_SEP = Regex("""^\s*\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)+\|?\s*$""")
  private val LIST_LINE = Regex("""^\s*(?:[-*+]|\d+\.)\s+.*$""")
  private val QUOTE_LINE = Regex("""^\s*>\s?.*$""")
  private val STANDALONE_IMAGE_LINE = Regex("""^\s*!\[([^\]]*)]\(([^)]+)\)\s*$""")

  fun formatCurrentDate(): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

  fun parseMarkdown(
    rawInput: String,
    title: String = "Gemini 对话摘录",
    sourceUrl: String? = null,
  ): ChatDocument {
    val normalized = ShareLinkExtractor.normalizeUnicodeText(rawInput).trim()
    val rawTurns = splitIntoRawTurns(normalized)
    val sanitizedTurns = rawTurns.mapNotNull { (role, content) ->
      val cleaned = content.trim()
      if (cleaned.isBlank()) null else role to cleaned
    }
    val turns = sanitizedTurns.mapIndexedNotNull { index, (role, content) ->
      val blocks = parseBlocks(content, turnIndex = index)
      if (blocks.isEmpty()) null
      else ChatTurn(
        id = "turn_${index}_${UUID.randomUUID().toString().take(6)}",
        role = role,
        included = true,
        blocks = blocks,
      )
    }

    val resolvedTitle = ShareLinkExtractor.resolveDocumentTitle(
      rawTitle = title,
      turns = sanitizedTurns,
      fallbackTitle = "Gemini 对话摘录",
    )

    return ChatDocument(
      id = "doc_${UUID.randomUUID().toString().take(8)}",
      title = resolvedTitle,
      sourceUrl = sourceUrl,
      createdAtText = formatCurrentDate(),
      turns = turns,
    )
  }

  fun fromExtractedTurns(
    extractedTurns: List<Pair<Role, String>>,
    title: String,
    sourceUrl: String? = null,
    sanitizeUserSpeakerLabel: Boolean = true,
  ): ChatDocument {
    val sanitizedPairs = extractedTurns.mapNotNull { (role, markdown) ->
      val cleaned = if (role == Role.USER) {
        ShareLinkExtractor.cleanUserPromptText(
          raw = markdown,
          stripInjectedSpeakerLabel = sanitizeUserSpeakerLabel,
        )
      } else {
        ShareLinkExtractor.normalizeUnicodeText(markdown).trim()
      }
      if (cleaned.isBlank()) null else role to cleaned
    }
    val turns = sanitizedPairs.mapIndexedNotNull { index, (role, markdown) ->
      val blocks = parseBlocks(markdown, turnIndex = index)
      if (blocks.isEmpty()) null
      else ChatTurn(
        id = "turn_${index}_${UUID.randomUUID().toString().take(6)}",
        role = role,
        included = true,
        blocks = blocks,
      )
    }
    val resolvedTitle = ShareLinkExtractor.resolveDocumentTitle(
      rawTitle = title,
      turns = sanitizedPairs,
      fallbackTitle = "Gemini 对话摘录",
    )
    return ChatDocument(
      id = "doc_${UUID.randomUUID().toString().take(8)}",
      title = resolvedTitle,
      sourceUrl = sourceUrl,
      createdAtText = formatCurrentDate(),
      turns = turns,
    )
  }

  private fun splitIntoRawTurns(text: String): List<Pair<Role, String>> {
    if (text.isBlank()) return emptyList()
    val lines = text.split("\n")

    // Check if explicit Q:/A: role prefixes exist outside code fences
    var hasExplicitMarkers = false
    var inFence = false
    for (line in lines) {
      if (FENCE_START.matches(line)) {
        inFence = !inFence
        continue
      }
      if (!inFence && (USER_PREFIX.matches(line) || MODEL_PREFIX.matches(line))) {
        hasExplicitMarkers = true
        break
      }
    }

    if (hasExplicitMarkers) {
      val turns = mutableListOf<Pair<Role, String>>()
      var currentRole: Role? = null
      val buffer = StringBuilder()
      inFence = false

      fun flush() {
        val body = buffer.toString().trim()
        if (body.isNotEmpty()) {
          turns.add((currentRole ?: Role.MODEL) to body)
        }
        buffer.clear()
      }

      for (line in lines) {
        if (FENCE_START.matches(line)) {
          inFence = !inFence
          buffer.appendLine(line)
          continue
        }
        if (!inFence) {
          val uMatch = USER_PREFIX.matchEntire(line)
          if (uMatch != null) {
            flush()
            currentRole = Role.USER
            val remainder = uMatch.groupValues[1].trim()
            if (remainder.isNotEmpty()) buffer.appendLine(remainder)
            continue
          }
          val mMatch = MODEL_PREFIX.matchEntire(line)
          if (mMatch != null) {
            flush()
            currentRole = Role.MODEL
            val remainder = mMatch.groupValues[1].trim()
            if (remainder.isNotEmpty()) buffer.appendLine(remainder)
            continue
          }
          if (HR_SEPARATOR.matches(line)) {
            continue
          }
        }
        buffer.appendLine(line)
      }
      flush()
      if (turns.isNotEmpty()) return turns
    }

    // Check for `---` turn separator outside code fences
    val sections = mutableListOf<String>()
    val buf = StringBuilder()
    inFence = false
    for (line in lines) {
      if (FENCE_START.matches(line)) {
        inFence = !inFence
        buf.appendLine(line)
      } else if (!inFence && HR_SEPARATOR.matches(line)) {
        val part = buf.toString().trim()
        if (part.isNotEmpty()) sections.add(part)
        buf.clear()
      } else {
        buf.appendLine(line)
      }
    }
    val tail = buf.toString().trim()
    if (tail.isNotEmpty()) sections.add(tail)

    if (sections.size >= 2) {
      return sections.mapIndexed { idx, part ->
        val role = if (idx % 2 == 0) Role.USER else Role.MODEL
        role to part
      }
    }

    return listOf(Role.MODEL to text)
  }

  /**
   * Splits Markdown content into atomic ContentBlocks:
   * Fenced Code -> Display Math -> GFM Table -> List -> Quote -> Paragraph.
   */
  fun parseBlocks(markdown: String, turnIndex: Int = 0): List<ContentBlock> {
    if (markdown.isBlank()) return emptyList()
    val lines = markdown.split("\n")
    val blocks = mutableListOf<ContentBlock>()
    var i = 0
    var blockIndex = 0

    fun nextId(): String = "t${turnIndex}_b${blockIndex++}_${UUID.randomUUID().toString().take(4)}"

    while (i < lines.size) {
      val line = lines[i]
      if (line.isBlank()) {
        i++
        continue
      }

      // 0. Standalone Markdown Image (atomic BlockType.IMAGE)
      val imgMatch = STANDALONE_IMAGE_LINE.matchEntire(line)
      if (imgMatch != null) {
        val caption = imgMatch.groupValues[1].trim().takeIf { it.isNotEmpty() }
        val src = imgMatch.groupValues[2].trim()
        blocks.add(
          ContentBlock(
            id = nextId(),
            type = BlockType.IMAGE,
            rawMarkdown = line.trim(),
            imageUri = src,
            imageCaption = caption,
          )
        )
        i++
        continue
      }

      // 1. Fenced code block (atomic)
      val fenceMatch = FENCE_START.matchEntire(line)
      if (fenceMatch != null) {
        val fence = fenceMatch.groupValues[1]
        val fenceChar = fence.first()
        val lang = fenceMatch.groupValues[2].trim().split(Regex("\\s+")).firstOrNull()?.lowercase()?.takeIf { it.isNotBlank() }
        val closeRegex = Regex("""^\s*${Regex.escape(fenceChar.toString())}{${fence.length},}\s*$""")
        val collected = mutableListOf(line)
        i++
        while (i < lines.size) {
          collected.add(lines[i])
          if (closeRegex.matches(lines[i])) {
            i++
            break
          }
          i++
        }
        blocks.add(
          ContentBlock(
            id = nextId(),
            type = BlockType.CODE,
            rawMarkdown = collected.joinToString("\n"),
            language = lang,
          )
        )
        continue
      }

      // 2. Display math block $$ ... $$ or \[ ... \] (atomic)
      val trimmed = line.trim()
      if (trimmed.startsWith("$$") || trimmed.startsWith("""\[""")) {
        val isDollar = trimmed.startsWith("$$")
        val endDelim = if (isDollar) "$$" else """\]"""
        val collected = mutableListOf(line)
        val singleLineClosed = if (isDollar) {
          trimmed.length > 4 && trimmed.endsWith("$$")
        } else {
          trimmed.length > 4 && trimmed.endsWith("""\]""")
        }
        i++
        if (!singleLineClosed) {
          while (i < lines.size) {
            collected.add(lines[i])
            if (lines[i].trim().endsWith(endDelim)) {
              i++
              break
            }
            i++
          }
        }
        blocks.add(
          ContentBlock(
            id = nextId(),
            type = BlockType.MATH,
            rawMarkdown = collected.joinToString("\n"),
          )
        )
        continue
      }

      // 3. GFM Pipe Table (atomic)
      if (i + 1 < lines.size && line.contains("|") && TABLE_SEP.matches(lines[i + 1])) {
        val collected = mutableListOf(line, lines[i + 1])
        i += 2
        while (i < lines.size && lines[i].isNotBlank() && lines[i].contains("|")) {
          collected.add(lines[i])
          i++
        }
        blocks.add(
          ContentBlock(
            id = nextId(),
            type = BlockType.TABLE,
            rawMarkdown = collected.joinToString("\n"),
          )
        )
        continue
      }

      // 4. Blockquote (atomic)
      if (QUOTE_LINE.matches(line)) {
        val collected = mutableListOf<String>()
        while (i < lines.size && QUOTE_LINE.matches(lines[i])) {
          collected.add(lines[i])
          i++
        }
        blocks.add(
          ContentBlock(
            id = nextId(),
            type = BlockType.QUOTE,
            rawMarkdown = collected.joinToString("\n"),
          )
        )
        continue
      }

      // 5. List (atomic)
      if (LIST_LINE.matches(line)) {
        val collected = mutableListOf<String>()
        while (i < lines.size && (LIST_LINE.matches(lines[i]) || (lines[i].startsWith("  ") && lines[i].isNotBlank()))) {
          collected.add(lines[i])
          i++
        }
        blocks.add(
          ContentBlock(
            id = nextId(),
            type = BlockType.LIST,
            rawMarkdown = collected.joinToString("\n"),
          )
        )
        continue
      }

      // 6. Paragraph (split by blank lines or start of structured block)
      val para = mutableListOf<String>()
      while (i < lines.size && lines[i].isNotBlank()) {
        val cur = lines[i]
        val curTrim = cur.trim()
        val startsStructured = FENCE_START.matches(cur) ||
          STANDALONE_IMAGE_LINE.matches(cur) ||
          curTrim.startsWith("$$") ||
          curTrim.startsWith("""\[""") ||
          QUOTE_LINE.matches(cur) ||
          LIST_LINE.matches(cur) ||
          (i + 1 < lines.size && cur.contains("|") && TABLE_SEP.matches(lines[i + 1]))
        if (startsStructured && para.isNotEmpty()) break
        para.add(cur)
        i++
      }
      if (para.isNotEmpty()) {
        blocks.add(
          ContentBlock(
            id = nextId(),
            type = BlockType.PARAGRAPH,
            rawMarkdown = para.joinToString("\n"),
          )
        )
      }
    }

    return blocks
  }

  fun buildSampleDocument(isEnglish: Boolean): ChatDocument {
    val sample = if (isEnglish) {
      """
      Q: Explain how Gaussian integrals relate to energy-mass equivalence and give a concise Kotlin helper.
      A: The Gaussian integral is a cornerstone of probability theory and statistical mechanics. Even when combined with inline notation like ${'$'}E = mc^2${'$'} or constants such as 3.14159, sentence splitting keeps expressions intact.

      $$
      \int_{-\infty}^{\infty} e^{-x^2}\,dx = \sqrt{\pi}
      $$

      | Strategy | Max Height | Cut Accuracy |
      | :--- | :---: | ---: |
      | Single Tiled PNG | <= 10000 px | Lossless |
      | Smart Pagination | 4000 px / page | Block boundary |

      ```kotlin
      fun paginateBlocks(bounds: List<IntRange>, limitPx: Int = 4000): List<IntRange> {
          val pages = mutableListOf<IntRange>()
          var start = 0
          for (block in bounds) {
              if (block.last - start > limitPx && block.first > start) {
                  pages.add(start..block.first)
                  start = block.first
              }
          }
          return pages
      }
      ```

      > Good typography stays quiet so the idea itself carries the weight.
      """.trimIndent()
    } else {
      """
      Q: 简要说明高斯积分的核心形式，并给出一段按块边界防截断分页的 Kotlin 示例。
      A: 高斯积分在概率论与统计物理中非常常见。在文本包含行内公式 ${'$'}E = mc^2${'$'} 与圆周率近似值 3.14159 时，安全拆句引擎会自动保护公式与小数不被误切。

      $$
      \int_{0}^{\infty} e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}
      $$

      | 导出策略 | 触发条件 | 切分方式 |
      | :--- | :---: | ---: |
      | 分片单图合成 | 总高 ≤ 10000 px | 2048 px 分片无损拼接 |
      | 智能防截断分页 | 总高 > 10000 px | 仅在块间隙中点切分 |

      ```kotlin
      fun paginateBlocks(bounds: List<IntRange>, pageMaxPx: Int = 4000): List<IntRange> {
          val pages = mutableListOf<IntRange>()
          var pageStart = 0
          for (block in bounds) {
              if (block.last - pageStart > pageMaxPx && block.first > pageStart) {
                  pages.add(pageStart..block.first)
                  pageStart = block.first
              }
          }
          return pages
      }
      ```

      > 克制的排版不喧宾夺主，让内容本身的逻辑与节奏成为视觉重心。
      """.trimIndent()
    }

    return parseMarkdown(
      rawInput = sample,
      title = if (isEnglish) "Gemini Excerpt" else "Gemini 对话摘录",
    )
  }
}
