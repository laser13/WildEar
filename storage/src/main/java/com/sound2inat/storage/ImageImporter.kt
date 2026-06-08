package com.sound2inat.storage

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Copies a picked `content://` Uri into a local file. Storage-agnostic: it does
 * not touch Room or EXIF — the caller decides where the file lives and what gets
 * persisted. [openStream] is a seam for tests; production delegates to the
 * application [Context]'s ContentResolver.
 */
class ImageImporter(
    private val openStream: (Uri) -> InputStream?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * Copies [source] into [target]. Throws [IOException] if the stream cannot be
     * opened or the copy fails; [target] is deleted on failure so no empty file lingers.
     */
    suspend fun copyToFile(source: Uri, target: File): Unit = withContext(ioDispatcher) {
        try {
            val input = openStream(source)
                ?: throw IOException("cannot open input stream for $source")
            input.use { stream ->
                target.outputStream().use { out -> stream.copyTo(out) }
            }
        } catch (e: IOException) {
            target.delete()
            throw e
        }
    }

    companion object {
        /** Creates a production instance backed by [context]'s ContentResolver. */
        fun create(context: Context): ImageImporter =
            ImageImporter(openStream = { uri -> context.contentResolver.openInputStream(uri) })
    }
}
