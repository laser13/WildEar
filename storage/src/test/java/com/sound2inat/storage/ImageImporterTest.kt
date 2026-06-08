package com.sound2inat.storage

import android.net.Uri
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

@Config(sdk = [33])
@RunWith(RobolectricTestRunner::class)
class ImageImporterTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun importer(open: (Uri) -> java.io.InputStream?) =
        ImageImporter(openStream = open, ioDispatcher = UnconfinedTestDispatcher())

    @Test
    fun `copies stream bytes into target file`() = runTest {
        val bytes = "fake-jpeg-bytes".toByteArray()
        val target = File(tmp.root, "out.jpg")
        importer { ByteArrayInputStream(bytes) }.copyToFile(Uri.parse("content://x/1"), target)

        assertThat(target.exists()).isTrue()
        assertThat(target.readBytes()).isEqualTo(bytes)
    }

    @Test
    fun `throws and removes target when stream cannot be opened`() = runTest {
        val target = File(tmp.root, "out.jpg")
        var thrown = false
        try {
            importer { null }.copyToFile(Uri.parse("content://x/1"), target)
        } catch (e: IOException) {
            thrown = true
        }
        assertThat(thrown).isTrue()
        assertThat(target.exists()).isFalse()
    }
}
