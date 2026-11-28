package com.example.parser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.example.GeminiCardApp
import com.example.model.ChatDocument
import com.example.model.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

sealed interface ShareExtractResult {
  data class Success(val document: ChatDocument) : ShareExtractResult
  data class Failed(val url: String, val reason: String) : ShareExtractResult
}

object ShareLinkExtractor {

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

  private val TRAILING_PUNCTUATION = setOf('.', ',', ';', ':', '!', '?', '。', '，', '；', '：', '！', '？', '）', '】', '」')

  private val USER_SAY_PREFIX_REGEX = Regex("""^(?:你说|You\s+said)\s*[:：]?\s*""", RegexOption.IGNORE_CASE)
  private val DUPLICATE_WITH_SPACE_REGEX = Regex("""^([\s\S]+?)\s+\1$""")
  private val MARKDOWN_IMAGE_REGEX = Regex("""!\[[^\]]*]\([^)]+\)""")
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
  )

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

  /**
   * Strips leading accessibility prefixes ("你说" / "You said") and collapses exact duplicated
   * prompt text (e.g. `A + whitespace + A` or `A + A`) while preserving attached markdown images.
   */
  fun cleanUserPromptText(raw: String): String {
    val normalized = raw.replace("\r\n", "\n").trim()
    if (normalized.isEmpty()) return ""

    // Separate markdown image lines from text so dedup operates cleanly on prompt text
    val images = mutableListOf<String>()
    val textOnly = MARKDOWN_IMAGE_REGEX.replace(normalized) { match ->
      images.add(match.value)
      ""
    }.trim()

    var cleaned = collapseDuplicateString(textOnly)
    cleaned = stripUserPrefix(cleaned)
    cleaned = collapseDuplicateString(cleaned)
    cleaned = stripUserPrefix(cleaned)

    return when {
      cleaned.isNotEmpty() && images.isNotEmpty() -> cleaned + "\n\n" + images.joinToString("\n\n")
      cleaned.isNotEmpty() -> cleaned
      images.isNotEmpty() -> images.joinToString("\n\n")
      else -> ""
    }
  }

  private fun stripUserPrefix(input: String): String {
    var result = input.trim()
    repeat(3) {
      val next = USER_SAY_PREFIX_REGEX.replaceFirst(result, "").trim()
      if (next == result) return result
      result = next
    }
    return result
  }

  private fun collapseDuplicateString(input: String): String {
    val trimmed = input.trim()
    if (trimmed.length < 2) return trimmed

    // Case 1: `A + whitespace + A`
    val spacedMatch = DUPLICATE_WITH_SPACE_REGEX.matchEntire(trimmed)
    if (spacedMatch != null) {
      return spacedMatch.groupValues[1].trim()
    }

    // Case 2: Exact consecutive duplicate `A + A` without separating whitespace
    if (trimmed.length % 2 == 0) {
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
    val t = rawTitle.orEmpty().trim()
    if (t.isEmpty()) return true
    if (t.contains("直接体验 Google AI", ignoreCase = true)) return true
    if (t.contains("体验 Google AI", ignoreCase = true)) return true
    if (t.contains("direct access to Google AI", ignoreCase = true)) return true
    if (t.contains("Chat with Google AI", ignoreCase = true)) return true
    if (t.equals("Gemini", ignoreCase = true) || t.equals("Google Gemini", ignoreCase = true)) return true
    if (GENERIC_TITLE_REGEX.matches(t) && (t.contains("Google AI", ignoreCase = true) || t.length <= 16)) {
      return true
    }
    return false
  }

  fun resolveDocumentTitle(
    rawTitle: String?,
    turns: List<Pair<Role, String>>,
    fallbackTitle: String,
  ): String {
    val cleanedRaw = rawTitle.orEmpty()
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

    return fallbackTitle.ifBlank { "Gemini 对话摘录" }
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
          cleanUserPromptText(turn.markdown)
        } else {
          turn.markdown.trim()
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
    )
  }

  @SuppressLint("SetJavaScriptEnabled")
  fun configureExtractorWebView(webView: WebView) {
    webView.settings.apply {
      javaScriptEnabled = true
      domStorageEnabled = true
      loadsImagesAutomatically = true
      blockNetworkImage = false
      mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
      cacheMode = WebSettings.LOAD_DEFAULT
      val defaultUa = userAgentString.orEmpty()
      userAgentString = if (defaultUa.isNotBlank()) {
        defaultUa.replace("; wv", "").replace("Version/4.0 ", "")
      } else {
        "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
      }
    }
    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(webView, true)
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
  ): ShareExtractResult = withContext(Dispatchers.Main) {
    if (!url.startsWith("https://") && !url.startsWith("http://")) {
      return@withContext ShareExtractResult.Failed(url, "Invalid URL scheme")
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
      var finished = false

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

      val timeoutRunnable = Runnable {
        finish(ShareExtractResult.Failed(url, "Timeout waiting for conversation turns"))
      }
      mainHandler.postDelayed(timeoutRunnable, 15_500L)

      cont.invokeOnCancellation {
        mainHandler.post { cleanup() }
      }

      val bridge = ExtractorBridge(
        onPayload = { payloadJson ->
          mainHandler.post {
            val doc = parseExtractedJson(payloadJson, url, fallbackTitle)
            if (doc == null) {
              finish(ShareExtractResult.Failed(url, "No conversation turns found"))
            } else {
              finish(ShareExtractResult.Success(doc))
            }
          }
        },
        onError = { err ->
          mainHandler.post {
            finish(ShareExtractResult.Failed(url, err))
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
      wv.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(
          view: WebView?,
          request: WebResourceRequest?,
        ): Boolean = false

        override fun onPageFinished(view: WebView?, loadedUrl: String?) {
          super.onPageFinished(view, loadedUrl)
          if (loadedUrl.isNullOrBlank() || loadedUrl == "about:blank") return
          view?.evaluateJavascript(POLLING_EXTRACTION_SCRIPT, null)
        }

        override fun onReceivedError(
          view: WebView?,
          request: WebResourceRequest?,
          error: WebResourceError?,
        ) {
          if (request?.isForMainFrame == true) {
            finish(ShareExtractResult.Failed(url, error?.description?.toString() ?: "Network error"))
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
   * - Clean USER prompt extraction (clones node, strips accessibility/hidden elements,
   *   reads innermost `.query-text-line` / `.query-text`, strips "你说"/"You said" & dedupes)
   * - Content image extraction with size/avatar filtering & Base64 Data URI inlining
   *   (canvas.toDataURL -> fetch/FileReader -> https fallback)
   * - Boilerplate/disclaimer filtering & rich Markdown preservation (code, tables, lists, LaTeX)
   */
  private const val SHARED_EXTRACTOR_CORE_JS = """
    var SKIP_TAGS = {
      script: 1, style: 1, noscript: 1, button: 1, nav: 1, header: 1, footer: 1,
      aside: 1, svg: 1, form: 1, input: 1, textarea: 1, select: 1, iframe: 1,
      "mat-icon": 1, "mat-toolbar": 1, "bard-sidenav": 1, "share-footer": 1,
      "feedback-buttons": 1, "message-actions": 1, "tts-control": 1, "response-footer": 1,
      "bard-avatar": 1
    };

    var HIDDEN_SELECTOR = ".cdk-visually-hidden, .sr-only, [aria-hidden='true'], button, mat-icon";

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

    function isBoilerplateText(text) {
      var trimmed = String(text || "").trim();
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
      if (el.getAttribute("aria-hidden") === "true") return true;
      var role = (el.getAttribute("role") || "").toLowerCase();
      if (role === "navigation" || role === "banner" || role === "contentinfo" || role === "dialog" || role === "toolbar") {
        return true;
      }
      var cls = String(el.className || "").toLowerCase();
      if (
        cls.indexOf("cdk-visually-hidden") !== -1 ||
        cls.indexOf("sr-only") !== -1 ||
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

    function queryAllDeep(root, selector) {
      var results = [];
      var visited = new Set();

      function walkRoot(node) {
        if (!node || visited.has(node)) return;
        visited.add(node);
        if (node.querySelectorAll) {
          try {
            var matched = node.querySelectorAll(selector);
            for (var i = 0; i < matched.length; i++) {
              results.push(matched[i]);
            }
          } catch (e) {}
        }
        var children = node.children || [];
        for (var j = 0; j < children.length; j++) {
          var child = children[j];
          if (child.shadowRoot) {
            walkRoot(child.shadowRoot);
          }
          walkRoot(child);
        }
      }

      walkRoot(root);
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
      var unique = [];
      for (var i = 0; i < nodes.length; i++) {
        var el = nodes[i];
        if (!el || isExcludedChromeElement(el)) continue;
        var insideExisting = false;
        for (var j = 0; j < unique.length; j++) {
          if (isDescendantDeep(unique[j], el)) {
            insideExisting = true;
            break;
          }
        }
        if (!insideExisting) {
          unique.push(el);
        }
      }
      return unique;
    }

    function filterInnermostNodes(nodes) {
      var valid = [];
      for (var i = 0; i < nodes.length; i++) {
        if (nodes[i] && !isExcludedChromeElement(nodes[i])) {
          valid.push(nodes[i]);
        }
      }
      return valid.filter(function(el, idx) {
        for (var j = 0; j < valid.length; j++) {
          if (idx !== j && isDescendantDeep(el, valid[j])) {
            return false;
          }
        }
        return true;
      });
    }

    function cloneWithoutHidden(el) {
      var clone = el.cloneNode(true);
      try {
        var junk = clone.querySelectorAll(HIDDEN_SELECTOR);
        for (var i = junk.length - 1; i >= 0; i--) {
          if (junk[i].parentNode) {
            junk[i].parentNode.removeChild(junk[i]);
          }
        }
      } catch (e) {}
      return clone;
    }

    function collapseDuplicateJs(input) {
      var s = String(input || "").trim();
      var spaced = s.match(/^([\s\S]+?)\s+\1$/);
      if (spaced && spaced[1]) {
        return spaced[1].trim();
      }
      if (s.length >= 2 && s.length % 2 === 0) {
        var half = s.length / 2;
        if (s.slice(0, half) === s.slice(half)) {
          return s.slice(0, half).trim();
        }
      }
      return s;
    }

    function cleanUserPromptString(raw) {
      var s = String(raw || "").replace(/\r\n/g, "\n").trim();
      var prefixRe = /^(?:你说|You\s+said)\s*[:：]?\s*/i;
      s = collapseDuplicateJs(s);
      for (var k = 0; k < 3; k++) {
        var next = s.replace(prefixRe, "").trim();
        if (next === s) break;
        s = next;
      }
      s = collapseDuplicateJs(s);
      for (var m = 0; m < 2; m++) {
        var next2 = s.replace(prefixRe, "").trim();
        if (next2 === s) break;
        s = next2;
      }
      return s;
    }

    function resolveRawImgSrc(img) {
      if (!img) return "";
      var src = (img.currentSrc || img.getAttribute("src") || img.getAttribute("data-src") || img.getAttribute("data-lazy-src") || "").trim();
      if (!src || src === "about:blank" || /^javascript:/i.test(src)) return "";
      if (/^data:image\/svg\+xml/i.test(src) || /\.svg(?:\?|$)/i.test(src)) return "";
      if (/^data:image\/gif;base64,R0lGODlhAQAB/i.test(src)) return "";
      return src;
    }

    function isAvatarOrUiIcon(img, src) {
      var meta = [
        img.className || "",
        img.getAttribute("alt") || "",
        img.getAttribute("aria-label") || "",
        img.getAttribute("data-test-id") || "",
        src || ""
      ].join(" ").toLowerCase();

      if (/(?:avatar|profile[-_]?pic|user[-_]?icon|bard[-_]?avatar|sparkle|favicon|brand[-_]?logo|gstatic\.com\/lamda\/images\/sparkle|googleusercontent\.com\/a\/)/i.test(meta)) {
        return true;
      }

      var p = img.parentElement;
      for (var depth = 0; depth < 3 && p; depth++) {
        var pMeta = (p.tagName + " " + (p.className || "")).toLowerCase();
        if (/(?:avatar|profile|icon|badge|toolbar|header|footer|action-bar|chip)/.test(pMeta)) {
          return true;
        }
        p = p.parentElement;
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
      if (rect.width > 0 && rect.height > 0 && (rect.width < 64 || rect.height < 64)) {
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
        var timer = setTimeout(function() { finish(img.complete && img.naturalWidth > 0); }, timeoutMs || 2500);
        img.addEventListener("load", onLoad);
        img.addEventListener("error", onErr);
      });
    }

    function tryCanvasToDataUrl(img) {
      try {
        var w = img.naturalWidth || 0;
        var h = img.naturalHeight || 0;
        if (w < 64 || h < 64) return null;
        var maxDim = 1600;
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
        var dataUrl = canvas.toDataURL("image/jpeg", 0.9);
        if (dataUrl && dataUrl.indexOf("data:image/") === 0) {
          return dataUrl;
        }
      } catch (e) {}
      return null;
    }

    function tryFetchToDataUrl(src) {
      if (!src || !/^https?:\/\//i.test(src) || typeof fetch !== "function") {
        return Promise.resolve(null);
      }
      return fetch(src, { credentials: "include" })
        .then(function(resp) {
          if (!resp || !resp.ok) return null;
          return resp.blob();
        })
        .then(function(blob) {
          if (!blob || !blob.type || blob.type.indexOf("image/") !== 0 || blob.type.indexOf("svg") !== -1) {
            return null;
          }
          if (blob.size > 4 * 1024 * 1024) return null;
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

    function prepareImagesInDom() {
      var imgs = queryAllDeep(document, "share-turn-viewer img, user-query img, model-response img, message-content img, .markdown img, response-container img");
      if (!imgs.length) return Promise.resolve();

      var tasks = imgs.map(function(img) {
        if (!img || isExcludedChromeElement(img)) return Promise.resolve();
        var rawSrc = resolveRawImgSrc(img);
        if (!rawSrc || isAvatarOrUiIcon(img, rawSrc)) {
          img.setAttribute("data-gc-skip-img", "1");
          return Promise.resolve();
        }
        return waitForImageReady(img, 2500).then(function() {
          var liveSrc = resolveRawImgSrc(img) || rawSrc;
          if (!liveSrc || isAvatarOrUiIcon(img, liveSrc) || isSmallOrBrokenImage(img)) {
            img.setAttribute("data-gc-skip-img", "1");
            return;
          }
          if (liveSrc.indexOf("data:image/") === 0) {
            img.setAttribute("data-gc-resolved-src", liveSrc);
            return;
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

      return Promise.race([
        Promise.all(tasks),
        new Promise(function(resolve) { setTimeout(resolve, 4500); })
      ]);
    }

    function getImgMarkdown(img) {
      if (!img || img.getAttribute("data-gc-skip-img") === "1") return "";
      var resolved = img.getAttribute("data-gc-resolved-src") || "";
      if (!resolved) {
        var raw = resolveRawImgSrc(img);
        if (!raw || isAvatarOrUiIcon(img, raw) || isSmallOrBrokenImage(img)) return "";
        resolved = raw;
      }
      if (!/^(?:data:image\/|https?:\/\/)/i.test(resolved)) return "";
      return "\n\n![](" + resolved + ")\n\n";
    }

    function extractUserTurnMarkdown(userEl) {
      if (!userEl) return "";
      var text = "";

      // Priority 1: innermost .query-text-line nodes joined by newline
      var lineNodes = filterInnermostNodes(queryAllDeep(userEl, ".query-text-line"));
      if (lineNodes.length > 0) {
        var lines = [];
        lineNodes.forEach(function(ln) {
          var cleanClone = cloneWithoutHidden(ln);
          var t = (cleanClone.innerText || cleanClone.textContent || "").trim();
          if (t && !isBoilerplateText(t)) lines.push(t);
        });
        text = lines.join("\n");
      }

      // Priority 2: innermost .query-text container (never concatenate outer <user-query>)
      if (!text) {
        var qtNodes = filterInnermostNodes(queryAllDeep(userEl, ".query-text"));
        if (qtNodes.length > 0) {
          var qtParts = [];
          qtNodes.forEach(function(qt) {
            var cleanClone = cloneWithoutHidden(qt);
            var t = (cleanClone.innerText || cleanClone.textContent || "").trim();
            if (t && !isBoilerplateText(t)) qtParts.push(t);
          });
          text = qtParts.join("\n");
        }
      }

      // Priority 3: clone userEl directly after stripping accessibility/hidden elements
      if (!text) {
        var fallbackClone = cloneWithoutHidden(userEl);
        text = (fallbackClone.innerText || fallbackClone.textContent || "").trim();
      }

      text = cleanUserPromptString(text);

      // Preserve any valid user-attached content images inside <user-query>
      var imgMdList = [];
      var userImgs = queryAllDeep(userEl, "img");
      userImgs.forEach(function(img) {
        var mdImg = getImgMarkdown(img).trim();
        if (mdImg && imgMdList.indexOf(mdImg) === -1) {
          imgMdList.push(mdImg);
        }
      });

      if (text && imgMdList.length) {
        return text + "\n\n" + imgMdList.join("\n\n");
      }
      if (text) return text;
      if (imgMdList.length) return imgMdList.join("\n\n");
      return "";
    }

    function extractTableMarkdown(tableEl) {
      var rows = Array.prototype.slice.call(tableEl.querySelectorAll("tr"));
      if (!rows.length) return "";
      var mdRows = [];
      rows.forEach(function(tr, rIdx) {
        var cells = Array.prototype.slice.call(tr.querySelectorAll("th, td")).map(function(c) {
          return (c.innerText || c.textContent || "").replace(/\s+/g, " ").replace(/\|/g, "\\|").trim();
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
          var codeText = (codeEl.innerText || codeEl.textContent || "").replace(/\n+$/, "");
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
          olItems.forEach(function(li, idx) {
            out.push((idx + 1) + ". ");
            walkChildren(li);
            out.push("\n");
          });
          out.push("\n");
          return;
        }
        if (tag === "ul") {
          var ulItems = Array.prototype.filter.call(node.children || [], function(c) { return c.tagName && c.tagName.toLowerCase() === "li"; });
          ulItems.forEach(function(li) {
            out.push("- ");
            walkChildren(li);
            out.push("\n");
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

      var lines = out.join("").replace(/[ \t]+\n/g, "\n").split("\n");
      var cleanedLines = lines.filter(function(line) {
        var trimmed = line.trim();
        if (!trimmed) return true;
        return !isBoilerplateText(trimmed);
      });
      return cleanedLines.join("\n").replace(/\n{3,}/g, "\n\n").trim();
    }

    function collectConversationTurns() {
      var turns = [];

      // Strategy A: Paired <share-turn-viewer> containers (standard Gemini Share DOM)
      var viewers = filterTopLevelNodes(queryAllDeep(document, "share-turn-viewer"));
      if (viewers.length > 0) {
        viewers.forEach(function(viewer) {
          var qNodes = filterTopLevelNodes(queryAllDeep(viewer, "user-query, .query-text, [data-test-id='user-query'], [data-message-author-role='user']"));
          var rNodes = filterTopLevelNodes(queryAllDeep(viewer, "model-response, message-content, .model-response-text, .markdown, [data-test-id='model-response'], [data-message-author-role='model']"));
          qNodes.forEach(function(q) {
            var md = extractUserTurnMarkdown(q);
            if (md && !isBoilerplateText(md)) turns.push({ role: "USER", markdown: md });
          });
          rNodes.forEach(function(r) {
            var md = nodeToMarkdown(r);
            if (md && !isBoilerplateText(md)) turns.push({ role: "MODEL", markdown: md });
          });
        });
      }

      // Strategy B: Direct DOM-ordered turn elements across document + open shadowRoots
      if (turns.length === 0) {
        var selector = [
          "user-query",
          "model-response",
          "response-container",
          "message-content",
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
            roleAttr === "user" ||
            testId === "user-query" ||
            cls.indexOf("query-text") !== -1;

          var md = isUser ? extractUserTurnMarkdown(el) : nodeToMarkdown(el);
          if (md && !isBoilerplateText(md)) {
            turns.push({ role: isUser ? "USER" : "MODEL", markdown: md });
          }
        });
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
      var s = String(t || "").trim();
      if (!s) return true;
      if (/直接体验\s*Google\s*AI/i.test(s) || /体验\s*Google\s*AI/i.test(s)) return true;
      if (/direct\s+access\s+to\s+Google\s+AI/i.test(s) || /Chat\s+with\s+Google\s+AI/i.test(s)) return true;
      if (/^(?:Google\s+)?Gemini$/i.test(s)) return true;
      return false;
    }

    function extractTitle(turns) {
      var titleEl = document.querySelector("h1.share-title, .conversation-title, [data-test-id='conversation-title']");
      var rawTitle = titleEl ? (titleEl.textContent || "").trim() : (document.title || "");
      var cleaned = rawTitle.replace(/\s*[-—–|]\s*(?:Google\s+)?Gemini\s*$/i, "").trim();
      if (!isGenericTitle(cleaned)) {
        return cleaned;
      }
      if (turns && turns.length) {
        for (var i = 0; i < turns.length; i++) {
          if (turns[i].role === "USER") {
            var plain = String(turns[i].markdown || "")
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

        if (turns.length > 0 && (totalLen > 20 || hasAnyTurnImage(turns))) {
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
          if (turns.length > 0 && (totalLen > 20 || hasAnyTurnImage(turns))) {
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
