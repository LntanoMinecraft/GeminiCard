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
}

@Serializable
enum class CardLayout {
  CHAT,
  QUOTE,
}

@Serializable
enum class ThemePreset {
  M3_LIGHT,
  M3_DARK,
  PAPER,
  MONO_DARK,
}

@Serializable
data class ChatDocument(
  val id: String,
  val title: String = "Gemini 对话摘录",
  val sourceUrl: String? = null,
  val createdAtText: String,
  val turns: List<ChatTurn>,
)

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
) {
  /**
   * Resolves the lossless rendered Markdown for this block without ever mutating [rawMarkdown].
   */
  fun effectiveMarkdown(): String {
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
  if (activeBlocks.any { it.type == BlockType.CODE || it.type == BlockType.TABLE }) return false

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
