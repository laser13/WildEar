package com.sound2inat.inference

import com.google.common.truth.Truth.assertThat
import com.sound2inat.modelmanager.ModelDescriptor
import com.sound2inat.modelmanager.ModelInstallState
import com.sound2inat.modelmanager.ModelManager
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BirdNetGeoPriorsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun pred(name: String, confidence: Float) =
        WindowPrediction(0L, 3_000L, name, null, confidence, source = "birdnet_v2_4")

    @Test
    fun `withPrior drops species the region rules out, scales rare ones, keeps common ones as is`() {
        val priors = mapOf("Common local" to 1f, "Rare local" to 0.5f)
        val common = pred("Common local", 0.8f)

        assertThat(pred("Spinus tristis", 0.9f).withPrior(priors)).isNull()
        assertThat(pred("Rare local", 0.8f).withPrior(priors)?.confidence).isEqualTo(0.4f)
        assertThat(common.withPrior(priors)).isSameInstanceAs(common)
    }

    @Test
    fun `keepUnknown keeps species the geomodel does not know but still drops the ones it rules out`() {
        val priors = mapOf("Strix varia" to 0f, "Parus major" to 1f)
        val frog = pred("Rana temporaria", 0.6f)

        assertThat(frog.withPrior(priors, keepUnknown = true)).isSameInstanceAs(frog)
        assertThat(pred("Strix varia", 0.6f).withPrior(priors, keepUnknown = true)).isNull()
        assertThat(frog.withPrior(priors)).isNull()
    }

    /** Geomodel that rates its only species 0.5 (→ multiplier 1) and records the coordinates it got. */
    private class Harness(tmp: TemporaryFolder) {
        val seenInput = FloatArray(3) { Float.NaN }
        val meta: BirdNetGeoModel

        init {
            val modelFile = tmp.newFile("meta.tflite").apply { writeBytes(byteArrayOf(0)) }
            val labelsFile = tmp.newFile("labels.txt").apply { writeText("BN1\tParus major\tGreat Tit\n") }
            val factory = object : InterpreterFactory {
                override fun create(m: File, threads: Int, allowDelegate: Boolean) = object : InterpreterApi {
                    override val outputTensorCount = 1
                    override fun getOutputShape(index: Int) = intArrayOf(1, 1)
                    override fun run(input: Any, output: Any) {
                        @Suppress("UNCHECKED_CAST")
                        (input as Array<FloatArray>)[0].copyInto(seenInput)
                        @Suppress("UNCHECKED_CAST")
                        (output as Array<FloatArray>)[0][0] = 0.5f
                    }
                    override fun runForMultipleOutputs(input: Any, outputs: Map<Int, Any>) = Unit
                    override fun close() = Unit
                }
            }
            val manager = object : ModelManager(tmp.newFolder("mgr"), OkHttpClient()) {
                override suspend fun stateFor(descriptor: ModelDescriptor) =
                    ModelInstallState.Ready(modelFile, labelsFile)
            }
            meta = BirdNetGeoModel(factory, manager)
        }
    }

    private fun settings(enabled: Boolean = true, lastLat: Double? = null, lastLon: Double? = null) =
        object : InferenceSettings {
            override val minConfidenceDisplay = flowOf(0.25f)
            override val minWindows = flowOf(1)
            override val yamNetGateEnabled = flowOf(false)
            override val birdNetMetaEnabled = flowOf(enabled)
            override val lastKnownLat = flowOf(lastLat)
            override val lastKnownLon = flowOf(lastLon)
            override suspend fun setLastKnownCoords(lat: Double, lon: Double) = Unit
        }

    @Test
    fun `uses the recording's own coordinates`() = runTest {
        val h = Harness(tmp)
        val priors = BirdNetGeoPriors(h.meta, settings(lastLat = 1.0, lastLon = 2.0))
            .forRecording(35.1, 33.4, observedAtMillis = 0L)

        assertThat(priors).containsExactly("Parus major", 1f)
        assertThat(h.seenInput[0]).isEqualTo(35.1f)
        assertThat(h.seenInput[1]).isEqualTo(33.4f)
    }

    @Test
    fun `falls back to the last known coordinates when the recording has none`() = runTest {
        val h = Harness(tmp)
        val priors = BirdNetGeoPriors(h.meta, settings(lastLat = 35.1, lastLon = 33.4))
            .forRecording(null, null, observedAtMillis = 0L)

        assertThat(priors).isNotNull()
        assertThat(h.seenInput[0]).isEqualTo(35.1f)
    }

    @Test
    fun `no priors when disabled in settings, no coordinates known, or no meta-model`() = runTest {
        val h = Harness(tmp)
        assertThat(BirdNetGeoPriors(h.meta, settings(enabled = false)).forRecording(35.1, 33.4, 0L)).isNull()
        assertThat(BirdNetGeoPriors(h.meta, settings()).forRecording(null, null, 0L)).isNull()
        assertThat(BirdNetGeoPriors(null, settings()).forRecording(35.1, 33.4, 0L)).isNull()
    }
}
