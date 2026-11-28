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
   * Parses the JSON emitted by [POLLING_EXTRACTION_SCRIPT] or [MANUAL_EXTRACT_NOW_SCRIPT] into a [ChatDocument],
   * returning null if no meaningful conversation body (> 20 chars) was extracted.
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
        role to turn.markdown.trim()
      }
      .filter { (_, md) -> md.isNotBlank() }

    val totalBodyChars = pairs.sumOf { (_, md) -> md.length }
    if (pairs.isEmpty() || totalBodyChars <= 20) return null

    return MarkdownBlockParser.fromExtractedTurns(
      extractedTurns = pairs,
      title = parsed.title.ifBlank { fallbackTitle },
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
        // Fallback layout sizing if no Activity window is available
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
        ): Boolean {
          // Allow 302 redirects (share.gemini.google / g.co/gemini/share -> gemini.google.com/share)
          // to complete inside the WebView instead of launching an external browser.
          return false
        }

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

  private class ExtractorBridge(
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

  /**
   * Shared DOM extraction core supporting open shadowRoot traversal, boilerplate/disclaimer
   * filtering, DOM-order USER/MODEL turn pairing, code blocks, tables, lists, bold, and LaTeX math.
   */
  private const val SHARED_EXTRACTOR_CORE_JS = """
    var SKIP_TAGS = {
      script: 1, style: 1, noscript: 1, button: 1, nav: 1, header: 1, footer: 1,
      aside: 1, svg: 1, form: 1, input: 1, textarea: 1, select: 1, iframe: 1,
      "mat-toolbar": 1, "bard-sidenav": 1, "share-footer": 1, "feedback-buttons": 1,
      "message-actions": 1, "tts-control": 1, "response-footer": 1
    };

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
      var role = (el.getAttribute("role") || "").toLowerCase();
      if (role === "navigation" || role === "banner" || role === "contentinfo" || role === "dialog" || role === "toolbar") {
        return true;
      }
      var cls = String(el.className || "").toLowerCase();
      if (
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

      // Strip boilerplate disclaimer lines while preserving all real content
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
            var md = nodeToMarkdown(q);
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

          var md = nodeToMarkdown(el);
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
      return turns.reduce(function(sum, t) { return sum + (t.markdown ? t.markdown.length : 0); }, 0);
    }

    function extractTitle() {
      var titleEl = document.querySelector("h1.share-title, .conversation-title, [data-test-id='conversation-title']");
      var rawTitle = titleEl ? (titleEl.textContent || "").trim() : (document.title || "");
      return rawTitle.replace(/\s*[-|]\s*Gemini\s*$/i, "").trim();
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
   * - Scrolls once to wake lazy-loaded turns, then waits 800ms until total length stabilizes.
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
      var lastTotalLen = 0;
      var stableSince = 0;
      var pollTimer = null;

      function complete(turns) {
        if (pollTimer) clearInterval(pollTimer);
        window.__gcPollerRunning = false;
        try {
          window.ShareExtractorBridge.onExtracted(JSON.stringify({
            title: extractTitle(),
            turns: turns
          }));
        } catch (err) {
          window.ShareExtractorBridge.onFailed(String(err));
        }
      }

      function fail(reason) {
        if (pollTimer) clearInterval(pollTimer);
        window.__gcPollerRunning = false;
        window.ShareExtractorBridge.onFailed(reason);
      }

      function tick() {
        var now = Date.now();
        var elapsed = now - startedAt;
        var turns = collectConversationTurns();
        var totalLen = totalTurnChars(turns);

        if (turns.length > 0 && totalLen > 20) {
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
            complete(turns);
            return;
          }
        }

        if (elapsed >= MAX_WAIT_MS) {
          if (turns.length > 0 && totalLen > 20) {
            complete(turns);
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
   * Immediate one-shot extraction script executed by the visual fallback bottom sheet when
   * the user taps "提取当前页面对话" after dismissing cookie prompts or letting the page load.
   */
  const val MANUAL_EXTRACT_NOW_SCRIPT = """
    (function() {
      $SHARED_EXTRACTOR_CORE_JS
      triggerLazyScroll();
      var turns = collectConversationTurns();
      return JSON.stringify({
        title: extractTitle(),
        turns: turns
      });
    })();
  """
}
