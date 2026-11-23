package com.sound2inat.inference

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BirdNetV3TfliteModelTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Outputs in the order the real export lists them: embeddings first, then scores. */
    private class FakeFactory(private val scores: FloatArray) : InterpreterFactory {
        var inputLength = -1
        var threads = -1
        var allowDelegate: Boolean? = null

        override fun create(modelFile: File, threads: Int, allowDelegate: Boolean): InterpreterApi {
            this.threads = threads
            this.allowDelegate = allowDelegate
            return object : InterpreterApi {
                override val outputTensorCount = 2
                override fun getOutputShape(index: Int) = if (index == 0) {
                    intArrayOf(
                        1,
                        1280
                    )
                } else {
                    intArrayOf(1, scores.size)
                }
                override fun run(input: Any, output: Any) = error("multi-output model")
                override fun runForMultipleOutputs(input: Any, outputs: Map<Int, Any>) {
                    @Suppress("UNCHECKED_CAST")
                    inputLength = (input as Array<FloatArray>)[0].size
                    @Suppress("UNCHECKED_CAST")
                    outputs[1]?.let { scores.copyInto((it as Array<FloatArray>)[0]) }
                }
                override fun close() = Unit
            }
        }
    }

    private fun labelsFile(): File = tmp.newFile("labels.csv").apply {
        writeText(
            "ix,birdnet_id,scientific_name,common_name,taxon_group\n" +
                "0,BN1,Erithacus rubecula,European Robin,Aves\n" +
                "1,BN2,Phylloscopus collybita,Common Chiffchaff,Aves\n" +
                "2,BN3,Engine,Engine,Anthropogenic\n",
        )
    }

    private suspend fun model(scores: FloatArray): Pair<BirdNetV3TfliteModel, FakeFactory> {
        val factory = FakeFactory(scores)
        val m = BirdNetV3TfliteModel(factory)
        m.load(tmp.newFile("m.tflite"), labelsFile())
        return m to factory
    }

    private suspend fun BirdNetV3TfliteModel.run(samples: Int = 96_000, rate: Int = 32_000) =
        predict(FloatArray(samples), rate, null, null, 0L, 0L, 3_000L)

    @Test
    fun `scores are reported as-is from the scores output`() = runTest {
        val (m, _) = model(floatArrayOf(0.8f, 0.3f, 0f))

        val preds = m.run()

        assertThat(preds.map { it.taxonScientificName to it.confidence })
            .containsExactly("Erithacus rubecula" to 0.8f, "Phylloscopus collybita" to 0.3f).inOrder()
        assertThat(preds.first().source).isEqualTo(m.modelId)
    }

    @Test
    fun `48 kHz live windows are resampled to 96000 samples`() = runTest {
        val (m, factory) = model(floatArrayOf(0.8f, 0f, 0f))

        m.run(samples = 144_000, rate = 48_000)

        assertThat(factory.inputLength).isEqualTo(96_000)
    }

    @Test
    fun `non-animal classes are never reported`() = runTest {
        val (m, _) = model(floatArrayOf(0f, 0f, 0.9f))

        assertThat(m.run()).isEmpty()
    }

    @Test
    fun `runs on two CPU threads without trying a delegate`() = runTest {
        val (_, factory) = model(floatArrayOf(0f, 0f, 0f))

        assertThat(factory.threads).isEqualTo(2)
        assertThat(factory.allowDelegate).isFalse()
    }

    @Test
    fun `reloading with an unchanged labels file does not parse it again`() = runTest {
        val factory = FakeFactory(floatArrayOf(0.8f, 0f, 0f))
        val m = BirdNetV3TfliteModel(factory)
        val labels = labelsFile()
        val modelFile = tmp.newFile("m2.tflite")
        m.load(modelFile, labels)
        val stamp = labels.lastModified()

        // Same length and timestamp, different name: a re-parse would report "Erithacus xxxxxxxx".
        labels.writeText(labels.readText().replace("Erithacus rubecula", "Erithacus xxxxxxxx"))
        labels.setLastModified(stamp)
        m.load(modelFile, labels)

        assertThat(m.run().first().taxonScientificName).isEqualTo("Erithacus rubecula")
    }
}
