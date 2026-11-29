package com.sound2inat.app.ui.review

import android.media.MediaPlayer
import io.mockk.every
import io.mockk.mockkConstructor
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test

class MediaPlayerAudioPlayerTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)

    @Before
    fun setUp() {
        mockkConstructor(MediaPlayer::class)
        every { anyConstructed<MediaPlayer>().duration } returns 120_000
        every { anyConstructed<MediaPlayer>().isPlaying } returns false
    }

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun `two starts during the first load create one MediaPlayer`() = scope.runTest {
        val player = MediaPlayerAudioPlayer(scope, io = StandardTestDispatcher(dispatcher.scheduler))

        player.start("a.wav")
        player.start("a.wav", fromMs = 5_000L)
        advanceUntilIdle()

        verify(exactly = 1) { anyConstructed<MediaPlayer>().setDataSource("a.wav") }
    }

    @Test
    fun `pause during the first load keeps the player silent`() = scope.runTest {
        val player = MediaPlayerAudioPlayer(scope, io = StandardTestDispatcher(dispatcher.scheduler))

        player.start("a.wav")
        player.pause()
        advanceUntilIdle()

        verify(exactly = 0) { anyConstructed<MediaPlayer>().start() }
    }
}
