package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Segment
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.BlockType
import com.example.model.ChatDocument
import com.example.model.ContentBlock
import com.example.model.Role
import com.example.parser.SentenceSplitter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ClipEditorSheet(
  document: ChatDocument,
  hideUserTurns: Boolean,
  onToggleHideUserTurns: (Boolean) -> Unit,
  onToggleTurn: (String) -> Unit,
  onToggleBlock: (String) -> Unit,
  onTruncateBefore: (String) -> Unit,
  onTruncateAfter: (String) -> Unit,
  onUpdateSentences: (String, List<Int>?) -> Unit,
  onRestoreAll: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val haptics = LocalAppHaptics.current
  var sentenceEditingBlock by remember { mutableStateOf<ContentBlock?>(null) }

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
        )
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
          Spacer(modifier = Modifier.width(6.dp))
          Text(text = stringResource(R.string.action_reset_clip))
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
                    onToggle = {
                      haptics.click()
                      onToggleBlock(block.id)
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
              }
            }
          }
        }
      }
    }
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BlockClipRow(
  block: ContentBlock,
  onToggle: () -> Unit,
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
  }

  val previewText = remember(block.rawMarkdown, block.selectedSentences, block.customText) {
    block.effectiveMarkdown()
      .replace(Regex("""!\[[^\]]*]\([^)]+\)"""), "[图片]")
      .replace("\n", " ")
      .trim()
  }
  val isImageOnlyBlock = remember(block.rawMarkdown) {
    block.rawMarkdown.replace(Regex("""!\[[^\]]*]\([^)]+\)"""), "").isBlank()
  }

  val totalSentences = remember(block.rawMarkdown, block.type, isImageOnlyBlock) {
    if (block.type == BlockType.PARAGRAPH && !isImageOnlyBlock) {
      SentenceSplitter.split(block.rawMarkdown).size
    } else {
      0
    }
  }

  Column(modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Checkbox(
        checked = block.included,
        onCheckedChange = { onToggle() },
      )
      Spacer(modifier = Modifier.width(4.dp))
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

    Spacer(modifier = Modifier.height(6.dp))

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier.padding(start = 42.dp),
    ) {
      if (block.type == BlockType.PARAGRAPH && totalSentences > 1) {
        SmallClipActionChip(
          icon = Icons.Outlined.Segment,
          label = stringResource(R.string.clip_split_sentences),
          onClick = onSplitSentences,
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
    }
  }
}

@Composable
private fun SmallClipActionChip(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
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
