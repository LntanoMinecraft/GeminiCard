package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.CardImageStore
import com.example.data.PreferencesRepository
import com.example.export.MediaShareHelper
import com.example.export.SmartPaginator
import com.example.export.TiledBitmapExporter
import com.example.model.AppLanguage
import com.example.model.BlockType
import com.example.model.CardLayout
import com.example.model.ChatDocument
import com.example.model.ChatTurn
import com.example.model.ContentBlock
import com.example.model.ExportConfig
import com.example.model.RenderMetrics
import com.example.model.Role
import com.example.model.ThemeMode
import com.example.model.ThemePreset
import com.example.parser.MarkdownBlockParser
import com.example.parser.ShareExtractResult
import com.example.parser.ShareLinkExtractor
import com.example.renderer.CardHtmlBridge
import com.example.renderer.ResolvedCardTheme
import com.example.renderer.ThemeTokenMapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

enum class HapticSignal {
  CONFIRM,
  REJECT,
}

data class ShareExtractError(
  val url: String,
  val reason: String,
  val isInvalidShareLink: Boolean = false,
)

data class WorkbenchUiState(
  val document: ChatDocument,
  val config: ExportConfig = ExportConfig(),
  val tapClipMode: Boolean = false,
  val canUndo: Boolean = false,
  val canRedo: Boolean = false,
  val renderMetrics: RenderMetrics = RenderMetrics(),
  val estimatedPageCount: Int = 1,
  val isExtractingLink: Boolean = false,
  val extractionError: ShareExtractError? = null,
  val manualCopyUrl: String? = null,
  val isExporting: Boolean = false,
  val statusMessage: String? = null,
  val workbenchFocusTick: Long = 0L,
)

class WorkbenchViewModel(application: Application) : AndroidViewModel(application) {

  private val prefsRepo = PreferencesRepository(application.applicationContext)
  private var extractJob: Job? = null

  private val undoStack = ArrayDeque<ChatDocument>()
  private val redoStack = ArrayDeque<ChatDocument>()

  private val isInitialEnglish = Locale.getDefault().language.equals("en", ignoreCase = true)

  private val _uiState = MutableStateFlow(
    WorkbenchUiState(
      document = MarkdownBlockParser.buildSampleDocument(isEnglish = isInitialEnglish),
    )
  )
  val uiState: StateFlow<WorkbenchUiState> = _uiState.asStateFlow()

  private val _hapticSignals = MutableSharedFlow<HapticSignal>(extraBufferCapacity = 4)
  val hapticSignals: SharedFlow<HapticSignal> = _hapticSignals.asSharedFlow()

  init {
    viewModelScope.launch {
      prefsRepo.configFlow.collect { savedConfig ->
        _uiState.update { current ->
          current.copy(
            config = savedConfig,
            estimatedPageCount = estimatePages(current.renderMetrics, savedConfig),
          )
        }
      }
    }
  }

  private fun pushUndoSnapshot(doc: ChatDocument) {
    if (undoStack.size >= MAX_HISTORY) {
      undoStack.removeFirst()
    }
    undoStack.addLast(doc)
    redoStack.clear()
  }

  private fun mutateDocument(transform: (ChatDocument) -> ChatDocument) {
    val current = _uiState.value.document
    val next = transform(current)
    if (next == current) return
    pushUndoSnapshot(current)
    _uiState.update {
      it.copy(
        document = next,
        canUndo = undoStack.isNotEmpty(),
        canRedo = redoStack.isNotEmpty(),
      )
    }
  }

  fun undo() {
    val prev = undoStack.removeLastOrNull() ?: return
    redoStack.addLast(_uiState.value.document)
    _uiState.update {
      it.copy(
        document = prev,
        canUndo = undoStack.isNotEmpty(),
        canRedo = redoStack.isNotEmpty(),
      )
    }
  }

  fun redo() {
    val next = redoStack.removeLastOrNull() ?: return
    undoStack.addLast(_uiState.value.document)
    _uiState.update {
      it.copy(
        document = next,
        canUndo = undoStack.isNotEmpty(),
        canRedo = redoStack.isNotEmpty(),
      )
    }
  }

  fun toggleTapClipMode() {
    _uiState.update { it.copy(tapClipMode = !it.tapClipMode) }
  }

  fun setTapClipMode(enabled: Boolean) {
    _uiState.update { it.copy(tapClipMode = enabled) }
  }

  fun toggleTurn(turnId: String) {
    mutateDocument { doc ->
      doc.copy(
        turns = doc.turns.map { turn ->
          if (turn.id == turnId) turn.copy(included = !turn.included) else turn
        }
      )
    }
  }

  fun toggleBlock(blockId: String) {
    mutateDocument { doc ->
      doc.copy(
        turns = doc.turns.map { turn ->
          turn.copy(
            blocks = turn.blocks.map { block ->
              if (block.id == blockId) block.copy(included = !block.included) else block
            }
          )
        }
      )
    }
  }

  fun restoreBlocks(blockIds: List<String>) {
    if (blockIds.isEmpty()) return
    val idSet = blockIds.toSet()
    mutateDocument { doc ->
      doc.copy(
        turns = doc.turns.map { turn ->
          val touched = turn.blocks.any { it.id in idSet }
          turn.copy(
            included = if (touched) true else turn.included,
            blocks = turn.blocks.map { block ->
              if (block.id in idSet) block.copy(included = true) else block
            }
          )
        }
      )
    }
  }

  fun truncateBeforeBlock(blockId: String) {
    mutateDocument { doc ->
      var reached = false
      doc.copy(
        turns = doc.turns.map { turn ->
          val updatedBlocks = turn.blocks.map { block ->
            if (block.id == blockId) reached = true
            if (!reached) block.copy(included = false) else block
          }
          val anyIncluded = updatedBlocks.any { it.included }
          turn.copy(included = if (!anyIncluded) false else turn.included, blocks = updatedBlocks)
        }
      )
    }
  }

  fun truncateAfterBlock(blockId: String) {
    mutateDocument { doc ->
      var passedTarget = false
      doc.copy(
        turns = doc.turns.map { turn ->
          val updatedBlocks = turn.blocks.map { block ->
            val updated = if (passedTarget) block.copy(included = false) else block
            if (block.id == blockId) passedTarget = true
            updated
          }
          val anyIncluded = updatedBlocks.any { it.included }
          turn.copy(included = if (!anyIncluded) false else turn.included, blocks = updatedBlocks)
        }
      )
    }
  }

  fun updateSelectedSentences(blockId: String, selectedIndices: List<Int>?) {
    mutateDocument { doc ->
      doc.copy(
        turns = doc.turns.map { turn ->
          turn.copy(
            blocks = turn.blocks.map { block ->
              if (block.id == blockId) {
                block.copy(
                  included = selectedIndices == null || selectedIndices.isNotEmpty(),
                  selectedSentences = selectedIndices,
                )
              } else {
                block
              }
            }
          )
        }
      )
    }
  }

  fun restoreAllBlocks() {
    mutateDocument { doc ->
      doc.copy(
        turns = doc.turns.map { turn ->
          turn.copy(
            included = true,
            blocks = turn.blocks.map { block ->
              block.copy(included = true, selectedSentences = null, customText = null)
            }
          )
        }
      )
    }
  }

  // ---- Free Editing & Local Image Insertion (all Undo-tracked) ----

  fun updateDocumentTitle(newTitle: String, hideTitle: Boolean) {
    val normalized = ShareLinkExtractor.normalizeUnicodeText(newTitle)
      .replace(Regex("""\s+"""), " ")
      .trim()
    mutateDocument { doc ->
      doc.copy(
        title = normalized,
        hideTitle = hideTitle,
      )
    }
  }

  fun prependUserTurn(
    promptText: String,
    imagePaths: List<String> = emptyList(),
  ) {
    val cleaned = ShareLinkExtractor.normalizeUnicodeText(promptText).trim()
    val validImages = imagePaths.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (cleaned.isEmpty() && validImages.isEmpty()) return

    val imageBlocks = validImages.map { localPath ->
      ContentBlock(
        id = "img_u_${UUID.randomUUID().toString().take(8)}",
        type = BlockType.IMAGE,
        rawMarkdown = "![]($localPath)",
        included = true,
        imageUri = localPath,
      )
    }
    val textBlocks = if (cleaned.isNotEmpty()) {
      MarkdownBlockParser.parseBlocks(cleaned, turnIndex = 0)
    } else {
      emptyList()
    }
    val blocks = imageBlocks + textBlocks
    if (blocks.isEmpty()) return

    val newTurn = ChatTurn(
      id = "turn_u_${UUID.randomUUID().toString().take(6)}",
      role = Role.USER,
      included = true,
      blocks = blocks,
    )
    mutateDocument { doc ->
      val canAutoPromoteTitle = !doc.isTitleModified && (
        ShareLinkExtractor.isGenericGeminiTitle(doc.title) ||
          doc.title == "Gemini 对话摘录" ||
          doc.title == "Gemini Excerpt"
        )
      val updatedTitle = if (cleaned.isNotEmpty() && canAutoPromoteTitle) {
        cleaned.replace(Regex("""\s+"""), " ").take(18).trimEnd().ifBlank { doc.title }
      } else {
        doc.title
      }
      doc.copy(
        title = updatedTitle,
        turns = listOf(newTurn) + doc.turns,
      )
    }
    if (_uiState.value.config.hideUserTurns) {
      setHideUserTurns(false)
    }
    _hapticSignals.tryEmit(HapticSignal.CONFIRM)
  }

  fun updateUserTurnPrompt(
    turnId: String,
    promptText: String,
    imagePaths: List<String>? = null,
  ) {
    val cleaned = ShareLinkExtractor.normalizeUnicodeText(promptText).trim()
    val normalizedPaths = imagePaths?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct()
    if (cleaned.isEmpty() && normalizedPaths.isNullOrEmpty()) return

    mutateDocument { doc ->
      doc.copy(
        turns = doc.turns.mapIndexed { idx, turn ->
          if (turn.id != turnId) {
            turn
          } else {
            val parsedTextBlocks = if (cleaned.isNotEmpty()) {
              MarkdownBlockParser.parseBlocks(cleaned, turnIndex = idx)
            } else {
              emptyList()
            }
            val existingByUri = turn.blocks
              .filter { it.type == BlockType.IMAGE && !it.imageUri.isNullOrBlank() }
              .associateBy { it.imageUri!!.trim() }
            val resolvedImages = if (normalizedPaths != null) {
              normalizedPaths.map { path ->
                existingByUri[path] ?: ContentBlock(
                  id = "img_u_${UUID.randomUUID().toString().take(8)}",
                  type = BlockType.IMAGE,
                  rawMarkdown = "![]($path)",
                  included = true,
                  imageUri = path,
                )
              }
            } else {
              turn.blocks.filter { it.type == BlockType.IMAGE }
            }
            val hadTextBeforeImages = turn.blocks.firstOrNull()?.type != BlockType.IMAGE &&
              turn.blocks.any { it.type == BlockType.IMAGE }
            val merged = if (hadTextBeforeImages && parsedTextBlocks.isNotEmpty()) {
              parsedTextBlocks + resolvedImages
            } else {
              resolvedImages + parsedTextBlocks
            }
            if (merged.isEmpty()) turn else turn.copy(included = true, blocks = merged)
          }
        }
      )
    }
    _hapticSignals.tryEmit(HapticSignal.CONFIRM)
  }

  fun updateBlockMarkdown(blockId: String, newMarkdown: String) {
    val cleaned = ShareLinkExtractor.normalizeUnicodeText(newMarkdown).trim()
    if (cleaned.isEmpty()) return
    mutateDocument { doc ->
      doc.copy(
        turns = doc.turns.map { turn ->
          turn.copy(
            blocks = turn.blocks.map { block ->
              if (block.id == blockId) {
                block.copy(
                  rawMarkdown = cleaned,
                  included = true,
                  selectedSentences = null,
                  customText = null,
                )
              } else {
                block
              }
            }
          )
        }
      )
    }
  }

  fun appendModelText(turnId: String?, markdown: String) {
    val cleaned = ShareLinkExtractor.normalizeUnicodeText(markdown).trim()
    if (cleaned.isEmpty()) return
    mutateDocument { doc ->
      val turnIdx = doc.turns.size
      val newBlocks = MarkdownBlockParser.parseBlocks(cleaned, turnIndex = turnIdx)
      if (newBlocks.isEmpty()) return@mutateDocument doc

      val targetIndex = when {
        turnId != null -> doc.turns.indexOfFirst { it.id == turnId }
        else -> doc.turns.indexOfLast { it.role == Role.MODEL }
      }
      if (targetIndex >= 0) {
        val updatedTurns = doc.turns.mapIndexed { idx, turn ->
          if (idx == targetIndex) {
            turn.copy(included = true, blocks = turn.blocks + newBlocks)
          } else {
            turn
          }
        }
        doc.copy(turns = updatedTurns)
      } else {
        val created = ChatTurn(
          id = "turn_m_${UUID.randomUUID().toString().take(6)}",
          role = Role.MODEL,
          included = true,
          blocks = newBlocks,
        )
        doc.copy(turns = doc.turns + created)
      }
    }
    _hapticSignals.tryEmit(HapticSignal.CONFIRM)
  }

  fun insertLocalImages(turnId: String?, uris: List<Uri>) {
    if (uris.isEmpty()) return
    val app = getApplication<Application>()
    viewModelScope.launch {
      val importedBlocks = mutableListOf<ContentBlock>()
      for (uri in uris) {
        val localPath = CardImageStore.importFromContentUri(app, uri) ?: continue
        importedBlocks.add(
          ContentBlock(
            id = "img_${UUID.randomUUID().toString().take(8)}",
            type = BlockType.IMAGE,
            rawMarkdown = "![]($localPath)",
            included = true,
            imageUri = localPath,
          )
        )
      }
      if (importedBlocks.isEmpty()) {
        _uiState.update { it.copy(statusMessage = app.getString(R.string.clip_image_failed)) }
        _hapticSignals.tryEmit(HapticSignal.REJECT)
        return@launch
      }

      mutateDocument { doc ->
        val targetIndex = when {
          turnId != null -> doc.turns.indexOfFirst { it.id == turnId }
          else -> doc.turns.indexOfLast { it.role == Role.MODEL }
        }
        if (targetIndex >= 0) {
          val updatedTurns = doc.turns.mapIndexed { idx, turn ->
            if (idx == targetIndex) {
              turn.copy(included = true, blocks = turn.blocks + importedBlocks)
            } else {
              turn
            }
          }
          doc.copy(turns = updatedTurns)
        } else {
          val created = ChatTurn(
            id = "turn_m_${UUID.randomUUID().toString().take(6)}",
            role = Role.MODEL,
            included = true,
            blocks = importedBlocks,
          )
          doc.copy(turns = doc.turns + created)
        }
      }
      _uiState.update {
        it.copy(statusMessage = app.getString(R.string.clip_image_added, importedBlocks.size))
      }
      _hapticSignals.tryEmit(HapticSignal.CONFIRM)
    }
  }

  fun moveBlockUp(turnId: String, blockId: String) {
    mutateDocument { doc ->
      doc.copy(
        turns = doc.turns.map { turn ->
          if (turn.id != turnId) return@map turn
          val idx = turn.blocks.indexOfFirst { it.id == blockId }
          if (idx <= 0) return@map turn
          val mutable = turn.blocks.toMutableList()
          val item = mutable.removeAt(idx)
          mutable.add(idx - 1, item)
          turn.copy(blocks = mutable)
        }
      )
    }
  }

  fun moveBlockDown(turnId: String, blockId: String) {
    mutateDocument { doc ->
      doc.copy(
        turns = doc.turns.map { turn ->
          if (turn.id != turnId) return@map turn
          val idx = turn.blocks.indexOfFirst { it.id == blockId }
          if (idx < 0 || idx >= turn.blocks.lastIndex) return@map turn
          val mutable = turn.blocks.toMutableList()
          val item = mutable.removeAt(idx)
          mutable.add(idx + 1, item)
          turn.copy(blocks = mutable)
        }
      )
    }
  }

  fun deleteBlock(turnId: String, blockId: String) {
    mutateDocument { doc ->
      val updatedTurns = doc.turns.mapNotNull { turn ->
        if (turn.id != turnId) {
          turn
        } else {
          val remaining = turn.blocks.filterNot { it.id == blockId }
          if (remaining.isEmpty()) null else turn.copy(blocks = remaining)
        }
      }
      doc.copy(turns = updatedTurns)
    }
  }

  fun loadSampleDocument(isEnglish: Boolean) {
    val sample = MarkdownBlockParser.buildSampleDocument(isEnglish)
    pushUndoSnapshot(_uiState.value.document)
    _uiState.update {
      it.copy(
        document = sample,
        extractionError = null,
        canUndo = undoStack.isNotEmpty(),
        canRedo = redoStack.isNotEmpty(),
      )
    }
  }

  private fun reportInvalidShareLink(url: String) {
    extractJob?.cancel()
    extractJob = null
    val guidance = getApplication<Application>().getString(R.string.extract_invalid_share_link)
    _uiState.update {
      it.copy(
        isExtractingLink = false,
        extractionError = ShareExtractError(
          url = url,
          reason = guidance,
          isInvalidShareLink = true,
        ),
        manualCopyUrl = null,
        statusMessage = guidance,
      )
    }
    _hapticSignals.tryEmit(HapticSignal.REJECT)
  }

  fun importMarkdown(rawText: String, title: String) {
    val trimmed = rawText.trim()
    if (trimmed.isEmpty()) return
    val privateAppUrl = ShareLinkExtractor.extractStandalonePrivateAppUrl(trimmed)
    if (privateAppUrl != null) {
      reportInvalidShareLink(privateAppUrl)
      return
    }
    val shareUrl = ShareLinkExtractor.extractStandaloneShareUrl(trimmed)
    if (shareUrl != null) {
      extractShareLink(shareUrl, fallbackTitle = title)
      return
    }
    extractJob?.cancel()
    extractJob = null
    val doc = MarkdownBlockParser.parseMarkdown(rawInput = trimmed, title = title)
    pushUndoSnapshot(_uiState.value.document)
    _uiState.update {
      it.copy(
        document = doc,
        isExtractingLink = false,
        extractionError = null,
        manualCopyUrl = null,
        canUndo = undoStack.isNotEmpty(),
        canRedo = redoStack.isNotEmpty(),
      )
    }
  }

  fun handleIncomingSharedText(sharedText: String, defaultTitle: String) {
    val trimmed = sharedText.trim()
    if (trimmed.isEmpty()) return

    // Cancel any previous unfinished share-link extraction and focus Workbench tab in place
    extractJob?.cancel()
    extractJob = null
    _uiState.update {
      it.copy(
        isExtractingLink = false,
        extractionError = null,
        manualCopyUrl = null,
        workbenchFocusTick = it.workbenchFocusTick + 1L,
      )
    }

    val privateAppUrl = ShareLinkExtractor.extractPrivateAppUrl(trimmed)
    val shareUrl = ShareLinkExtractor.extractShareUrl(trimmed)
    when {
      shareUrl != null -> extractShareLink(shareUrl, fallbackTitle = defaultTitle)
      privateAppUrl != null -> reportInvalidShareLink(privateAppUrl)
      else -> importMarkdown(trimmed, title = defaultTitle)
    }
  }

  fun extractShareLink(url: String, fallbackTitle: String) {
    if (ShareLinkExtractor.isPrivateGeminiAppUrl(url)) {
      reportInvalidShareLink(url)
      return
    }
    extractJob?.cancel()
    val job = viewModelScope.launch {
      _uiState.update {
        it.copy(
          isExtractingLink = true,
          extractionError = null,
          manualCopyUrl = null,
        )
      }
      try {
        when (val result = ShareLinkExtractor.extractFromUrl(getApplication(), url, fallbackTitle)) {
          is ShareExtractResult.Success -> {
            pushUndoSnapshot(_uiState.value.document)
            _uiState.update {
              it.copy(
                document = result.document,
                isExtractingLink = false,
                extractionError = null,
                manualCopyUrl = null,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
              )
            }
            _hapticSignals.tryEmit(HapticSignal.CONFIRM)
          }
          is ShareExtractResult.InvalidShareLink -> {
            reportInvalidShareLink(result.url)
          }
          is ShareExtractResult.Failed -> {
            _uiState.update {
              it.copy(
                isExtractingLink = false,
                extractionError = ShareExtractError(
                  url = result.url,
                  reason = result.reason,
                  isInvalidShareLink = false,
                ),
                manualCopyUrl = result.url,
              )
            }
            _hapticSignals.tryEmit(HapticSignal.REJECT)
          }
        }
      } catch (e: CancellationException) {
        throw e
      }
    }
    extractJob = job
  }

  fun applyExtractedDocument(doc: ChatDocument) {
    extractJob?.cancel()
    _uiState.update {
      it.copy(
        manualCopyUrl = null,
        extractionError = null,
        isExtractingLink = true,
      )
    }
    extractJob = viewModelScope.launch {
      try {
        val resolved = ShareLinkExtractor.localizeImagesInDocument(
          context = getApplication(),
          doc = doc,
          refererUrl = doc.sourceUrl.orEmpty().ifBlank { "https://gemini.google.com/" },
        )
        pushUndoSnapshot(_uiState.value.document)
        _uiState.update {
          it.copy(
            document = resolved,
            isExtractingLink = false,
            extractionError = null,
            manualCopyUrl = null,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
          )
        }
        _hapticSignals.tryEmit(HapticSignal.CONFIRM)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Throwable) {
        _uiState.update { it.copy(isExtractingLink = false) }
      }
    }
  }

  fun dismissExtractionError() {
    _uiState.update { it.copy(extractionError = null) }
  }

  fun openManualCopyBrowser(url: String) {
    _uiState.update { it.copy(manualCopyUrl = url) }
  }

  fun closeManualCopyBrowser() {
    _uiState.update { it.copy(manualCopyUrl = null) }
  }

  fun onRenderMetrics(metrics: RenderMetrics) {
    _uiState.update { current ->
      current.copy(
        renderMetrics = metrics,
        estimatedPageCount = estimatePages(metrics, current.config),
      )
    }
  }

  private fun estimatePages(metrics: RenderMetrics, config: ExportConfig): Int {
    if (metrics.contentWidthPx <= 0 || metrics.contentHeightPx <= 0) return 1
    val scale = config.exportWidthPx.toFloat() / metrics.contentWidthPx.toFloat()
    val scaledHeight = (metrics.contentHeightPx * scale).toInt()
    val scaledBlocks = metrics.blocks.map {
      it.copy(
        topPx = (it.topPx * scale).toInt(),
        bottomPx = (it.bottomPx * scale).toInt(),
      )
    }
    return SmartPaginator.computePages(
      totalHeightPx = scaledHeight,
      blocks = scaledBlocks,
      thresholdPx = config.autoPaginateThresholdPx,
    ).size
  }

  // ---- Config updates persisted to DataStore ----

  private fun updateConfig(transform: (ExportConfig) -> ExportConfig) {
    val updated = transform(_uiState.value.config)
    _uiState.update {
      it.copy(
        config = updated,
        estimatedPageCount = estimatePages(it.renderMetrics, updated),
      )
    }
    viewModelScope.launch {
      prefsRepo.saveConfig(updated)
    }
  }

  fun setCardLayout(layout: CardLayout) = updateConfig { it.copy(layout = layout) }
  fun setThemePreset(preset: ThemePreset) = updateConfig { it.copy(theme = preset) }
  fun setUseDynamicColor(enabled: Boolean) = updateConfig { it.copy(useDynamicColor = enabled) }
  fun setCustomSeedHex(hex: String) = updateConfig {
    it.copy(customSeedHex = hex, useDynamicColor = false)
  }
  fun setHideUserTurns(hide: Boolean) = updateConfig { it.copy(hideUserTurns = hide) }
  fun setShowOmissionDivider(show: Boolean) = updateConfig { it.copy(showOmissionDivider = show) }
  fun setShowWatermark(show: Boolean) = updateConfig { it.copy(showWatermark = show) }
  fun setWatermarkText(text: String) = updateConfig { it.copy(watermarkText = text) }
  fun setExportWidthPx(widthPx: Int) = updateConfig { it.copy(exportWidthPx = widthPx) }
  fun setAutoPaginateThresholdPx(thresholdPx: Int) = updateConfig {
    it.copy(autoPaginateThresholdPx = thresholdPx)
  }
  fun setThemeMode(mode: ThemeMode) = updateConfig { it.copy(themeMode = mode) }
  fun setAppLanguage(language: AppLanguage) = updateConfig { it.copy(language = language) }
  fun setEnableHaptics(enabled: Boolean) = updateConfig { it.copy(enableHaptics = enabled) }

  fun setCustomCanvasHex(hex: String) {
    val normalized = ThemeTokenMapper.normalizeHexOrNull(hex) ?: return
    updateConfig { it.copy(customCanvasHex = normalized) }
  }

  fun setCustomCardHex(hex: String) {
    val normalized = ThemeTokenMapper.normalizeHexOrNull(hex) ?: return
    updateConfig { it.copy(customCardHex = normalized) }
  }

  fun setCustomAccentHex(hex: String) {
    val normalized = ThemeTokenMapper.normalizeHexOrNull(hex) ?: return
    updateConfig { it.copy(customAccentHex = normalized) }
  }

  fun resetCustomThemeColors() = updateConfig {
    it.copy(
      customCanvasHex = ExportConfig.DEFAULT_CUSTOM_CANVAS_HEX,
      customCardHex = ExportConfig.DEFAULT_CUSTOM_CARD_HEX,
      customAccentHex = ExportConfig.DEFAULT_CUSTOM_ACCENT_HEX,
    )
  }

  // ---- Export & Share ----

  fun exportAndSave(
    context: Context,
    resolvedTheme: ResolvedCardTheme,
    labels: CardHtmlBridge.RenderLabels,
    savedSingleMessage: String,
    savedMultiFormatter: (Int) -> String,
    failedFormatter: (String) -> String,
  ) {
    if (_uiState.value.isExporting) return
    viewModelScope.launch {
      _uiState.update { it.copy(isExporting = true) }
      try {
        val files = TiledBitmapExporter.exportToPngFiles(
          context = context,
          document = _uiState.value.document,
          config = _uiState.value.config,
          resolvedTheme = resolvedTheme,
          labels = labels,
        )
        MediaShareHelper.saveToGallery(context, files)
        val msg = if (files.size <= 1) savedSingleMessage else savedMultiFormatter(files.size)
        _uiState.update { it.copy(isExporting = false, statusMessage = msg) }
        _hapticSignals.tryEmit(HapticSignal.CONFIRM)
      } catch (e: Exception) {
        _uiState.update {
          it.copy(isExporting = false, statusMessage = failedFormatter(e.message ?: "Error"))
        }
        _hapticSignals.tryEmit(HapticSignal.REJECT)
      }
    }
  }

  fun exportAndShare(
    context: Context,
    resolvedTheme: ResolvedCardTheme,
    labels: CardHtmlBridge.RenderLabels,
    chooserTitle: String,
    failedFormatter: (String) -> String,
  ) {
    if (_uiState.value.isExporting) return
    viewModelScope.launch {
      _uiState.update { it.copy(isExporting = true) }
      try {
        val files = TiledBitmapExporter.exportToPngFiles(
          context = context,
          document = _uiState.value.document,
          config = _uiState.value.config,
          resolvedTheme = resolvedTheme,
          labels = labels,
        )
        MediaShareHelper.launchShareSheet(context, files, chooserTitle)
        _uiState.update { it.copy(isExporting = false) }
        _hapticSignals.tryEmit(HapticSignal.CONFIRM)
      } catch (e: Exception) {
        _uiState.update {
          it.copy(isExporting = false, statusMessage = failedFormatter(e.message ?: "Error"))
        }
        _hapticSignals.tryEmit(HapticSignal.REJECT)
      }
    }
  }

  fun showMessage(message: String) {
    _uiState.update { it.copy(statusMessage = message) }
  }

  fun clearMessage() {
    _uiState.update { it.copy(statusMessage = null) }
  }

  companion object {
    private const val MAX_HISTORY = 30
  }
}
