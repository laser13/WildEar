package com.sound2inat.app.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.sound2inat.app.R
import com.sound2inat.app.data.SpeciesLayout
import com.sound2inat.app.ui.common.detectionCardColor
import com.sound2inat.app.ui.theme.iNatGreen
import com.sound2inat.inference.RegionalStatus

/** Detected species as compact rows (one rounded group) or as a two-column photo grid. */
@Suppress("LongParameterList")
fun LazyListScope.speciesItems(
    rows: List<SpeciesRow>,
    layout: SpeciesLayout,
    highlight: Long?,
    uploadedUrls: Map<String, String>,
    hasHabitatPhotos: Boolean,
    actions: SpeciesItemActions,
) {
    when (layout) {
        SpeciesLayout.COMPACT -> itemsIndexed(rows, key = { _, row -> row.detectionId }) { i, row ->
            val top = if (i == 0) GROUP_CORNER_DP.dp else 0.dp
            val bottom = if (i == rows.lastIndex) GROUP_CORNER_DP.dp else 0.dp
            Column(Modifier.padding(horizontal = 12.dp)) {
                SpeciesCompactRow(
                    row = row,
                    shape = RoundedCornerShape(top, top, bottom, bottom),
                    highlighted = highlight == row.detectionId,
                    uploaded = uploadedUrls.containsKey(row.taxonScientificName),
                    hasHabitatPhotos = hasHabitatPhotos,
                    actions = actions,
                )
                if (i != rows.lastIndex) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.35f)
                    )
                }
            }
        }
        SpeciesLayout.GRID -> {
            val pairs = rows.chunked(2)
            itemsIndexed(pairs, key = { _, pair -> pair.first().detectionId }) { _, pair ->
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    pair.forEach { row ->
                        SpeciesGridTile(
                            row = row,
                            highlighted = highlight == row.detectionId,
                            uploaded = uploadedUrls.containsKey(row.taxonScientificName),
                            hasHabitatPhotos = hasHabitatPhotos,
                            actions = actions,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    // Odd count: keep the last tile half width.
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun containerColor(row: SpeciesRow, highlighted: Boolean): Color =
    if (highlighted) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        detectionCardColor(likely = row.regionalStatus != RegionalStatus.NOT_CONFIRMED)
    }

private fun SpeciesRow.title(): String = taxonCommonName ?: taxonScientificName

/** Scientific name only when a common name is shown above it — otherwise it would repeat. */
private fun SpeciesRow.subtitle(): String? = taxonScientificName.takeIf { taxonCommonName != null }

private fun SpeciesRow.percent(): String = "${(maxConfidence * PERCENT).toInt()}%"

@Suppress("FunctionNaming", "LongParameterList")
@Composable
private fun SpeciesCompactRow(
    row: SpeciesRow,
    shape: Shape,
    highlighted: Boolean,
    uploaded: Boolean,
    hasHabitatPhotos: Boolean,
    actions: SpeciesItemActions,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerColor(row, highlighted))
            .clickable { actions.onOpen(row) }
            .heightIn(min = ROW_MIN_HEIGHT_DP.dp)
            .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(COMPACT_PHOTO_DP.dp)) {
            SpeciesPhoto(
                row = row,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(12.dp))
                    .then(if (uploaded) Modifier else selectToggle(row, actions)),
            )
            Box(Modifier.align(Alignment.BottomEnd).offset(x = 4.dp, y = 4.dp)) {
                if (uploaded) UploadedBadge() else SelectionBadge(row.isSelected)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                row.title(),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.subtitle()?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                row.regionalStatus?.let { RegionalStatusIcon(it) }
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(row.percent(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(
                "×${row.detectedWindows}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (hasHabitatPhotos) HabitatPhotoToggle(row, actions)
    }
}

@Suppress("FunctionNaming", "LongParameterList", "LongMethod")
@Composable
private fun SpeciesGridTile(
    row: SpeciesRow,
    highlighted: Boolean,
    uploaded: Boolean,
    hasHabitatPhotos: Boolean,
    actions: SpeciesItemActions,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(GROUP_CORNER_DP.dp)
    Column(
        modifier = modifier
            .clip(shape)
            // Uploaded species can't be (de)selected, so no "goes into the next upload" border for them.
            .then(
                if (row.isSelected && !uploaded) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier
                },
            )
            .background(containerColor(row, highlighted))
            .clickable { actions.onOpen(row) },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(GRID_PHOTO_HEIGHT_DP.dp),
        ) {
            SpeciesPhoto(row = row, modifier = Modifier.fillMaxSize())
            if (hasHabitatPhotos) {
                Box(Modifier.align(Alignment.TopStart)) { HabitatPhotoToggle(row, actions, onPhoto = true) }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(TOUCH_TARGET_DP.dp)
                    .then(if (uploaded) Modifier else selectToggle(row, actions)),
                contentAlignment = Alignment.Center,
            ) {
                if (uploaded) UploadedBadge() else SelectionBadge(row.isSelected)
            }
            Text(
                "${row.percent()} · ×${row.detectedWindows}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = SCRIM_ALPHA))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        Column(
            Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Half-width tile: two lines so "Eurasian Collared Dove" is not cut; minLines keeps rows even.
            Text(
                row.title(),
                style = MaterialTheme.typography.titleSmall,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    row.subtitle() ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                row.regionalStatus?.let { RegionalStatusIcon(it) }
            }
        }
    }
}

@Composable
private fun selectToggle(row: SpeciesRow, actions: SpeciesItemActions): Modifier {
    val label = stringResource(R.string.cd_select_species, row.taxonCommonName ?: row.taxonScientificName)
    return Modifier
        .toggleable(
            value = row.isSelected,
            role = Role.Checkbox,
            onValueChange = { actions.onToggle(row, it) },
        )
        .semantics { contentDescription = label }
}

@Suppress("FunctionNaming")
@Composable
private fun SpeciesPhoto(row: SpeciesRow, modifier: Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (row.taxonPhotoUrl != null) {
            AsyncImage(
                model = row.taxonPhotoUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(Icons.Outlined.MicNone, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SelectionBadge(selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(BADGE_DP.dp)
            .clip(CircleShape)
            .background(if (selected) colors.primary else colors.surface.copy(alpha = SCRIM_ALPHA))
            .border(2.dp, if (selected) colors.primary else colors.onSurface, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = colors.onPrimary,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun UploadedBadge() {
    Box(
        modifier = Modifier
            .size(BADGE_DP.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.Eco,
            contentDescription = stringResource(R.string.cd_uploaded_to_inat),
            tint = iNatGreen,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun HabitatPhotoToggle(row: SpeciesRow, actions: SpeciesItemActions, onPhoto: Boolean = false) {
    // Over a photo the icon gets the same scrim as the selection badge, otherwise it vanishes on dark/busy photos.
    val scrim = if (onPhoto) {
        Modifier
            .size(BADGE_DP.dp + 6.dp)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = SCRIM_ALPHA), CircleShape)
            .padding(4.dp)
    } else {
        Modifier.size(20.dp)
    }
    IconToggleButton(checked = row.includeHabitatPhoto, onCheckedChange = { actions.onToggleHabitatPhoto(row) }) {
        Icon(
            imageVector = if (row.includeHabitatPhoto) Icons.Filled.CameraAlt else Icons.Outlined.CameraAlt,
            contentDescription = stringResource(R.string.label_include_habitat_photo),
            tint = if (row.includeHabitatPhoto) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = scrim,
        )
    }
}

@Suppress("FunctionNaming")
@Composable
internal fun RegionalStatusIcon(status: RegionalStatus, describe: Boolean = true) {
    val tint = when (status) {
        RegionalStatus.CONFIRMED -> MaterialTheme.colorScheme.primary
        RegionalStatus.NOT_CONFIRMED -> MaterialTheme.colorScheme.error
        RegionalStatus.UNVERIFIED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Icon(
        imageVector = Icons.Outlined.Public,
        // describe=false where the status text is already shown next to the icon (TalkBack would read it twice).
        contentDescription = if (describe) stringResource(regionalStatusText(status)) else null,
        tint = tint,
        modifier = Modifier.size(14.dp),
    )
}

internal fun regionalStatusText(status: RegionalStatus): Int = when (status) {
    RegionalStatus.CONFIRMED -> R.string.cd_region_confirmed
    RegionalStatus.NOT_CONFIRMED -> R.string.cd_region_not_confirmed
    RegionalStatus.UNVERIFIED -> R.string.cd_region_unverified
}

private const val PERCENT = 100f
private const val GROUP_CORNER_DP = 16
private const val ROW_MIN_HEIGHT_DP = 64
private const val COMPACT_PHOTO_DP = 48
private const val GRID_PHOTO_HEIGHT_DP = 96
private const val TOUCH_TARGET_DP = 48
private const val BADGE_DP = 22
private const val SCRIM_ALPHA = 0.72f
