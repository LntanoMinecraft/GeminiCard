package com.example.ui

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Segment
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.CardImageStore
import com.example.model.BlockType
import com.example.model.ChatDocument
import com.example.model.ChatTurn
import com.example.model.ContentBlock
import com.example.model.Role
import com.example.parser.SentenceSplitter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private sealed interface TextEditorTarget {
  data object PrependPrompt : TextEditorTarget
  data class EditPrompt(val turn: ChatTurn) : TextEditorTarget
  data class AppendModelText(val turnId: String?) : TextEditorTarget
  data class EditBlock(val block: ContentBlock) : TextEditorTarget
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ClipEditorSheet(
  document: ChatDocument,
  hideUserTurns: Boolean,
  onUpdateDocumentTitle: (String, Boolean) -> Unit,
  onToggleHideUserTurns: (Boolean) -> Unit,
  onToggleTurn: (String) -> Unit,
  onToggleBlock: (String) -> Unit,
  onTruncateBefore: (String) -> Unit,
  onTruncateAfter: (String) -> Unit,
  onUpdateSentences: (String, List<Int>?) -> Unit,
  onPrependUserTurn: (String, List<String>) -> Unit,
  onUpdateUserTurnPrompt: (String, String, List<String>) -> Unit,
  onUpdateBlockMarkdown: (String, String) -> Unit,
  onAppendModelText: (String?, String) -> Unit,
  onInsertLocalImages: (String?, List<Uri>) -> Unit,
  onMoveBlockUp: (String, String) -> Unit,
  onMoveBlockDown: (String, String) -> Unit,
  onDeleteBlock: (String, String) -> Unit,
  onReadClipboard: () -> String?,
  onEmptyClipboard: () -> Unit,
  onImageImportFailed: () -> Unit,
  onRestoreAll: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val haptics = LocalAppHaptics.current
  var showTitleEditor by remember { mutableStateOf(false) }
  var sentenceEditingBlock by remember { mutableStateOf<ContentBlock?>(null) }
  var textEditorTarget by remember { mutableStateOf<TextEditorTarget?>(null) }
  var pendingImageTargetTurnId by remember { mutableStateOf<String?>(null) }

  // Zero-permission Android Photo Picker (PickMultipleVisualMedia)
  val photoPickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 8)
  ) { uris ->
    if (uris.isNotEmpty()) {
      onInsertLocalImages(pendingImageTargetTurnId, uris)
    }
    pendingImageTargetTurnId = null
  }

  fun launchImagePicker(turnId: String?) {
    haptics.click()
    pendingImageTargetTurnId = turnId
    photoPickerLauncher.launch(
      PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    )
  }

  val hasAnyModelTurn = remember(document.turns) {
    document.turns.any { it.role == Role.MODEL }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 20.dp)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.clip_sheet_title),
          style = MaterialTheme.typography.titleLarge,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          TextButton(
            onClick = {
              haptics.click()
              textEditorTarget = TextEditorTarget.PrependPrompt
            },
            modifier = Modifier.testTag("clip_add_prompt_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Add,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(text = stringResource(R.string.clip_add_prompt), maxLines = 1)
          }
          TextButton(
            onClick = {
              haptics.click()
              onRestoreAll()
            },
            modifier = Modifier.testTag("clip_restore_all_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Restore,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(text = stringResource(R.string.action_reset_clip), maxLines = 1)
          }
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      // 顶部同步卡片标题编辑入口（无描边阶梯色调容器）
      val currentEffectiveTitle = document.effectiveTitle
      val isTitleHidden = currentEffectiveTitle.isEmpty()
      Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(20.dp))
          .clickable {
            haptics.tick()
            showTitleEditor = true
          }
          .testTag("clip_edit_title_row"),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.clip_card_title_label),
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
              color = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
              text = if (isTitleHidden) {
                stringResource(R.string.title_hidden_placeholder)
              } else {
                currentEffectiveTitle
              },
              style = MaterialTheme.typography.titleMedium,
              color = if (isTitleHidden) {
                MaterialTheme.colorScheme.onSurfaceVariant
              } else {
                MaterialTheme.colorScheme.onSurface
              },
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Icon(
            imageVector = Icons.Outlined.Edit,
            contentDescription = stringResource(R.string.title_edit_dialog_title),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
          )
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = stringResource(R.string.clip_hide_user_turns),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Switch(
            checked = hideUserTurns,
            onCheckedChange = { checked ->
              haptics.toggle(checked)
              onToggleHideUserTurns(checked)
            },
            modifier = Modifier.testTag("clip_hide_user_turns_switch"),
          )
        }
      }

      Spacer(modifier = Modifier.height(14.dp))

      LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        items(document.turns, key = { it.id }) { turn ->
          val turnSuppressed = hideUserTurns && turn.role == Role.USER
          Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(16.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (turn.role == Role.USER) {
                      MaterialTheme.colorScheme.secondaryContainer
                    } else {
                      MaterialTheme.colorScheme.primaryContainer
                    },
                  ) {
                    Text(
                      text = stringResource(
                        if (turn.role == Role.USER) R.string.clip_turn_user else R.string.clip_turn_model
                      ),
                      style = MaterialTheme.typography.labelMedium,
                      color = if (turn.role == Role.USER) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                      } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                      },
                      modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                  }
                  Text(
                    text = "${turn.blocks.count { it.included }}/${turn.blocks.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  if (turn.role == Role.USER && !turnSuppressed) {
                    SmallClipActionChip(
                      icon = Icons.Outlined.Edit,
                      label = stringResource(R.string.clip_edit_prompt),
                      onClick = {
                        haptics.tick()
                        textEditorTarget = TextEditorTarget.EditPrompt(turn)
                      },
                    )
                  }
                }

                Switch(
                  checked = turn.included && !turnSuppressed,
                  enabled = !turnSuppressed,
                  onCheckedChange = { checked ->
                    haptics.toggle(checked)
                    onToggleTurn(turn.id)
                  },
                )
              }

              if (turn.included && !turnSuppressed) {
                Spacer(modifier = Modifier.height(10.dp))
                turn.blocks.forEachIndexed { idx, block ->
                  if (idx > 0) {
                    HorizontalDivider(
                      color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.14f),
                      modifier = Modifier.padding(vertical = 8.dp),
                    )
                  }
                  BlockClipRow(
                    block = block,
                    canMoveUp = idx > 0,
                    canMoveDown = idx < turn.blocks.lastIndex,
                    onToggle = {
                      haptics.click()
                      onToggleBlock(block.id)
                    },
                    onEditBlock = {
                      haptics.tick()
                      if (turn.role == Role.USER && turn.blocks.size == 1 && block.type != BlockType.IMAGE) {
                        textEditorTarget = TextEditorTarget.EditPrompt(turn)
                      } else {
                        textEditorTarget = TextEditorTarget.EditBlock(block)
                      }
                    },
                    onMoveUp = {
                      haptics.tick()
                      onMoveBlockUp(turn.id, block.id)
                    },
                    onMoveDown = {
                      haptics.tick()
                      onMoveBlockDown(turn.id, block.id)
                    },
                    onDelete = {
                      haptics.click()
                      onDeleteBlock(turn.id, block.id)
                    },
                    onTruncateBefore = {
                      haptics.click()
                      onTruncateBefore(block.id)
                    },
                    onTruncateAfter = {
                      haptics.click()
                      onTruncateAfter(block.id)
                    },
                    onSplitSentences = {
                      haptics.tick()
                      sentenceEditingBlock = block
                    },
                  )
                }

                if (turn.role == Role.USER) {
                  Spacer(modifier = Modifier.height(12.dp))
                  HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.14f),
                  )
                  Spacer(modifier = Modifier.height(10.dp))
                  FilledTonalButton(
                    onClick = { launchImagePicker(turn.id) },
                    colors = ButtonDefaults.filledTonalButtonColors(
                      containerColor = MaterialTheme.colorScheme.secondaryContainer,
                      contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                    modifier = Modifier
                      .fillMaxWidth()
                      .testTag("clip_insert_user_image_${turn.id}"),
                  ) {
                    Icon(
                      imageVector = Icons.Outlined.AddPhotoAlternate,
                      contentDescription = null,
                      modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                      text = stringResource(R.string.clip_insert_image),
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                } else {
                  Spacer(modifier = Modifier.height(12.dp))
                  HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.14f),
                  )
                  Spacer(modifier = Modifier.height(10.dp))
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    FilledTonalButton(
                      onClick = {
                        haptics.tick()
                        textEditorTarget = TextEditorTarget.AppendModelText(turn.id)
                      },
                      colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                      ),
                      modifier = Modifier
                        .weight(1f)
                        .testTag("clip_add_reply_text_${turn.id}"),
                    ) {
                      Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                      )
                      Spacer(modifier = Modifier.width(6.dp))
                      Text(
                        text = stringResource(R.string.clip_add_reply_text),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                    FilledTonalButton(
                      onClick = { launchImagePicker(turn.id) },
                      colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                      ),
                      modifier = Modifier
                        .weight(1f)
                        .testTag("clip_insert_image_${turn.id}"),
                    ) {
                      Icon(
                        imageVector = Icons.Outlined.AddPhotoAlternate,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                      )
                      Spacer(modifier = Modifier.width(6.dp))
                      Text(
                        text = stringResource(R.string.clip_insert_image),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                  }
                }
              }
            }
          }
        }

        if (!hasAnyModelTurn) {
          item(key = "fallback_model_actions") {
            Surface(
              shape = RoundedCornerShape(22.dp),
              color = MaterialTheme.colorScheme.surfaceContainer,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                FilledTonalButton(
                  onClick = {
                    haptics.tick()
                    textEditorTarget = TextEditorTarget.AppendModelText(null)
                  },
                  colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                  ),
                  modifier = Modifier
                    .weight(1f)
                    .testTag("clip_add_reply_text_new"),
                ) {
                  Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                  )
                  Spacer(modifier = Modifier.width(6.dp))
                  Text(stringResource(R.string.clip_add_reply_text), maxLines = 1)
                }
                FilledTonalButton(
                  onClick = { launchImagePicker(null) },
                  colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                  ),
                  modifier = Modifier
                    .weight(1f)
                    .testTag("clip_insert_image_new"),
                ) {
                  Icon(
                    imageVector = Icons.Outlined.AddPhotoAlternate,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                  )
                  Spacer(modifier = Modifier.width(6.dp))
                  Text(stringResource(R.string.clip_insert_image), maxLines = 1)
                }
              }
            }
          }
        }
      }
    }
  }

  if (showTitleEditor) {
    EditTitleDialog(
      currentTitle = document.title,
      originalTitle = document.originalTitle,
      initialHideTitle = document.hideTitle,
      onReadClipboard = onReadClipboard,
      onEmptyClipboard = onEmptyClipboard,
      onConfirm = { newTitle, hideTitle ->
        onUpdateDocumentTitle(newTitle, hideTitle)
        showTitleEditor = false
      },
      onDismiss = { showTitleEditor = false },
    )
  }

  sentenceEditingBlock?.let { target ->
    SentenceSelectorDialog(
      block = target,
      onApply = { indices ->
        onUpdateSentences(target.id, indices)
        sentenceEditingBlock = null
      },
      onDismiss = { sentenceEditingBlock = null },
    )
  }

  textEditorTarget?.let { target ->
    when (target) {
      TextEditorTarget.PrependPrompt -> {
        PromptEditorDialog(
          title = stringResource(R.string.clip_add_prompt),
          hint = stringResource(R.string.clip_prompt_hint),
          initialText = "",
          initialImagePaths = emptyList(),
          onReadClipboard = onReadClipboard,
          onEmptyClipboard = onEmptyClipboard,
          onImageImportFailed = onImageImportFailed,
          onConfirm = { text, images ->
            onPrependUserTurn(text, images)
            textEditorTarget = null
          },
          onDismiss = { textEditorTarget = null },
        )
      }
      is TextEditorTarget.EditPrompt -> {
        val currentText = remember(target.turn) {
          target.turn.blocks
            .filter { it.type != BlockType.IMAGE }
            .joinToString("\n\n") { it.rawMarkdown }
        }
        val currentImages = remember(target.turn) {
          target.turn.blocks
            .filter { it.type == BlockType.IMAGE && !it.imageUri.isNullOrBlank() }
            .mapNotNull { it.imageUri?.trim() }
        }
        PromptEditorDialog(
          title = stringResource(R.string.clip_edit_prompt),
          hint = stringResource(R.string.clip_prompt_hint),
          initialText = currentText,
          initialImagePaths = currentImages,
          onReadClipboard = onReadClipboard,
          onEmptyClipboard = onEmptyClipboard,
          onImageImportFailed = onImageImportFailed,
          onConfirm = { text, images ->
            onUpdateUserTurnPrompt(target.turn.id, text, images)
            textEditorTarget = null
          },
          onDismiss = { textEditorTarget = null },
        )
      }
      is TextEditorTarget.AppendModelText -> {
        MarkdownEntryDialog(
          title = stringResource(R.string.clip_add_reply_text),
          hint = stringResource(R.string.clip_reply_hint),
          initialValue = "",
          onReadClipboard = onReadClipboard,
          onEmptyClipboard = onEmptyClipboard,
          onConfirm = { text ->
            haptics.click()
            onAppendModelText(target.turnId, text)
            textEditorTarget = null
          },
          onDismiss = { textEditorTarget = null },
        )
      }
      is TextEditorTarget.EditBlock -> {
        MarkdownEntryDialog(
          title = stringResource(R.string.clip_edit_block_title),
          hint = stringResource(R.string.clip_reply_hint),
          initialValue = target.block.rawMarkdown,
          onReadClipboard = onReadClipboard,
          onEmptyClipboard = onEmptyClipboard,
          onConfirm = { text ->
            haptics.click()
            onUpdateBlockMarkdown(target.block.id, text)
            textEditorTarget = null
          },
          onDismiss = { textEditorTarget = null },
        )
      }
    }
  }
}

/**
 * 无描边 M3 Expressive 卡片标题编辑对话框：
 * 支持自定义输入、一键清空、粘贴剪贴板、恢复原始标题及隐藏卡片标题开关。
 */
@Composable
internal fun EditTitleDialog(
  currentTitle: String,
  originalTitle: String,
  initialHideTitle: Boolean,
  onReadClipboard: () -> String?,
  onEmptyClipboard: () -> Unit,
  onConfirm: (title: String, hideTitle: Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  var value by remember(currentTitle) { mutableStateOf(currentTitle) }
  var hideTitle by remember(initialHideTitle) { mutableStateOf(initialHideTitle) }
  val haptics = LocalAppHaptics.current

  val fieldColors = TextFieldDefaults.colors(
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
  )

  val canRestoreDefault = value.trim() != originalTitle.trim() || hideTitle

  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RoundedCornerShape(28.dp),
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    title = {
      Text(
        text = stringResource(R.string.title_edit_dialog_title),
        style = MaterialTheme.typography.titleLarge,
      )
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        TextField(
          value = value,
          onValueChange = { next ->
            value = next
            if (next.isNotBlank() && hideTitle) {
              hideTitle = false
            }
          },
          placeholder = { Text(stringResource(R.string.title_edit_field_hint)) },
          maxLines = 2,
          trailingIcon = if (value.isNotEmpty()) {
            {
              IconButton(
                onClick = {
                  haptics.tick()
                  value = ""
                },
                modifier = Modifier.testTag("title_editor_clear_button"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.Close,
                  contentDescription = stringResource(R.string.title_clear_action),
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          } else {
            null
          },
          shape = RoundedCornerShape(16.dp),
          colors = fieldColors,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("title_editor_input"),
        )

        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable {
              val next = !hideTitle
              haptics.toggle(next)
              hideTitle = next
            },
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.title_hide_toggle),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text = stringResource(R.string.title_hide_toggle_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Switch(
              checked = hideTitle,
              onCheckedChange = { checked ->
                haptics.toggle(checked)
                hideTitle = checked
              },
              modifier = Modifier.testTag("title_editor_hide_switch"),
            )
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilledTonalButton(
            onClick = {
              val clip = onReadClipboard()
              if (clip.isNullOrBlank()) {
                onEmptyClipboard()
              } else {
                haptics.tick()
                value = clip.replace(Regex("""\s+"""), " ").trim()
                hideTitle = false
              }
            },
            colors = ButtonDefaults.filledTonalButtonColors(
              containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
              contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier
              .weight(1f)
              .testTag("title_editor_paste_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.ContentPaste,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = stringResource(R.string.action_paste),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }

          FilledTonalButton(
            onClick = {
              haptics.tick()
              value = originalTitle
              hideTitle = false
            },
            enabled = canRestoreDefault,
            colors = ButtonDefaults.filledTonalButtonColors(
              containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
              contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier
              .weight(1f)
              .testTag("title_editor_restore_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Restore,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = stringResource(R.string.title_restore_default),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    },
    confirmButton = {
      FilledTonalButton(
        onClick = {
          haptics.confirm()
          onConfirm(value, hideTitle)
        },
        modifier = Modifier.testTag("title_editor_confirm_button"),
      ) {
        Text(stringResource(R.string.action_confirm))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.action_cancel))
      }
    },
  )
}

@Composable
internal fun MarkdownEntryDialog(
  title: String,
  hint: String,
  initialValue: String,
  onReadClipboard: () -> String?,
  onEmptyClipboard: () -> Unit,
  onConfirm: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var value by remember(initialValue) { mutableStateOf(initialValue) }
  val haptics = LocalAppHaptics.current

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
        text = title,
        style = MaterialTheme.typography.titleLarge,
      )
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        TextField(
          value = value,
          onValueChange = { value = it },
          placeholder = { Text(hint) },
          minLines = 4,
          maxLines = 9,
          shape = RoundedCornerShape(16.dp),
          colors = fieldColors,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("markdown_entry_input"),
        )
        FilledTonalButton(
          onClick = {
            val clip = onReadClipboard()
            if (clip.isNullOrBlank()) {
              onEmptyClipboard()
            } else {
              haptics.tick()
              value = if (value.isBlank()) clip else "$value\n$clip"
            }
          },
          colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
          ),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("markdown_entry_paste_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.ContentPaste,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(stringResource(R.string.action_paste_clipboard))
        }
      }
    },
    confirmButton = {
      FilledTonalButton(
        onClick = { onConfirm(value) },
        enabled = value.isNotBlank(),
        modifier = Modifier.testTag("markdown_entry_confirm_button"),
      ) {
        Text(stringResource(R.string.action_confirm))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.action_cancel))
      }
    },
  )
}

@Composable
internal fun PromptEditorDialog(
  title: String,
  hint: String,
  initialText: String,
  initialImagePaths: List<String> = emptyList(),
  onReadClipboard: () -> String?,
  onEmptyClipboard: () -> Unit,
  onImageImportFailed: () -> Unit,
  onConfirm: (String, List<String>) -> Unit,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  val haptics = LocalAppHaptics.current
  val scope = rememberCoroutineScope()
  var value by remember(initialText) { mutableStateOf(initialText) }
  val selectedImages = remember(initialImagePaths) {
    mutableStateListOf<String>().apply { addAll(initialImagePaths) }
  }
  var isImportingImages by remember { mutableStateOf(false) }

  // Zero-permission Android Photo Picker supporting single/multi image selection
  val photoPickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 8)
  ) { uris ->
    if (uris.isEmpty()) return@rememberLauncherForActivityResult
    isImportingImages = true
    scope.launch {
      var addedCount = 0
      for (uri in uris) {
        val localPath = CardImageStore.importFromContentUri(context, uri)
        if (!localPath.isNullOrBlank() && localPath !in selectedImages) {
          selectedImages.add(localPath)
          addedCount++
        }
      }
      isImportingImages = false
      if (addedCount > 0) {
        haptics.tick()
      } else {
        haptics.reject()
        onImageImportFailed()
      }
    }
  }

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
        text = title,
        style = MaterialTheme.typography.titleLarge,
      )
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        TextField(
          value = value,
          onValueChange = { value = it },
          placeholder = { Text(hint) },
          minLines = 3,
          maxLines = 8,
          shape = RoundedCornerShape(16.dp),
          colors = fieldColors,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("prompt_editor_input"),
        )

        if (selectedImages.isNotEmpty()) {
          LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
              .fillMaxWidth()
              .testTag("prompt_editor_thumbnail_row"),
          ) {
            itemsIndexed(selectedImages, key = { idx, path -> "${idx}_$path" }) { idx, path ->
              PromptImageThumbnailItem(
                imagePath = path,
                removeTag = "prompt_image_remove_$idx",
                onRemove = {
                  haptics.tick()
                  selectedImages.remove(path)
                },
              )
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilledTonalButton(
            onClick = {
              val clip = onReadClipboard()
              if (clip.isNullOrBlank()) {
                onEmptyClipboard()
              } else {
                haptics.tick()
                value = if (value.isBlank()) clip else "$value\n$clip"
              }
            },
            colors = ButtonDefaults.filledTonalButtonColors(
              containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
              contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier
              .weight(1f)
              .testTag("prompt_editor_paste_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.ContentPaste,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = stringResource(R.string.action_paste),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }

          FilledTonalButton(
            onClick = {
              haptics.click()
              photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
              )
            },
            enabled = !isImportingImages,
            colors = ButtonDefaults.filledTonalButtonColors(
              containerColor = MaterialTheme.colorScheme.secondaryContainer,
              contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier
              .weight(1f)
              .testTag("prompt_dialog_add_image_button"),
          ) {
            if (isImportingImages) {
              CircularProgressIndicator(
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp),
              )
            } else {
              Icon(
                imageVector = Icons.Outlined.AddPhotoAlternate,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
              )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = stringResource(R.string.clip_add_image),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    },
    confirmButton = {
      FilledTonalButton(
        onClick = {
          haptics.confirm()
          onConfirm(value, selectedImages.toList())
        },
        enabled = !isImportingImages && (value.isNotBlank() || selectedImages.isNotEmpty()),
        modifier = Modifier.testTag("prompt_editor_confirm_button"),
      ) {
        Text(stringResource(R.string.action_confirm))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.action_cancel))
      }
    },
  )
}

@Composable
private fun PromptImageThumbnailItem(
  imagePath: String,
  removeTag: String,
  onRemove: () -> Unit,
) {
  val thumbnail by produceState<ImageBitmap?>(initialValue = null, imagePath) {
    value = withContext(Dispatchers.IO) {
      decodeThumbnail(imagePath)
    }
  }
  val imageDesc = stringResource(R.string.block_type_image)
  val removeDesc = stringResource(R.string.clip_remove_image)

  Box(
    modifier = Modifier
      .size(72.dp)
      .clip(RoundedCornerShape(12.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHigh),
  ) {
    if (thumbnail != null) {
      Image(
        bitmap = thumbnail!!,
        contentDescription = imageDesc,
        contentScale = ContentScale.Crop,
        modifier = Modifier.matchParentSize(),
      )
    } else {
      Icon(
        imageVector = Icons.Outlined.Image,
        contentDescription = imageDesc,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
          .size(24.dp)
          .align(Alignment.Center),
      )
    }
    Box(
      contentAlignment = Alignment.Center,
      modifier = Modifier
        .align(Alignment.TopEnd)
        .padding(4.dp)
        .size(24.dp)
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f))
        .clickable(onClick = onRemove)
        .testTag(removeTag),
    ) {
      Icon(
        imageVector = Icons.Outlined.Close,
        contentDescription = removeDesc,
        tint = Color.White,
        modifier = Modifier.size(14.dp),
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BlockClipRow(
  block: ContentBlock,
  canMoveUp: Boolean,
  canMoveDown: Boolean,
  onToggle: () -> Unit,
  onEditBlock: () -> Unit,
  onMoveUp: () -> Unit,
  onMoveDown: () -> Unit,
  onDelete: () -> Unit,
  onTruncateBefore: () -> Unit,
  onTruncateAfter: () -> Unit,
  onSplitSentences: () -> Unit,
) {
  val typeLabel = when (block.type) {
    BlockType.PARAGRAPH -> stringResource(R.string.block_type_paragraph)
    BlockType.CODE -> block.language?.ifBlank { null } ?: stringResource(R.string.block_type_code)
    BlockType.MATH -> stringResource(R.string.block_type_math)
    BlockType.TABLE -> stringResource(R.string.block_type_table)
    BlockType.LIST -> stringResource(R.string.block_type_list)
    BlockType.QUOTE -> stringResource(R.string.block_type_quote)
    BlockType.IMAGE -> stringResource(R.string.block_type_image)
  }

  val previewText = remember(block.rawMarkdown, block.selectedSentences, block.customText, block.imageCaption, block.type) {
    if (block.type == BlockType.IMAGE) {
      block.imageCaption?.takeIf { it.isNotBlank() } ?: ""
    } else {
      block.effectiveMarkdown()
        .replace(Regex("""!\[[^\]]*]\([^)]+\)"""), "[图片]")
        .replace("\n", " ")
        .trim()
    }
  }
  val isImageOnlyBlock = remember(block.rawMarkdown, block.type) {
    block.type == BlockType.IMAGE ||
      block.rawMarkdown.replace(Regex("""!\[[^\]]*]\([^)]+\)"""), "").isBlank()
  }

  val totalSentences = remember(block.rawMarkdown, block.type, isImageOnlyBlock) {
    if (block.type == BlockType.PARAGRAPH && !isImageOnlyBlock) {
      SentenceSplitter.split(block.rawMarkdown).size
    } else {
      0
    }
  }

  val thumbnail by produceState<ImageBitmap?>(initialValue = null, block.type, block.imageUri) {
    if (block.type != BlockType.IMAGE) {
      value = null
      return@produceState
    }
    value = withContext(Dispatchers.IO) {
      decodeThumbnail(block.imageUri)
    }
  }

  Column(modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .clickable(enabled = block.type != BlockType.IMAGE, onClick = onEditBlock),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Checkbox(
        checked = block.included,
        onCheckedChange = { onToggle() },
      )
      Spacer(modifier = Modifier.width(4.dp))
      if (block.type == BlockType.IMAGE) {
        if (thumbnail != null) {
          Image(
            bitmap = thumbnail!!,
            contentDescription = typeLabel,
            contentScale = ContentScale.Crop,
            modifier = Modifier
              .size(52.dp)
              .clip(RoundedCornerShape(10.dp)),
          )
        } else {
          Box(
            modifier = Modifier
              .size(52.dp)
              .clip(RoundedCornerShape(10.dp))
              .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Outlined.Image,
              contentDescription = typeLabel,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(22.dp),
            )
          }
        }
        Spacer(modifier = Modifier.width(10.dp))
      }

      Column(modifier = Modifier.weight(1f)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = typeLabel,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
          )
          if (block.type == BlockType.PARAGRAPH && block.selectedSentences != null && totalSentences > 0) {
            Text(
              text = stringResource(
                R.string.clip_sentences_selected,
                block.selectedSentences.size,
                totalSentences,
              ),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        if (previewText.isNotEmpty()) {
          Text(
            text = previewText,
            style = MaterialTheme.typography.bodySmall,
            color = if (block.included) {
              MaterialTheme.colorScheme.onSurface
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }

    Spacer(modifier = Modifier.height(6.dp))

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier.padding(start = 42.dp),
    ) {
      if (block.type != BlockType.IMAGE) {
        SmallClipActionChip(
          icon = Icons.Outlined.Edit,
          label = stringResource(R.string.clip_edit_block),
          onClick = onEditBlock,
        )
      }
      if (block.type == BlockType.PARAGRAPH && totalSentences > 1) {
        SmallClipActionChip(
          icon = Icons.AutoMirrored.Outlined.Segment,
          label = stringResource(R.string.clip_split_sentences),
          onClick = onSplitSentences,
        )
      }
      if (canMoveUp) {
        SmallClipActionChip(
          icon = Icons.Outlined.ArrowUpward,
          label = stringResource(R.string.clip_move_up),
          onClick = onMoveUp,
        )
      }
      if (canMoveDown) {
        SmallClipActionChip(
          icon = Icons.Outlined.ArrowDownward,
          label = stringResource(R.string.clip_move_down),
          onClick = onMoveDown,
        )
      }
      SmallClipActionChip(
        icon = Icons.Outlined.VerticalAlignTop,
        label = stringResource(R.string.clip_truncate_before),
        onClick = onTruncateBefore,
      )
      SmallClipActionChip(
        icon = Icons.Outlined.VerticalAlignBottom,
        label = stringResource(R.string.clip_truncate_after),
        onClick = onTruncateAfter,
      )
      SmallClipActionChip(
        icon = Icons.Outlined.DeleteOutline,
        label = stringResource(R.string.clip_delete_block),
        onClick = onDelete,
      )
    }
  }
}

private fun decodeThumbnail(imageUri: String?): ImageBitmap? {
  val path = imageUri?.trim().orEmpty()
  if (path.isEmpty() || path.startsWith("http", ignoreCase = true) || path.startsWith("data:", ignoreCase = true)) {
    return null
  }
  val file = File(path.removePrefix("file://"))
  if (!file.exists()) return null
  return runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 160 && bounds.outHeight / (sample * 2) >= 160) {
      sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
  }.getOrNull()
}

@Composable
private fun SmallClipActionChip(
  icon: ImageVector,
  label: String,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .clip(RoundedCornerShape(10.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHigh)
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(14.dp),
    )
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
    )
  }
}

@Composable
private fun SentenceSelectorDialog(
  block: ContentBlock,
  onApply: (List<Int>?) -> Unit,
  onDismiss: () -> Unit,
) {
  val haptics = LocalAppHaptics.current
  val sentences = remember(block.rawMarkdown) { SentenceSplitter.split(block.rawMarkdown) }
  val selected = remember(block.id, block.selectedSentences) {
    mutableStateListOf<Int>().apply {
      val initial = block.selectedSentences ?: sentences.indices.toList()
      addAll(initial)
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.clip_sentence_dialog_title),
          style = MaterialTheme.typography.titleLarge,
        )
        Row {
          TextButton(onClick = {
            haptics.tick()
            selected.clear()
            selected.addAll(sentences.indices)
          }) {
            Text(stringResource(R.string.clip_sentence_select_all))
          }
          TextButton(onClick = {
            haptics.tick()
            selected.clear()
          }) {
            Text(stringResource(R.string.clip_sentence_clear))
          }
        }
      }
    },
    text = {
      LazyColumn(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        items(sentences.indices.toList()) { idx ->
          val isChecked = idx in selected
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (isChecked) {
              MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
            } else {
              MaterialTheme.colorScheme.surfaceContainer
            },
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(14.dp))
              .clickable {
                haptics.tick()
                if (isChecked) selected.remove(idx) else selected.add(idx)
              },
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
              verticalAlignment = Alignment.Top,
            ) {
              Checkbox(
                checked = isChecked,
                onCheckedChange = { checked ->
                  haptics.tick()
                  if (checked && idx !in selected) selected.add(idx)
                  else if (!checked) selected.remove(idx)
                },
              )
              Text(
                text = sentences[idx],
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 12.dp, end = 6.dp),
              )
            }
          }
        }
      }
    },
    confirmButton = {
      FilledTonalButton(
        onClick = {
          haptics.click()
          val normalized = selected.distinct().sorted()
          val result = if (normalized.size == sentences.size) null else normalized
          onApply(result)
        },
        modifier = Modifier.testTag("sentence_dialog_confirm"),
      ) {
        Icon(
          imageVector = Icons.Outlined.ContentCut,
          contentDescription = null,
          modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(stringResource(R.string.action_confirm))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.action_cancel))
      }
    },
  )
}
