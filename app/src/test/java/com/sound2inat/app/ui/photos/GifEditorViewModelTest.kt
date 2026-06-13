package com.sound2inat.app.ui.photos

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.sound2inat.gif.GifParams
import com.sound2inat.gif.GifResult
import com.sound2inat.storage.PhotoDraftRepository
import com.sound2inat.storage.PhotoObservationFileStore
import com.sound2inat.storage.Sound2iNatDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@Config(sdk = [33])
@RunWith(RobolectricTestRunner::class)
class GifEditorViewModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: Sound2iNatDb
    private lateinit var fileStore: PhotoObservationFileStore
    private lateinit var repo: PhotoDraftRepository
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before fun setUp() {
        Dispatchers.setMain(testDispatcher)
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), Sound2iNatDb::class.java,
        ).allowMainThreadQueries().build()
        fileStore = PhotoObservationFileStore(tmp.root)
        repo = PhotoDraftRepository(
            draftDao = db.photoDrafts(), imageDao = db.photoDraftImages(), fileStore = fileStore,
            nowMs = { 1L }, idFactory = { "id" }, ioDispatcher = testDispatcher,
            runInTransaction = { it() },
        )
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
        db.close()
    }

    private fun buildVm(draftId: String, tempVideo: File): GifEditorViewModel {
        // Fake encoder: writes a tiny gif to the target it is given.
        val fakeEncode: suspend (com.sound2inat.gif.GifRequest, File) -> GifResult = { _, target ->
            target.writeBytes("GIF89a".toByteArray())
            GifResult(target, GifParams(12, 500), target.length())
        }
        return GifEditorViewModel(
            repo = repo, fileStore = fileStore,
            videoPath = tempVideo.absolutePath, draftId = draftId,
            clipDurationMs = { 8_000L },
            frameWidthPx = 1000, frameHeightPx = 600,
            encode = fakeEncode,
            nowMs = { 42L },
        )
    }

    @Test
    fun `createGif renders a result but does not persist until commit`() = runTest {
        val draftId = repo.createDraft(1L, null, null, null)
        val tempVideo = File(tmp.root, "clip.mp4").apply { writeText("video") }
        val vm = buildVm(draftId, tempVideo)

        // Crop is auto-initialised to the centred max square (600) → createGif is enabled.
        assertThat(vm.state.value.cropSizePx).isEqualTo(600)
        assertThat(vm.state.value.canCreate).isTrue()

        vm.createGif() // Unconfined → completes inline.

        // Rendered, awaiting review — NOT yet in the DB, video still present.
        assertThat(vm.state.value.resultGifPath).isNotNull()
        assertThat(vm.state.value.resultGifPath).endsWith(".gif")
        assertThat(db.photoDraftImages().listForDraft(draftId)).isEmpty()
        assertThat(tempVideo.exists()).isTrue()
        assertThat(vm.state.value.canCreate).isFalse() // a result is showing

        vm.commit()

        val images = db.photoDraftImages().listForDraft(draftId)
        assertThat(images).hasSize(1)
        assertThat(images[0].mimeType).isEqualTo("image/gif")
        assertThat(images[0].photoPath).endsWith(".gif")
        assertThat(tempVideo.exists()).isFalse()
        assertThat(vm.state.value.doneGifPath).isNotNull()
    }

    @Test
    fun `retake discards the rendered gif and returns to editing`() = runTest {
        val draftId = repo.createDraft(1L, null, null, null)
        val tempVideo = File(tmp.root, "clip.mp4").apply { writeText("video") }
        val vm = buildVm(draftId, tempVideo)

        vm.createGif()
        val rendered = vm.state.value.resultGifPath
        assertThat(rendered).isNotNull()
        assertThat(File(rendered!!).exists()).isTrue()

        vm.retake()

        assertThat(vm.state.value.resultGifPath).isNull()
        assertThat(File(rendered).exists()).isFalse() // gif file removed
        assertThat(db.photoDraftImages().listForDraft(draftId)).isEmpty()
        assertThat(tempVideo.exists()).isTrue() // video kept for another attempt
        assertThat(vm.state.value.canCreate).isTrue()
    }

    @Test
    fun `create is disabled for a clip too short to make a gif`() = runTest {
        val draftId = repo.createDraft(1L, null, null, null)
        val tempVideo = File(tmp.root, "clip.mp4").apply { writeText("video") }
        // clipDurationMs is fixed at 8s by buildVm; build a VM with a tiny clip instead.
        val fakeEncode: suspend (com.sound2inat.gif.GifRequest, File) -> GifResult = { _, target ->
            target.writeBytes("GIF89a".toByteArray())
            GifResult(target, GifParams(12, 500), target.length())
        }
        val vm = GifEditorViewModel(
            repo = repo, fileStore = fileStore, videoPath = tempVideo.absolutePath, draftId = draftId,
            clipDurationMs = { 120L }, // 0.12s — below MIN_GIF_WINDOW_MS
            frameWidthPx = 1000, frameHeightPx = 600, encode = fakeEncode, nowMs = { 42L },
        )
        assertThat(vm.state.value.canCreate).isFalse()
    }

    @Test
    fun `commit failure keeps result so user can retry`() = runTest {
        val tempVideo = File(tmp.root, "clip.mp4").apply { writeText("video") }
        // draftId does NOT exist in the DB → addImage throws "photo draft ... missing"
        val vm = buildVm(draftId = "missing-draft", tempVideo = tempVideo)
        vm.createGif()

        // Rendered and awaiting review
        assertThat(vm.state.value.resultGifPath).isNotNull()

        vm.commit()

        // addImage threw → result still available for retry, error surfaced, not done yet
        assertThat(vm.state.value.resultGifPath).isNotNull()
        assertThat(vm.state.value.doneGifPath).isNull()
        assertThat(vm.state.value.error).isEqualTo(GifEditorError.ENCODE_FAILED)

        // Now create the draft so the second commit can succeed
        val draftId = repo.createDraft(1L, null, null, null)
        // We need a VM that targets the real draft — build one using the same pending file
        val renderedPath = vm.state.value.resultGifPath!!
        val vm2 = GifEditorViewModel(
            repo = repo,
            fileStore = fileStore,
            videoPath = tempVideo.absolutePath,
            draftId = draftId,
            clipDurationMs = { 8_000L },
            frameWidthPx = 1000,
            frameHeightPx = 600,
            encode = { _, target ->
                // Reuse the already-rendered file by copying it to the new target
                File(renderedPath).copyTo(target, overwrite = true)
                com.sound2inat.gif.GifResult(target, com.sound2inat.gif.GifParams(12, 500), target.length())
            },
            nowMs = { 42L },
        )
        vm2.createGif()
        vm2.commit()

        assertThat(vm2.state.value.doneGifPath).isNotNull()
        assertThat(db.photoDraftImages().listForDraft(draftId)).hasSize(1)
    }

    @Test
    fun `commit twice still writes only one image`() = runTest {
        val draftId = repo.createDraft(1L, null, null, null)
        val tempVideo = File(tmp.root, "clip.mp4").apply { writeText("video") }
        val vm = buildVm(draftId, tempVideo)
        vm.createGif()
        vm.commit()
        vm.commit() // second tap must be a no-op
        assertThat(db.photoDraftImages().listForDraft(draftId)).hasSize(1)
    }
}
