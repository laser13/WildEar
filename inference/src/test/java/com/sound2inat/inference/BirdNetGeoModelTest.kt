package com.sound2inat.inference

import com.google.common.truth.Truth.assertThat
import com.sound2inat.modelmanager.ModelDescriptor
import com.sound2inat.modelmanager.ModelInstallState
import com.sound2inat.modelmanager.ModelManager
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BirdNetGeoModelTest {
    @get:Rule val tmp = TemporaryFolder()

    // Geomodel labels: tab-separated birdnet_id, scientific name, common name.
    private val labelsContent = "BN1\tAaa speciesA\tCommon A\nBN2\tBbb speciesB\tCommon B\nBN3\tCcc speciesC\tCommon C\n"

    private fun buildModel(probs: FloatArray, capturedInput: FloatArray? = null): BirdNetGeoModel {
        val modelFile = tmp.newFile("meta.tflite").apply { writeBytes(byteArrayOf(0)) }
        val labelsFile = tmp.newFile("labels.txt").apply { writeText(labelsContent) }
        val fakeFactory = object : InterpreterFactory {
            override fun create(
                m: File,
                threads: Int,
                allowDelegate: Boolean
            ): InterpreterApi = object : InterpreterApi {
                override val outputTensorCount = 1
                override fun getOutputShape(index: Int) = intArrayOf(1, probs.size)
                override fun run(input: Any, output: Any) {
                    @Suppress("UNCHECKED_CAST")
                    val inArr = input as Array<FloatArray>
                    capturedInput?.let { inArr[0].copyInto(it) }
                    @Suppress("UNCHECKED_CAST")
                    probs.copyInto((output as Array<FloatArray>)[0])
                }
                override fun runForMultipleOutputs(input: Any, outputs: Map<Int, Any>) = Unit
                override fun close() = Unit
            }
        }
        val fakeManager = object : ModelManager(tmp.root, OkHttpClient()) {
            override suspend fun stateFor(descriptor: ModelDescriptor) =
                ModelInstallState.Ready(modelFile, labelsFile)
            override suspend fun install(
                descriptor: ModelDescriptor,
                emit: (ModelInstallState) -> Unit,
            ) = Unit
            override fun remove(descriptor: ModelDescriptor) = Unit
        }
        return BirdNetGeoModel(fakeFactory, fakeManager)
    }

    @Test
    fun `species at or above 0_03 get multiplier 1, known but rarer ones get 0`() = runTest {
        val model = buildModel(floatArrayOf(0.5f, 0.03f, 0.029f))

        val priors = model.priorsByScientificName(latitude = 35.1, longitude = 33.4, weekOfYear = 42)

        assertThat(priors).containsExactly("Aaa speciesA", 1f, "Bbb speciesB", 1f, "Ccc speciesC", 0f)
    }

    @Test
    fun `week goes in raw, not cos-transformed`() = runTest {
        val captured = FloatArray(3)
        val model = buildModel(floatArrayOf(0.5f, 0.5f, 0.5f), capturedInput = captured)

        model.priorsByScientificName(latitude = 35.1, longitude = 33.4, weekOfYear = 42)

        assertThat(captured.toList()).containsExactly(35.1f, 33.4f, 42f).inOrder()
    }

    @Test
    fun `priors returns null when the meta-model is not installed`() = runTest {
        val fakeFactory = object : InterpreterFactory {
            override fun create(
                m: File,
                threads: Int,
                allowDelegate: Boolean
            ): InterpreterApi = error("should not be called")
        }
        val fakeManager = object : ModelManager(tmp.root, OkHttpClient()) {
            override suspend fun stateFor(descriptor: ModelDescriptor) = ModelInstallState.NotInstalled
            override suspend fun install(
                descriptor: ModelDescriptor,
                emit: (ModelInstallState) -> Unit,
            ) = Unit
            override fun remove(descriptor: ModelDescriptor) = Unit
        }
        val model = BirdNetGeoModel(fakeFactory, fakeManager)
        assertThat(model.priorsByScientificName(0.0, 0.0, 1)).isNull()
    }

    @Test
    fun `priors returns null on interpreter creation failure (fail-open)`() = runTest {
        val modelFile = tmp.newFile("meta.tflite").apply { writeBytes(byteArrayOf(0)) }
        val labelsFile = tmp.newFile("labels.txt").apply { writeText(labelsContent) }
        val throwingFactory = object : InterpreterFactory {
            override fun create(
                m: File,
                threads: Int,
                allowDelegate: Boolean
            ): InterpreterApi = error("deliberate failure")
        }
        val fakeManager = object : ModelManager(tmp.root, OkHttpClient()) {
            override suspend fun stateFor(descriptor: ModelDescriptor) =
                ModelInstallState.Ready(modelFile, labelsFile)
            override suspend fun install(
                descriptor: ModelDescriptor,
                emit: (ModelInstallState) -> Unit,
            ) = Unit
            override fun remove(descriptor: ModelDescriptor) = Unit
        }
        val model = BirdNetGeoModel(throwingFactory, fakeManager)
        assertThat(model.priorsByScientificName(0.0, 0.0, 1)).isNull()
    }

    @Test
    fun `weekOfYearFromDayOfYear maps day 1 to week 1 and day 366 to week 48`() {
        assertThat(BirdNetGeoModel.weekOfYearFromDayOfYear(1)).isEqualTo(1)
        assertThat(BirdNetGeoModel.weekOfYearFromDayOfYear(366)).isEqualTo(48)
        assertThat(BirdNetGeoModel.weekOfYearFromDayOfYear(183)).isEqualTo(24)
    }
}
