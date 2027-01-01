package com.sound2inat.app

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ObsoleteFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `start-up cleanup deletes the waveform cache and keeps the recordings`() {
        val cached = file("waveform_peaks_cache/draft-1/peaks.wpk")
        val recording = file("recordings/draft-1/audio.wav")

        deleteObsoleteFiles(tmp.root)

        assertThat(cached.parentFile!!.parentFile!!.exists()).isFalse()
        assertThat(recording.exists()).isTrue()
    }

    @Test fun `start-up cleanup does nothing when there is no waveform cache`() {
        val recording = file("recordings/draft-1/audio.wav")

        deleteObsoleteFiles(tmp.root)

        assertThat(tmp.root.list()).asList().containsExactly("recordings")
        assertThat(recording.exists()).isTrue()
    }

    private fun file(path: String): File =
        File(tmp.root, path).apply {
            parentFile!!.mkdirs()
            writeText("x")
        }
}
