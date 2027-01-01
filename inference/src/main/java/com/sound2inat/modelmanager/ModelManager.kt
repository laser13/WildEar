package com.sound2inat.modelmanager

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

open class ModelManager(
    private val filesDir: File,
    private val http: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val hiddenDescriptors: List<ModelDescriptor> = emptyList(),
) {
    private val dir: File = File(filesDir, "models").apply { mkdirs() }
    private val installMutexes = ConcurrentHashMap<String, Mutex>()

    private fun mutexFor(id: String): Mutex = installMutexes.computeIfAbsent(id) { Mutex() }

    /** path → (length, lastModified, sha256) of files already hashed, so 170 MB isn't re-read per call. */
    private val hashCache = ConcurrentHashMap<String, Triple<Long, Long, String>>()

    private fun cachedSha256(file: File): String {
        val key = file.absolutePath
        val len = file.length()
        val mtime = file.lastModified()
        hashCache[key]?.let { (l, m, h) -> if (l == len && m == mtime) return h }
        return sha256(file).also { hashCache[key] = Triple(len, mtime, it) }
    }

    /**
     * Reports whether the model is on disk and SHA-256-verified. Hashing a large
     * model takes seconds, so it happens once per file version (length +
     * timestamp); this method is `suspend` so callers always dispatch off Main.
     */
    open suspend fun stateFor(descriptor: ModelDescriptor): ModelInstallState =
        withContext(ioDispatcher) {
            val m = modelFile(descriptor)
            val l = labelsFile(descriptor)
            val bothExist = m.exists() && l.exists()
            val shaMatch = bothExist &&
                cachedSha256(m) == descriptor.modelSha256 &&
                cachedSha256(l) == descriptor.labelsSha256
            if (shaMatch) ModelInstallState.Ready(m, l) else ModelInstallState.NotInstalled
        }

    @Suppress("TooGenericExceptionCaught")
    open suspend fun install(
        descriptor: ModelDescriptor,
        emit: (ModelInstallState) -> Unit,
    ): Unit = withContext(ioDispatcher) {
        var installedNow = false
        mutexFor(descriptor.id).withLock {
            // Re-check: another caller may have completed install while we waited.
            val existing = stateFor(descriptor)
            if (existing is ModelInstallState.Ready) {
                emit(existing)
                return@withLock
            }
            try {
                emit(ModelInstallState.Downloading(0f))
                val modelTmp = partialFor(descriptor.id, "tflite")
                val labelsTmp = partialFor(descriptor.id, "labels.txt")
                val modelEntry = descriptor.modelZipEntry
                val labelsEntry = descriptor.labelsZipEntry
                if (modelEntry != null && labelsEntry != null) {
                    extractFromZip(descriptor.modelUrl, mapOf(modelEntry to modelTmp, labelsEntry to labelsTmp)) { p ->
                        emit(ModelInstallState.Downloading(p))
                    }
                } else {
                    downloadTo(descriptor.modelUrl, modelTmp) { p -> emit(ModelInstallState.Downloading(p * HALF)) }
                    downloadTo(descriptor.labelsUrl, labelsTmp) { p ->
                        emit(ModelInstallState.Downloading(HALF + p * HALF))
                    }
                }
                emit(ModelInstallState.Verifying)
                require(sha256(modelTmp) == descriptor.modelSha256) { "Model SHA-256 mismatch" }
                require(sha256(labelsTmp) == descriptor.labelsSha256) { "Labels SHA-256 mismatch" }
                val mFinal = modelFile(descriptor)
                val lFinal = labelsFile(descriptor)
                check(modelTmp.renameTo(mFinal)) {
                    "Failed to rename model file: ${modelTmp.name} → ${mFinal.name}"
                }
                check(labelsTmp.renameTo(lFinal)) {
                    "Failed to rename labels file: ${labelsTmp.name} → ${lFinal.name}"
                }
                emit(ModelInstallState.Ready(mFinal, lFinal))
                installedNow = true
            } catch (t: Throwable) {
                partialFor(descriptor.id, "tflite").delete()
                partialFor(descriptor.id, "labels.txt").delete()
                // Only delete final files if install actually failed — never wipe a valid file
                // installed by a concurrent caller (per-id mutex prevents this, but defence-in-depth).
                if (stateFor(descriptor) !is ModelInstallState.Ready) {
                    modelFile(descriptor).delete()
                    labelsFile(descriptor).delete()
                }
                emit(ModelInstallState.Failed(t.message ?: t::class.simpleName.orEmpty()))
            }
        }
        // Auto-install hidden companion models (e.g. the geomodel) AFTER releasing the outer mutex.
        // Each companion uses its own per-id mutex (different id), so we don't hold the
        // descriptor's lock during ~7-10 s companion downloads — UX stays responsive.
        if (installedNow && !descriptor.hidden) {
            for (hidden in hiddenDescriptors) {
                if (stateFor(hidden) !is ModelInstallState.Ready) {
                    install(hidden) { /* progress silently ignored */ }
                }
            }
        }
    }

    open fun remove(descriptor: ModelDescriptor) {
        modelFile(descriptor).delete()
        labelsFile(descriptor).delete()
    }

    /**
     * Installs missing hidden companions (e.g. the geomodel) when any [visible] model is
     * already installed. Run at app start: the install-time companion pass is skipped
     * when that download failed or the screen that started it was closed.
     */
    suspend fun ensureHiddenInstalled(visible: List<ModelDescriptor>) {
        if (visible.none { stateFor(it) is ModelInstallState.Ready }) return
        for (hidden in hiddenDescriptors) {
            if (stateFor(hidden) !is ModelInstallState.Ready) install(hidden) { /* silent */ }
        }
    }

    /** Deletes the files of models the app no longer uses (e.g. after a model upgrade). */
    fun removeObsolete(ids: List<String>) {
        for (id in ids) {
            for (ext in listOf("tflite", "labels.txt")) {
                File(dir, "$id.$ext").delete()
                partialFor(id, ext).delete()
            }
        }
    }

    private fun modelFile(d: ModelDescriptor) = File(dir, "${d.id}.tflite")
    private fun labelsFile(d: ModelDescriptor) = File(dir, "${d.id}.labels.txt")
    private fun partialFor(id: String, ext: String) = File(dir, "$id.$ext.partial")

    private fun downloadTo(url: String, target: File, onProgress: (Float) -> Unit): File {
        val req = Request.Builder().url(url).build()
        http.newCall(req).execute().use { resp ->
            require(resp.isSuccessful) { "HTTP ${resp.code} for $url" }
            val body = resp.body!!
            val total = body.contentLength().coerceAtLeast(1L)
            FileOutputStream(target).use { out ->
                pumpStream(body.byteStream(), out, total, onProgress)
            }
        }
        return target
    }

    /** Streams the zip at [url] once, writing each wanted entry to its target file. */
    private fun extractFromZip(url: String, targets: Map<String, File>, onProgress: (Float) -> Unit) {
        val req = Request.Builder().url(url).build()
        http.newCall(req).execute().use { resp ->
            require(resp.isSuccessful) { "HTTP ${resp.code} for $url" }
            val body = resp.body!!
            val total = body.contentLength().coerceAtLeast(1L)
            val counting = CountingStream(body.byteStream()) { read ->
                onProgress((read.toFloat() / total).coerceIn(0f, 1f))
            }
            val found = ZipInputStream(counting).use { copyEntries(it, targets) }
            val missing = targets.keys - found
            require(missing.isEmpty()) { "Zip at $url has no entries $missing" }
        }
    }

    /** Copies the wanted entries out of [zip]; returns the names it found. */
    private fun copyEntries(zip: ZipInputStream, targets: Map<String, File>): Set<String> {
        val found = HashSet<String>()
        while (true) {
            val entry = zip.nextEntry ?: break
            val target = targets[entry.name] ?: continue
            FileOutputStream(target).use { out -> zip.copyTo(out, BUF_SIZE) }
            found += entry.name
        }
        return found
    }

    private class CountingStream(
        private val src: InputStream,
        private val onRead: (Long) -> Unit,
    ) : java.io.FilterInputStream(src) {
        private var count = 0L

        override fun read(): Int = super.read().also { if (it >= 0) onRead(++count) }

        override fun read(b: ByteArray, off: Int, len: Int): Int =
            super.read(b, off, len).also { n ->
                if (n > 0) {
                    count += n
                    onRead(count)
                }
            }
    }

    private fun pumpStream(
        src: InputStream,
        out: FileOutputStream,
        total: Long,
        onProgress: (Float) -> Unit,
    ) {
        val buf = ByteArray(BUF_SIZE)
        var read = 0L
        while (true) {
            val n = src.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
            read += n
            onProgress((read.toFloat() / total).coerceIn(0f, 1f))
        }
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(BUF_SIZE)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val BUF_SIZE = 64 * 1024
        private const val HALF = 0.5f
    }
}
