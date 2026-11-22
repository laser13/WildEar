package com.sound2inat.app.ui.recording

import android.content.Context
import android.net.Uri
import android.os.Build
import com.google.common.truth.Truth.assertThat
import com.sound2inat.app.permissions.Permission
import com.sound2inat.app.permissions.PermissionStatus
import com.sound2inat.app.permissions.PermissionsController
import com.sound2inat.app.recording.FakeRecordingController
import com.sound2inat.app.recording.RecordingController
import com.sound2inat.app.recording.RecordingServiceLauncher
import com.sound2inat.app.recording.RecordingSessionState
import com.sound2inat.storage.DraftPhotoDao
import com.sound2inat.storage.DraftPhotoEntity
import com.sound2inat.storage.ImageImporter
import com.sound2inat.storage.PhotoFileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.S])
class RecordingViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private lateinit var fakeController: FakeRecordingController
    private lateinit var fakeLauncher: FakeRecordingServiceLauncher
    private val fakeContext: Context get() = RuntimeEnvironment.getApplication()

    @get:Rule
    val tmp = TemporaryFolder()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        fakeController = FakeRecordingController()
        fakeLauncher = FakeRecordingServiceLauncher()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun buildVm(
        perms: PermissionsController = grantedPerms(),
        controller: RecordingController = fakeController,
        launcher: RecordingServiceLauncher = fakeLauncher,
        photoDao: DraftPhotoDao = FakeDraftPhotoDao(),
        photoStore: PhotoFileStore = PhotoFileStore(tmp.root),
        imageImporter: ImageImporter = ImageImporter(
            openStream = { ByteArrayInputStream("jpeg".toByteArray()) },
            ioDispatcher = dispatcher,
        ),
    ): RecordingViewModel {
        val vm = RecordingViewModel(
            controller = controller,
            launcher = launcher,
            appContext = fakeContext,
            photoDao = photoDao,
            photoStore = photoStore,
            imageImporter = imageImporter,
            ioDispatcher = dispatcher,
        )
        vm.initWithPermissions(perms)
        return vm
    }

    @Test
    fun `start calls launcher start when RECORD_AUDIO granted`() = runTest {
        val vm = buildVm()

        vm.start()
        runCurrent()

        assertThat(fakeLauncher.startCalled).isTrue()
    }

    @Test
    fun `start does not call launcher when RECORD_AUDIO denied and surfaces Error`() = runTest {
        val vm = buildVm(perms = deniedPerms())

        vm.start()
        runCurrent()

        assertThat(fakeLauncher.startCalled).isFalse()
        assertThat(vm.state.value).isEqualTo(
            RecordingUiState.Error("Microphone permission required."),
        )
    }

    @Test
    fun `start uses the permissions controller of the recreated activity`() = runTest {
        // Rotation recreates the Activity: the old controller's launcher is
        // unregistered and throws, the screen hands the VM a fresh one.
        val vm = buildVm(perms = DeadPerms())
        vm.initWithPermissions(grantedPerms())

        vm.start()
        runCurrent()

        assertThat(fakeLauncher.startCalled).isTrue()
    }

    @Test
    fun `start does nothing while a recording is already running`() = runTest {
        val perms = CountingPerms()
        val vm = buildVm(perms = perms)
        fakeController.setState(
            RecordingSessionState.Recording(
                draftId = "d1",
                recordingStartMs = 0L,
                elapsedMs = 23_000L,
                rms = 0.1f,
                gpsFix = null,
                locationTimedOut = false,
                warningSoftLimit = false,
                backlogWindows = 0,
                detections = emptyList(),
                lastDetection = null,
            ),
        )
        runCurrent()

        vm.start()
        runCurrent()

        assertThat(perms.requests).isEqualTo(0)
        assertThat(fakeLauncher.startCalled).isFalse()
    }

    @Test
    fun `stop calls launcher stop`() = runTest {
        val vm = buildVm()

        vm.stop()

        assertThat(fakeLauncher.stopCalled).isTrue()
    }

    @Test
    fun `cancel calls launcher cancel`() = runTest {
        val vm = buildVm()

        vm.cancel()

        assertThat(fakeLauncher.cancelCalled).isTrue()
    }

    @Test
    fun `state mirrors controller Recording state`() = runTest {
        val vm = buildVm()

        fakeController.setState(
            RecordingSessionState.Recording(
                draftId = "d1",
                recordingStartMs = 0L,
                elapsedMs = 5_000L,
                rms = 0.3f,
                gpsFix = null,
                locationTimedOut = true,
                warningSoftLimit = false,
                backlogWindows = 2,
                detections = emptyList(),
                lastDetection = null,
            ),
        )
        runCurrent()

        val state = vm.state.value as RecordingUiState.Recording
        assertThat(state.elapsedMs).isEqualTo(5_000L)
        assertThat(state.rms).isEqualTo(0.3f)
        assertThat(state.gps).isEqualTo(GpsStatus.NoFix)
        assertThat(state.backlogWindows).isEqualTo(2)
    }

    @Test
    fun `state mirrors controller Done state`() = runTest {
        val vm = buildVm()

        // The VM guards against stale Done from a previous session by requiring at
        // least one Recording state before it transitions to Done (hasSeenRecording).
        fakeController.setState(
            RecordingSessionState.Recording(
                draftId = "d2", recordingStartMs = 0L, elapsedMs = 0L,
                rms = 0f, gpsFix = null, locationTimedOut = true, warningSoftLimit = false,
                backlogWindows = 0, detections = emptyList(), lastDetection = null,
            ),
        )
        runCurrent()
        fakeController.setState(RecordingSessionState.Done("d2"))
        runCurrent()

        assertThat(vm.state.value).isEqualTo(RecordingUiState.Done("d2"))
    }

    @Test
    fun `onPhotoTaken buffers photo during recording and flushes to DB on Done`() = runTest {
        val photoRows = mutableListOf<DraftPhotoEntity>()
        val fakePhotoDao = FakeDraftPhotoDao(photoRows)
        val photoStore = PhotoFileStore(tmp.root)
        fakeController.setState(
            RecordingSessionState.Recording(
                draftId = "d1", recordingStartMs = 0L, elapsedMs = 1000L,
                rms = 0f, gpsFix = null, locationTimedOut = true, warningSoftLimit = false,
                backlogWindows = 0, detections = emptyList(), lastDetection = null,
            ),
        )
        val vm = buildVm(photoDao = fakePhotoDao, photoStore = photoStore)
        runCurrent()
        vm.onPhotoTaken(draftId = "d1", photoId = "photo-uuid", photoPath = "/tmp/a.jpg")
        runCurrent()
        // Photo is buffered in memory — DB not written yet (Draft row doesn't exist).
        assertThat(photoRows).isEmpty()
        // Done state: Draft row now exists in DB; photos are flushed.
        fakeController.setState(RecordingSessionState.Done("d1"))
        runCurrent()
        assertThat(photoRows).hasSize(1)
        assertThat(photoRows[0].draftId).isEqualTo("d1")
        assertThat(photoRows[0].photoPath).isEqualTo("/tmp/a.jpg")
    }

    @Test
    fun `importing gallery photos buffers them and flushes on done`() = runTest {
        val photoRows = mutableListOf<DraftPhotoEntity>()
        val fakePhotoDao = FakeDraftPhotoDao(photoRows)
        fakeController.setState(
            RecordingSessionState.Recording(
                draftId = "d1", recordingStartMs = 0L, elapsedMs = 1000L,
                rms = 0f, gpsFix = null, locationTimedOut = true, warningSoftLimit = false,
                backlogWindows = 0, detections = emptyList(), lastDetection = null,
            ),
        )
        val vm = buildVm(photoDao = fakePhotoDao)
        runCurrent()

        vm.onImagesImported("d1", listOf(Uri.parse("content://x/1"), Uri.parse("content://x/2")))
        runCurrent()

        // Buffered in memory, surfaced via the recording UI state; DB not written yet.
        assertThat((vm.state.value as RecordingUiState.Recording).habitatPhotoCount).isEqualTo(2)
        assertThat(photoRows).isEmpty()

        // Done flushes the buffered photos (after awaiting the import job).
        fakeController.setState(RecordingSessionState.Done("d1"))
        runCurrent()
        assertThat(photoRows).hasSize(2)
        assertThat(photoRows.map { it.draftId }).containsExactly("d1", "d1")
    }

    @Test
    fun `cancelling recording discards buffered gallery photos and does not write to DAO`() =
        runTest {
            val photoRows = mutableListOf<DraftPhotoEntity>()
            val fakePhotoDao = FakeDraftPhotoDao(photoRows)
            val photoStore = PhotoFileStore(tmp.root)
            fakeController.setState(
                RecordingSessionState.Recording(
                    draftId = "d_cancel",
                    recordingStartMs = 0L,
                    elapsedMs = 1000L,
                    rms = 0f,
                    gpsFix = null,
                    locationTimedOut = false,
                    warningSoftLimit = false,
                    backlogWindows = 0,
                    detections = emptyList(),
                    lastDetection = null,
                ),
            )
            val vm = buildVm(photoDao = fakePhotoDao, photoStore = photoStore)
            runCurrent()

            // Import two URIs — with UnconfinedTestDispatcher they complete synchronously.
            vm.onImagesImported("d_cancel", listOf(Uri.parse("content://x/1"), Uri.parse("content://x/2")))
            runCurrent()

            // Photos buffered in memory but not yet in DAO.
            assertThat((vm.state.value as RecordingUiState.Recording).habitatPhotoCount).isEqualTo(2)
            assertThat(photoRows).isEmpty()

            // Cancel: transition to Idle → discardPendingPhotos must clear the buffer.
            fakeController.setState(RecordingSessionState.Idle)
            runCurrent()

            // After cancel: DAO must remain empty, UI state is Idle.
            assertThat(photoRows).isEmpty()
            assertThat(vm.state.value).isEqualTo(RecordingUiState.Idle)
        }

    private fun grantedPerms() = FakePerms(
        mapOf(
            Permission.RECORD_AUDIO to PermissionStatus.GRANTED,
            Permission.ACCESS_FINE_LOCATION to PermissionStatus.GRANTED,
            Permission.POST_NOTIFICATIONS to PermissionStatus.GRANTED,
        ),
    )

    private fun deniedPerms() = FakePerms(
        mapOf(Permission.RECORD_AUDIO to PermissionStatus.DENIED),
    )
}

private class FakePerms(
    private val grants: Map<Permission, PermissionStatus>,
) : PermissionsController {
    private val _statuses = MutableStateFlow(grants)
    override val statuses: StateFlow<Map<Permission, PermissionStatus>> = _statuses

    override suspend fun request(permissions: Set<Permission>): Map<Permission, PermissionStatus> =
        permissions.associateWith { grants[it] ?: PermissionStatus.DENIED }

    override fun openAppSettings() = Unit
}

private class DeadPerms : PermissionsController {
    override val statuses: StateFlow<Map<Permission, PermissionStatus>> = MutableStateFlow(emptyMap())
    override suspend fun request(permissions: Set<Permission>): Map<Permission, PermissionStatus> =
        error("Attempting to launch an unregistered ActivityResultLauncher")
    override fun openAppSettings() = Unit
}

private class CountingPerms : PermissionsController {
    var requests = 0
    override val statuses: StateFlow<Map<Permission, PermissionStatus>> = MutableStateFlow(emptyMap())
    override suspend fun request(permissions: Set<Permission>): Map<Permission, PermissionStatus> {
        requests++
        return permissions.associateWith { PermissionStatus.GRANTED }
    }
    override fun openAppSettings() = Unit
}

private class FakeRecordingServiceLauncher : RecordingServiceLauncher {
    var startCalled = false
    var stopCalled = false
    var cancelCalled = false

    override fun start(context: Context) {
        startCalled = true
    }

    override fun stop(context: Context) {
        stopCalled = true
    }

    override fun cancel(context: Context) {
        cancelCalled = true
    }
}

private class FakeDraftPhotoDao(
    private val rows: MutableList<DraftPhotoEntity> = mutableListOf(),
) : DraftPhotoDao {
    override fun insert(photo: DraftPhotoEntity) { rows += photo }
    override fun deleteById(id: String): Int = rows.removeAll { it.id == id }.let { if (it) 1 else 0 }
    override fun deleteByDraftId(draftId: String): Int {
        val before = rows.size
        rows.removeAll { it.draftId == draftId }
        return before - rows.size
    }
    override fun photosForDraft(draftId: String): kotlinx.coroutines.flow.Flow<List<DraftPhotoEntity>> =
        kotlinx.coroutines.flow.flowOf(rows.filter { it.draftId == draftId })
    override fun listForDraft(draftId: String): List<DraftPhotoEntity> =
        rows.filter { it.draftId == draftId }
}
