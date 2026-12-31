package com.sound2inat.app.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.sound2inat.app.R
import com.sound2inat.app.ui.formatDurationMs
import com.sound2inat.app.ui.theme.iNatGreen
import com.sound2inat.inat.ClipRange
import com.sound2inat.modelmanager.ModelIds

/**
 * Bottom sheet showing technical details for a single species detection.
 *
 * Row tap on the main list opens this sheet; closing it returns to the list.
 * Fragment time ranges are tappable — tapping plays that range alone.
 */
@Suppress("LongParameterList")
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SpeciesDetailsSheet(
    row: SpeciesRow,
    onDismiss: () -> Unit,
    onPlayRange: (ClipRange) -> Unit,
    uploadedUrl: String? = null,
    onLoadDetail: (() -> Unit)? = null,
    exportingAction: ExportingAction? = null,
    onShareClip: () -> Unit = {},
    onSaveClip: () -> Unit = {},
    onReject: () -> Unit = {},
    canReject: Boolean = true,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            item { SheetHeader(row) }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val busy = exportingAction != null
                    SheetIconAction(
                        label = stringResource(R.string.btn_share_clip_short),
                        icon = Icons.Outlined.Share,
                        loading = (exportingAction as? ExportingAction.SpeciesClipShare)?.detectionId == row.detectionId,
                        enabled = !busy,
                        onClick = onShareClip,
                    )
                    SheetIconAction(
                        label = stringResource(R.string.btn_save_clip_short),
                        icon = Icons.Outlined.FileDownload,
                        loading = (exportingAction as? ExportingAction.SpeciesClipSave)?.detectionId == row.detectionId,
                        enabled = !busy,
                        onClick = onSaveClip,
                    )
                    Spacer(Modifier.weight(1f))
                    if (uploadedUrl != null) {
                        val uriHandler = LocalUriHandler.current
                        SheetTextAction(
                            label = stringResource(R.string.btn_open_inat),
                            icon = Icons.AutoMirrored.Outlined.OpenInNew,
                            onClick = { uriHandler.openUri(uploadedUrl) },
                        )
                    } else if (canReject) {
                        SheetTextAction(
                            label = stringResource(R.string.btn_reject_species_short),
                            icon = Icons.Outlined.Block,
                            onClick = onReject,
                            danger = true,
                        )
                    }
                }
            }

            // Per-window fragment ranges merged into continuous spans; legacy rows fall back to first/last seen.
            val timeRanges = if (row.fragmentRanges.isNotEmpty()) {
                mergeRanges(row.fragmentRanges.map { SpeciesTimeRange(it.startMs, it.endMs) })
            } else {
                listOf(SpeciesTimeRange(startMs = row.firstSeenMs, endMs = row.lastSeenMs))
            }
            item {
                SectionLabel(stringResource(R.string.sheet_heard_at))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    timeRanges.forEach { range ->
                        AssistChip(
                            onClick = { onPlayRange(ClipRange(range.startMs, range.endMs)) },
                            label = { Text(formatDurationMs(range.startMs) + "–" + formatDurationMs(range.endMs)) },
                            leadingIcon = {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                        )
                    }
                }
            }

            item {
                SectionLabel(stringResource(R.string.sheet_models))
                val birdnetConf = row.confidenceBySource[ModelIds.BIRDNET]
                    ?: row.confidenceBySource[ModelIds.LEGACY_BIRDNET]
                val perchConf = row.confidenceBySource[ModelIds.PERCH]
                // Rows from older model ids have neither key: one overall bar instead of two "—" bars.
                if (birdnetConf == null && perchConf == null) {
                    ModelBar(stringResource(R.string.sheet_label_confidence), row.maxConfidence)
                } else {
                    ModelBar(stringResource(R.string.sheet_label_birdnet), birdnetConf)
                    ModelBar(stringResource(R.string.sheet_label_perch), perchConf)
                }
            }

            row.regionalStatus?.let { status ->
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RegionalStatusIcon(status, describe = false)
                        Text(
                            stringResource(regionalStatusText(status)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (uploadedUrl != null) {
                item {
                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.sheet_inat_section),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                when (val detailState = row.observationDetailState) {
                    is ObservationDetailLoadState.NotLoaded -> {}
                    is ObservationDetailLoadState.Loading -> item {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                    is ObservationDetailLoadState.Loaded -> {
                        val d = detailState.detail
                        item {
                            val gradeLabel = when (d.qualityGrade) {
                                "research" -> stringResource(R.string.sheet_quality_research)
                                "needs_id" -> stringResource(R.string.sheet_quality_needs_id)
                                else -> d.qualityGrade
                            }
                            val idText = when (d.agreeingIdCount) {
                                0 -> stringResource(R.string.sheet_awaiting_ids)
                                1 -> "1 ID · $gradeLabel"
                                else -> "${d.agreeingIdCount} IDs · $gradeLabel"
                            }
                            DetailRow(
                                label = stringResource(R.string.sheet_label_status),
                                value = idText,
                                valueColor = if (d.qualityGrade == "research") {
                                    iNatGreen
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                        val commonName = d.taxonCommonName
                        if (commonName != null && d.qualityGrade == "research") {
                            item {
                                DetailRow(
                                    label = stringResource(R.string.sheet_label_confirmed_as),
                                    value = commonName
                                )
                            }
                        }
                        if (d.commentsCount > 0) {
                            item {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = stringResource(R.string.sheet_label_comments),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(4.dp))
                            }
                            if (d.comments.isNotEmpty()) {
                                items(d.comments) { comment ->
                                    HorizontalDivider()
                                    Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                        Text(
                                            text = "@${comment.username}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = comment.body,
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                    }
                                }
                                if (d.commentsCount > d.comments.size) {
                                    item {
                                        Text(
                                            text = stringResource(
                                                R.string.sheet_comments_more,
                                                d.commentsCount - d.comments.size,
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(vertical = 4.dp),
                                        )
                                    }
                                }
                            } else {
                                // Edge case: API returned commentsCount > 0 but no comment bodies
                                item {
                                    DetailRow(
                                        label = stringResource(R.string.sheet_label_comments),
                                        value = "${d.commentsCount}",
                                    )
                                }
                            }
                        }
                    }
                    is ObservationDetailLoadState.Error -> item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                stringResource(R.string.sheet_error_load_inat),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (onLoadDetail != null) {
                                TextButton(onClick = onLoadDetail) {
                                    Text(stringResource(R.string.btn_retry), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SheetHeader(row: SpeciesRow) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(
            modifier = Modifier
                .size(SHEET_PHOTO_DP.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (row.taxonPhotoUrl != null) {
                AsyncImage(
                    model = row.taxonPhotoUrl,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Icon(
                    Icons.Outlined.MicNone,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.taxonCommonName ?: row.taxonScientificName, style = MaterialTheme.typography.titleLarge)
            if (row.taxonCommonName != null) {
                Text(
                    row.taxonScientificName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                sheetSummary(
                    row,
                    pluralStringResource(R.plurals.sheet_windows, row.detectedWindows, row.detectedWindows),
                    sourceNames(row),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun sourceNames(row: SpeciesRow): List<String> = buildList {
    val keys = row.confidenceBySource.keys
    if (ModelIds.BIRDNET in keys || ModelIds.LEGACY_BIRDNET in keys) add(stringResource(R.string.sheet_label_birdnet))
    if (ModelIds.PERCH in keys) add(stringResource(R.string.sheet_label_perch))
}

/** "48% · 2 windows · Perch"; [windows] is the localized plural for the window count. */
internal fun sheetSummary(row: SpeciesRow, windows: String, sources: List<String>): String =
    (listOf("${(row.maxConfidence * SHEET_PERCENT).toInt()}%", windows) + sources)
        .joinToString(" · ")

/** Square icon-only action; [label] is read by TalkBack. */
@Suppress("FunctionNaming")
@Composable
private fun SheetIconAction(
    label: String,
    icon: ImageVector,
    loading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.size(SHEET_ACTION_HEIGHT_DP.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Icon(icon, contentDescription = label)
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SheetTextAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    danger: Boolean = false,
) {
    val colors = if (danger) {
        // Muted red as in the mockup: a translucent error tint instead of the saturated errorContainer.
        ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.error.copy(alpha = DANGER_CONTAINER_ALPHA),
            contentColor = MaterialTheme.colorScheme.error,
        )
    } else {
        ButtonDefaults.filledTonalButtonColors()
    }
    FilledTonalButton(
        onClick = onClick,
        colors = colors,
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        modifier = Modifier.heightIn(min = SHEET_ACTION_HEIGHT_DP.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp),
    )
}

/** Model name, a bar of its confidence and the percentage; "—" when the model did not detect the species. */
@Suppress("FunctionNaming")
@Composable
private fun ModelBar(name: String, confidence: Float?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // widthIn + softWrap=false: at a large system font scale the text widens the column instead of wrapping.
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.widthIn(min = MODEL_NAME_WIDTH_DP.dp),
        )
        LinearProgressIndicator(
            progress = { confidence ?: 0f },
            modifier = Modifier.weight(1f),
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
        Text(
            confidence?.let { "${(it * SHEET_PERCENT).toInt()}%" } ?: "—",
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.widthIn(min = MODEL_VALUE_WIDTH_DP.dp),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
    valueColor: Color = Color.Unspecified,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor,
        )
    }
}

/**
 * A single displayable time range for a species detection.
 * Currently backed by [SpeciesRow.firstSeenMs]/[lastSeenMs]; future Tasks
 * may replace this with per-window ranges from the data layer.
 */
internal data class SpeciesTimeRange(val startMs: Long, val endMs: Long)

/**
 * Sorts ranges by start time and merges overlapping or adjacent ones into
 * continuous intervals. Detections from multiple models arrive interleaved
 * and each window is 3 s wide with a 1 s hop, so consecutive detections
 * produce ranges like 0:18–0:21, 0:19–0:22, … that should collapse to a
 * single span.
 */
internal fun mergeRanges(ranges: List<SpeciesTimeRange>): List<SpeciesTimeRange> {
    if (ranges.size <= 1) return ranges
    val sorted = ranges.sortedBy { it.startMs }
    val result = mutableListOf(sorted[0])
    for (r in sorted.drop(1)) {
        val last = result.last()
        if (r.startMs <= last.endMs) {
            result[result.lastIndex] = last.copy(endMs = maxOf(last.endMs, r.endMs))
        } else {
            result += r
        }
    }
    return result
}

private const val SHEET_PERCENT = 100f
private const val SHEET_PHOTO_DP = 68
private const val SHEET_ACTION_HEIGHT_DP = 56
private const val DANGER_CONTAINER_ALPHA = 0.16f
private const val MODEL_NAME_WIDTH_DP = 84
private const val MODEL_VALUE_WIDTH_DP = 44
