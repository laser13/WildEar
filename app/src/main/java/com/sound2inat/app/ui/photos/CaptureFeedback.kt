package com.sound2inat.app.ui.photos

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.rememberAsyncImagePainter
import java.io.File

/**
 * A white screen flash that plays once whenever [trigger] changes. Purely visual —
 * place as the last child of the camera [Box] so it overlays the preview.
 */
@Composable
fun BoxScope.CaptureFlashOverlay(trigger: Int) {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(trigger) {
        if (trigger == 0) return@LaunchedEffect
        alpha.snapTo(0.85f)
        alpha.animateTo(0f, animationSpec = tween(durationMillis = 160))
    }
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .fillMaxSize()
            .alpha(alpha.value)
            .background(Color.White),
    )
}

/**
 * Small rounded thumbnail of the most-recent shot. Bumps (scale) whenever [path]
 * changes. Hidden when [path] is null. Tap invokes [onClick].
 */
@Composable
fun LastShotThumbnail(
    path: String?,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (path == null) return
    val scale = remember { Animatable(1f) }
    LaunchedEffect(path) {
        scale.snapTo(0.7f)
        scale.animateTo(1f, animationSpec = tween(durationMillis = 180))
    }
    val painter = rememberAsyncImagePainter(model = File(path))
    Image(
        painter = painter,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(56.dp)
            .scale(scale.value)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    )
}
