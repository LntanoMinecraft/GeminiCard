package com.example.renderer

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.R
import com.example.model.ChatDocument
import com.example.model.ExportConfig
import com.example.model.RenderMetrics
import com.example.ui.theme.SystemFontResolver
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.FileInputStream

object CardHtmlBridge {

  const val TEMPLATE_URL = "https://local.geminicard/assets/card_template.html"
  private const val LOCAL_HOST = "local.geminicard"

  private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  @Serializable
  data class RenderLabels(
    val userRole: String,
    val modelRole: String,
    val omissionTemplate: String,
    val emptyCard: String,
  )

  @Serializable
  private data class RenderBlockDto(
    val id: String,
    val type: String,
    val renderedMarkdown: String,
    val included: Boolean,
  )

  @Serializable
  private data class RenderTurnDto(
    val id: String,
    val role: String,
    val included: Boolean,
    val blocks: List<RenderBlockDto>,
  )

  @Serializable
  private data class RenderPayloadDto(
    val requestId: Long,
    val title: String,
    val createdAtText: String,
    val tapClipMode: Boolean,
    val config: ExportConfig,
    val labels: RenderLabels,
    val turns: List<RenderTurnDto>,
  )

  class JsCallback(
    private val onRenderReadyCallback: (RenderMetrics) -> Unit,
    private val onBlockTappedCallback: (String) -> Unit = {},
    private val onRestoreOmittedCallback: (List<String>) -> Unit = {},
    private val onHapticCallback: (String) -> Unit = {},
  ) {
    @JavascriptInterface
    fun onRenderReady(payloadJson: String) {
      val metrics = runCatching { json.decodeFromString<RenderMetrics>(payloadJson) }.getOrNull()
        ?: return
      onRenderReadyCallback(metrics)
    }

    @JavascriptInterface
    fun onBlockTapped(blockId: String) {
      onBlockTappedCallback(blockId)
    }

    @JavascriptInterface
    fun onRestoreOmitted(idsJson: String) {
      val ids = runCatching { json.decodeFromString<List<String>>(idsJson) }.getOrNull() ?: return
      if (ids.isNotEmpty()) {
        onRestoreOmittedCallback(ids)
      }
    }

    @JavascriptInterface
    fun onHaptic(type: String) {
      onHapticCallback(type)
    }
  }

  fun createOfflineWebViewClient(
    context: Context,
    onTemplateLoaded: () -> Unit,
  ): WebViewClient {
    val appContext = context.applicationContext
    return object : WebViewClient() {
      override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
      ): WebResourceResponse? {
        val uri = request?.url ?: return null
        return interceptLocalRequest(appContext, uri)
      }

      override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
      ): Boolean {
        val host = request?.url?.host
        return host != LOCAL_HOST
      }

      override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        if (url == TEMPLATE_URL) {
          onTemplateLoaded()
        }
      }
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  fun configureCardWebView(webView: WebView) {
    webView.settings.apply {
      javaScriptEnabled = true
      domStorageEnabled = false
      loadsImagesAutomatically = true
      blockNetworkImage = false
      mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
      useWideViewPort = false
      loadWithOverviewMode = false
      textZoom = 100
    }
    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(webView, true)
  }

  private fun interceptLocalRequest(context: Context, uri: Uri): WebResourceResponse? {
    if (uri.host != LOCAL_HOST) {
      // Allow fallback https:// / http:// conversation images to load natively in WebView
      val scheme = uri.scheme?.lowercase()
      if (scheme == "https" || scheme == "http") {
        return null
      }
      return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }
    val path = uri.path.orEmpty()
    return when {
      path == "/res/font/google_sans_flex.ttf" -> {
        val sysFont = SystemFontResolver.findSystemGoogleSansFlexFile() ?: return null
        runCatching {
          WebResourceResponse(
            "font/ttf",
            null,
            FileInputStream(sysFont),
          )
        }.getOrNull()
      }
      path == "/res/font/jetbrains_mono.ttf" -> {
        runCatching {
          WebResourceResponse(
            "font/ttf",
            null,
            context.resources.openRawResource(R.font.jetbrains_mono)
          )
        }.getOrNull()
      }
      path.startsWith("/assets/") -> {
        val assetPath = path.removePrefix("/assets/")
        runCatching {
          val stream = context.assets.open(assetPath)
          WebResourceResponse(mimeTypeFor(assetPath), "utf-8", stream)
        }.getOrNull()
      }
      else -> null
    }
  }

  private fun mimeTypeFor(path: String): String = when {
    path.endsWith(".html") -> "text/html"
    path.endsWith(".css") -> "text/css"
    path.endsWith(".js") -> "application/javascript"
    path.endsWith(".woff2") -> "font/woff2"
    path.endsWith(".ttf") -> "font/ttf"
    path.endsWith(".svg") -> "image/svg+xml"
    else -> "application/octet-stream"
  }

  fun buildRenderPayloadJson(
    document: ChatDocument,
    config: ExportConfig,
    tapClipMode: Boolean,
    labels: RenderLabels,
    requestId: Long = 0L,
  ): String {
    val dto = RenderPayloadDto(
      requestId = requestId,
      title = document.title,
      createdAtText = document.createdAtText,
      tapClipMode = tapClipMode,
      config = config,
      labels = labels,
      turns = document.turns.map { turn ->
        RenderTurnDto(
          id = turn.id,
          role = turn.role.name,
          included = turn.included,
          blocks = turn.blocks.map { block ->
            RenderBlockDto(
              id = block.id,
              type = block.type.name,
              renderedMarkdown = block.effectiveMarkdown(),
              included = block.included,
            )
          }
        )
      }
    )
    return json.encodeToString(dto)
  }

  fun evaluateApplyTokens(webView: WebView, tokensJson: String) {
    val quoted = JSONObject.quote(tokensJson)
    webView.evaluateJavascript("window.GeminiCardRenderer && window.GeminiCardRenderer.applyTokens($quoted);", null)
  }

  fun evaluateEnableSystemFont(webView: WebView) {
    val hasFont = SystemFontResolver.hasSystemGoogleSansFlexFile()
    if (hasFont) {
      webView.evaluateJavascript(
        "window.GeminiCardRenderer && window.GeminiCardRenderer.enableSystemGoogleSansFlex(true);",
        null
      )
    }
  }

  fun evaluateRenderCard(webView: WebView, payloadJson: String) {
    val quoted = JSONObject.quote(payloadJson)
    webView.evaluateJavascript("window.GeminiCardRenderer && window.GeminiCardRenderer.renderCard($quoted);", null)
  }

  fun evaluateSetExportMode(webView: WebView, enabled: Boolean, requestId: Long) {
    webView.evaluateJavascript(
      "window.GeminiCardRenderer && window.GeminiCardRenderer.setExportMode($enabled, $requestId);",
      null
    )
  }
}
