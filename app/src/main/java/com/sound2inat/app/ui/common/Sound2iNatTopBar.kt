package com.sound2inat.app.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.sound2inat.app.R
import com.sound2inat.app.ui.theme.LocalIsDarkTheme

/**
 * Shared top app bar for the top-level browsing tabs.
 *
 * @param title shown when [showLogo] is false (Photos, Radar).
 * @param showLogo when true, renders the app logo as the navigation icon
 *   instead of a text title (Home).
 * @param inlineContent optional slot prepended to the actions area (rendered
 *   to the right of the title, before [actions]), e.g. Home's filter chips.
 *   Receives the actions RowScope.
 * @param actions trailing action slot (e.g. a settings IconButton).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sound2iNatTopBar(
    title: String,
    modifier: Modifier = Modifier,
    showLogo: Boolean = false,
    inlineContent: (@Composable RowScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        modifier = modifier,
        title = {
            if (showLogo) {
                AppLogo(modifier = Modifier.padding(start = 4.dp))
            } else {
                Text(title)
            }
        },
        actions = {
            inlineContent?.invoke(this)
            actions()
        },
    )
}

/** The fox's cream edge disappears on the light background, so there it gets a terracotta outline. */
@Composable
private fun AppLogo(modifier: Modifier = Modifier) {
    val layerModifier = Modifier.requiredSize(LogoSize * LAUNCHER_LAYER_TO_ARTWORK)
    Box(modifier = modifier.size(LogoSize), contentAlignment = Alignment.Center) {
        if (!LocalIsDarkTheme.current) {
            Image(
                painter = painterResource(R.drawable.ic_fox_outline),
                contentDescription = null,
                modifier = layerModifier,
            )
        }
        Image(
            painter = painterResource(R.drawable.ic_fox),
            contentDescription = null,
            modifier = layerModifier,
        )
    }
}

private val LogoSize = 48.dp

/** The launcher layer is 108 dp with 52 dp wide outlined artwork; scaling it up trims the empty margins. */
private const val LAUNCHER_LAYER_TO_ARTWORK = 108f / 52f
