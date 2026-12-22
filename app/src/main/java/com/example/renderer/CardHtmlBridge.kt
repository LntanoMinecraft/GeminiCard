package com.example.renderer

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.R
import com.example.data.CardImageStore
import com.example.model.BlockType
import com.example.model.ChatDocument
import com.example.model.ExportConfig
import com.example.model.RenderMetrics
import com.example.ui.theme.SystemFontResolver
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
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
    val imageUrl: String? = null,
    val imageCaption: String? = null,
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
    val isDarkCanvas: Boolean,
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

  @Suppress("DEPRECATION")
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
      // Prevent Android dark mode from algorithmically inverting light card templates
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        isAlgorithmicDarkeningAllowed = false
      } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        forceDark = WebSettings.FORCE_DARK_OFF
      }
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
      path.startsWith("/card_images/") -> {
        val fileName = path.removePrefix("/card_images/").trim()
        if (fileName.isEmpty() || fileName.contains('/') || fileName.contains("..")) return null
        val dir = CardImageStore.imagesDir(context).canonicalFile
        val target = runCatching { File(dir, fileName).canonicalFile }.getOrNull() ?: return null
        if (target.parentFile != dir || !target.exists()) return null
        runCatching {
          WebResourceResponse(
            mimeTypeFor(fileName),
            null,
            FileInputStream(target),
          )
        }.getOrNull()
      }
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
          val mime = mimeTypeFor(assetPath)
          val encoding = if (isTextMimeType(mime)) "utf-8" else null
          WebResourceResponse(mime, encoding, stream)
        }.getOrNull()
      }
      else -> null
    }
  }

  private fun isTextMimeType(mime: String): Boolean =
    mime.startsWith("text/") || mime == "application/javascript" || mime == "image/svg+xml"

  private fun mimeTypeFor(path: String): String = when {
    path.endsWith(".html", ignoreCase = true) -> "text/html"
    path.endsWith(".css", ignoreCase = true) -> "text/css"
    path.endsWith(".js", ignoreCase = true) -> "application/javascript"
    path.endsWith(".woff2", ignoreCase = true) -> "font/woff2"
    path.endsWith(".ttf", ignoreCase = true) -> "font/ttf"
    path.endsWith(".svg", ignoreCase = true) -> "image/svg+xml"
    path.endsWith(".jpg", ignoreCase = true) || path.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
    path.endsWith(".png", ignoreCase = true) -> "image/png"
    path.endsWith(".webp", ignoreCase = true) -> "image/webp"
    path.endsWith(".gif", ignoreCase = true) -> "image/gif"
    else -> "application/octet-stream"
  }

  fun buildRenderPayloadJson(
    context: Context,
    document: ChatDocument,
    config: ExportConfig,
    isDarkCanvas: Boolean,
    tapClipMode: Boolean,
    labels: RenderLabels,
    requestId: Long = 0L,
  ): String {
    val dto = RenderPayloadDto(
      requestId = requestId,
      title = document.effectiveTitle,
      createdAtText = document.createdAtText,
      tapClipMode = tapClipMode,
      isDarkCanvas = isDarkCanvas,
      config = config,
      labels = labels,
      turns = document.turns.map { turn ->
        RenderTurnDto(
          id = turn.id,
          role = turn.role.name,
          included = turn.included,
          blocks = turn.blocks.map { block ->
            val resolvedImg = if (block.type == BlockType.IMAGE) {
              CardImageStore.toWebViewSrc(context, block.imageUri)
            } else {
              null
            }
            RenderBlockDto(
              id = block.id,
              type = block.type.name,
              renderedMarkdown = if (block.type == BlockType.IMAGE) "" else block.effectiveMarkdown(),
              included = block.included,
              imageUrl = resolvedImg,
              imageCaption = block.imageCaption,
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
