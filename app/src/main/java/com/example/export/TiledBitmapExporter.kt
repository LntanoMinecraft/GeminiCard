package com.example.export

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebView
import com.example.model.BlockBound
import com.example.model.ChatDocument
import com.example.model.ExportConfig
import com.example.model.RenderMetrics
import com.example.renderer.CardHtmlBridge
import com.example.renderer.ResolvedCardTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

data class ExportedImageFile(
  val file: File,
  val pageIndex: Int,
  val totalPages: Int,
  val widthPx: Int,
  val heightPx: Int,
)

/**
 * Renders the card at fixed target width (1080px or 1440px) via an off-screen WebView,
 * paginates cleanly along block gaps when exceeding threshold, and composites lossless PNGs
 * using 2048px vertical tiles to avoid hardware texture limits and OOM.
 */
object TiledBitmapExporter {

  private const val TILE_HEIGHT_PX = 2048
  private const val PAGE_FOOTER_HEIGHT_PX = 68
  private const val DEFAULT_FILENAME_PREFIX = "GeminiCard"
  private const val MAX_FILENAME_TITLE_CHARS = 40
  private val ILLEGAL_FILENAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]""")
  private val INVISIBLE_FILENAME_CHARS = Regex("""[\u200B-\u200F\u202A-\u202E\u2060-\u2069\uFEFF]""")
  private val WHITESPACE_OR_UNDERSCORE = Regex("""[\s_]+""")
  private val requestCounter = AtomicLong(100L)

  /**
   * 将生效标题清洗为跨文件系统与 MediaStore 安全的文件名前缀；
   * 标题留空、已隐藏或清洗后无有效字符时统一回退为 GeminiCard。
   */
  internal fun sanitizeExportTitle(rawTitle: String): String {
    val cleaned = rawTitle
      .replace(INVISIBLE_FILENAME_CHARS, "")
      .replace(ILLEGAL_FILENAME_CHARS, " ")
      .replace(WHITESPACE_OR_UNDERSCORE, "_")
      .trim('.', '_', '-', ' ')
    if (cleaned.isEmpty()) return DEFAULT_FILENAME_PREFIX
    val truncated = cleaned.take(MAX_FILENAME_TITLE_CHARS).trim('.', '_', '-', ' ')
    return truncated.ifEmpty { DEFAULT_FILENAME_PREFIX }
  }

  internal fun buildExportFileName(
    effectiveTitle: String,
    timestamp: Long,
    pageIndex: Int,
    totalPages: Int,
  ): String {
    val prefix = sanitizeExportTitle(effectiveTitle)
    return if (totalPages <= 1) {
      "${prefix}_${timestamp}.png"
    } else {
      "${prefix}_${timestamp}_p${pageIndex}_of_${totalPages}.png"
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  suspend fun exportToPngFiles(
    context: Context,
    document: ChatDocument,
    config: ExportConfig,
    resolvedTheme: ResolvedCardTheme,
    labels: CardHtmlBridge.RenderLabels,
  ): List<ExportedImageFile> {
    val targetWidthPx = config.exportWidthPx.coerceIn(720, 2160)
    val exportDir = File(context.cacheDir, "shared_cards").apply {
      if (!exists()) mkdirs()
      listFiles()?.forEach { it.delete() }
    }

    val renderedBitmaps = renderBitmapsOnMain(
      context = context,
      document = document,
      config = config,
      resolvedTheme = resolvedTheme,
      labels = labels,
      targetWidthPx = targetWidthPx,
    )

    return withContext(Dispatchers.IO) {
      val timestamp = System.currentTimeMillis()
      val total = renderedBitmaps.size
      val effectiveTitle = document.effectiveTitle
      renderedBitmaps.mapIndexed { idx, bmp ->
        val pageNo = idx + 1
        val name = buildExportFileName(
          effectiveTitle = effectiveTitle,
          timestamp = timestamp,
          pageIndex = pageNo,
          totalPages = total,
        )
        val outFile = File(exportDir, name)
        FileOutputStream(outFile).use { fos ->
          bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        val result = ExportedImageFile(
          file = outFile,
          pageIndex = pageNo,
          totalPages = total,
          widthPx = bmp.width,
          heightPx = bmp.height,
        )
        bmp.recycle()
        result
      }
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  private suspend fun renderBitmapsOnMain(
    context: Context,
    document: ChatDocument,
    config: ExportConfig,
    resolvedTheme: ResolvedCardTheme,
    labels: CardHtmlBridge.RenderLabels,
    targetWidthPx: Int,
  ): List<Bitmap> = withContext(Dispatchers.Main) {
    val mainHandler = Handler(Looper.getMainLooper())
    val webView = WebView(context.applicationContext)
    webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    webView.setBackgroundColor(resolvedTheme.canvasBgArgb)

    try {
      val metrics = loadAndMeasure(
        context = context,
        webView = webView,
        mainHandler = mainHandler,
        document = document,
        config = config,
        resolvedTheme = resolvedTheme,
        labels = labels,
        targetWidthPx = targetWidthPx,
      )

      val cssWidth = metrics.contentWidthPx.coerceAtLeast(1)
      val cssHeight = metrics.contentHeightPx.coerceAtLeast(1)
      val scale = targetWidthPx.toFloat() / cssWidth.toFloat()
      val fullHeightPx = ceil(cssHeight * scale).toInt().coerceAtLeast(1)

      // Layout WebView to full document pixel bounds so software Canvas drawing captures everything
      val wSpec = View.MeasureSpec.makeMeasureSpec(targetWidthPx, View.MeasureSpec.EXACTLY)
      val hSpec = View.MeasureSpec.makeMeasureSpec(fullHeightPx, View.MeasureSpec.EXACTLY)
      webView.measure(wSpec, hSpec)
      webView.layout(0, 0, targetWidthPx, fullHeightPx)

      val scaledBlocks = metrics.blocks.map { b ->
        BlockBound(
          id = b.id,
          topPx = (b.topPx * scale).roundToInt().coerceIn(0, fullHeightPx),
          bottomPx = (b.bottomPx * scale).roundToInt().coerceIn(0, fullHeightPx),
        )
      }

      val pages = SmartPaginator.computePages(
        totalHeightPx = fullHeightPx,
        blocks = scaledBlocks,
        thresholdPx = config.autoPaginateThresholdPx,
        maxPageHeightPx = SmartPaginator.DEFAULT_MAX_PAGE_HEIGHT_PX,
      )

      val bgColor = resolvedTheme.canvasBgArgb
      val footerColor = resolvedTheme.footerTextArgb

      pages.map { page ->
        renderSliceTiled(
          webView = webView,
          widthPx = targetWidthPx,
          slice = page,
          bgColor = bgColor,
          footerColor = footerColor,
        )
      }
    } finally {
      webView.stopLoading()
      webView.removeJavascriptInterface("AndroidBridge")
      webView.destroy()
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  private suspend fun loadAndMeasure(
    context: Context,
    webView: WebView,
    mainHandler: Handler,
    document: ChatDocument,
    config: ExportConfig,
    resolvedTheme: ResolvedCardTheme,
    labels: CardHtmlBridge.RenderLabels,
    targetWidthPx: Int,
  ): RenderMetrics = suspendCancellableCoroutine { cont ->
    val reqId = requestCounter.incrementAndGet()
    var finished = false

    val timeoutRunnable = Runnable {
      if (!finished) {
        finished = true
        if (cont.isActive) cont.resumeWithException(IllegalStateException("Render timeout"))
      }
    }
    mainHandler.postDelayed(timeoutRunnable, 18_000L)

    cont.invokeOnCancellation {
      mainHandler.removeCallbacks(timeoutRunnable)
    }

    // Initial layout at fixed width so CSS wraps text accurately at target width
    val initW = View.MeasureSpec.makeMeasureSpec(targetWidthPx, View.MeasureSpec.EXACTLY)
    val initH = View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY)
    webView.measure(initW, initH)
    webView.layout(0, 0, targetWidthPx, 1600)

    CardHtmlBridge.configureCardWebView(webView)

    val bridge = CardHtmlBridge.JsCallback(
      onRenderReadyCallback = { metrics ->
        mainHandler.post {
          if (!finished && metrics.requestId == reqId) {
            finished = true
            mainHandler.removeCallbacks(timeoutRunnable)
            if (cont.isActive) cont.resume(metrics)
          }
        }
      }
    )

    webView.addJavascriptInterface(bridge, "AndroidBridge")
    webView.webViewClient = CardHtmlBridge.createOfflineWebViewClient(context) {
      CardHtmlBridge.evaluateEnableSystemFont(webView)
      CardHtmlBridge.evaluateApplyTokens(webView, resolvedTheme.cssVariablesJson)
      val payload = CardHtmlBridge.buildRenderPayloadJson(
        context = context,
        document = document,
        config = config,
        isDarkCanvas = resolvedTheme.isDarkCanvas,
        tapClipMode = false,
        labels = labels,
        requestId = 0L,
      )
      webView.evaluateJavascript("document.body.classList.add('export-mode');", null)
      CardHtmlBridge.evaluateRenderCard(webView, payload)
      CardHtmlBridge.evaluateSetExportMode(webView, enabled = true, requestId = reqId)
    }

    webView.loadUrl(CardHtmlBridge.TEMPLATE_URL)
  }

  /**
   * Captures [slice] from [webView] in vertical strips of at most [TILE_HEIGHT_PX]
   * and composites them onto the final page Bitmap, appending a subtle page counter
   * (`1 / N`) when multiple pages exist.
   */
  private fun renderSliceTiled(
    webView: WebView,
    widthPx: Int,
    slice: PageSlice,
    bgColor: Int,
    footerColor: Int,
  ): Bitmap {
    val addFooter = slice.totalPages > 1
    val outHeight = slice.heightPx + if (addFooter) PAGE_FOOTER_HEIGHT_PX else 0
    val output = Bitmap.createBitmap(widthPx, outHeight, Bitmap.Config.ARGB_8888)
    val outCanvas = Canvas(output)
    outCanvas.drawColor(bgColor)

    var localY = 0
    while (localY < slice.heightPx) {
      val tileH = min(TILE_HEIGHT_PX, slice.heightPx - localY)
      val tile = Bitmap.createBitmap(widthPx, tileH, Bitmap.Config.ARGB_8888)
      val tileCanvas = Canvas(tile)
      tileCanvas.drawColor(bgColor)
      tileCanvas.save()
      tileCanvas.translate(0f, -(slice.startY + localY).toFloat())
      webView.draw(tileCanvas)
      tileCanvas.restore()

      outCanvas.drawBitmap(tile, 0f, localY.toFloat(), null)
      tile.recycle()
      localY += tileH
    }

    if (addFooter) {
      val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = footerColor
        textSize = (widthPx * 0.025f).coerceIn(24f, 36f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        fontFeatureSettings = "tnum"
      }
      val label = "${slice.pageIndex} / ${slice.totalPages}"
      val baselineY = slice.heightPx + (PAGE_FOOTER_HEIGHT_PX * 0.62f)
      outCanvas.drawText(label, widthPx / 2f, baselineY, paint)
    }

    return output
  }
}
