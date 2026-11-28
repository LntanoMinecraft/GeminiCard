package com.example.parser

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.model.ChatDocument
import com.example.model.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume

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
      var webView: WebView? = WebView(context.applicationContext)
      var finished = false

      fun cleanup() {
        mainHandler.removeCallbacksAndMessages(null)
        webView?.let { wv ->
          wv.stopLoading()
          wv.removeJavascriptInterface("ShareExtractorBridge")
          wv.destroy()
        }
        webView = null
      }

      fun finish(result: ShareExtractResult) {
        if (finished) return
        finished = true
        cleanup()
        if (cont.isActive) cont.resume(result)
      }

      val timeoutRunnable = Runnable {
        finish(ShareExtractResult.Failed(url, "Timeout waiting for shared conversation"))
      }
      mainHandler.postDelayed(timeoutRunnable, 15_000L)

      cont.invokeOnCancellation {
        mainHandler.post { cleanup() }
      }

      val bridge = ExtractorBridge(
        onPayload = { payloadJson ->
          mainHandler.post {
            val parsed = runCatching { json.decodeFromString<ExtractedPayload>(payloadJson) }.getOrNull()
            if (parsed == null || parsed.turns.isEmpty()) {
              finish(ShareExtractResult.Failed(url, "Empty conversation structure"))
            } else {
              val pairs = parsed.turns
                .filter { it.markdown.isNotBlank() }
                .map { turn ->
                  val role = if (turn.role.equals("USER", ignoreCase = true)) Role.USER else Role.MODEL
                  role to turn.markdown
                }
              if (pairs.isEmpty()) {
                finish(ShareExtractResult.Failed(url, "No readable blocks extracted"))
              } else {
                val doc = MarkdownBlockParser.fromExtractedTurns(
                  extractedTurns = pairs,
                  title = parsed.title.ifBlank { fallbackTitle },
                  sourceUrl = url,
                )
                finish(ShareExtractResult.Success(doc))
              }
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
      wv.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        loadsImagesAutomatically = false
        blockNetworkImage = true
        cacheMode = WebSettings.LOAD_DEFAULT
        // Strip "; wv" WebView marker to present standard mobile Chrome User-Agent
        val defaultUa = userAgentString.orEmpty()
        userAgentString = if (defaultUa.isNotBlank()) {
          defaultUa.replace("; wv", "").replace("Version/4.0 ", "")
        } else {
          "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        }
      }

      val cookieManager = CookieManager.getInstance()
      cookieManager.setAcceptCookie(true)
      cookieManager.setAcceptThirdPartyCookies(wv, true)

      wv.addJavascriptInterface(bridge, "ShareExtractorBridge")
      wv.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(
          view: WebView?,
          request: WebResourceRequest?,
        ): Boolean {
          // Allow 302 redirects (share.gemini.google / g.co/gemini/share -> gemini.google.com/share)
          // to complete inside the hidden WebView instead of opening an external browser.
          return false
        }

        override fun onPageFinished(view: WebView?, loadedUrl: String?) {
          super.onPageFinished(view, loadedUrl)
          if (loadedUrl.isNullOrBlank() || loadedUrl == "about:blank") return
          // Wait until redirected away from pure shortlink host when possible, or inject observer
          view?.evaluateJavascript(EXTRACTION_SCRIPT, null)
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
   * MutationObserver DOM extractor:
   * 1) Waits for Gemini share conversation nodes (or semantic <main> content) to hydrate and stabilize.
   * 2) Prioritizes explicit user-query / model-response / message-content / [data-test-id] elements
   *    while preserving <pre><code> language classes, tables, and KaTeX/math formulas.
   * 3) Falls back to semantic paragraphs, headings, lists, tables, and code blocks inside <main>.
   */
  private const val EXTRACTION_SCRIPT = """
    (function() {
      if (window.__gcExtractorRunning) return;
      window.__gcExtractorRunning = true;

      var quietTimer = null;
      var maxTimer = null;
      var lastSig = "";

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

      function nodeToMarkdown(root) {
        var out = [];
        function walk(node) {
          if (!node) return;
          if (node.nodeType === 3) {
            out.push(node.nodeValue || "");
            return;
          }
          if (node.nodeType !== 1) return;
          var tag = node.tagName.toLowerCase();
          if (tag === "script" || tag === "style" || tag === "button" || tag === "nav" || tag === "footer" || tag === "svg") return;

          if (tag === "pre") {
            var codeEl = node.querySelector("code") || node;
            var cls = (codeEl.className || "") + " " + (node.className || "");
            var langMatch = cls.match(/language-([a-zA-Z0-9_+-]+)/);
            var lang = langMatch ? langMatch[1].toLowerCase() : "";
            var codeText = (codeEl.innerText || codeEl.textContent || "").replace(/\n+$/, "");
            if (codeText.trim()) {
              out.push("\n```" + lang + "\n" + codeText + "\n```\n\n");
            }
            return;
          }
          if (tag === "table") {
            out.push(extractTableMarkdown(node));
            return;
          }
          if (node.classList && (node.classList.contains("math-block") || node.classList.contains("katex-display"))) {
            var ann = node.querySelector('annotation[encoding="application/x-tex"]');
            var tex = ann ? ann.textContent : (node.getAttribute("data-math") || node.textContent || "");
            if (tex.trim()) out.push("\n$$\n" + tex.trim() + "\n$$\n\n");
            return;
          }
          if (node.classList && (node.classList.contains("math-inline") || node.classList.contains("katex"))) {
            var annIn = node.querySelector('annotation[encoding="application/x-tex"]');
            if (annIn && annIn.textContent) {
              out.push("$" + annIn.textContent.trim() + "$");
              return;
            }
          }
          if (tag === "code") {
            out.push("`" + (node.textContent || "") + "`");
            return;
          }
          if (tag === "br") {
            out.push("\n");
            return;
          }
          if (tag === "li") {
            out.push("- ");
            Array.prototype.forEach.call(node.childNodes, walk);
            out.push("\n");
            return;
          }
          if (tag === "p" || tag === "h1" || tag === "h2" || tag === "h3" || tag === "h4" || tag === "blockquote") {
            if (tag === "h1") out.push("# ");
            else if (tag === "h2") out.push("## ");
            else if (tag === "h3") out.push("### ");
            else if (tag === "h4") out.push("#### ");
            else if (tag === "blockquote") out.push("> ");
            Array.prototype.forEach.call(node.childNodes, walk);
            out.push("\n\n");
            return;
          }
          if (tag === "div" || tag === "section" || tag === "article") {
            var beforeLen = out.length;
            Array.prototype.forEach.call(node.childNodes, walk);
            if (out.length > beforeLen) out.push("\n");
            return;
          }
          Array.prototype.forEach.call(node.childNodes, walk);
        }
        walk(root);
        return out.join("").replace(/[ \t]+\n/g, "\n").replace(/\n{3,}/g, "\n\n").trim();
      }

      function collectTurns() {
        var turns = [];

        // Priority 1: Dedicated Gemini conversation turn elements
        var ordered = document.querySelectorAll(
          "user-query, model-response, [data-test-id='user-query'], [data-test-id='model-response'], [data-test-id*='query'], [data-test-id*='response'], message-content"
        );

        var filtered = [];
        Array.prototype.forEach.call(ordered, function(el) {
          // Skip nested matches (e.g. message-content inside model-response)
          for (var i = 0; i < filtered.length; i++) {
            if (filtered[i].contains(el)) return;
          }
          filtered.push(el);
        });

        if (filtered.length > 0) {
          filtered.forEach(function(el) {
            var tag = el.tagName.toLowerCase();
            var testId = (el.getAttribute("data-test-id") || "").toLowerCase();
            var isUser = tag === "user-query" || testId.indexOf("user-query") !== -1 || testId.indexOf("prompt") !== -1;
            var md = nodeToMarkdown(el);
            if (md) turns.push({ role: isUser ? "USER" : "MODEL", markdown: md });
          });
        }

        // Priority 2: Fallback semantic extraction from <main>
        if (turns.length === 0) {
          var mainEl = document.querySelector("main, [role='main'], article");
          if (mainEl) {
            var chunks = [];
            var semanticNodes = mainEl.querySelectorAll("h1, h2, h3, h4, p, pre, table, blockquote, ul, ol, .katex-display, .math-block");
            var seen = [];
            Array.prototype.forEach.call(semanticNodes, function(node) {
              for (var j = 0; j < seen.length; j++) {
                if (seen[j].contains(node)) return;
              }
              seen.push(node);
              var md = nodeToMarkdown(node);
              if (md && md.length > 1) chunks.push(md);
            });
            var combined = chunks.join("\n\n").trim();
            if (combined.length >= 16) {
              turns.push({ role: "MODEL", markdown: combined });
            }
          }
        }

        return turns;
      }

      function finishExtract() {
        try {
          if (observer) observer.disconnect();
          clearTimeout(quietTimer);
          clearTimeout(maxTimer);

          var turns = collectTurns();
          var title = (document.title || "").replace(/\s*[-|]\s*Gemini\s*$/i, "").trim();
          window.ShareExtractorBridge.onExtracted(JSON.stringify({ title: title, turns: turns }));
        } catch (err) {
          window.ShareExtractorBridge.onFailed(String(err));
        }
      }

      function scheduleCheck() {
        var turns = collectTurns();
        var sig = turns.length + ":" + turns.reduce(function(acc, t) { return acc + t.markdown.length; }, 0);
        if (turns.length > 0 && sig !== lastSig) {
          lastSig = sig;
          clearTimeout(quietTimer);
          quietTimer = setTimeout(finishExtract, 650);
        }
      }

      var observer = new MutationObserver(scheduleCheck);
      if (document.body) {
        observer.observe(document.body, { childList: true, subtree: true, characterData: true });
      }
      scheduleCheck();
      maxTimer = setTimeout(finishExtract, 11000);
    })();
  """
}
