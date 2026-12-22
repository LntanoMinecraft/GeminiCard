package com.example.parser

/**
 * Splits a Markdown paragraph into sentences while protecting inline/display LaTeX formulas,
 * inline code spans, URLs, decimal numbers (e.g. 3.14), version numbers (v1.0.0), and common
 * abbreviations from being broken mid-token.
 */
object SentenceSplitter {

  private val PROTECTED_REGEX = Regex(
    pattern = buildString {
      append("""\$\$[\s\S]+?\$\$""") // Display math $$...$$
      append("""|\\\[[\s\S]+?\\\]""") // Display math \[...\]
      append("""|\\\([\s\S]+?\\\)""") // Inline math \(...\)
      append("""|\$(?!\s)(?:\\.|[^$\n])+?(?<!\s)\$""") // Inline math $...$
      append("""|`[^`\n]+`""") // Inline code
      append("""|https?://[^\s)\]>]+""") // URLs
      append("""|\b\d+(?:\.\d+)+\b""") // Decimals and version numbers (3.14, 1.0.0)
      append("""|\b(?:e\.g|i\.e|vs|Dr|Mr|Mrs|Ms|Prof|Inc|Ltd|etc)\.""") // Common abbreviations
    }
  )

  private val SENTENCE_END_REGEX = Regex(
    pattern = """(?<=[。！？；!?\.][”’"'\)\]]{0,2})(?:\s+|$)|(?<=[。！？；][”’"'\)\]]{0,2})"""
  )

  fun split(paragraph: String): List<String> {
    val trimmed = paragraph.trim()
    if (trimmed.isEmpty()) return emptyList()

    val placeholders = mutableListOf<String>()
    val masked = PROTECTED_REGEX.replace(trimmed) { match ->
      val idx = placeholders.size
      placeholders.add(match.value)
      "\uE100${idx}\uE101"
    }

    val rawParts = masked
      .split(SENTENCE_END_REGEX)
      .map { it.trim() }
      .filter { it.isNotEmpty() }

    if (rawParts.isEmpty()) return listOf(trimmed)

    return rawParts.map { part ->
      var restored = part
      for (i in placeholders.indices.reversed()) {
        restored = restored.replace("\uE100${i}\uE101", placeholders[i])
      }
      restored
    }
  }
}
