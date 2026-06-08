package com.sound2inat.app.ui.photos

const val GIF_WINDOW_DEFAULT_MS = 6_000L

/** Fixed window length, never longer than the clip. */
fun gifWindowMs(clipMs: Long, defaultMs: Long = GIF_WINDOW_DEFAULT_MS): Long =
    minOf(defaultMs, clipMs)

/** Keeps the sliding window fully inside [0, clipMs]. */
fun clampWindowStart(startMs: Long, clipMs: Long, windowMs: Long): Long =
    startMs.coerceIn(0L, (clipMs - windowMs).coerceAtLeast(0L))
