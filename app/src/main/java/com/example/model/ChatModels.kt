package com.example.model

import com.example.parser.SentenceSplitter
import kotlinx.serialization.Serializable

@Serializable
enum class Role {
  USER,
  MODEL,
}

@Serializable
enum class BlockType {
  PARAGRAPH,
  CODE,
  MATH,
  TABLE,
  LIST,
  QUOTE,
  IMAGE,
}

@Serializable
enum class CardLayout {
  CHAT,
  QUOTE,
}

/**
 * Card canvas theme presets.
 * [isDarkCanvas] explicitly locks fixed templates' light/dark polarity so the app's own
 * dark mode never accidentally inverts a light card canvas.
 * Only [DYNAMIC_AUTO] follows the app's light/dark mode; [CUSTOM] derives polarity from
 * the luminance of [ExportConfig.customCardHex].
 */
@Serializable
enum class ThemePreset(
  val isDarkCanvas: Boolean?,
) {
  DYNAMIC_AUTO(isDarkCanvas = null),
  M3_LIGHT(isDarkCanvas = false),
  M3_DARK(isDarkCanvas = true),
  PAPER(isDarkCanvas = false),
  MONO_DARK(isDarkCanvas = true),
  MIST_EDITORIAL(isDarkCanvas = false),
  WARM_PARCHMENT(isDarkCanvas = false),
  FOREST_INK(isDarkCanvas = true),
  MIDNIGHT_SLATE(isDarkCanvas = true),
  CUSTOM(isDarkCanvas = null),
}

@Serializable
data class ChatDocument(
  val id: String,
  val title: String = "Gemini 对话摘录",
  val originalTitle: String = title,
  val hideTitle: Boolean = false,
  val sourceUrl: String? = null,
  val createdAtText: String,
  val turns: List<ChatTurn>,
) {
  /**
   * 实际用于卡片渲染与导出文件名的生效标题；当开启隐藏或标题留空时返回空串。
   */
  val effectiveTitle: String
    get() = if (hideTitle) "" else title.trim()

  /**
   * 标记用户是否已偏离原始标题（含自定义改名、清空或隐藏），用于决定「恢复默认」可用性及避免误覆盖。
   */
  val isTitleModified: Boolean
    get() = hideTitle || title.trim() != originalTitle.trim()
}

@Serializable
data class ChatTurn(
  val id: String,
  val role: Role,
  val included: Boolean = true,
  val blocks: List<ContentBlock>,
)

@Serializable
data class ContentBlock(
  val id: String,
  val type: BlockType,
  val rawMarkdown: String,
  val language: String? = null,
  val included: Boolean = true,
  val selectedSentences: List<Int>? = null,
  val customText: String? = null,
  val imageUri: String? = null,
  val imageCaption: String? = null,
) {
  /**
   * Resolves the lossless rendered Markdown for this block without ever mutating [rawMarkdown].
   */
  fun effectiveMarkdown(): String {
    if (type == BlockType.IMAGE) {
      val src = imageUri?.takeIf { it.isNotBlank() }
      if (src != null) {
        val alt = imageCaption.orEmpty()
        return "![$alt]($src)"
      }
      return rawMarkdown
    }
    if (!customText.isNullOrBlank()) return customText
    if (type == BlockType.PARAGRAPH && selectedSentences != null) {
      val sentences = SentenceSplitter.split(rawMarkdown)
      val picked = selectedSentences
        .distinct()
        .sorted()
        .mapNotNull { idx -> sentences.getOrNull(idx) }
      if (picked.isNotEmpty()) {
        return picked.joinToString(" ")
      }
    }
    return rawMarkdown
  }
}

fun ChatDocument.visibleBlockStats(hideUserTurns: Boolean): Pair<Int, Int> {
  var visible = 0
  var total = 0
  turns.forEach { turn ->
    if (hideUserTurns && turn.role == Role.USER) return@forEach
    turn.blocks.forEach { block ->
      total++
      if (turn.included && block.included) visible++
    }
  }
  return visible to total
}

/**
 * Returns true when only 1–2 short sentences remain, qualifying for one-tap Quote Card layout.
 */
fun ChatDocument.isShortQuoteCandidate(hideUserTurns: Boolean): Boolean {
  val activeBlocks = turns
    .filter { it.included && !(hideUserTurns && it.role == Role.USER) }
    .flatMap { it.blocks }
    .filter { it.included }

  if (activeBlocks.isEmpty() || activeBlocks.size > 2) return false
  if (activeBlocks.any { it.type == BlockType.CODE || it.type == BlockType.TABLE || it.type == BlockType.IMAGE }) {
    return false
  }

  val combinedText = activeBlocks.joinToString("\n") { it.effectiveMarkdown().trim() }
  if (combinedText.length > 160) return false

  val sentenceCount = activeBlocks.sumOf { block ->
    if (block.type == BlockType.PARAGRAPH) {
      SentenceSplitter.split(block.effectiveMarkdown()).size
    } else {
      1
    }
  }
  return sentenceCount in 1..2
}

/**
 * Returns true when the document currently contains only image blocks (no prompt and no text),
 * e.g. after extracting a standalone Gemini image share link.
 */
fun ChatDocument.isPureImageDocument(): Boolean {
  if (turns.isEmpty()) return false
  val hasActiveUserTurn = turns.any { turn ->
    turn.role == Role.USER && turn.included && turn.blocks.any { it.included }
  }
  if (hasActiveUserTurn) return false

  var hasIncludedImage = false
  for (turn in turns) {
    if (!turn.included) continue
    for (block in turn.blocks) {
      if (!block.included) continue
      if (block.type == BlockType.IMAGE) {
        hasIncludedImage = true
      } else if (block.effectiveMarkdown().isNotBlank()) {
        return false
      }
    }
  }
  return hasIncludedImage
}
