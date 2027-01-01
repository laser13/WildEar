package com.sound2inat.app

import java.io.File

/** Deletes what earlier versions of the app left in [filesDir] and nothing reads any more. */
fun deleteObsoleteFiles(filesDir: File) {
    File(filesDir, "waveform_peaks_cache").deleteRecursively()
}
