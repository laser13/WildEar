package com.sound2inat.modelmanager

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ModelManagerTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer

    @Before
    fun setUp() { server = MockWebServer().also { it.start() } }

    @After
    fun tearDown() { server.shutdown() }

    private fun sha256(b: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test fun `downloads and verifies model and labels`() = runTest {
        val modelBytes = ByteArray(1024) { (it and 0x7F).toByte() }
        val labelBytes = "A_a\nB_b\n".toByteArray()
        server.enqueue(MockResponse().setBody(Buffer().write(modelBytes)))
        server.enqueue(MockResponse().setBody(Buffer().write(labelBytes)))

        val descriptor = BirdNetV3.descriptor.copy(
            modelUrl = server.url("/m.tflite").toString(),
            labelsUrl = server.url("/labels.txt").toString(),
            modelSha256 = sha256(modelBytes),
            labelsSha256 = sha256(labelBytes),
        )
        val mm = ModelManager(filesDir = tmp.root, http = OkHttpClient())
        val states = mutableListOf<ModelInstallState>()
        mm.install(descriptor) { states += it }
        assertThat(states.last()).isInstanceOf(ModelInstallState.Ready::class.java)
        val ready = states.last() as ModelInstallState.Ready
        assertThat(ready.modelFile.readBytes()).isEqualTo(modelBytes)
        assertThat(ready.labelsFile.readBytes()).isEqualTo(labelBytes)
    }

    @Test fun `wrong checksum results in Failed and no installed file`() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(10))))
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(10))))
        val descriptor = BirdNetV3.descriptor.copy(
            modelUrl = server.url("/m.tflite").toString(),
            labelsUrl = server.url("/labels.txt").toString(),
            modelSha256 = "deadbeef",
            labelsSha256 = "cafef00d",
        )
        val mm = ModelManager(filesDir = tmp.root, http = OkHttpClient())
        val states = mutableListOf<ModelInstallState>()
        mm.install(descriptor) { states += it }
        assertThat(states.last()).isInstanceOf(ModelInstallState.Failed::class.java)
        assertThat(File(tmp.root, "models/${ModelIds.BIRDNET}.tflite").exists()).isFalse()
    }

    @Test fun `stateFor returns Ready when both files exist with matching SHAs`() = runTest {
        val modelBytes = ByteArray(64)
        val labelBytes = "A_a\n".toByteArray()
        server.enqueue(MockResponse().setBody(Buffer().write(modelBytes)))
        server.enqueue(MockResponse().setBody(Buffer().write(labelBytes)))

        val descriptor = BirdNetV3.descriptor.copy(
            modelUrl = server.url("/m").toString(),
            labelsUrl = server.url("/l").toString(),
            modelSha256 = sha256(modelBytes),
            labelsSha256 = sha256(labelBytes),
        )
        val mm = ModelManager(filesDir = tmp.root, http = OkHttpClient())
        mm.install(descriptor) { /* ignore */ }
        val state = mm.stateFor(descriptor)
        assertThat(state).isInstanceOf(ModelInstallState.Ready::class.java)
    }

    /**
     * Two parallel install() calls for the same descriptor must not corrupt state:
     * - Final state is Ready.
     * - Exactly one download happened (server received 2 requests: model + labels),
     *   proving the mutex caused the second caller to skip the download via re-check.
     */
    @Test fun `parallel install for same descriptor downloads only once`() = runBlocking {
        val modelBytes = ByteArray(1024) { (it and 0x7F).toByte() }
        val labelBytes = "A_a\nB_b\n".toByteArray()
        // Only enqueue one pair — if the mutex works, only one caller downloads.
        // The 200 ms delay ensures the first download is still in-flight when the
        // second coroutine starts, so the test would fail (requestCount > 2) without
        // the mutex re-check.
        server.enqueue(
            MockResponse()
                .setBodyDelay(200, java.util.concurrent.TimeUnit.MILLISECONDS)
                .setBody(Buffer().write(modelBytes))
        )
        server.enqueue(MockResponse().setBody(Buffer().write(labelBytes)))

        val descriptor = BirdNetV3.descriptor.copy(
            modelUrl = server.url("/m.tflite").toString(),
            labelsUrl = server.url("/labels.txt").toString(),
            modelSha256 = sha256(modelBytes),
            labelsSha256 = sha256(labelBytes),
        )
        val mm = ModelManager(filesDir = tmp.root, http = OkHttpClient())

        coroutineScope {
            val a = async { mm.install(descriptor) {} }
            val b = async { mm.install(descriptor) {} }
            a.await()
            b.await()
        }

        val finalState = mm.stateFor(descriptor)
        assertThat(finalState).isInstanceOf(ModelInstallState.Ready::class.java)
        // Exactly one download: model + labels = 2 HTTP requests
        assertThat(server.requestCount).isEqualTo(2)
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((name, bytes) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun zipDescriptor(modelBytes: ByteArray, labelBytes: ByteArray) = PerchV2.descriptor.copy(
        id = "geo_test",
        modelUrl = server.url("/geo.zip").toString(),
        labelsUrl = server.url("/geo.zip").toString(),
        modelZipEntry = "dir/m.tflite",
        labelsZipEntry = "dir/l.txt",
        modelSha256 = sha256(modelBytes),
        labelsSha256 = sha256(labelBytes),
        hidden = true,
    )

    @Test fun `zip descriptor extracts both entries from a single download`() = runTest {
        val modelBytes = ByteArray(4096) { (it % 251).toByte() }
        val labelBytes = "BN1\tA a\tAa\n".toByteArray()
        val zip =
            zipOf("dir/junk.onnx" to ByteArray(2048) { 7 }, "dir/m.tflite" to modelBytes, "dir/l.txt" to labelBytes)
        server.enqueue(MockResponse().setBody(Buffer().write(zip)))
        val mm = ModelManager(filesDir = tmp.root, http = OkHttpClient())
        val states = mutableListOf<ModelInstallState>()

        mm.install(zipDescriptor(modelBytes, labelBytes)) { states += it }

        val ready = states.last() as ModelInstallState.Ready
        assertThat(ready.modelFile.readBytes()).isEqualTo(modelBytes)
        assertThat(ready.labelsFile.readBytes()).isEqualTo(labelBytes)
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test fun `zip without the labels entry fails and leaves nothing installed`() = runTest {
        val modelBytes = ByteArray(512) { 3 }
        val labelBytes = "x".toByteArray()
        server.enqueue(MockResponse().setBody(Buffer().write(zipOf("dir/m.tflite" to modelBytes))))
        val mm = ModelManager(filesDir = tmp.root, http = OkHttpClient())
        val d = zipDescriptor(modelBytes, labelBytes)
        val states = mutableListOf<ModelInstallState>()

        mm.install(d) { states += it }

        assertThat(states.last()).isInstanceOf(ModelInstallState.Failed::class.java)
        assertThat(mm.stateFor(d)).isEqualTo(ModelInstallState.NotInstalled)
        assertThat(File(tmp.root, "models").list()!!.filter { it.endsWith(".partial") }).isEmpty()
    }

    @Test fun `stateFor does not re-hash an unchanged verified file`() = runTest {
        val modelBytes = ByteArray(256) { 1 }
        val labelBytes = "A_a\n".toByteArray()
        server.enqueue(MockResponse().setBody(Buffer().write(modelBytes)))
        server.enqueue(MockResponse().setBody(Buffer().write(labelBytes)))
        val d = PerchV2.descriptor.copy(
            modelUrl = server.url("/m").toString(),
            labelsUrl = server.url("/l").toString(),
            modelSha256 = sha256(modelBytes),
            labelsSha256 = sha256(labelBytes),
        )
        val mm = ModelManager(filesDir = tmp.root, http = OkHttpClient())
        val ready = mm.install(d) {}.let { mm.stateFor(d) as ModelInstallState.Ready }
        val stamp = ready.modelFile.lastModified()

        // Same length and timestamp, different bytes: a re-hash would say NotInstalled.
        ready.modelFile.writeBytes(ByteArray(256) { 2 })
        ready.modelFile.setLastModified(stamp)
        assertThat(mm.stateFor(d)).isInstanceOf(ModelInstallState.Ready::class.java)

        ready.modelFile.writeBytes(ByteArray(10))
        assertThat(mm.stateFor(d)).isEqualTo(ModelInstallState.NotInstalled)
    }

    @Test fun `removeObsolete deletes old model files`() {
        val dir = File(tmp.root, "models").apply { mkdirs() }
        val old = listOf("birdnet_v2_4.tflite", "birdnet_v2_4.labels.txt", "birdnet_v2_4.tflite.partial")
            .map { File(dir, it).apply { writeText("x") } }
        val keep = File(dir, "perch_v2.tflite").apply { writeText("x") }
        val mm = ModelManager(filesDir = tmp.root, http = OkHttpClient())

        mm.removeObsolete(listOf("birdnet_v2_4"))

        assertThat(old.none { it.exists() }).isTrue()
        assertThat(keep.exists()).isTrue()
    }

    @Test fun `start-up cleanup deletes the YAMNet model and keeps the ones in use`() {
        val dir = File(tmp.root, "models").apply { mkdirs() }
        val yamNet = listOf("yamnet_v1.tflite", "yamnet_v1.labels.txt")
            .map { File(dir, it).apply { writeText("x") } }
        val inUse = listOf("birdnet_v3.tflite", "birdnet_geo_v3.tflite", "perch_v2.tflite")
            .map { File(dir, it).apply { writeText("x") } }
        val mm = ModelManager(filesDir = tmp.root, http = OkHttpClient())

        mm.removeObsolete(ModelIds.OBSOLETE_IDS)

        assertThat(yamNet.none { it.exists() }).isTrue()
        assertThat(inUse.all { it.exists() }).isTrue()
    }

    @Test fun `ensureHiddenInstalled fetches a missing companion once a visible model is ready`() = runTest {
        val vModel = ByteArray(32) { 1 }
        val vLabels = "v".toByteArray()
        val hModel = ByteArray(16) { 2 }
        val hLabels = "h".toByteArray()
        val visible = PerchV2.descriptor.copy(id = "vis", modelSha256 = sha256(vModel), labelsSha256 = sha256(vLabels))
        val hidden = PerchV2.descriptor.copy(
            id = "hid",
            modelUrl = server.url("/hm").toString(),
            labelsUrl = server.url("/hl").toString(),
            modelSha256 = sha256(hModel),
            labelsSha256 = sha256(hLabels),
            hidden = true,
        )
        File(tmp.root, "models").mkdirs()
        File(tmp.root, "models/vis.tflite").writeBytes(vModel)
        File(tmp.root, "models/vis.labels.txt").writeBytes(vLabels)
        server.enqueue(MockResponse().setBody(Buffer().write(hModel)))
        server.enqueue(MockResponse().setBody(Buffer().write(hLabels)))
        val mm = ModelManager(filesDir = tmp.root, http = OkHttpClient(), hiddenDescriptors = listOf(hidden))

        mm.ensureHiddenInstalled(listOf(visible))

        assertThat(mm.stateFor(hidden)).isInstanceOf(ModelInstallState.Ready::class.java)
    }

    @Test fun `ensureHiddenInstalled downloads nothing while no visible model is ready`() = runTest {
        val hidden = PerchV2.descriptor.copy(id = "hid", modelUrl = server.url("/hm").toString(), hidden = true)
        val mm = ModelManager(filesDir = tmp.root, http = OkHttpClient(), hiddenDescriptors = listOf(hidden))

        mm.ensureHiddenInstalled(listOf(PerchV2.descriptor.copy(id = "vis")))

        assertThat(server.requestCount).isEqualTo(0)
    }
}
