package com.example.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.CardLayout
import com.example.model.ChatDocument
import com.example.model.ThemeMode
import com.example.model.isPureImageDocument
import com.example.model.isShortQuoteCandidate
import com.example.model.visibleBlockStats
import com.example.parser.ShareLinkExtractor
import com.example.renderer.CardHtmlBridge
import com.example.renderer.ThemeTokenMapper
import com.example.viewmodel.WorkbenchViewModel
import java.util.Locale

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WorkbenchScreen(
  viewModel: WorkbenchViewModel,
  hasBottomPillBar: Boolean,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val haptics = LocalAppHaptics.current
  val latestHaptics by rememberUpdatedState(haptics)
  val systemDark = isSystemInDarkTheme()
  val appIsDark = when (uiState.config.themeMode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> systemDark
  }
  val mainHandler = remember { Handler(Looper.getMainLooper()) }

  var showImportDialog by remember { mutableStateOf(false) }
  var showTitleDialog by remember { mutableStateOf(false) }
  var showQuickPromptDialog by remember { mutableStateOf(false) }
  var showQuickReplyDialog by remember { mutableStateOf(false) }
  var dismissedPureImageDocId by remember { mutableStateOf<String?>(null) }
  var showClipSheet by remember { mutableStateOf(false) }
  var templateReady by remember { mutableStateOf(false) }
  var previewWebView by remember { mutableStateOf<WebView?>(null) }

  val resolvedTheme = remember(context, uiState.config, appIsDark) {
    ThemeTokenMapper.resolveCardTheme(
      context = context,
      config = uiState.config,
      appIsDark = appIsDark,
    )
  }
  val userRoleLabel = stringResource(R.string.clip_turn_user)
  val modelRoleLabel = stringResource(R.string.clip_turn_model)
  val emptyCardText = stringResource(R.string.empty_title)
  val isEnglish = Locale.getDefault().language.equals("en", ignoreCase = true)
  val omissionTemplate = if (isEnglish) {
    "\u00B7\u00B7\u00B7 {count} blocks omitted \u00B7\u00B7\u00B7"
  } else {
    "\u00B7\u00B7\u00B7 已省略 {count} 段 \u00B7\u00B7\u00B7"
  }

  val renderLabels = remember(userRoleLabel, modelRoleLabel, omissionTemplate, emptyCardText) {
    CardHtmlBridge.RenderLabels(
      userRole = userRoleLabel,
      modelRole = modelRoleLabel,
      omissionTemplate = omissionTemplate,
      emptyCard = emptyCardText,
    )
  }

  val (visibleBlocks, totalBlocks) = remember(uiState.document, uiState.config.hideUserTurns) {
    uiState.document.visibleBlockStats(uiState.config.hideUserTurns)
  }
  val suggestQuote = remember(uiState.document, uiState.config.hideUserTurns, uiState.config.layout) {
    uiState.config.layout != CardLayout.QUOTE &&
      uiState.document.isShortQuoteCandidate(uiState.config.hideUserTurns)
  }
  val showPureImageGuide = remember(uiState.document, dismissedPureImageDocId) {
    uiState.document.isPureImageDocument() && dismissedPureImageDocId != uiState.document.id
  }

  val savedSingleMsg = stringResource(R.string.export_saved_single)
  val shareChooserTitle = stringResource(R.string.share_chooser_title)
  val clipboardEmptyMsg = stringResource(R.string.clipboard_empty)
  val imageImportFailedMsg = stringResource(R.string.clip_image_failed)
  val defaultDocTitle = stringResource(R.string.default_doc_title)

  LaunchedEffect(
    templateReady,
    uiState.document,
    uiState.config,
    uiState.tapClipMode,
    resolvedTheme,
    renderLabels,
  ) {
    val wv = previewWebView ?: return@LaunchedEffect
    if (!templateReady) return@LaunchedEffect
    wv.setBackgroundColor(resolvedTheme.canvasBgArgb)
    CardHtmlBridge.evaluateEnableSystemFont(wv)
    CardHtmlBridge.evaluateApplyTokens(wv, resolvedTheme.cssVariablesJson)
    val payload = CardHtmlBridge.buildRenderPayloadJson(
      context = context,
      document = uiState.document,
      config = uiState.config,
      isDarkCanvas = resolvedTheme.isDarkCanvas,
      tapClipMode = uiState.tapClipMode,
      labels = renderLabels,
      requestId = System.currentTimeMillis(),
    )
    CardHtmlBridge.evaluateRenderCard(wv, payload)
  }

  DisposableEffect(Unit) {
    onDispose {
      previewWebView?.let { wv ->
        wv.stopLoading()
        wv.removeJavascriptInterface("AndroidBridge")
        wv.destroy()
      }
      previewWebView = null
    }
  }

  val bottomClearance = if (hasBottomPillBar) 104.dp else 16.dp

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.surface),
    contentAlignment = Alignment.TopCenter,
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .widthIn(max = 840.dp)
        .statusBarsPadding()
        .navigationBarsPadding(),
    ) {
      // Minimal Top Action Bar（点击左侧标题区域即可自定义对话标题）
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val displayTitle = uiState.document.effectiveTitle
        val isTitleHidden = displayTitle.isEmpty()
        Row(
          modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(14.dp))
            .clickable {
              haptics.tick()
              showTitleDialog = true
            }
            .padding(horizontal = 6.dp, vertical = 6.dp)
            .testTag("workbench_title_button"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          Text(
            text = if (isTitleHidden) {
              stringResource(R.string.title_hidden_placeholder)
            } else {
              displayTitle
            },
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = if (isTitleHidden) {
              MaterialTheme.colorScheme.onSurfaceVariant
            } else {
              MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          Icon(
            imageVector = Icons.Outlined.Edit,
            contentDescription = stringResource(R.string.title_edit_dialog_title),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
          )
        }

        IconButton(
          onClick = {
            haptics.click()
            showImportDialog = true
          },
          modifier = Modifier.testTag("workbench_import_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.ContentPaste,
            contentDescription = stringResource(R.string.action_import),
          )
        }

        IconButton(
          onClick = {
            haptics.click()
            viewModel.undo()
          },
          enabled = uiState.canUndo,
          modifier = Modifier.testTag("workbench_undo_button"),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Outlined.Undo,
            contentDescription = stringResource(R.string.action_undo),
          )
        }

        IconButton(
          onClick = {
            haptics.click()
            showClipSheet = true
          },
          modifier = Modifier.testTag("workbench_clip_sheet_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Tune,
            contentDescription = stringResource(R.string.action_clip),
          )
        }

        IconButton(
          onClick = {
            haptics.click()
            viewModel.exportAndSave(
              context = context,
              resolvedTheme = resolvedTheme,
              labels = renderLabels,
              savedSingleMessage = savedSingleMsg,
              savedMultiFormatter = { count -> context.getString(R.string.export_saved_multi, count) },
              failedFormatter = { err -> context.getString(R.string.export_failed, err) },
            )
          },
          enabled = !uiState.isExporting,
          modifier = Modifier.testTag("workbench_save_button"),
        ) {
          if (uiState.isExporting) {
            CircularProgressIndicator(
              strokeWidth = 2.dp,
              modifier = Modifier.size(20.dp),
            )
          } else {
            Icon(
              imageVector = Icons.Outlined.Download,
              contentDescription = stringResource(R.string.action_save),
            )
          }
        }

        IconButton(
          onClick = {
            haptics.click()
            viewModel.exportAndShare(
              context = context,
              resolvedTheme = resolvedTheme,
              labels = renderLabels,
              chooserTitle = shareChooserTitle,
              failedFormatter = { err -> context.getString(R.string.export_failed, err) },
            )
          },
          enabled = !uiState.isExporting,
          modifier = Modifier.testTag("workbench_share_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Share,
            contentDescription = stringResource(R.string.action_share),
          )
        }
      }

      // Edge-to-Edge Scrollable Borderless Tonal Pill Action & Status Strip
      LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        item {
          val isQuote = uiState.config.layout == CardLayout.QUOTE
          BorderlessWorkbenchChip(
            label = stringResource(if (isQuote) R.string.layout_quote else R.string.layout_chat),
            icon = if (isQuote) Icons.Outlined.FormatQuote else Icons.Outlined.Forum,
            selected = isQuote,
            testTag = "chip_layout_toggle",
            onClick = {
              haptics.tick()
              viewModel.setCardLayout(if (isQuote) CardLayout.CHAT else CardLayout.QUOTE)
            },
          )
        }

        item {
          BorderlessWorkbenchChip(
            label = stringResource(
              if (uiState.tapClipMode) R.string.action_tap_clip_on else R.string.action_tap_clip_off
            ),
            icon = Icons.Outlined.TouchApp,
            selected = uiState.tapClipMode,
            testTag = "chip_tap_clip",
            onClick = {
              haptics.tick()
              viewModel.toggleTapClipMode()
            },
          )
        }

        item {
          BorderlessWorkbenchChip(
            label = stringResource(R.string.status_blocks_count, visibleBlocks, totalBlocks),
            icon = Icons.Outlined.ContentCut,
            selected = visibleBlocks < totalBlocks,
            testTag = "chip_block_count",
            onClick = {
              haptics.tick()
              showClipSheet = true
            },
          )
        }

        item {
          BorderlessWorkbenchChip(
            label = stringResource(R.string.clip_add_prompt),
            icon = Icons.Outlined.Add,
            selected = false,
            testTag = "chip_add_prompt_quick",
            onClick = {
              haptics.tick()
              showQuickPromptDialog = true
            },
          )
        }

        item {
          Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainer,
          ) {
            Text(
              text = if (uiState.estimatedPageCount > 1) {
                stringResource(R.string.status_pages_estimate, uiState.estimatedPageCount)
              } else {
                stringResource(R.string.status_single_image)
              },
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
          }
        }
      }

      // Share-Link Extraction Progress
      AnimatedVisibility(visible = uiState.isExtractingLink) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
          Text(
            text = stringResource(R.string.extracting_share_link),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(modifier = Modifier.height(6.dp))
          LinearProgressIndicator(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(4.dp)),
          )
        }
      }

      // Share-Link Extraction Failure Fallback Card (Borderless Tonal)
      uiState.extractionError?.let { error ->
        val openLinkFailedMsg = stringResource(R.string.about_open_link_failed)
        Surface(
          shape = RoundedCornerShape(22.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
          Column(modifier = Modifier.padding(14.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = stringResource(
                  if (error.isInvalidShareLink) {
                    R.string.extract_invalid_share_link_title
                  } else {
                    R.string.extract_failed_title
                  }
                ),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
              )
              IconButton(
                onClick = viewModel::dismissExtractionError,
                modifier = Modifier.size(32.dp),
              ) {
                Icon(
                  imageVector = Icons.Outlined.Close,
                  contentDescription = stringResource(R.string.action_close),
                  modifier = Modifier.size(18.dp),
                )
              }
            }
            Text(
              text = stringResource(
                if (error.isInvalidShareLink) {
                  R.string.extract_invalid_share_link
                } else {
                  R.string.extract_failed_desc
                }
              ),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              FilledTonalButton(
                onClick = {
                  val text = readClipboardText(context)
                  if (text.isNullOrBlank()) {
                    haptics.reject()
                    viewModel.showMessage(clipboardEmptyMsg)
                  } else {
                    haptics.click()
                    viewModel.importMarkdown(text, defaultDocTitle)
                  }
                },
                modifier = Modifier.testTag("fallback_paste_button"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.ContentPaste,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.action_paste_clipboard))
              }
              FilledTonalButton(
                onClick = {
                  haptics.click()
                  if (error.isInvalidShareLink) {
                    openUrlInExternalBrowser(context, error.url) {
                      haptics.reject()
                      viewModel.showMessage(openLinkFailedMsg)
                    }
                  } else {
                    viewModel.openManualCopyBrowser(error.url)
                  }
                },
                colors = ButtonDefaults.filledTonalButtonColors(
                  containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                  contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                modifier = Modifier.testTag("fallback_manual_browser_button"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.OpenInBrowser,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                  stringResource(
                    if (error.isInvalidShareLink) {
                      R.string.action_open_in_browser
                    } else {
                      R.string.action_copy_manual
                    }
                  )
                )
              }
            }
          }
        }
      }

      // Tap-to-Clip Hint Banner
      AnimatedVisibility(visible = uiState.tapClipMode) {
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.secondaryContainer,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
          Text(
            text = stringResource(R.string.tap_clip_banner),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
          )
        }
      }

      // Auto Quote Card Suggestion Banner when 1-2 short sentences remain
      AnimatedVisibility(visible = suggestQuote) {
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(start = 14.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = stringResource(R.string.quote_suggestion_text),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.weight(1f),
            )
            TextButton(
              onClick = {
                haptics.tick()
                viewModel.setCardLayout(CardLayout.QUOTE)
              },
              modifier = Modifier.testTag("quote_suggestion_button"),
            ) {
              Text(stringResource(R.string.quote_suggestion_action))
            }
          }
        }
      }

      // Pure-Image Guidance Banner (invites adding prompt or reply caption)
      AnimatedVisibility(visible = showPureImageGuide) {
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.secondaryContainer,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 4.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = stringResource(R.string.pure_image_guide_text),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
              )
              IconButton(
                onClick = {
                  haptics.tick()
                  dismissedPureImageDocId = uiState.document.id
                },
                modifier = Modifier.testTag("pure_image_guide_dismiss"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.Close,
                  contentDescription = stringResource(R.string.action_close),
                  tint = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
            Row(
              horizontalArrangement = Arrangement.spacedBy(4.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              TextButton(
                onClick = {
                  haptics.tick()
                  showQuickPromptDialog = true
                },
                modifier = Modifier.testTag("pure_image_add_prompt_button"),
              ) {
                Text(stringResource(R.string.clip_add_prompt))
              }
              TextButton(
                onClick = {
                  haptics.tick()
                  showQuickReplyDialog = true
                },
                modifier = Modifier.testTag("pure_image_add_reply_button"),
              ) {
                Text(stringResource(R.string.clip_add_reply_text))
              }
            }
          }
        }
      }

      // Borderless Live Offline WebView Preview Container
      Box(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .padding(top = 6.dp, start = 12.dp, end = 12.dp, bottom = bottomClearance)
          .clip(RoundedCornerShape(24.dp))
          .background(Color(resolvedTheme.canvasBgArgb)),
      ) {
        AndroidView(
          modifier = Modifier
            .fillMaxSize()
            .testTag("card_preview_webview"),
          factory = { ctx ->
            WebView(ctx).apply {
              layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
              )
              setBackgroundColor(resolvedTheme.canvasBgArgb)
              isVerticalScrollBarEnabled = true
              isHorizontalScrollBarEnabled = false
              CardHtmlBridge.configureCardWebView(this)
              val bridge = CardHtmlBridge.JsCallback(
                onRenderReadyCallback = { metrics ->
                  mainHandler.post { viewModel.onRenderMetrics(metrics) }
                },
                onBlockTappedCallback = { blockId ->
                  mainHandler.post {
                    viewModel.toggleBlock(blockId)
                  }
                },
                onRestoreOmittedCallback = { ids ->
                  mainHandler.post {
                    viewModel.restoreBlocks(ids)
                  }
                },
                onHapticCallback = { type ->
                  mainHandler.post {
                    latestHaptics.dispatch(type)
                  }
                },
              )
              addJavascriptInterface(bridge, "AndroidBridge")
              webViewClient = CardHtmlBridge.createOfflineWebViewClient(ctx) {
                mainHandler.post { templateReady = true }
              }
              loadUrl(CardHtmlBridge.TEMPLATE_URL)
              previewWebView = this
            }
          },
        )
      }
    }
  }

  if (showImportDialog) {
    ImportContentDialog(
      initialTitle = uiState.document.title,
      onReadClipboard = { readClipboardText(context) },
      onLoadSample = {
        haptics.click()
        viewModel.loadSampleDocument(isEnglish = isEnglish)
        showImportDialog = false
      },
      onImport = { title, content ->
        haptics.click()
        viewModel.importMarkdown(content, title.ifBlank { defaultDocTitle })
        showImportDialog = false
      },
      onEmptyClipboard = {
        haptics.reject()
        viewModel.showMessage(clipboardEmptyMsg)
      },
      onDismiss = { showImportDialog = false },
    )
  }

  if (showQuickPromptDialog) {
    PromptEditorDialog(
      title = stringResource(R.string.clip_add_prompt),
      hint = stringResource(R.string.clip_prompt_hint),
      initialText = "",
      initialImagePaths = emptyList(),
      onReadClipboard = { readClipboardText(context) },
      onEmptyClipboard = {
        haptics.reject()
        viewModel.showMessage(clipboardEmptyMsg)
      },
      onImageImportFailed = {
        viewModel.showMessage(imageImportFailedMsg)
      },
      onConfirm = { text, images ->
        viewModel.prependUserTurn(text, images)
        showQuickPromptDialog = false
      },
      onDismiss = { showQuickPromptDialog = false },
    )
  }

  if (showQuickReplyDialog) {
    MarkdownEntryDialog(
      title = stringResource(R.string.clip_add_reply_text),
      hint = stringResource(R.string.clip_reply_hint),
      initialValue = "",
      onReadClipboard = { readClipboardText(context) },
      onEmptyClipboard = {
        haptics.reject()
        viewModel.showMessage(clipboardEmptyMsg)
      },
      onConfirm = { text ->
        haptics.click()
        viewModel.appendModelText(null, text)
        showQuickReplyDialog = false
      },
      onDismiss = { showQuickReplyDialog = false },
    )
  }

  if (showTitleDialog) {
    EditTitleDialog(
      currentTitle = uiState.document.title,
      originalTitle = uiState.document.originalTitle,
      initialHideTitle = uiState.document.hideTitle,
      onReadClipboard = { readClipboardText(context) },
      onEmptyClipboard = {
        haptics.reject()
        viewModel.showMessage(clipboardEmptyMsg)
      },
      onConfirm = { newTitle, hideTitle ->
        viewModel.updateDocumentTitle(newTitle, hideTitle)
        showTitleDialog = false
      },
      onDismiss = { showTitleDialog = false },
    )
  }

  if (showClipSheet) {
    ClipEditorSheet(
      document = uiState.document,
      hideUserTurns = uiState.config.hideUserTurns,
      onUpdateDocumentTitle = viewModel::updateDocumentTitle,
      onToggleHideUserTurns = viewModel::setHideUserTurns,
      onToggleTurn = viewModel::toggleTurn,
      onToggleBlock = viewModel::toggleBlock,
      onTruncateBefore = viewModel::truncateBeforeBlock,
      onTruncateAfter = viewModel::truncateAfterBlock,
      onUpdateSentences = viewModel::updateSelectedSentences,
      onPrependUserTurn = viewModel::prependUserTurn,
      onUpdateUserTurnPrompt = viewModel::updateUserTurnPrompt,
      onUpdateBlockMarkdown = viewModel::updateBlockMarkdown,
      onAppendModelText = viewModel::appendModelText,
      onInsertLocalImages = viewModel::insertLocalImages,
      onMoveBlockUp = viewModel::moveBlockUp,
      onMoveBlockDown = viewModel::moveBlockDown,
      onDeleteBlock = viewModel::deleteBlock,
      onReadClipboard = { readClipboardText(context) },
      onEmptyClipboard = {
        haptics.reject()
        viewModel.showMessage(clipboardEmptyMsg)
      },
      onImageImportFailed = {
        viewModel.showMessage(imageImportFailedMsg)
      },
      onRestoreAll = viewModel::restoreAllBlocks,
      onDismiss = { showClipSheet = false },
    )
  }

  uiState.manualCopyUrl?.let { fallbackUrl ->
    VisualShareExtractorSheet(
      url = fallbackUrl,
      defaultTitle = defaultDocTitle,
      onExtracted = { doc ->
        viewModel.applyExtractedDocument(doc)
      },
      onImportClipboard = {
        val text = readClipboardText(context)
        if (text.isNullOrBlank()) {
          haptics.reject()
          viewModel.showMessage(clipboardEmptyMsg)
        } else {
          haptics.click()
          viewModel.importMarkdown(text, defaultDocTitle)
          viewModel.closeManualCopyBrowser()
        }
      },
      onDismiss = viewModel::closeManualCopyBrowser,
    )
  }
}

@Composable
private fun BorderlessWorkbenchChip(
  label: String,
  icon: ImageVector,
  selected: Boolean,
  testTag: String,
  onClick: () -> Unit,
) {
  val containerColor by animateColorAsState(
    targetValue = if (selected) {
      MaterialTheme.colorScheme.secondaryContainer
    } else {
      MaterialTheme.colorScheme.surfaceContainer
    },
    label = "workbenchChipBg",
  )
  val contentColor by animateColorAsState(
    targetValue = if (selected) {
      MaterialTheme.colorScheme.onSecondaryContainer
    } else {
      MaterialTheme.colorScheme.onSurfaceVariant
    },
    label = "workbenchChipFg",
  )

  Surface(
    shape = CircleShape,
    color = containerColor,
    modifier = Modifier
      .clip(CircleShape)
      .clickable(onClick = onClick)
      .testTag(testTag),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = contentColor,
        modifier = Modifier.size(16.dp),
      )
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = contentColor,
        maxLines = 1,
        softWrap = false,
      )
    }
  }
}

@Composable
private fun ImportContentDialog(
  initialTitle: String,
  onReadClipboard: () -> String?,
  onLoadSample: () -> Unit,
  onImport: (title: String, content: String) -> Unit,
  onEmptyClipboard: () -> Unit,
  onDismiss: () -> Unit,
) {
  var title by remember { mutableStateOf(initialTitle) }
  var rawText by remember { mutableStateOf("") }

  val fieldColors = TextFieldDefaults.colors(
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
  )

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    title = {
      Text(
        text = stringResource(R.string.import_dialog_title),
        style = MaterialTheme.typography.titleLarge,
      )
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        TextField(
          value = title,
          onValueChange = { title = it },
          label = { Text(stringResource(R.string.import_title_label)) },
          placeholder = { Text(stringResource(R.string.import_title_hint)) },
          singleLine = true,
          shape = RoundedCornerShape(16.dp),
          colors = fieldColors,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("import_title_input"),
        )
        TextField(
          value = rawText,
          onValueChange = { rawText = it },
          label = { Text(stringResource(R.string.import_content_label)) },
          placeholder = { Text(stringResource(R.string.import_content_hint)) },
          minLines = 5,
          maxLines = 9,
          shape = RoundedCornerShape(16.dp),
          colors = fieldColors,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("import_content_input"),
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilledTonalButton(
            onClick = {
              val clip = onReadClipboard()
              if (clip.isNullOrBlank()) {
                onEmptyClipboard()
              } else if (ShareLinkExtractor.extractStandaloneShareUrl(clip) != null ||
                ShareLinkExtractor.extractStandalonePrivateAppUrl(clip) != null
              ) {
                onImport(title, clip)
              } else {
                rawText = clip
              }
            },
            colors = ButtonDefaults.filledTonalButtonColors(
              containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
              contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            modifier = Modifier
              .weight(1f)
              .testTag("import_clipboard_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.ContentPaste,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(stringResource(R.string.import_from_clipboard), maxLines = 1)
          }
          FilledTonalButton(
            onClick = onLoadSample,
            colors = ButtonDefaults.filledTonalButtonColors(
              containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
              contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            modifier = Modifier
              .weight(1f)
              .testTag("import_sample_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.AutoStories,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(stringResource(R.string.import_sample_demo), maxLines = 1)
          }
        }
      }
    },
    confirmButton = {
      FilledTonalButton(
        onClick = { onImport(title, rawText) },
        enabled = rawText.isNotBlank(),
        modifier = Modifier.testTag("import_submit_button"),
      ) {
        Text(stringResource(R.string.import_submit))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.action_cancel))
      }
    },
  )
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VisualShareExtractorSheet(
  url: String,
  defaultTitle: String,
  onExtracted: (ChatDocument) -> Unit,
  onImportClipboard: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val context = LocalContext.current
  val haptics = LocalAppHaptics.current
  val latestHaptics by rememberUpdatedState(haptics)
  val mainHandler = remember { Handler(Looper.getMainLooper()) }
  var sheetWebView by remember { mutableStateOf<WebView?>(null) }
  var currentLoadedUrl by remember(url) { mutableStateOf(url) }
  var localHint by remember { mutableStateOf<String?>(null) }
  var isRunningManualExtract by remember { mutableStateOf(false) }
  val noContentHint = stringResource(R.string.manual_extract_no_content)
  val openLinkFailedMsg = stringResource(R.string.about_open_link_failed)

  DisposableEffect(Unit) {
    onDispose {
      mainHandler.removeCallbacksAndMessages(null)
      sheetWebView?.let { wv ->
        wv.stopLoading()
        wv.removeJavascriptInterface("ShareExtractorBridge")
        wv.destroy()
      }
      sheetWebView = null
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .fillMaxHeight(0.85f)
        .navigationBarsPadding()
        .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.manual_browser_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = currentLoadedUrl,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("visual_sheet_current_url"),
          )
        }
        TextButton(
          onClick = {
            haptics.click()
            openUrlInExternalBrowser(context, currentLoadedUrl) {
              haptics.reject()
              localHint = openLinkFailedMsg
            }
          },
          modifier = Modifier.testTag("visual_sheet_open_browser_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.OpenInBrowser,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text(
            text = stringResource(R.string.action_open_in_browser),
            maxLines = 1,
          )
        }
      }

      Text(
        text = stringResource(R.string.manual_browser_hint),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
      )

      AndroidView(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f)
          .clip(RoundedCornerShape(16.dp))
          .testTag("visual_sheet_webview"),
        factory = { ctx ->
          WebView(ctx).apply {
            layoutParams = ViewGroup.LayoutParams(
              ViewGroup.LayoutParams.MATCH_PARENT,
              ViewGroup.LayoutParams.MATCH_PARENT,
            )
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            setOnTouchListener { v, event ->
              if (event.action == MotionEvent.ACTION_DOWN) {
                v.parent?.requestDisallowInterceptTouchEvent(true)
              }
              false
            }
            ShareLinkExtractor.configureExtractorWebView(this)
            val bridge = ShareLinkExtractor.ExtractorBridge(
              onPayload = { payloadJson ->
                mainHandler.post {
                  mainHandler.removeCallbacksAndMessages(null)
                  isRunningManualExtract = false
                  val activeUrl = this.url?.takeIf { ShareLinkExtractor.isHttpOrHttpsUrl(it) }
                    ?: currentLoadedUrl
                  val doc = ShareLinkExtractor.parseExtractedJson(payloadJson, activeUrl, defaultTitle)
                  if (doc != null) {
                    onExtracted(doc)
                  } else {
                    latestHaptics.reject()
                    localHint = noContentHint
                  }
                }
              },
              onError = {
                mainHandler.post {
                  mainHandler.removeCallbacksAndMessages(null)
                  isRunningManualExtract = false
                  latestHaptics.reject()
                  localHint = noContentHint
                }
              },
            )
            addJavascriptInterface(bridge, "ShareExtractorBridge")
            webChromeClient = ShareLinkExtractor.createPopupRedirectWebChromeClient(
              parentWebView = this,
              onUrlChanged = { nextUrl ->
                mainHandler.post { currentLoadedUrl = nextUrl }
              },
            )
            webViewClient = object : WebViewClient() {
              override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
              ): Boolean {
                val target = request?.url?.toString()
                return if (ShareLinkExtractor.isHttpOrHttpsUrl(target)) {
                  if (!target.isNullOrBlank()) {
                    mainHandler.post { currentLoadedUrl = target }
                  }
                  false
                } else {
                  true
                }
              }

              override fun onPageStarted(view: WebView?, startedUrl: String?, favicon: Bitmap?) {
                super.onPageStarted(view, startedUrl, favicon)
                if (ShareLinkExtractor.isHttpOrHttpsUrl(startedUrl)) {
                  mainHandler.post { currentLoadedUrl = startedUrl!! }
                }
              }

              override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                super.onPageFinished(view, finishedUrl)
                if (ShareLinkExtractor.isHttpOrHttpsUrl(finishedUrl)) {
                  mainHandler.post { currentLoadedUrl = finishedUrl!! }
                }
              }

              override fun doUpdateVisitedHistory(view: WebView?, updatedUrl: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, updatedUrl, isReload)
                if (ShareLinkExtractor.isHttpOrHttpsUrl(updatedUrl)) {
                  mainHandler.post { currentLoadedUrl = updatedUrl!! }
                }
              }
            }
            loadUrl(url)
            sheetWebView = this
          }
        },
      )

      AnimatedVisibility(visible = localHint != null) {
        Text(
          text = localHint.orEmpty(),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(top = 8.dp),
        )
      }

      Spacer(modifier = Modifier.height(10.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FilledTonalButton(
          onClick = {
            val wv = sheetWebView ?: return@FilledTonalButton
            haptics.click()
            isRunningManualExtract = true
            localHint = null
            mainHandler.removeCallbacksAndMessages(null)
            mainHandler.postDelayed({
              if (isRunningManualExtract) {
                isRunningManualExtract = false
                latestHaptics.reject()
                localHint = noContentHint
              }
            }, 10_500L)
            wv.evaluateJavascript(ShareLinkExtractor.MANUAL_EXTRACT_NOW_SCRIPT, null)
          },
          enabled = !isRunningManualExtract,
          modifier = Modifier
            .weight(1f)
            .height(48.dp)
            .testTag("visual_sheet_extract_button"),
        ) {
          if (isRunningManualExtract) {
            CircularProgressIndicator(
              strokeWidth = 2.dp,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
          }
          Text(
            text = stringResource(R.string.action_extract_current_page),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        FilledTonalButton(
          onClick = onImportClipboard,
          colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
          ),
          modifier = Modifier
            .height(48.dp)
            .testTag("manual_browser_import_clipboard"),
        ) {
          Icon(
            imageVector = Icons.Outlined.ContentPaste,
            contentDescription = stringResource(R.string.action_paste),
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text(
            text = stringResource(R.string.action_paste),
            maxLines = 1,
          )
        }
      }

      Spacer(modifier = Modifier.height(10.dp))
    }
  }
}

private fun openUrlInExternalBrowser(
  context: Context,
  url: String,
  onFailed: () -> Unit,
) {
  if (!ShareLinkExtractor.isHttpOrHttpsUrl(url)) {
    onFailed()
    return
  }
  val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  }
  try {
    context.startActivity(intent)
  } catch (_: ActivityNotFoundException) {
    onFailed()
  }
}

private fun readClipboardText(context: Context): String? {
  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
  val clip = cm.primaryClip ?: return null
  if (clip.itemCount <= 0) return null
  return clip.getItemAt(0).coerceToText(context)?.toString()
}
