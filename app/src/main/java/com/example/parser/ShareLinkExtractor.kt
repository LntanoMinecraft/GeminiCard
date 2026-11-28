package com.example.parser

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.model.ChatDocument
import com.example.model.Role
import kotlinx.coroutines.CancellableContinuation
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

  private val SHARE_URL_REGEX = Regex(
    """https?://(?:g\.co/gemini/share/[A-Za-z0-9_-]+|gemini\.google\.com/share/[A-Za-z0-9_-]+)"""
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
    return SHARE_URL_REGEX.find(text)?.value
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
      mainHandler.postDelayed(timeoutRunnable, 12_000L)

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
      }
      wv.addJavascriptInterface(bridge, "ShareExtractorBridge")
      wv.webViewClient = object : WebViewClient() {
        override fun onPageFinished(view: WebView?, loadedUrl: String?) {
          super.onPageFinished(view, loadedUrl)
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
   * MutationObserver script that waits until DOM node count stabilizes for 600ms (max 10s),
   * then extracts prompts and model responses preserving code language classes and math nodes.
   */
  private const val EXTRACTION_SCRIPT = """
    (function() {
      if (window.__gcExtractorRunning) return;
      window.__gcExtractorRunning = true;

      var quietTimer = null;
      var maxTimer = null;
      var lastCount = 0;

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
          if (tag === "script" || tag === "style" || tag === "button") return;

          if (tag === "pre") {
            var codeEl = node.querySelector("code") || node;
            var cls = (codeEl.className || "") + " " + (node.className || "");
            var langMatch = cls.match(/language-([a-zA-Z0-9_+-]+)/);
            var lang = langMatch ? langMatch[1].toLowerCase() : "";
            out.push("\n```" + lang + "\n" + (codeEl.innerText || codeEl.textContent || "").trim() + "\n```\n\n");
            return;
          }
          if (node.classList && (node.classList.contains("math-block") || node.classList.contains("katex-display"))) {
            var ann = node.querySelector('annotation[encoding="application/x-tex"]');
            var tex = ann ? ann.textContent : (node.getAttribute("data-math") || node.textContent || "");
            out.push("\n$$\n" + tex.trim() + "\n$$\n\n");
            return;
          }
          if (node.classList && (node.classList.contains("math-inline") || node.classList.contains("katex"))) {
            var annIn = node.querySelector('annotation[encoding="application/x-tex"]');
            if (annIn) {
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
          if (tag === "p" || tag === "div" || tag === "h1" || tag === "h2" || tag === "h3" || tag === "blockquote") {
            if (tag === "h1") out.push("# ");
            else if (tag === "h2") out.push("## ");
            else if (tag === "h3") out.push("### ");
            else if (tag === "blockquote") out.push("> ");
            Array.prototype.forEach.call(node.childNodes, walk);
            out.push("\n\n");
            return;
          }
          Array.prototype.forEach.call(node.childNodes, walk);
        }
        walk(root);
        return out.join("").replace(/\n{3,}/g, "\n\n").trim();
      }

      function runExtract() {
        try {
          if (observer) observer.disconnect();
          clearTimeout(quietTimer);
          clearTimeout(maxTimer);

          var turns = [];
          var queries = document.querySelectorAll("user-query, .query-text, [data-test-id='user-query']");
          var responses = document.querySelectorAll("model-response, message-content, .model-response-text, .markdown");

          if (queries.length > 0 || responses.length > 0) {
            var ordered = document.querySelectorAll("user-query, model-response, [data-test-id='user-query'], message-content");
            if (ordered.length > 0) {
              Array.prototype.forEach.call(ordered, function(el) {
                var tag = el.tagName.toLowerCase();
                var isUser = tag === "user-query" || el.getAttribute("data-test-id") === "user-query";
                var text = nodeToMarkdown(el);
                if (text) turns.push({ role: isUser ? "USER" : "MODEL", markdown: text });
              });
            } else {
              Array.prototype.forEach.call(queries, function(q) {
                var t = nodeToMarkdown(q);
                if (t) turns.push({ role: "USER", markdown: t });
              });
              Array.prototype.forEach.call(responses, function(r) {
                var t = nodeToMarkdown(r);
                if (t) turns.push({ role: "MODEL", markdown: t });
              });
            }
          }

          var title = (document.title || "").replace(/\s*-\s*Gemini\s*$/i, "").trim();
          window.ShareExtractorBridge.onExtracted(JSON.stringify({ title: title, turns: turns }));
        } catch (err) {
          window.ShareExtractorBridge.onFailed(String(err));
        }
      }

      function scheduleQuietCheck() {
        var count = document.querySelectorAll("*").length;
        if (count !== lastCount) {
          lastCount = count;
          clearTimeout(quietTimer);
          quietTimer = setTimeout(runExtract, 600);
        }
      }

      var observer = new MutationObserver(scheduleQuietCheck);
      if (document.body) {
        observer.observe(document.body, { childList: true, subtree: true });
      }
      quietTimer = setTimeout(runExtract, 1500);
      maxTimer = setTimeout(runExtract, 9500);
    })();
  """
}
