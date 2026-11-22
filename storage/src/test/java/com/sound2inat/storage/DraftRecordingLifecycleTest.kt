package com.sound2inat.storage

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.sound2inat.inference.AggregatedDetection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [33])
@RunWith(RobolectricTestRunner::class)
class DraftRecordingLifecycleTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val instant = InstantTaskExecutorRule()

    private lateinit var db: Sound2iNatDb
    private lateinit var repo: DraftRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            Sound2iNatDb::class.java,
        ).allowMainThreadQueries().build()
        repo = DraftRepository(
            drafts = db.drafts(),
            detections = db.detections(),
            files = WavFileStore(tmp.root),
            nowMs = { 5L },
            ioDispatcher = UnconfinedTestDispatcher(),
            runInTransaction = { block -> db.runInTransaction(block) },
        )
    }

    @After
    fun tearDown() { db.close() }

    private val blackbird = AggregatedDetection("Turdus merula", "Blackbird", 0.8f, 2, 0L, 4_500L)

    @Test
    fun `a recording draft exists from the start but is hidden from lists`() = runTest {
        repo.startRecording("d1", "/r/d1.wav", startedAtUtcMs = 100L)

        val row = db.drafts().getById("d1")!!
        assertThat(row.status).isEqualTo(DraftStatus.RECORDING)
        assertThat(row.recordedAtUtcMs).isEqualTo(100L)
        assertThat(repo.observeAll().first()).isEmpty()
        assertThat(repo.interruptedRecordings().map { it.id }).containsExactly("d1")
    }

    @Test
    fun `location is stored while recording and ignored once finished`() = runTest {
        repo.startRecording("d1", "/r/d1.wav", 100L)
        repo.updateLocation("d1", 35.1, 33.3, 12f)
        assertThat(db.drafts().getById("d1")!!.latitude).isEqualTo(35.1)

        repo.finishRecording("d1", 3_000L, 35.1, 33.3, 12f, null, null, emptyList())
        repo.updateLocation("d1", 1.0, 2.0, 3f) // a late GPS job must not reopen the draft
        val row = db.drafts().getById("d1")!!
        assertThat(row.status).isEqualTo(DraftStatus.PENDING_INFERENCE)
        assertThat(row.latitude).isEqualTo(35.1)
    }

    @Test
    fun `finishing with live detections makes the draft ready for review`() = runTest {
        repo.startRecording("d1", "/r/d1.wav", 100L)
        repo.finishRecording("d1", 3_000L, null, null, null, "birdnet_v2_4", "2.4", listOf(blackbird))

        val row = db.drafts().getById("d1")!!
        assertThat(row.status).isEqualTo(DraftStatus.PENDING_REVIEW)
        assertThat(row.durationMs).isEqualTo(3_000L)
        assertThat(row.modelId).isEqualTo("birdnet_v2_4")
        assertThat(db.detections().listForDraft("d1").map { it.taxonScientificName }).containsExactly("Turdus merula")
        assertThat(repo.observeAll().first().map { it.id }).containsExactly("d1")
    }

    @Test
    fun `finishing inserts the draft when the start insert never happened`() = runTest {
        repo.finishRecording("d1", 3_000L, null, null, null, null, null, emptyList())
        assertThat(db.drafts().getById("d1")!!.status).isEqualTo(DraftStatus.PENDING_INFERENCE)
    }

    @Test
    fun `discarding removes the draft`() = runTest {
        repo.startRecording("d1", "/r/d1.wav", 100L)
        repo.discardRecording("d1")
        assertThat(db.drafts().getById("d1")).isNull()
    }

    @Test
    fun `discarding leaves a finished draft alone`() = runTest {
        repo.startRecording("d1", "/r/d1.wav", 100L)
        repo.finishRecording("d1", 3_000L, null, null, null, null, null, emptyList())
        repo.discardRecording("d1")
        assertThat(db.drafts().getById("d1")).isNotNull()
    }

    @Test
    fun `an interrupted recording becomes pending analysis with its real duration`() = runTest {
        repo.startRecording("d1", "/r/d1.wav", 100L)
        repo.markInterrupted("d1", durationMs = 22_443L)

        val row = db.drafts().getById("d1")!!
        assertThat(row.status).isEqualTo(DraftStatus.PENDING_INFERENCE)
        assertThat(row.durationMs).isEqualTo(22_443L)
        assertThat(repo.interruptedRecordings()).isEmpty()
    }
}
