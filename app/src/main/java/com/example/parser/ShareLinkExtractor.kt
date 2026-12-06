package com.example.parser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.example.GeminiCardApp
import com.example.data.CardImageStore
import com.example.model.BlockType
import com.example.model.ChatDocument
import com.example.model.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

sealed interface ShareExtractResult {
  data class Success(val document: ChatDocument) : ShareExtractResult
  data class InvalidShareLink(val url: String) : ShareExtractResult
  data class Failed(val url: String, val reason: String) : ShareExtractResult
}

object ShareLinkExtractor {

  private const val CHROME_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

  /**
   * Unified matcher for all three Gemini share link domains:
   * - https://share.gemini.google/...
   * - https://g.co/gemini/share/...
   * - https://gemini.google.com/share/...
   */
  private val SHARE_URL_REGEX = Regex(
    """https?://(?:share\.gemini\.google/[^\s<>"'\]\)]+|g\.co/gemini/share/[^\s<>"'\]\)]+|gemini\.google\.com/share/[^\s<>"'\]\)]+)""",
    RegexOption.IGNORE_CASE,
  )

  private val PRIVATE_GEMINI_APP_URL_REGEX = Regex(
    """https?://gemini\.google\.com(?:/u/\d+)?/app(?:/[^\s<>"'\]\)]*)?""",
    RegexOption.IGNORE_CASE,
  )

  private val TRAILING_PUNCTUATION = setOf('.', ',', ';', ':', '!', '?', '。', '，', '；', '：', '！', '？', '）', '】', '」')

  private val INVISIBLE_CHARS_REGEX = Regex("""[\u200B-\u200F\u202A-\u202E\u2060-\u2069\uFEFF]""")
  private val UNICODE_HSPACE_REGEX = Regex("""[\u00A0\u1680\u2000-\u200A\u202F\u205F\u3000]""")
  // Only strip Gemini's injected accessibility label when strictly separated by a colon or whitespace/newline
  // so genuine user prompts like "你说的对" / "你说得有道理" / "你说，..." are never altered.
  private val USER_SAY_PREFIX_REGEX = Regex(
    """^(?:[#*>\s]*)(?:你说|You\s+said)(?:[*]*)(?:\s*[:：]\s*|\s+)""",
    RegexOption.IGNORE_CASE,
  )
  private val STANDALONE_USER_SAY_LINE_REGEX = Regex(
    """^(?:[#*>\s]*)(?:你说|You\s+said)(?:[*]*)\s*[:：]?\s*$""",
    RegexOption.IGNORE_CASE,
  )
  private val DUPLICATE_WITH_SPACE_REGEX = Regex("""^([\s\S]{2,}?)(?:\s+\1)+$""")
  private val MARKDOWN_IMAGE_REGEX = Regex("""!\[[^\]]*]\(([^)]+)\)""")
  private val GENERIC_TITLE_REGEX = Regex(
    """^(?:google\s+)?gemini(?:\s*[-—–|·:]\s*.*)?$""",
    RegexOption.IGNORE_CASE,
  )

  private val json = Json { ignoreUnknownKeys = true }

  @Serializable
  private data class ExtractedPayload(
    val title: String = "",
    val turns: List<ExtractedTurn> = emptyList(),
  )

  @Serializable
  private data class ExtractedTurn(
    val role: String,
    val markdown: String,
    val fromQueryContainer: Boolean = false,
  )

  fun normalizeUnicodeText(input: String): String {
    return input
      .replace("\r\n", "\n")
      .replace("\r", "\n")
      .replace(INVISIBLE_CHARS_REGEX, "")
      .replace(UNICODE_HSPACE_REGEX, " ")
  }

  fun extractShareUrl(text: String?): String? {
    if (text.isNullOrBlank()) return null
    val raw = SHARE_URL_REGEX.find(text)?.value ?: return null
    return raw.trimEnd { it in TRAILING_PUNCTUATION }
  }

  /**
   * Returns the share URL when [text] is a Gemini share link (or a short share caption containing one),
   * preventing share links from ever being rendered directly as plain text or quote cards.
   */
  fun extractStandaloneShareUrl(text: String?): String? {
    val url = extractShareUrl(text) ?: return null
    val remaining = text.orEmpty().replace(url, "").trim()
    val looksLikeFullTranscript = remaining.length > 260 || remaining.contains("```")
    return if (looksLikeFullTranscript) null else url
  }

  fun extractPrivateAppUrl(text: String?): String? {
    if (text.isNullOrBlank()) return null
    val raw = PRIVATE_GEMINI_APP_URL_REGEX.find(text)?.value ?: return null
    return raw.trimEnd { it in TRAILING_PUNCTUATION }
  }

  fun extractStandalonePrivateAppUrl(text: String?): String? {
    val url = extractPrivateAppUrl(text) ?: return null
    val remaining = text.orEmpty().replace(url, "").trim()
    val looksLikeFullTranscript = remaining.length > 260 || remaining.contains("```")
    return if (looksLikeFullTranscript) null else url
  }

  fun isHttpOrHttpsUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    return url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
  }

  fun isPrivateGeminiAppUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    return PRIVATE_GEMINI_APP_URL_REGEX.containsMatchIn(url.trim())
  }

  /**
   * Returns true when a redirected URL has landed on gemini.google.com without a `/share/` path
   * (e.g. `/app/...` or blank home `/`), meaning the share link is private, expired, or invalid.
   */
  fun isRedirectedAwayFromShare(url: String?): Boolean {
    if (!isHttpOrHttpsUrl(url)) return false
    val uri = runCatching { URI(url!!.trim()) }.getOrNull() ?: return false
    val host = uri.host?.lowercase().orEmpty()
    val path = uri.path?.lowercase().orEmpty()
    if (host == "gemini.google.com") {
      return !path.contains("/share/")
    }
    return false
  }

  /**
   * Returns true when the page is currently on a Google consent or account sign-in gate
   * where user interaction in the visible sheet is required.
   */
  fun isGateRedirectUrl(url: String?): Boolean {
    if (!isHttpOrHttpsUrl(url)) return false
    val uri = runCatching { URI(url!!.trim()) }.getOrNull() ?: return false
    val host = uri.host?.lowercase().orEmpty()
    return host == "consent.google.com" ||
      host.endsWith(".consent.google.com") ||
      host == "accounts.google.com" ||
      host.endsWith(".accounts.google.com")
  }

  /**
   * Strips invisible Unicode/bidi chars, normalizes non-breaking/fullwidth spaces,
   * optionally removes Gemini's injected accessibility speaker prefix ("你说" / "You said")
   * when falling back outside `.query-text`, and collapses exact duplicated prompt text
   * (e.g. `A + whitespace + A`, `A + A + A`, `A + A`, or duplicated line blocks)
   * while preserving attached markdown images and genuine user prompts like "你说的对".
   */
  fun cleanUserPromptText(
    raw: String,
    stripInjectedSpeakerLabel: Boolean = true,
  ): String {
    val normalized = normalizeUnicodeText(raw).trim()
    if (normalized.isEmpty()) return ""

    val imagesFirst = normalized.startsWith("![")
    val images = mutableListOf<String>()
    val textOnly = MARKDOWN_IMAGE_REGEX.replace(normalized) { match ->
      images.add(match.value)
      ""
    }.trim()

    var cleaned = if (stripInjectedSpeakerLabel) {
      val rawLines = textOnly.split("\n").map { it.trim() }
      val nonEmptyLines = rawLines.filter { it.isNotEmpty() }
      val hasNonLabelLine = nonEmptyLines.any { !STANDALONE_USER_SAY_LINE_REGEX.matches(it) }
      if (hasNonLabelLine) {
        rawLines.filterNot { STANDALONE_USER_SAY_LINE_REGEX.matches(it) }.joinToString("\n").trim()
      } else {
        textOnly
      }
    } else {
      textOnly
    }

    repeat(3) {
      val step1 = collapseDuplicateString(cleaned)
      val step2 = if (stripInjectedSpeakerLabel) stripUserPrefix(step1) else step1
      val step3 = collapseDuplicateString(step2)
      val step4 = if (stripInjectedSpeakerLabel) stripUserPrefix(step3) else step3
      if (step4 == cleaned) return@repeat
      cleaned = step4
    }

    return when {
      cleaned.isNotEmpty() && images.isNotEmpty() -> {
        if (imagesFirst) {
          images.joinToString("\n\n") + "\n\n" + cleaned
        } else {
          cleaned + "\n\n" + images.joinToString("\n\n")
        }
      }
      cleaned.isNotEmpty() -> cleaned
      images.isNotEmpty() -> images.joinToString("\n\n")
      else -> ""
    }
  }

  private fun stripUserPrefix(input: String): String {
    var result = input.trim()
    repeat(4) {
      val next = USER_SAY_PREFIX_REGEX.replaceFirst(result, "").trim()
      if (next == result) return result
      result = next
    }
    return result
  }

  private fun collapseDuplicateString(input: String): String {
    val trimmed = input.trim()
    if (trimmed.length < 2) return trimmed

    // Case 1: Line-block exact repeat `[L1..Ln, L1..Ln, ...]` (2x, 3x, etc.)
    val nonEmptyLines = trimmed.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
    if (nonEmptyLines.size >= 2) {
      for (chunkSize in 1..(nonEmptyLines.size / 2)) {
        if (nonEmptyLines.size % chunkSize != 0) continue
        val firstChunk = nonEmptyLines.subList(0, chunkSize)
        if (firstChunk.joinToString("\n").length < 2) continue
        var allMatch = true
        var offset = chunkSize
        while (offset < nonEmptyLines.size) {
          if (nonEmptyLines.subList(offset, offset + chunkSize) != firstChunk) {
            allMatch = false
            break
          }
          offset += chunkSize
        }
        if (allMatch) {
          return firstChunk.joinToString("\n").trim()
        }
      }
    }

    // Case 2: `A + whitespace + A` (2x, 3x, etc.)
    val spacedMatch = DUPLICATE_WITH_SPACE_REGEX.matchEntire(trimmed)
    if (spacedMatch != null) {
      return spacedMatch.groupValues[1].trim()
    }

    // Case 3: Exact consecutive duplicate `A + A` without separating whitespace (half >= 2 to protect words like "谢谢")
    if (trimmed.length >= 4 && trimmed.length % 2 == 0) {
      val half = trimmed.length / 2
      val first = trimmed.substring(0, half)
      val second = trimmed.substring(half)
      if (first == second) {
        return first.trim()
      }
    }

    return trimmed
  }

  fun isGenericGeminiTitle(rawTitle: String?): Boolean {
    val t = normalizeUnicodeText(rawTitle.orEmpty())
      .replace(Regex("""\s+"""), " ")
      .trim()
    if (t.isEmpty()) return true
    if (t.contains("Google AI", ignoreCase = true)) return true
    if (t.contains("直接体验", ignoreCase = true)) return true
    if (t.contains("体验 Google", ignoreCase = true)) return true
    if (t.equals("Gemini", ignoreCase = true) ||
      t.equals("Google Gemini", ignoreCase = true) ||
      t.equals("Gemini AI", ignoreCase = true)
    ) {
      return true
    }
    if (GENERIC_TITLE_REGEX.matches(t) && (
        t.contains("黑科技", ignoreCase = true) ||
          t.contains("AI", ignoreCase = true) ||
          t.contains("chat", ignoreCase = true) ||
          t.contains("direct", ignoreCase = true) ||
          t.length <= 18
      )
    ) {
      return true
    }
    return false
  }

  fun resolveDocumentTitle(
    rawTitle: String?,
    turns: List<Pair<Role, String>>,
    fallbackTitle: String,
  ): String {
    val cleanedRaw = normalizeUnicodeText(rawTitle.orEmpty())
      .replace(Regex("""\s+"""), " ")
      .replace(Regex("""\s*[-—–|]\s*(?:Google\s+)?Gemini\s*$""", RegexOption.IGNORE_CASE), "")
      .trim()

    if (!isGenericGeminiTitle(cleanedRaw)) {
      return cleanedRaw
    }

    val firstUserText = turns
      .firstOrNull { it.first == Role.USER }
      ?.second
      ?.let { MARKDOWN_IMAGE_REGEX.replace(it, " ") }
      ?.replace(Regex("""\s+"""), " ")
      ?.trim()
      .orEmpty()

    if (firstUserText.isNotEmpty()) {
      return firstUserText.take(18).trimEnd()
    }

    val cleanFallback = normalizeUnicodeText(fallbackTitle).trim()
    if (!isGenericGeminiTitle(cleanFallback)) {
      return cleanFallback
    }

    return "Gemini 对话摘录"
  }

  /**
   * Parses the JSON emitted by [POLLING_EXTRACTION_SCRIPT] or [MANUAL_EXTRACT_NOW_SCRIPT] into a [ChatDocument],
   * returning null if no meaningful conversation body (> 20 chars, or containing inline images) was extracted.
   */
  fun parseExtractedJson(
    payloadJson: String,
    sourceUrl: String,
    fallbackTitle: String,
  ): ChatDocument? {
    val cleaned = payloadJson.trim()
    val parsed = runCatching { json.decodeFromString<ExtractedPayload>(cleaned) }.getOrNull()
      ?: return null

    val pairs = parsed.turns
      .map { turn ->
        val role = if (turn.role.equals("USER", ignoreCase = true)) Role.USER else Role.MODEL
        val md = if (role == Role.USER) {
          cleanUserPromptText(
            raw = turn.markdown,
            stripInjectedSpeakerLabel = !turn.fromQueryContainer,
          )
        } else {
          normalizeUnicodeText(turn.markdown).trim()
        }
        role to md
      }
      .filter { (_, md) -> md.isNotBlank() }

    val totalBodyChars = pairs.sumOf { (_, md) ->
      MARKDOWN_IMAGE_REGEX.replace(md, "").trim().length
    }
    val hasContentImages = pairs.any { (_, md) -> MARKDOWN_IMAGE_REGEX.containsMatchIn(md) }
    if (pairs.isEmpty() || (totalBodyChars <= 20 && !hasContentImages)) return null

    val resolvedTitle = resolveDocumentTitle(
      rawTitle = parsed.title,
      turns = pairs,
      fallbackTitle = fallbackTitle,
    )

    return MarkdownBlockParser.fromExtractedTurns(
      extractedTurns = pairs,
      title = resolvedTitle,
      sourceUrl = sourceUrl,
      sanitizeUserSpeakerLabel = false,
    )
  }

  /**
   * Localizes extracted images (both Base64 `data:image/...` URIs and cross-origin `https://` URLs)
   * on Dispatchers.IO into `cacheDir/card_images/` via [CardImageStore] (carrying WebView session
   * cookies + standard mobile Chrome UA) so both live WebView previews and offline PNG export render
   * Gemini creations reliably without CORS issues.
   */
  suspend fun localizeImagesInDocument(
    context: Context,
    doc: ChatDocument,
    refererUrl: String = "https://gemini.google.com/",
  ): ChatDocument = withContext(Dispatchers.IO) {
    val candidateSources = linkedSetOf<String>()
    doc.turns.forEach { turn ->
      turn.blocks.forEach { block ->
        if (block.type == BlockType.IMAGE) {
          val uri = block.imageUri?.trim().orEmpty()
          if (uri.startsWith("data:image/", ignoreCase = true) ||
            uri.startsWith("https://", ignoreCase = true) ||
            uri.startsWith("http://", ignoreCase = true)
          ) {
            candidateSources.add(uri)
          }
        } else {
          MARKDOWN_IMAGE_REGEX.findAll(block.rawMarkdown).forEach { match ->
            val src = match.groupValues[1].trim()
            if (src.startsWith("data:image/", ignoreCase = true) ||
              src.startsWith("https://", ignoreCase = true) ||
              src.startsWith("http://", ignoreCase = true)
            ) {
              candidateSources.add(src)
            }
          }
        }
      }
    }
    if (candidateSources.isEmpty()) return@withContext doc

    val savedLocalMap = mutableMapOf<String, String>()
    val skippedSmallUrls = mutableSetOf<String>()

    for (src in candidateSources) {
      val outcome = if (src.startsWith("data:image/", ignoreCase = true)) {
        CardImageStore.saveDataUriToCache(context, src)
      } else {
        CardImageStore.downloadRemoteImageToCache(
          context = context,
          imgUrl = src,
          refererUrl = refererUrl,
        )
      }
      when (outcome) {
        is CardImageStore.ImageSaveOutcome.Saved -> savedLocalMap[src] = outcome.localFilePath
        CardImageStore.ImageSaveOutcome.TooSmallIcon -> skippedSmallUrls.add(src)
        CardImageStore.ImageSaveOutcome.Failed -> Unit
      }
    }

    if (savedLocalMap.isEmpty() && skippedSmallUrls.isEmpty()) return@withContext doc

    val updatedTurns = doc.turns.mapNotNull { turn ->
      val updatedBlocks = turn.blocks.mapNotNull { block ->
        if (block.type == BlockType.IMAGE) {
          val uri = block.imageUri?.trim().orEmpty()
          when {
            uri in skippedSmallUrls -> null
            uri in savedLocalMap -> {
              val localPath = savedLocalMap[uri]!!
              val alt = block.imageCaption.orEmpty()
              block.copy(
                imageUri = localPath,
                rawMarkdown = "![$alt]($localPath)",
              )
            }
            else -> block
          }
        } else {
          val updatedMd = MARKDOWN_IMAGE_REGEX.replace(block.rawMarkdown) { match ->
            val src = match.groupValues[1].trim()
            when {
              src in skippedSmallUrls -> ""
              src in savedLocalMap -> {
                val webSrc = CardImageStore.toWebViewSrc(context, savedLocalMap[src]) ?: src
                "![]($webSrc)"
              }
              else -> match.value
            }
          }.trim()
          if (updatedMd.isEmpty()) null else block.copy(rawMarkdown = updatedMd)
        }
      }
      if (updatedBlocks.isEmpty()) null else turn.copy(blocks = updatedBlocks)
    }

    if (updatedTurns.isEmpty()) doc else doc.copy(turns = updatedTurns)
  }

  @Suppress("DEPRECATION")
  @SuppressLint("SetJavaScriptEnabled")
  fun configureExtractorWebView(webView: WebView) {
    webView.settings.apply {
      javaScriptEnabled = true
      domStorageEnabled = true
      databaseEnabled = true
      useWideViewPort = true
      loadWithOverviewMode = true
      javaScriptCanOpenWindowsAutomatically = true
      setSupportMultipleWindows(true)
      loadsImagesAutomatically = true
      blockNetworkImage = false
      mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
      cacheMode = WebSettings.LOAD_DEFAULT
      val defaultUa = userAgentString.orEmpty()
      val normalizedUa = if (defaultUa.isNotBlank()) {
        defaultUa.replace("; wv", "")
      } else {
        CHROME_MOBILE_UA
      }
      userAgentString = normalizedUa
      CardImageStore.activeWebViewUserAgent = normalizedUa
    }
    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(webView, true)
  }

  /**
   * Captures `target="_blank"` / `window.open(...)` popups (such as Gemini's Sign-In button)
   * via a temporary WebView and redirects them back into [parentWebView].
   */
  fun createPopupRedirectWebChromeClient(
    parentWebView: WebView,
    onUrlChanged: ((String) -> Unit)? = null,
  ): WebChromeClient = object : WebChromeClient() {
    override fun onCreateWindow(
      view: WebView?,
      isDialog: Boolean,
      isUserGesture: Boolean,
      resultMsg: Message?,
    ): Boolean {
      val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
      val ctx = view?.context ?: parentWebView.context
      val tempWebView = WebView(ctx).apply {
        var handled = false
        val destroySelf = Runnable {
          if (!handled) {
            handled = true
          }
          stopLoading()
          destroy()
        }
        postDelayed(destroySelf, 10_000L)

        fun redirectToParent(targetUrl: String?): Boolean {
          if (handled) return true
          if (isHttpOrHttpsUrl(targetUrl)) {
            handled = true
            removeCallbacks(destroySelf)
            val resolved = targetUrl!!
            parentWebView.post {
              onUrlChanged?.invoke(resolved)
              parentWebView.loadUrl(resolved)
            }
            post {
              stopLoading()
              destroy()
            }
          }
          return true
        }

        webViewClient = object : WebViewClient() {
          override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
          ): Boolean = redirectToParent(request?.url?.toString())

          override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            redirectToParent(url)
          }
        }
      }
      transport.webView = tempWebView
      resultMsg.sendToTarget()
      return true
    }
  }

  /**
   * Bridge exposed to both the hidden polling WebView and the visible fallback sheet WebView.
   */
  class ExtractorBridge(
    private val onPayload: (String) -> Unit,
    private val onError: (String) -> Unit,
  ) {
    @JavascriptInterface
    fun onExtracted(jsonPayload: String) {
      onPayload(jsonPayload)
    }

    @JavascriptInterface
    fun onFailed(message: String) {
      onError(message)
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  suspend fun extractFromUrl(
    context: Context,
    url: String,
    fallbackTitle: String,
  ): ShareExtractResult {
    if (isPrivateGeminiAppUrl(url)) {
      return ShareExtractResult.InvalidShareLink(url)
    }
    val rawResult = extractFromWebViewOnMain(context, url, fallbackTitle)
    return when (rawResult) {
      is ShareExtractResult.Success -> {
        val referer = rawResult.document.sourceUrl?.takeIf { isHttpOrHttpsUrl(it) } ?: url
        val localizedDoc = localizeImagesInDocument(context, rawResult.document, refererUrl = referer)
        ShareExtractResult.Success(localizedDoc)
      }
      is ShareExtractResult.InvalidShareLink -> rawResult
      is ShareExtractResult.Failed -> rawResult
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  private suspend fun extractFromWebViewOnMain(
    context: Context,
    url: String,
    fallbackTitle: String,
  ): ShareExtractResult = withContext(Dispatchers.Main) {
    if (!isHttpOrHttpsUrl(url)) {
      return@withContext ShareExtractResult.Failed(url, "Invalid URL scheme")
    }
    if (isPrivateGeminiAppUrl(url)) {
      return@withContext ShareExtractResult.InvalidShareLink(url)
    }

    suspendCancellableCoroutine<ShareExtractResult> { cont ->
      val mainHandler = Handler(Looper.getMainLooper())
      val activity: Activity? = (context as? Activity) ?: GeminiCardApp.currentActivity()
      val contentRoot: ViewGroup? = activity?.findViewById(android.R.id.content)
      val hostContext = activity ?: context.applicationContext

      val density = hostContext.resources.displayMetrics.density
      val minWidthPx = (390f * density).roundToInt()
      val minHeightPx = (844f * density).roundToInt()
      val targetWidthPx = max(minWidthPx, contentRoot?.width ?: 0)
      val targetHeightPx = max(minHeightPx, contentRoot?.height ?: 0)

      // Mount into visible container with alpha=0f and non-interactive touch passthrough
      // so Chromium does not throttle timers or Angular lazy-loaded turn rendering.
      var passthroughHost: PassthroughWebViewHost? = null
      var webView: WebView? = WebView(hostContext)
      var lastLoadedUrl: String = url
      var finished = false
      var invalidRedirectCheck: Runnable? = null
      var gateFallbackCheck: Runnable? = null

      fun currentFinalUrl(): String {
        val liveUrl = runCatching { webView?.url }.getOrNull()
        return when {
          isHttpOrHttpsUrl(liveUrl) -> liveUrl!!
          isHttpOrHttpsUrl(lastLoadedUrl) -> lastLoadedUrl
          else -> url
        }
      }

      fun cleanup() {
        mainHandler.removeCallbacksAndMessages(null)
        webView?.let { wv ->
          wv.stopLoading()
          wv.removeJavascriptInterface("ShareExtractorBridge")
          (wv.parent as? ViewGroup)?.removeView(wv)
          wv.destroy()
        }
        webView = null
        passthroughHost?.let { host ->
          (host.parent as? ViewGroup)?.removeView(host)
        }
        passthroughHost = null
      }

      fun finish(result: ShareExtractResult) {
        if (finished) return
        finished = true
        cleanup()
        if (cont.isActive) cont.resume(result)
      }

      fun inspectRedirectState(candidateUrl: String?) {
        if (finished || !isHttpOrHttpsUrl(candidateUrl)) return
        val resolved = candidateUrl!!
        lastLoadedUrl = resolved

        invalidRedirectCheck?.let { mainHandler.removeCallbacks(it) }
        invalidRedirectCheck = null
        gateFallbackCheck?.let { mainHandler.removeCallbacks(it) }
        gateFallbackCheck = null

        if (isRedirectedAwayFromShare(resolved)) {
          val check = Runnable {
            val finalUrl = currentFinalUrl()
            if (!finished && isRedirectedAwayFromShare(finalUrl)) {
              finish(ShareExtractResult.InvalidShareLink(finalUrl))
            }
          }
          invalidRedirectCheck = check
          mainHandler.postDelayed(check, 500L)
        } else if (isGateRedirectUrl(resolved)) {
          val check = Runnable {
            val finalUrl = currentFinalUrl()
            if (!finished && isGateRedirectUrl(finalUrl)) {
              finish(ShareExtractResult.Failed(finalUrl, "Consent or sign-in required"))
            }
          }
          gateFallbackCheck = check
          mainHandler.postDelayed(check, 2_800L)
        }
      }

      val timeoutRunnable = Runnable {
        val finalUrl = currentFinalUrl()
        if (isRedirectedAwayFromShare(finalUrl)) {
          finish(ShareExtractResult.InvalidShareLink(finalUrl))
        } else {
          finish(ShareExtractResult.Failed(finalUrl, "Timeout waiting for conversation turns"))
        }
      }
      mainHandler.postDelayed(timeoutRunnable, 15_500L)

      cont.invokeOnCancellation {
        mainHandler.post { cleanup() }
      }

      val bridge = ExtractorBridge(
        onPayload = { payloadJson ->
          mainHandler.post {
            val finalUrl = currentFinalUrl()
            val doc = parseExtractedJson(payloadJson, finalUrl, fallbackTitle)
            if (doc == null) {
              if (isRedirectedAwayFromShare(finalUrl)) {
                finish(ShareExtractResult.InvalidShareLink(finalUrl))
              } else {
                finish(ShareExtractResult.Failed(finalUrl, "No conversation turns found"))
              }
            } else {
              finish(ShareExtractResult.Success(doc))
            }
          }
        },
        onError = { err ->
          mainHandler.post {
            val finalUrl = currentFinalUrl()
            if (isRedirectedAwayFromShare(finalUrl)) {
              finish(ShareExtractResult.InvalidShareLink(finalUrl))
            } else {
              finish(ShareExtractResult.Failed(finalUrl, err))
            }
          }
        }
      )

      val wv = webView ?: return@suspendCancellableCoroutine
      wv.visibility = View.VISIBLE
      wv.isClickable = false
      wv.isFocusable = false
      wv.isFocusableInTouchMode = false
      configureExtractorWebView(wv)

      if (contentRoot != null) {
        val host = PassthroughWebViewHost(hostContext).apply {
          visibility = View.VISIBLE
          alpha = 0f
          isClickable = false
          isFocusable = false
          isFocusableInTouchMode = false
          layoutParams = FrameLayout.LayoutParams(targetWidthPx, targetHeightPx)
        }
        host.addView(
          wv,
          FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
          )
        )
        contentRoot.addView(host)
        passthroughHost = host
      } else {
        val wSpec = View.MeasureSpec.makeMeasureSpec(targetWidthPx, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(targetHeightPx, View.MeasureSpec.EXACTLY)
        wv.measure(wSpec, hSpec)
        wv.layout(0, 0, targetWidthPx, targetHeightPx)
      }

      wv.addJavascriptInterface(bridge, "ShareExtractorBridge")
      wv.webChromeClient = createPopupRedirectWebChromeClient(
        parentWebView = wv,
        onUrlChanged = { nextUrl -> inspectRedirectState(nextUrl) },
      )
      wv.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(
          view: WebView?,
          request: WebResourceRequest?,
        ): Boolean {
          val target = request?.url?.toString()
          return if (isHttpOrHttpsUrl(target)) {
            if (!target.isNullOrBlank()) {
              lastLoadedUrl = target
            }
            false
          } else {
            true
          }
        }

        override fun onPageStarted(view: WebView?, startedUrl: String?, favicon: Bitmap?) {
          super.onPageStarted(view, startedUrl, favicon)
          if (isHttpOrHttpsUrl(startedUrl)) {
            lastLoadedUrl = startedUrl!!
          }
        }

        override fun doUpdateVisitedHistory(view: WebView?, updatedUrl: String?, isReload: Boolean) {
          super.doUpdateVisitedHistory(view, updatedUrl, isReload)
          inspectRedirectState(updatedUrl)
        }

        override fun onPageFinished(view: WebView?, loadedUrl: String?) {
          super.onPageFinished(view, loadedUrl)
          if (loadedUrl.isNullOrBlank() || loadedUrl == "about:blank") return
          inspectRedirectState(loadedUrl)
          if (!finished && !isRedirectedAwayFromShare(loadedUrl) && !isGateRedirectUrl(loadedUrl)) {
            view?.evaluateJavascript(POLLING_EXTRACTION_SCRIPT, null)
          }
        }

        override fun onReceivedError(
          view: WebView?,
          request: WebResourceRequest?,
          error: WebResourceError?,
        ) {
          if (request?.isForMainFrame == true) {
            finish(
              ShareExtractResult.Failed(
                currentFinalUrl(),
                error?.description?.toString() ?: "Network error",
              )
            )
          }
        }
      }
      wv.loadUrl(url)
    }
  }

  private class PassthroughWebViewHost(context: Context) : FrameLayout(context) {
    override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean = false
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean = false
  }

  /**
   * Shared DOM extraction core:
   * - Recursive open shadowRoot traversal & composed ancestry deduplication
   * - Live computedStyle visibility filtering (strips sr-only / visually-hidden / display:none / aria-hidden)
   * - Clean USER prompt extraction (reads ONLY single visible .query-text / .query-text-line,
   *   normalizes Unicode invisible/NBSP chars, strips "你说"/"You said" & folds duplicate halves)
   * - Content image extraction including <button>-wrapped and file-preview-chip attachments,
   *   excluding avatars & < 64x64 UI icons, inlining via canvas / fetch with HTTPS fallback
   */
  private const val SHARED_EXTRACTOR_CORE_JS = """
    var SKIP_TAGS = {
      script: 1, style: 1, noscript: 1, nav: 1, header: 1, footer: 1,
      aside: 1, svg: 1, form: 1, input: 1, textarea: 1, select: 1, iframe: 1,
      "mat-icon": 1, "mat-toolbar": 1, "bard-sidenav": 1, "share-footer": 1,
      "feedback-buttons": 1, "message-actions": 1, "tts-control": 1, "response-footer": 1,
      "bard-avatar": 1
    };

    var HIDDEN_SELECTOR = ".cdk-visually-hidden, .visually-hidden, .sr-only, .screen-reader-only, [aria-hidden='true'], [hidden], button, mat-icon, script, style";

    var BOILERPLATE_PATTERNS = [
      /Gemini\s*显示的信息/i,
      /Gemini\s*可能会显示不准确/i,
      /Gemini\s*can\s*make\s*mistakes/i,
      /Gemini\s*may\s*display\s*inaccurate/i,
      /Your\s*privacy\s*(&|and)\s*Gemini/i,
      /您的隐私权和\s*Gemini/i,
      /打开\s*Gemini/i,
      /Open\s+in\s+Gemini/i,
      /Try\s+Gemini/i,
      /Continue\s+this\s+conversation/i,
      /继续对话/i,
      /^\s*Sign\s+in\s*$/i,
      /^\s*登录\s*$/i,
      /^\s*(Privacy|Terms|隐私权|条款|举报法律问题|Report legal issue)\s*$/i,
      /^\s*(Created with|使用以下工具创建|Shared via Gemini)\b/i
    ];

    function normalizeUnicodeJs(str) {
      return String(str || "")
        .replace(/\r\n/g, "\n")
        .replace(/\r/g, "\n")
        .replace(/[\u200B-\u200F\u202A-\u202E\u2060-\u2069\uFEFF]/g, "")
        .replace(/[\u00A0\u1680\u2000-\u200A\u202F\u205F\u3000]/g, " ");
    }

    function isBoilerplateText(text) {
      var trimmed = normalizeUnicodeJs(text).trim();
      if (!trimmed) return true;
      for (var i = 0; i < BOILERPLATE_PATTERNS.length; i++) {
        if (BOILERPLATE_PATTERNS[i].test(trimmed)) return true;
      }
      return false;
    }

    function isExcludedChromeElement(el) {
      if (!el || el.nodeType !== 1) return false;
      var tag = el.tagName.toLowerCase();
      if (SKIP_TAGS[tag]) return true;
      if (el.getAttribute("aria-hidden") === "true" || el.hasAttribute("hidden")) return true;
      var role = (el.getAttribute("role") || "").toLowerCase();
      if (role === "navigation" || role === "banner" || role === "contentinfo" || role === "dialog" || role === "toolbar") {
        return true;
      }
      var cls = String(el.className || "").toLowerCase();
      if (
        cls.indexOf("cdk-visually-hidden") !== -1 ||
        cls.indexOf("visually-hidden") !== -1 ||
        cls.indexOf("sr-only") !== -1 ||
        cls.indexOf("screen-reader") !== -1 ||
        cls.indexOf("disclaimer") !== -1 ||
        cls.indexOf("footer") !== -1 ||
        cls.indexOf("navbar") !== -1 ||
        cls.indexOf("top-bar") !== -1 ||
        cls.indexOf("action-bar") !== -1 ||
        cls.indexOf("cookie") !== -1
      ) {
        return true;
      }
      return false;
    }

    var SPEAKER_LABEL_ONLY_RE = /^(?:你说|You\s+said)\s*[:：]?$/i;
    var BLOCK_LINE_TAGS = {
      p: 1, div: 1, li: 1, h1: 1, h2: 1, h3: 1, h4: 1, h5: 1, h6: 1,
      section: 1, article: 1, blockquote: 1, dt: 1, dd: 1
    };

    function isVisuallyHiddenLive(el) {
      if (!el || el.nodeType !== 1) return false;
      if (isExcludedChromeElement(el)) return true;
      var tag = el.tagName.toLowerCase();
      if (tag === "button") return true;
      var cls = String(el.className || "").toLowerCase();
      if (
        cls.indexOf("visually_hidden") !== -1 ||
        cls.indexOf("sr_only") !== -1 ||
        cls.indexOf("a11y-hidden") !== -1 ||
        cls.indexOf("offscreen") !== -1
      ) {
        return true;
      }
      try {
        var cs = window.getComputedStyle(el);
        if (cs) {
          if (cs.display === "none" || cs.visibility === "hidden" || cs.visibility === "collapse") return true;
          if (parseFloat(cs.opacity) === 0) return true;
          if (parseFloat(cs.fontSize) === 0) return true;
          var clip = (cs.clip || "").replace(/\s+/g, "");
          if (clip === "rect(0px,0px,0px,0px)" || clip === "rect(1px,1px,1px,1px)" || clip === "rect(0,0,0,0)") return true;
          var clipPath = (cs.clipPath || "").toLowerCase();
          if (clipPath.indexOf("inset(50%") !== -1 || clipPath.indexOf("inset(100%") !== -1 || clipPath === "polygon(0px 0px, 0px 0px, 0px 0px)") {
            return true;
          }
          var w = parseFloat(cs.width);
          var h = parseFloat(cs.height);
          var ov = cs.overflow || "";
          var ovX = cs.overflowX || "";
          var ovY = cs.overflowY || "";
          var clipsOverflow = ov === "hidden" || ov === "clip" || ovX === "hidden" || ovX === "clip" || ovY === "hidden" || ovY === "clip";
          if (!isNaN(w) && !isNaN(h) && w <= 2 && h <= 2 && clipsOverflow) return true;
          var isPositioned = cs.position === "absolute" || cs.position === "fixed";
          if (isPositioned && el.getBoundingClientRect) {
            var rect = el.getBoundingClientRect();
            if ((rect.width <= 2 && rect.height <= 2) || rect.right <= -500) return true;
          }
        }
      } catch (e) {}
      return false;
    }

    function isHiddenInTree(el, stopAt) {
      var cur = el;
      while (cur && cur !== stopAt && cur !== document.body && cur !== document.documentElement) {
        if (cur.nodeType === 1 && isVisuallyHiddenLive(cur)) return true;
        cur = cur.parentNode || cur.host || null;
      }
      if (el && el.nodeType === 1 && el.getBoundingClientRect) {
        try {
          var r = el.getBoundingClientRect();
          if (r.width === 0 && r.height === 0 && el.offsetParent === null) {
            var cs2 = window.getComputedStyle(el);
            if (cs2 && cs2.position !== "fixed" && cs2.display !== "contents") return true;
          }
        } catch (e) {}
      }
      return false;
    }

    function isStandaloneSpeakerLabelEl(node, root) {
      if (!node || node === root || node.nodeType !== 1) return false;
      var tag = node.tagName.toLowerCase();
      var cls = String(node.className || "").toLowerCase();
      if (cls.indexOf("query-text-line") !== -1) return false;
      var ownText = normalizeUnicodeJs(node.textContent || "").trim();
      if (!SPEAKER_LABEL_ONLY_RE.test(ownText)) return false;
      if (/^h[1-6]$/.test(tag) || tag === "label") return true;
      if (/(?:hidden|sr-only|screen-reader|a11y|speaker|author|role|prefix|header|title|visually)/.test(cls)) return true;
      var rootText = normalizeUnicodeJs(root.textContent || "").trim();
      return rootText.length > ownText.length;
    }

    function queryAllDeep(root, selector) {
      var results = [];
      var seenResults = new Set();
      var visitedScopes = new Set();

      function walkScope(scope) {
        if (!scope || visitedScopes.has(scope)) return;
        visitedScopes.add(scope);
        if (scope.querySelectorAll) {
          try {
            var matched = scope.querySelectorAll(selector);
            for (var i = 0; i < matched.length; i++) {
              if (!seenResults.has(matched[i])) {
                seenResults.add(matched[i]);
                results.push(matched[i]);
              }
            }
          } catch (e) {}
          try {
            var allEls = scope.querySelectorAll("*");
            for (var j = 0; j < allEls.length; j++) {
              if (allEls[j].shadowRoot) {
                walkScope(allEls[j].shadowRoot);
              }
            }
          } catch (e) {}
        }
      }

      walkScope(root);
      return results;
    }

    function isDescendantDeep(ancestor, node) {
      if (!ancestor || !node) return false;
      if (ancestor === node) return true;
      if (ancestor.contains && ancestor.contains(node)) return true;
      var cur = node;
      while (cur) {
        if (cur === ancestor) return true;
        if (cur.parentNode) {
          cur = cur.parentNode;
        } else if (cur.host) {
          cur = cur.host;
        } else {
          break;
        }
      }
      return false;
    }

    function filterTopLevelNodes(nodes) {
      var dedup = [];
      var seen = new Set();
      for (var i = 0; i < nodes.length; i++) {
        var el = nodes[i];
        if (!el || seen.has(el) || isExcludedChromeElement(el)) continue;
        seen.add(el);
        dedup.push(el);
      }
      return dedup.filter(function(el) {
        for (var j = 0; j < dedup.length; j++) {
          if (el !== dedup[j] && isDescendantDeep(dedup[j], el)) {
            return false;
          }
        }
        return true;
      });
    }

    function filterInnermostNodes(nodes, stopAt) {
      var valid = [];
      var seen = new Set();
      for (var i = 0; i < nodes.length; i++) {
        var n = nodes[i];
        if (n && !seen.has(n) && !isHiddenInTree(n, stopAt || null)) {
          seen.add(n);
          valid.push(n);
        }
      }
      return valid.filter(function(el) {
        for (var j = 0; j < valid.length; j++) {
          if (el !== valid[j] && isDescendantDeep(el, valid[j])) {
            return false;
          }
        }
        return true;
      });
    }

    function extractVisibleTextLive(root, skipSpeakerLabel) {
      var buf = [];
      function walk(node) {
        if (!node) return;
        if (node.nodeType === 3) {
          buf.push(node.nodeValue || "");
          return;
        }
        if (node.nodeType !== 1) return;
        if (isVisuallyHiddenLive(node)) return;
        if (skipSpeakerLabel && isStandaloneSpeakerLabelEl(node, root)) return;
        var tag = node.tagName.toLowerCase();
        if (tag === "br") {
          buf.push("\n");
          return;
        }
        if (BLOCK_LINE_TAGS[tag] && buf.length > 0) {
          buf.push("\n");
        }
        if (node.shadowRoot) {
          Array.prototype.forEach.call(node.shadowRoot.childNodes, walk);
        }
        Array.prototype.forEach.call(node.childNodes, walk);
        if (BLOCK_LINE_TAGS[tag]) {
          buf.push("\n");
        }
      }
      walk(root);
      return normalizeUnicodeJs(buf.join("")).replace(/[ \t]+\n/g, "\n").replace(/\n{3,}/g, "\n\n").trim();
    }

    function collapseDuplicateJs(input) {
      var s = normalizeUnicodeJs(input).trim();
      if (s.length < 2) return s;

      var lines = s.split("\n").map(function(l) { return l.trim(); }).filter(function(l) { return l.length > 0; });
      if (lines.length >= 2) {
        for (var chunkSize = 1; chunkSize <= Math.floor(lines.length / 2); chunkSize++) {
          if (lines.length % chunkSize !== 0) continue;
          var firstChunk = lines.slice(0, chunkSize);
          if (firstChunk.join("\n").length < 2) continue;
          var allMatch = true;
          for (var offset = chunkSize; offset < lines.length; offset += chunkSize) {
            for (var k = 0; k < chunkSize; k++) {
              if (lines[offset + k] !== firstChunk[k]) {
                allMatch = false;
                break;
              }
            }
            if (!allMatch) break;
          }
          if (allMatch) return firstChunk.join("\n").trim();
        }
      }

      var spaced = s.match(/^([\s\S]{2,}?)(?:\s+\1)+$/);
      if (spaced && spaced[1]) {
        return spaced[1].trim();
      }
      if (s.length >= 4 && s.length % 2 === 0) {
        var half = s.length / 2;
        if (s.slice(0, half) === s.slice(half)) {
          return s.slice(0, half).trim();
        }
      }
      return s;
    }

    function cleanUserPromptString(raw, stripSpeakerPrefix) {
      var s = normalizeUnicodeJs(raw).trim();
      var standaloneRe = /^(?:[#*>\s]*)(?:你说|You\s+said)(?:[*]*)\s*[:：]?\s*$/i;
      // Only strip Gemini's injected accessibility label when falling back outside .query-text
      // and strictly separated by colon or whitespace/newline, so user sentences like "你说的对" are never altered.
      var prefixRe = /^(?:[#*>\s]*)(?:你说|You\s+said)(?:[*]*)(?:\s*[:：]\s*|\s+)/i;

      if (stripSpeakerPrefix) {
        var rawLines = s.split("\n").map(function(l) { return l.trim(); });
        var hasNonLabel = rawLines.some(function(l) { return l.length > 0 && !standaloneRe.test(l); });
        if (hasNonLabel) {
          s = rawLines.filter(function(l) { return !standaloneRe.test(l); }).join("\n").trim();
        }
      }

      for (var pass = 0; pass < 3; pass++) {
        var before = s;
        s = collapseDuplicateJs(s);
        if (stripSpeakerPrefix) {
          for (var k = 0; k < 3; k++) {
            var next = s.replace(prefixRe, "").trim();
            if (next === s) break;
            s = next;
          }
          s = collapseDuplicateJs(s);
        }
        if (s === before) break;
      }
      return s;
    }

    function resolveRawImgSrc(img) {
      if (!img) return "";
      var src = (img.currentSrc || img.src || img.getAttribute("src") || img.getAttribute("data-src") || img.getAttribute("data-lazy-src") || "").trim();
      if (!src || src === "about:blank" || /^javascript:/i.test(src)) return "";
      if (/^data:image\/svg\+xml/i.test(src) || /\.svg(?:\?|$)/i.test(src)) return "";
      if (/^data:image\/gif;base64,R0lGODlhAQAB/i.test(src)) return "";
      return src;
    }

    function isLargeRenderedImage(img) {
      if (!img) return false;
      var nw = img.naturalWidth || 0;
      var nh = img.naturalHeight || 0;
      if (img.complete && nw >= 150 && nh >= 150) {
        return true;
      }
      var rect = img.getBoundingClientRect ? img.getBoundingClientRect() : { width: 0, height: 0 };
      if (rect.width >= 150 && rect.height >= 150) {
        if (!img.complete || nw > 0) return true;
      }
      return false;
    }

    function isInsideTopBarOrFooterChrome(el) {
      var cur = el;
      var depth = 0;
      while (cur && depth < 6 && cur !== document.body && cur !== document.documentElement) {
        if (cur.nodeType === 1) {
          var tag = (cur.tagName || "").toLowerCase();
          var role = (cur.getAttribute("role") || "").toLowerCase();
          var cls = String(cur.className || "").toLowerCase();
          if (
            tag === "header" ||
            tag === "nav" ||
            tag === "footer" ||
            tag === "aside" ||
            tag === "bard-avatar" ||
            tag === "mat-toolbar" ||
            tag === "share-footer" ||
            tag === "feedback-buttons" ||
            tag === "message-actions" ||
            role === "navigation" ||
            role === "banner" ||
            role === "contentinfo" ||
            role === "toolbar" ||
            /(?:bard-avatar|profile-pic|user-icon|toolbar|navbar|top-bar|action-bar|disclaimer|share-footer)/.test(cls)
          ) {
            return true;
          }
          try {
            var cs = window.getComputedStyle(cur);
            if (cs && (cs.display === "none" || cs.visibility === "hidden" || parseFloat(cs.opacity) === 0)) {
              return true;
            }
          } catch (e) {}
        }
        cur = cur.parentNode || cur.host || null;
        depth++;
      }
      return false;
    }

    function isAvatarOrUiIcon(img, src, allowLargeOverride) {
      var lowerSrc = String(src || "").toLowerCase();
      if (/(?:gstatic\.com\/lamda\/images\/sparkle|googleusercontent\.com\/a\/|favicon|\/bard_sparkle|gemini_sparkle|googlelogo)/i.test(lowerSrc)) {
        return true;
      }
      if (isInsideTopBarOrFooterChrome(img)) {
        return true;
      }

      var clsAndId = [
        img.className || "",
        img.getAttribute("data-test-id") || ""
      ].join(" ").toLowerCase();
      if (/(?:avatar|profile[-_]?pic|user[-_]?icon|bard[-_]?avatar|favicon|brand[-_]?logo)/i.test(clsAndId)) {
        return true;
      }

      // For large (>= 150x150) generated drawings, do NOT filter by alt text (user may have asked Gemini to draw an avatar/logo/sparkle)
      if (!allowLargeOverride && !isLargeRenderedImage(img)) {
        var altMeta = [
          img.getAttribute("alt") || "",
          img.getAttribute("aria-label") || ""
        ].join(" ").toLowerCase();
        if (/(?:avatar|profile[-_]?pic|user[-_]?icon|sparkle|favicon|brand[-_]?logo)/i.test(altMeta)) {
          return true;
        }
      }

      return false;
    }

    function isSmallOrBrokenImage(img) {
      var nw = img.naturalWidth || 0;
      var nh = img.naturalHeight || 0;
      if (nw > 0 && nh > 0) {
        return nw < 64 || nh < 64;
      }
      if (img.complete && nw === 0) {
        return true;
      }
      var rect = img.getBoundingClientRect ? img.getBoundingClientRect() : { width: 0, height: 0 };
      if (rect.width > 0 && rect.height > 0 && (rect.width < 32 || rect.height < 32)) {
        return true;
      }
      return false;
    }

    function waitForImageReady(img, timeoutMs) {
      return new Promise(function(resolve) {
        var dataSrc = (img.getAttribute("data-src") || img.getAttribute("data-lazy-src") || "").trim();
        if (!img.getAttribute("src") && dataSrc) {
          try { img.setAttribute("src", dataSrc); } catch (e) {}
        }
        if (img.complete && img.naturalWidth > 0) {
          resolve(true);
          return;
        }
        var done = false;
        function finish(ok) {
          if (done) return;
          done = true;
          clearTimeout(timer);
          img.removeEventListener("load", onLoad);
          img.removeEventListener("error", onErr);
          resolve(ok);
        }
        function onLoad() { finish(img.naturalWidth > 0); }
        function onErr() { finish(false); }
        var timer = setTimeout(function() { finish(img.complete && img.naturalWidth > 0); }, timeoutMs || 3000);
        img.addEventListener("load", onLoad);
        img.addEventListener("error", onErr);
      });
    }

    function tryCanvasToDataUrl(img) {
      try {
        var w = img.naturalWidth || 0;
        var h = img.naturalHeight || 0;
        if (w < 64 || h < 64) return null;
        var maxDim = 2048;
        var scale = Math.min(1, maxDim / Math.max(w, h));
        var dw = Math.max(1, Math.round(w * scale));
        var dh = Math.max(1, Math.round(h * scale));
        var canvas = document.createElement("canvas");
        canvas.width = dw;
        canvas.height = dh;
        var ctx = canvas.getContext("2d");
        if (!ctx) return null;
        ctx.fillStyle = "#ffffff";
        ctx.fillRect(0, 0, dw, dh);
        ctx.drawImage(img, 0, 0, dw, dh);
        var dataUrl = canvas.toDataURL("image/jpeg", 0.92);
        if (dataUrl && dataUrl.indexOf("data:image/") === 0) {
          return dataUrl;
        }
      } catch (e) {}
      return null;
    }

    function tryFetchToDataUrl(src) {
      if (!src || !/^(?:https?:\/\/|blob:)/i.test(src) || typeof fetch !== "function") {
        return Promise.resolve(null);
      }
      var isBlob = /^blob:/i.test(src);
      var fetchPromise = isBlob ? fetch(src) : fetch(src, { credentials: "include" });
      return fetchPromise
        .then(function(resp) {
          if (!resp || !resp.ok) return null;
          return resp.blob();
        })
        .then(function(blob) {
          if (!blob || !blob.size) return null;
          if (blob.type && (blob.type.indexOf("svg") !== -1 || (blob.type.indexOf("image/") !== 0 && blob.type !== "application/octet-stream"))) {
            return null;
          }
          if (blob.size > 16 * 1024 * 1024) return null;
          return new Promise(function(resolve) {
            var reader = new FileReader();
            reader.onloadend = function() {
              var res = typeof reader.result === "string" ? reader.result : null;
              resolve(res && res.indexOf("data:image/") === 0 ? res : null);
            };
            reader.onerror = function() { resolve(null); };
            reader.readAsDataURL(blob);
          });
        })
        .catch(function() { return null; });
    }

    function extractCssBackgroundUrl(el) {
      if (!el || el.nodeType !== 1) return "";
      try {
        var cs = window.getComputedStyle(el);
        if (!cs || cs.display === "none" || cs.visibility === "hidden" || parseFloat(cs.opacity) === 0) return "";
        var bg = cs.backgroundImage || "";
        if (!bg || bg === "none" || bg.indexOf("url(") === -1) return "";
        var m = bg.match(/url\(["']?([^"')]+)["']?\)/i);
        if (!m || !m[1]) return "";
        var url = m[1].trim();
        if (!url || /^data:image\/svg\+xml/i.test(url) || /\.svg(?:\?|$)/i.test(url)) return "";
        if (/(?:gstatic\.com\/lamda\/images\/sparkle|googleusercontent\.com\/a\/|favicon|googlelogo)/i.test(url)) return "";
        return url;
      } catch (e) {
        return "";
      }
    }

    function prepareImagesInDom() {
      // Scan ALL <img> across document and every open shadowRoot so pure-image share viewers are never missed
      var imgs = queryAllDeep(document, "img");
      var seen = new Set();
      var uniqueImgs = [];
      imgs.forEach(function(img) {
        if (img && !seen.has(img)) {
          seen.add(img);
          uniqueImgs.push(img);
        }
      });

      var tasks = uniqueImgs.map(function(img) {
        if (!img) return Promise.resolve();
        img.removeAttribute("data-gc-skip-img");
        if (isInsideTopBarOrFooterChrome(img)) {
          img.setAttribute("data-gc-skip-img", "1");
          return Promise.resolve();
        }
        var rawSrc = resolveRawImgSrc(img);
        var initiallyLarge = isLargeRenderedImage(img);
        if (!rawSrc || isAvatarOrUiIcon(img, rawSrc, initiallyLarge)) {
          img.setAttribute("data-gc-skip-img", "1");
          return Promise.resolve();
        }
        return waitForImageReady(img, 3000).then(function() {
          var liveSrc = resolveRawImgSrc(img) || rawSrc;
          var largeNow = isLargeRenderedImage(img);
          if (!liveSrc || isAvatarOrUiIcon(img, liveSrc, largeNow) || (!largeNow && isSmallOrBrokenImage(img))) {
            img.setAttribute("data-gc-skip-img", "1");
            return;
          }
          if (liveSrc.indexOf("data:image/") === 0) {
            img.setAttribute("data-gc-resolved-src", liveSrc);
            return;
          }
          // blob: URLs live inside WebView memory and cannot be downloaded natively by Kotlin;
          // convert asynchronously via fetch(src).then(r => r.blob()) + FileReader.readAsDataURL first.
          if (/^blob:/i.test(liveSrc)) {
            return tryFetchToDataUrl(liveSrc).then(function(fromBlobFetch) {
              if (fromBlobFetch) {
                img.setAttribute("data-gc-resolved-src", fromBlobFetch);
                return;
              }
              var fromBlobCanvas = tryCanvasToDataUrl(img);
              if (fromBlobCanvas) {
                img.setAttribute("data-gc-resolved-src", fromBlobCanvas);
              } else {
                img.setAttribute("data-gc-skip-img", "1");
              }
            });
          }
          var fromCanvas = tryCanvasToDataUrl(img);
          if (fromCanvas) {
            img.setAttribute("data-gc-resolved-src", fromCanvas);
            return;
          }
          return tryFetchToDataUrl(liveSrc).then(function(fromFetch) {
            if (fromFetch) {
              img.setAttribute("data-gc-resolved-src", fromFetch);
            } else if (/^https?:\/\//i.test(liveSrc)) {
              img.setAttribute("data-gc-resolved-src", liveSrc);
            } else {
              img.setAttribute("data-gc-skip-img", "1");
            }
          });
        });
      });

      // Also convert any large >= 150x150 blob: background-image containers asynchronously
      var bgNodes = queryAllDeep(document, "div, figure, section, article, span, a, main");
      bgNodes.forEach(function(el) {
        if (!el || isInsideTopBarOrFooterChrome(el)) return;
        var rect = el.getBoundingClientRect ? el.getBoundingClientRect() : { width: 0, height: 0 };
        if (rect.width < 150 || rect.height < 150) return;
        var bgUrl = extractCssBackgroundUrl(el);
        if (bgUrl && /^blob:/i.test(bgUrl)) {
          tasks.push(
            tryFetchToDataUrl(bgUrl).then(function(dataUrl) {
              if (dataUrl) {
                el.setAttribute("data-gc-bg-resolved", dataUrl);
              }
            })
          );
        }
      });

      if (!tasks.length) return Promise.resolve();
      return Promise.race([
        Promise.all(tasks),
        new Promise(function(resolve) { setTimeout(resolve, 6500); })
      ]);
    }

    function hasLargePageImage() {
      // 1. Any loaded >= 150x150 non-logo/non-avatar <img> across document + open shadowRoots
      var imgs = queryAllDeep(document, "img");
      for (var i = 0; i < imgs.length; i++) {
        var img = imgs[i];
        if (!img || img.getAttribute("data-gc-skip-img") === "1") continue;
        var raw = resolveRawImgSrc(img);
        if (!raw) continue;
        if (!isLargeRenderedImage(img)) continue;
        if (isAvatarOrUiIcon(img, raw, true)) continue;
        if (/^(?:data:image\/|https?:\/\/|blob:)/i.test(raw)) {
          return true;
        }
      }

      // 2. Any visible >= 150x150 <canvas>
      var canvases = queryAllDeep(document, "canvas");
      for (var c = 0; c < canvases.length; c++) {
        var cv = canvases[c];
        if (!cv || isInsideTopBarOrFooterChrome(cv)) continue;
        var cr = cv.getBoundingClientRect ? cv.getBoundingClientRect() : { width: 0, height: 0 };
        if ((cv.width >= 150 && cv.height >= 150) || (cr.width >= 150 && cr.height >= 150)) {
          return true;
        }
      }

      // 3. Any >= 150x150 container with CSS background-image: url(...)
      var bgCandidates = queryAllDeep(document, "div, figure, section, article, span, a, main");
      for (var b = 0; b < bgCandidates.length; b++) {
        var el = bgCandidates[b];
        if (!el || isInsideTopBarOrFooterChrome(el)) continue;
        var br = el.getBoundingClientRect ? el.getBoundingClientRect() : { width: 0, height: 0 };
        if (br.width < 150 || br.height < 150) continue;
        var bgUrl = extractCssBackgroundUrl(el);
        if (bgUrl && /^(?:data:image\/|https?:\/\/|blob:)/i.test(bgUrl)) {
          return true;
        }
      }

      return false;
    }

    function getImgMarkdown(img, allowLargeOverride) {
      if (!img || img.getAttribute("data-gc-skip-img") === "1") return "";
      var resolved = img.getAttribute("data-gc-resolved-src") || "";
      if (!resolved) {
        var raw = resolveRawImgSrc(img);
        var large = allowLargeOverride || isLargeRenderedImage(img);
        if (!raw || isAvatarOrUiIcon(img, raw, large) || (!large && isSmallOrBrokenImage(img))) return "";
        resolved = raw;
      }
      if (!/^(?:data:image\/|https?:\/\/)/i.test(resolved)) return "";
      return "\n\n![](" + resolved + ")\n\n";
    }

    function scanFullPageFallbackImages() {
      var found = [];
      var seen = new Set();
      function pushUrl(url) {
        if (!url || !/^(?:data:image\/|https?:\/\/)/i.test(url)) return;
        if (/^data:image\/svg\+xml/i.test(url) || /\.svg(?:\?|$)/i.test(url)) return;
        var md = "![](" + url + ")";
        if (!seen.has(md)) {
          seen.add(md);
          found.push(md);
        }
      }

      // Fallback 1: Full-page scan of ALL <img> (piercing open shadowRoots) with >= 150x150 natural or rendered size
      var allImgs = queryAllDeep(document, "img");
      allImgs.forEach(function(img) {
        if (!img || img.getAttribute("data-gc-skip-img") === "1") return;
        if (!isLargeRenderedImage(img)) return;
        var raw = resolveRawImgSrc(img);
        if (!raw || isAvatarOrUiIcon(img, raw, true)) return;
        var resolved = img.getAttribute("data-gc-resolved-src") || raw;
        pushUrl(resolved);
      });
      if (found.length > 0) return found;

      // Fallback 2: Large <canvas> (>= 150x150) via toDataURL('image/png')
      var canvases = queryAllDeep(document, "canvas");
      canvases.forEach(function(cv) {
        if (!cv || isInsideTopBarOrFooterChrome(cv)) return;
        var rect = cv.getBoundingClientRect ? cv.getBoundingClientRect() : { width: 0, height: 0 };
        if ((cv.width >= 150 && cv.height >= 150) || (rect.width >= 150 && rect.height >= 150)) {
          try {
            var pngUrl = cv.toDataURL("image/png");
            if (pngUrl && pngUrl.indexOf("data:image/png") === 0 && pngUrl.length > 200) {
              pushUrl(pngUrl);
            }
          } catch (e) {}
        }
      });
      if (found.length > 0) return found;

      // Fallback 3: Large containers (>= 150x150) with CSS background-image: url(...)
      var bgEls = queryAllDeep(document, "div, figure, section, article, span, a, main");
      bgEls.forEach(function(el) {
        if (!el || isInsideTopBarOrFooterChrome(el)) return;
        var rect = el.getBoundingClientRect ? el.getBoundingClientRect() : { width: 0, height: 0 };
        if (rect.width < 150 || rect.height < 150) return;
        var resolvedBg = el.getAttribute("data-gc-bg-resolved") || extractCssBackgroundUrl(el);
        if (resolvedBg) {
          pushUrl(resolvedBg);
        }
      });
      if (found.length > 0) return found;

      // Fallback 4: meta[property="og:image"] / twitter:image
      var metaImg = document.querySelector('meta[property="og:image"], meta[name="og:image"], meta[name="twitter:image"]');
      if (metaImg) {
        var ogUrl = (metaImg.getAttribute("content") || "").trim();
        if (
          ogUrl &&
          /^https?:\/\//i.test(ogUrl) &&
          !/(?:gstatic\.com\/lamda\/images|favicon|googlelogo|brand[-_]?logo)/i.test(ogUrl)
        ) {
          pushUrl(ogUrl);
        }
      }
      return found;
    }

    function extractUserTurnMarkdown(userEl, extraImageScope) {
      if (!userEl) return { markdown: "", fromQueryContainer: false };
      var text = "";
      var fromQueryContainer = false;

      // Priority 0: userEl itself is already a .query-text-line
      if (userEl.matches && userEl.matches(".query-text-line") && !isHiddenInTree(userEl, null)) {
        text = extractVisibleTextLive(userEl, false);
        if (text) fromQueryContainer = true;
      }

      // Priority 1: Pick the FIRST non-empty visible .query-text container so sibling collapsed/expanded
      // copies are never concatenated together. Inside it, prefer innermost visible .query-text-line.
      if (!text) {
        var qtRaw = (userEl.matches && userEl.matches(".query-text"))
          ? [userEl]
          : queryAllDeep(userEl, ".query-text");
        var qtCandidates = filterTopLevelNodes(qtRaw).filter(function(el) {
          return !isHiddenInTree(el, userEl);
        });
        for (var qi = 0; qi < qtCandidates.length && !text; qi++) {
          var qt = qtCandidates[qi];
          var innerLines = filterInnermostNodes(queryAllDeep(qt, ".query-text-line"), qt);
          if (innerLines.length > 0) {
            var lineTexts = [];
            innerLines.forEach(function(ln) {
              var t = extractVisibleTextLive(ln, false);
              if (t && !isBoilerplateText(t)) lineTexts.push(t);
            });
            text = lineTexts.join("\n").trim();
            if (text) fromQueryContainer = true;
          } else {
            text = extractVisibleTextLive(qt, true);
            if (text) fromQueryContainer = true;
          }
        }
      }

      // Priority 2: Direct innermost visible .query-text-line nodes inside userEl
      if (!text) {
        var directLines = filterInnermostNodes(queryAllDeep(userEl, ".query-text-line"), userEl);
        if (directLines.length > 0) {
          var dTexts = [];
          directLines.forEach(function(ln) {
            var t = extractVisibleTextLive(ln, false);
            if (t && !isBoilerplateText(t)) dTexts.push(t);
          });
          text = dTexts.join("\n").trim();
          if (text) fromQueryContainer = true;
        }
      }

      // Priority 3: Fallback — walk visible live DOM of userEl directly (skips sr-only / visually-hidden / speaker headings / buttons)
      if (!text) {
        text = extractVisibleTextLive(userEl, true);
        fromQueryContainer = false;
      }

      text = cleanUserPromptString(text, !fromQueryContainer);

      // Collect any valid user-uploaded images inside <user-query> or sibling file-preview containers
      // (strictly excluding model-response containers, avatars, and < 64x64 UI icons), preserving DOM order.
      var imgMdList = [];
      var firstImgNode = null;
      var textAnchorNode = (userEl.matches && userEl.matches(".query-text, .query-text-line"))
        ? userEl
        : (queryAllDeep(userEl, ".query-text, .query-text-line")[0] || null);

      var isInsideModelResponse = function(node) {
        var cur = node;
        var depth = 0;
        while (cur && depth < 10 && cur !== document.body) {
          if (cur.nodeType === 1) {
            var t = (cur.tagName || "").toLowerCase();
            if (t === "model-response" || t === "response-container" || t === "response-container-content" || t === "generated-image" || t === "single-image") {
              return true;
            }
          }
          cur = cur.parentNode || cur.host || null;
          depth++;
        }
        return false;
      };

      var pushUserImg = function(mdImg, domNode) {
        if (!mdImg) return;
        if (imgMdList.indexOf(mdImg) === -1) {
          imgMdList.push(mdImg);
          if (!firstImgNode) firstImgNode = domNode;
        }
      };

      var collectImgsFrom = function(scope) {
        if (!scope || isInsideModelResponse(scope)) return;
        queryAllDeep(scope, "img").forEach(function(img) {
          if (!img || isInsideModelResponse(img)) return;
          var mdImg = getImgMarkdown(img).trim();
          pushUserImg(mdImg, img);
        });
        // Also support CSS background-image preview chips (>= 64x64) inside user attachment containers
        queryAllDeep(scope, "[class*='preview'], [class*='thumbnail'], [class*='attachment'], [class*='uploaded']").forEach(function(el) {
          if (!el || isInsideModelResponse(el) || isInsideTopBarOrFooterChrome(el)) return;
          var rect = el.getBoundingClientRect ? el.getBoundingClientRect() : { width: 0, height: 0 };
          if (rect.width < 64 || rect.height < 64) return;
          var resolvedBg = el.getAttribute("data-gc-bg-resolved") || extractCssBackgroundUrl(el);
          if (resolvedBg && /^(?:data:image\/|https?:\/\/)/i.test(resolvedBg)) {
            pushUserImg("![](" + resolvedBg + ")", el);
          }
        });
      };

      collectImgsFrom(userEl);
      var imgScope = extraImageScope || (userEl.closest ? userEl.closest("share-turn-viewer, user-query") : null);
      if (imgScope) {
        queryAllDeep(
          imgScope,
          "user-query-file-preview, user-query-content, [class*='file-preview'], [class*='query-attachment'], [class*='uploaded-image'], [class*='image-preview'], [data-test-id*='uploaded'], [data-test-id*='file-preview'], [data-test-id*='image-preview']"
        ).forEach(collectImgsFrom);
      }

      var imagesBeforeText = true;
      if (firstImgNode && textAnchorNode && firstImgNode !== textAnchorNode && textAnchorNode.compareDocumentPosition) {
        try {
          var pos = textAnchorNode.compareDocumentPosition(firstImgNode);
          if (pos & Node.DOCUMENT_POSITION_FOLLOWING) {
            imagesBeforeText = false;
          }
        } catch (e) {}
      }

      var finalMd = "";
      if (text && imgMdList.length) {
        finalMd = imagesBeforeText
          ? (imgMdList.join("\n\n") + "\n\n" + text)
          : (text + "\n\n" + imgMdList.join("\n\n"));
      } else if (text) {
        finalMd = text;
      } else if (imgMdList.length) {
        finalMd = imgMdList.join("\n\n");
      }
      return { markdown: finalMd, fromQueryContainer: fromQueryContainer };
    }

    function extractTableMarkdown(tableEl) {
      var rows = Array.prototype.slice.call(tableEl.querySelectorAll("tr"));
      if (!rows.length) return "";
      var mdRows = [];
      rows.forEach(function(tr, rIdx) {
        var cells = Array.prototype.slice.call(tr.querySelectorAll("th, td")).map(function(c) {
          return normalizeUnicodeJs(c.innerText || c.textContent || "").replace(/\s+/g, " ").replace(/\|/g, "\\|").trim();
        });
        if (!cells.length) return;
        mdRows.push("| " + cells.join(" | ") + " |");
        if (rIdx === 0) {
          mdRows.push("| " + cells.map(function() { return "---"; }).join(" | ") + " |");
        }
      });
      return mdRows.length ? ("\n" + mdRows.join("\n") + "\n\n") : "";
    }

    function findCodeLanguage(preEl, codeEl) {
      var cls = (codeEl ? (codeEl.className || "") : "") + " " + (preEl.className || "");
      var m = cls.match(/language-([a-zA-Z0-9_+-]+)/);
      if (m) return m[1].toLowerCase();
      var wrapper = preEl.closest("code-block, .code-block, .code-block-decoration");
      if (wrapper) {
        var langNode = wrapper.querySelector(".code-block-decoration span, .language-name, [class*='language']");
        if (langNode) {
          var langText = (langNode.textContent || "").trim().toLowerCase();
          if (langText && /^[a-z0-9_+-]{1,18}$/.test(langText)) return langText;
        }
      }
      return "";
    }

    function nodeToMarkdown(root) {
      var out = [];

      function walkChildren(el) {
        if (el.shadowRoot) {
          Array.prototype.forEach.call(el.shadowRoot.childNodes, walk);
        }
        Array.prototype.forEach.call(el.childNodes, walk);
      }

      function walk(node) {
        if (!node) return;
        if (node.nodeType === 3) {
          out.push(node.nodeValue || "");
          return;
        }
        if (node.nodeType !== 1) return;
        if (isExcludedChromeElement(node)) return;

        var tag = node.tagName.toLowerCase();

        // Button: skip button label text, but preserve any valid content <img> wrapped inside clickable image buttons
        if (tag === "button") {
          var btnImgs = queryAllDeep(node, "img");
          btnImgs.forEach(function(img) {
            var imgMd = getImgMarkdown(img);
            if (imgMd) out.push(imgMd);
          });
          return;
        }

        // Content image (inlined Data URI or verified HTTPS fallback)
        if (tag === "img") {
          var imgMd = getImgMarkdown(node);
          if (imgMd) out.push(imgMd);
          return;
        }

        // Code block (also handles Gemini custom <code-block>)
        if (tag === "code-block") {
          var pre = node.querySelector("pre");
          if (pre) {
            walk(pre);
            return;
          }
        }
        if (tag === "pre") {
          var codeEl = node.querySelector("code") || node;
          var lang = findCodeLanguage(node, codeEl);
          var codeText = normalizeUnicodeJs(codeEl.innerText || codeEl.textContent || "").replace(/\n+$/, "");
          if (codeText.trim()) {
            out.push("\n```" + lang + "\n" + codeText + "\n```\n\n");
          }
          return;
        }

        // Table
        if (tag === "table") {
          out.push(extractTableMarkdown(node));
          return;
        }

        // Math (prioritize <annotation encoding="application/x-tex">)
        var cls = String(node.className || "");
        var isDisplayMath = cls.indexOf("math-block") !== -1 || cls.indexOf("katex-display") !== -1;
        var isInlineMath = cls.indexOf("math-inline") !== -1 || cls.indexOf("katex") !== -1;
        if (isDisplayMath) {
          var annBlock = node.querySelector('annotation[encoding="application/x-tex"]');
          var texBlock = annBlock ? annBlock.textContent : (node.getAttribute("data-math") || node.textContent || "");
          if (texBlock && texBlock.trim()) {
            out.push("\n$$\n" + texBlock.trim() + "\n$$\n\n");
          }
          return;
        }
        if (isInlineMath) {
          var annIn = node.querySelector('annotation[encoding="application/x-tex"]');
          var texIn = annIn ? annIn.textContent : (node.getAttribute("data-math") || "");
          if (texIn && texIn.trim()) {
            out.push("$" + texIn.trim() + "$");
            return;
          }
        }
        if (tag === "math") {
          var annMath = node.querySelector('annotation[encoding="application/x-tex"]');
          if (annMath && annMath.textContent) {
            var displayAttr = (node.getAttribute("display") || "").toLowerCase() === "block";
            var texM = annMath.textContent.trim();
            out.push(displayAttr ? ("\n$$\n" + texM + "\n$$\n\n") : ("$" + texM + "$"));
            return;
          }
        }

        if (tag === "code") {
          out.push("`" + (node.textContent || "") + "`");
          return;
        }
        if (tag === "strong" || tag === "b") {
          var bBuf = [];
          var prevOut = out;
          out = bBuf;
          walkChildren(node);
          out = prevOut;
          var bText = bBuf.join("").trim();
          if (bText) out.push("**" + bText + "**");
          return;
        }
        if (tag === "em" || tag === "i") {
          var iBuf = [];
          var prevOutI = out;
          out = iBuf;
          walkChildren(node);
          out = prevOutI;
          var iText = iBuf.join("").trim();
          if (iText) out.push("*" + iText + "*");
          return;
        }
        if (tag === "br") {
          out.push("\n");
          return;
        }
        if (tag === "ol") {
          var olItems = Array.prototype.filter.call(node.children || [], function(c) { return c.tagName && c.tagName.toLowerCase() === "li"; });
          var startAttr = parseInt(node.getAttribute("start") || "1", 10);
          var curNum = (isNaN(startAttr) || startAttr < 1) ? 1 : startAttr;
          olItems.forEach(function(li) {
            var valAttr = parseInt(li.getAttribute("value") || "", 10);
            if (!isNaN(valAttr) && valAttr >= 1) curNum = valAttr;
            var liBuf = [];
            var prevOutOl = out;
            out = liBuf;
            walkChildren(li);
            out = prevOutOl;
            var rawLi = normalizeUnicodeJs(liBuf.join("")).replace(/[ \t]+\n/g, "\n").trim();
            if (rawLi && !isBoilerplateText(rawLi)) {
              if (rawLi.indexOf("```") !== -1 || rawLi.indexOf("\n$$\n") !== -1) {
                var nlIdx = rawLi.indexOf("\n");
                if (nlIdx === -1) {
                  out.push(curNum + ". " + rawLi + "\n\n");
                } else {
                  out.push(curNum + ". " + rawLi.slice(0, nlIdx).trim() + "\n\n" + rawLi.slice(nlIdx + 1).trim() + "\n\n");
                }
              } else {
                var compactLi = rawLi.replace(/\n{2,}/g, "\n");
                var liLines = compactLi.split("\n");
                out.push(curNum + ". " + liLines[0] + "\n");
                for (var k = 1; k < liLines.length; k++) {
                  if (liLines[k].trim()) out.push("   " + liLines[k] + "\n");
                }
              }
              curNum++;
            }
          });
          out.push("\n");
          return;
        }
        if (tag === "ul") {
          var ulItems = Array.prototype.filter.call(node.children || [], function(c) { return c.tagName && c.tagName.toLowerCase() === "li"; });
          ulItems.forEach(function(li) {
            var liBuf = [];
            var prevOutUl = out;
            out = liBuf;
            walkChildren(li);
            out = prevOutUl;
            var rawLi = normalizeUnicodeJs(liBuf.join("")).replace(/[ \t]+\n/g, "\n").trim();
            if (rawLi && !isBoilerplateText(rawLi)) {
              if (rawLi.indexOf("```") !== -1 || rawLi.indexOf("\n$$\n") !== -1) {
                var nlIdxU = rawLi.indexOf("\n");
                if (nlIdxU === -1) {
                  out.push("- " + rawLi + "\n\n");
                } else {
                  out.push("- " + rawLi.slice(0, nlIdxU).trim() + "\n\n" + rawLi.slice(nlIdxU + 1).trim() + "\n\n");
                }
              } else {
                var compactLiU = rawLi.replace(/\n{2,}/g, "\n");
                var liLinesU = compactLiU.split("\n");
                out.push("- " + liLinesU[0] + "\n");
                for (var ku = 1; ku < liLinesU.length; ku++) {
                  if (liLinesU[ku].trim()) out.push("  " + liLinesU[ku] + "\n");
                }
              }
            }
          });
          out.push("\n");
          return;
        }
        if (tag === "li") {
          out.push("- ");
          walkChildren(node);
          out.push("\n");
          return;
        }
        if (tag === "p" || tag === "h1" || tag === "h2" || tag === "h3" || tag === "h4" || tag === "blockquote") {
          var pBuf = [];
          var prevOutP = out;
          out = pBuf;
          walkChildren(node);
          out = prevOutP;
          var pText = pBuf.join("").trim();
          if (!pText || isBoilerplateText(pText)) return;
          if (tag === "h1") out.push("# " + pText + "\n\n");
          else if (tag === "h2") out.push("## " + pText + "\n\n");
          else if (tag === "h3") out.push("### " + pText + "\n\n");
          else if (tag === "h4") out.push("#### " + pText + "\n\n");
          else if (tag === "blockquote") out.push("> " + pText.replace(/\n/g, "\n> ") + "\n\n");
          else out.push(pText + "\n\n");
          return;
        }
        if (tag === "div" || tag === "section" || tag === "article") {
          var beforeLen = out.length;
          walkChildren(node);
          if (out.length > beforeLen) out.push("\n");
          return;
        }
        walkChildren(node);
      }

      walk(root);

      var lines = normalizeUnicodeJs(out.join("")).replace(/[ \t]+\n/g, "\n").split("\n");
      var cleanedLines = lines.filter(function(line) {
        var trimmed = line.trim();
        if (!trimmed) return true;
        return !isBoilerplateText(trimmed);
      });
      return cleanedLines.join("\n").replace(/\n{3,}/g, "\n\n").trim();
    }

    function collectGeneratedImgsOutside(scope, alreadyMd) {
      if (!scope) return [];
      var extra = [];
      var seen = new Set();
      var imgNodes = queryAllDeep(
        scope,
        "generated-image img, single-image img, response-container-content img, response-container img"
      );
      imgNodes.forEach(function(img) {
        if (img.closest && img.closest("user-query, user-query-file-preview")) return;
        var md = getImgMarkdown(img).trim();
        if (!md || seen.has(md)) return;
        if (alreadyMd && alreadyMd.indexOf(md) !== -1) return;
        seen.add(md);
        extra.push(md);
      });
      return extra;
    }

    function collectConversationTurns() {
      var turns = [];

      // Strategy A: Paired <share-turn-viewer> containers (standard Gemini Share DOM)
      var viewers = filterTopLevelNodes(queryAllDeep(document, "share-turn-viewer"));
      if (viewers.length > 0) {
        viewers.forEach(function(viewer) {
          var qNodes = filterTopLevelNodes(queryAllDeep(viewer, "user-query"));
          if (qNodes.length === 0) {
            qNodes = filterTopLevelNodes(queryAllDeep(viewer, ".query-text, user-query-file-preview, [data-test-id='user-query'], [data-message-author-role='user']"));
          }
          var rNodes = filterTopLevelNodes(queryAllDeep(viewer, "model-response"));
          if (rNodes.length === 0) {
            rNodes = filterTopLevelNodes(queryAllDeep(viewer, "response-container-content, message-content, .model-response-text, .markdown, generated-image, single-image, [data-test-id='model-response'], [data-message-author-role='model']"));
          }
          var userMdCombined = "";
          qNodes.forEach(function(q, idx) {
            var resQ = extractUserTurnMarkdown(q, idx === 0 ? viewer : null);
            if (resQ.markdown && !isBoilerplateText(resQ.markdown)) {
              userMdCombined += "\n" + resQ.markdown;
              turns.push({ role: "USER", markdown: resQ.markdown, fromQueryContainer: !!resQ.fromQueryContainer });
            }
          });
          var modelParts = [];
          rNodes.forEach(function(r) {
            var md = nodeToMarkdown(r);
            if (md && !isBoilerplateText(md)) {
              modelParts.push(md);
            }
          });
          var combinedModelMd = modelParts.join("\n\n").trim();
          var extraModelImgs = collectGeneratedImgsOutside(viewer, userMdCombined + "\n" + combinedModelMd);
          if (extraModelImgs.length > 0) {
            combinedModelMd = combinedModelMd
              ? (combinedModelMd + "\n\n" + extraModelImgs.join("\n\n"))
              : extraModelImgs.join("\n\n");
          }
          if (combinedModelMd && !isBoilerplateText(combinedModelMd)) {
            turns.push({ role: "MODEL", markdown: combinedModelMd });
          }
        });
      }

      // Strategy B: Direct DOM-ordered turn elements across document + open shadowRoots
      if (turns.length === 0) {
        var selector = [
          "user-query",
          "user-query-file-preview",
          "model-response",
          "response-container",
          "response-container-content",
          "message-content",
          "generated-image",
          "single-image",
          ".query-text",
          ".model-response-text",
          ".markdown",
          "[data-message-author-role]",
          "[data-test-id='user-query']",
          "[data-test-id='model-response']"
        ].join(", ");

        var nodes = filterTopLevelNodes(queryAllDeep(document, selector));
        nodes.forEach(function(el) {
          var tag = el.tagName.toLowerCase();
          var cls = String(el.className || "").toLowerCase();
          var roleAttr = (el.getAttribute("data-message-author-role") || "").toLowerCase();
          var testId = (el.getAttribute("data-test-id") || "").toLowerCase();

          var isUser = tag === "user-query" ||
            tag === "user-query-file-preview" ||
            roleAttr === "user" ||
            testId === "user-query" ||
            cls.indexOf("query-text") !== -1;

          if (isUser) {
            var resU = extractUserTurnMarkdown(el, null);
            if (resU.markdown && !isBoilerplateText(resU.markdown)) {
              turns.push({ role: "USER", markdown: resU.markdown, fromQueryContainer: !!resU.fromQueryContainer });
            }
          } else {
            var mdM = nodeToMarkdown(el);
            if (mdM && !isBoilerplateText(mdM)) {
              turns.push({ role: "MODEL", markdown: mdM });
            }
          }
        });
      }

      // Strategy C: Full-page large-image fallback (pure-image Gemini share pages without conversation containers)
      if (turns.length === 0) {
        var fallbackImgs = scanFullPageFallbackImages();
        if (fallbackImgs.length > 0) {
          turns.push({ role: "MODEL", markdown: fallbackImgs.join("\n\n") });
        }
      }

      // Deduplicate accidental adjacent identical turns
      var deduped = [];
      turns.forEach(function(t) {
        var prev = deduped.length ? deduped[deduped.length - 1] : null;
        if (!prev || prev.role !== t.role || prev.markdown !== t.markdown) {
          deduped.push(t);
        }
      });

      return deduped;
    }

    function totalTurnChars(turns) {
      return turns.reduce(function(sum, t) {
        var plain = String(t.markdown || "").replace(/!\[[^\]]*\]\([^)]+\)/g, "").trim();
        return sum + plain.length;
      }, 0);
    }

    function hasAnyTurnImage(turns) {
      return turns.some(function(t) {
        return /!\[[^\]]*\]\([^)]+\)/.test(String(t.markdown || ""));
      });
    }

    function isGenericTitle(t) {
      var s = normalizeUnicodeJs(t).replace(/\s+/g, " ").trim();
      if (!s) return true;
      if (/Google\s*AI/i.test(s)) return true;
      if (/直接体验/i.test(s) || /体验\s*Google/i.test(s)) return true;
      if (/^(?:Google\s+)?Gemini(?:\s*AI)?$/i.test(s)) return true;
      return false;
    }

    function extractTitle(turns) {
      var titleEl = document.querySelector("h1.share-title, .conversation-title, [data-test-id='conversation-title']");
      var rawTitle = titleEl ? (titleEl.textContent || "").trim() : (document.title || "");
      var cleaned = normalizeUnicodeJs(rawTitle)
        .replace(/\s+/g, " ")
        .replace(/\s*[-—–|]\s*(?:Google\s+)?Gemini\s*$/i, "")
        .trim();
      if (!isGenericTitle(cleaned)) {
        return cleaned;
      }
      if (turns && turns.length) {
        for (var i = 0; i < turns.length; i++) {
          if (turns[i].role === "USER") {
            var plain = normalizeUnicodeJs(turns[i].markdown || "")
              .replace(/!\[[^\]]*\]\([^)]+\)/g, " ")
              .replace(/\s+/g, " ")
              .trim();
            if (plain) return plain.slice(0, 18).trim();
          }
        }
      }
      return "";
    }

    function triggerLazyScroll() {
      try {
        window.scrollTo(0, document.body.scrollHeight || 999999);
        var scrollers = queryAllDeep(document, "main, infinite-scroller, .chat-history, [class*='scroll']");
        scrollers.forEach(function(el) {
          if (el.scrollHeight > el.clientHeight) {
            el.scrollTop = el.scrollHeight;
          }
        });
      } catch (e) {}
    }
  """

  /**
   * Automatic polling extractor:
   * - Polls every 400ms (max 15s) until real conversation turn nodes appear with > 20 chars.
   * - Scrolls once to wake lazy-loaded turns, waits 800ms until total length stabilizes,
   *   then waits/inlines content images to Base64 Data URIs before emitting final JSON.
   */
  private const val POLLING_EXTRACTION_SCRIPT = """
    (function() {
      if (window.__gcPollerRunning) return;
      window.__gcPollerRunning = true;

      $SHARED_EXTRACTOR_CORE_JS

      var startedAt = Date.now();
      var MAX_WAIT_MS = 14800;
      var POLL_INTERVAL_MS = 400;
      var STABILIZE_WAIT_MS = 800;

      var foundFirstContent = false;
      var finalizing = false;
      var lastTotalLen = 0;
      var stableSince = 0;
      var pollTimer = null;

      function complete() {
        if (finalizing) return;
        finalizing = true;
        if (pollTimer) clearInterval(pollTimer);
        prepareImagesInDom().then(function() {
          window.__gcPollerRunning = false;
          var finalTurns = collectConversationTurns();
          try {
            window.ShareExtractorBridge.onExtracted(JSON.stringify({
              title: extractTitle(finalTurns),
              turns: finalTurns
            }));
          } catch (err) {
            window.ShareExtractorBridge.onFailed(String(err));
          }
        }).catch(function(err) {
          window.__gcPollerRunning = false;
          window.ShareExtractorBridge.onFailed(String(err));
        });
      }

      function fail(reason) {
        if (finalizing) return;
        finalizing = true;
        if (pollTimer) clearInterval(pollTimer);
        window.__gcPollerRunning = false;
        window.ShareExtractorBridge.onFailed(reason);
      }

      function tick() {
        if (finalizing) return;
        var now = Date.now();
        var elapsed = now - startedAt;
        var turns = collectConversationTurns();
        var totalLen = totalTurnChars(turns);
        var hasImages = hasAnyTurnImage(turns) || hasLargePageImage();

        if ((turns.length > 0 && (totalLen > 20 || hasImages)) || hasImages) {
          if (!foundFirstContent) {
            foundFirstContent = true;
            lastTotalLen = totalLen;
            stableSince = now;
            triggerLazyScroll();
            return;
          }

          if (totalLen > lastTotalLen) {
            lastTotalLen = totalLen;
            stableSince = now;
            triggerLazyScroll();
            return;
          }

          if (now - stableSince >= STABILIZE_WAIT_MS) {
            complete();
            return;
          }
        }

        if (elapsed >= MAX_WAIT_MS) {
          if ((turns.length > 0 && (totalLen > 20 || hasImages)) || hasImages) {
            complete();
          } else {
            fail("Timed out waiting for conversation body");
          }
        }
      }

      pollTimer = setInterval(tick, POLL_INTERVAL_MS);
      tick();
    })();
  """

  /**
   * Async one-shot extraction script executed by the visual fallback bottom sheet when
   * the user taps "提取当前页面对话" after dismissing cookie prompts or letting the page load.
   * Waits/inlines content images and delivers JSON via window.ShareExtractorBridge.
   */
  const val MANUAL_EXTRACT_NOW_SCRIPT = """
    (function() {
      $SHARED_EXTRACTOR_CORE_JS
      triggerLazyScroll();
      prepareImagesInDom().then(function() {
        var turns = collectConversationTurns();
        var payload = JSON.stringify({
          title: extractTitle(turns),
          turns: turns
        });
        if (window.ShareExtractorBridge && window.ShareExtractorBridge.onExtracted) {
          window.ShareExtractorBridge.onExtracted(payload);
        }
      }).catch(function(err) {
        if (window.ShareExtractorBridge && window.ShareExtractorBridge.onFailed) {
          window.ShareExtractorBridge.onFailed(String(err));
        }
      });
    })();
  """
}
