package com.sound2inat.storage

import android.util.Log
import com.sound2inat.inference.AggregatedDetection
import com.sound2inat.inference.FragmentRanges
import com.sound2inat.inference.RegionalStatus
import com.sound2inat.inference.SourceStat
import com.sound2inat.inference.SourceStats
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class DraftWithDetections(
    val draft: DraftEntity,
    val detections: List<DetectionEntity>,
)

class DraftRepository(
    private val drafts: DraftDao,
    private val detections: DetectionDao,
    private val files: WavFileStore,
    private val photosDao: DraftPhotoDao? = null,
    private val photoStore: PhotoFileStore? = null,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /**
     * Wraps multi-step writes (draft + detections) in a single SQLite
     * transaction. Production passes [Sound2iNatDb.runInTransaction];
     * tests with fake DAOs default to inline execution.
     */
    private val runInTransaction: (block: () -> Unit) -> Unit = { it() },
) {

    /**
     * Serialises [mergeAndPersist] across concurrent callers (BirdNET and Perch
     * jobs). Without this, a quick second analysis trigger can race the
     * in-flight read-merge-write cycle and clobber the other job's results.
     */
    private val persistMutex = Mutex()

    /** All drafts except recordings still in progress. */
    fun observeAll(): Flow<List<DraftEntity>> =
        drafts.observeAll().map { all -> all.filter { it.status != DraftStatus.RECORDING } }

    /**
     * Emits the latest [DraftWithDetections] each time the draft row OR its detections change.
     * Skips emissions where the draft row no longer exists — that race is normal during
     * delete (the detections-flow lingers until the VM scope is cancelled).
     */
    fun observeWithDetections(id: String): Flow<DraftWithDetections> =
        detections.observeForDraft(id).mapNotNull { ds ->
            val d = drafts.getById(id) ?: return@mapNotNull null
            DraftWithDetections(d, ds)
        }.flowOn(ioDispatcher)

    @Suppress("LongParameterList")
    suspend fun create(
        id: String,
        audioPath: String,
        recordedAtUtcMs: Long,
        durationMs: Long,
        latitude: Double?,
        longitude: Double?,
        accuracyMeters: Float?,
    ) = withContext(ioDispatcher) {
        val now = nowMs()
        drafts.insert(
            DraftEntity(
                id = id,
                audioPath = audioPath,
                recordedAtUtcMs = recordedAtUtcMs,
                durationMs = durationMs,
                latitude = latitude,
                longitude = longitude,
                locationAccuracyMeters = accuracyMeters,
                status = DraftStatus.PENDING_INFERENCE,
                modelId = null,
                modelVersion = null,
                createdAtUtcMs = now,
                updatedAtUtcMs = now,
            ),
        )
    }

    /** Inserts the draft of a recording that has just started; see [DraftStatus.RECORDING]. */
    suspend fun startRecording(id: String, audioPath: String, startedAtUtcMs: Long) = withContext(ioDispatcher) {
        val now = nowMs()
        drafts.insert(
            DraftEntity(
                id = id,
                audioPath = audioPath,
                recordedAtUtcMs = startedAtUtcMs,
                durationMs = 0L,
                latitude = null,
                longitude = null,
                locationAccuracyMeters = null,
                status = DraftStatus.RECORDING,
                modelId = null,
                modelVersion = null,
                createdAtUtcMs = now,
                updatedAtUtcMs = now,
            ),
        )
    }

    /** Stores the GPS fix of a recording in progress; a no-op once it was finished. */
    suspend fun updateLocation(id: String, latitude: Double, longitude: Double, accuracyMeters: Float?) =
        withContext(ioDispatcher) {
            runInTransaction {
                val d = drafts.getById(id)?.takeIf { it.status == DraftStatus.RECORDING } ?: return@runInTransaction
                drafts.update(
                    d.copy(
                        latitude = latitude,
                        longitude = longitude,
                        locationAccuracyMeters = accuracyMeters,
                        updatedAtUtcMs = nowMs(),
                    ),
                )
            }
        }

    /**
     * Completes a stopped recording. With live [detections] the draft goes
     * straight to [DraftStatus.PENDING_REVIEW] (the offline inference job never
     * picks it up); without, to [DraftStatus.PENDING_INFERENCE]. Inserts the
     * draft if [startRecording] never managed to.
     */
    @Suppress("LongParameterList")
    suspend fun finishRecording(
        id: String,
        durationMs: Long,
        latitude: Double?,
        longitude: Double?,
        accuracyMeters: Float?,
        modelId: String?,
        modelVersion: String?,
        detections: List<AggregatedDetection>,
    ) = withContext(ioDispatcher) {
        val now = nowMs()
        val detectionDao = this@DraftRepository.detections
        val live = detections.isNotEmpty()
        runInTransaction {
            val existing = drafts.getById(id)
            val base = existing ?: DraftEntity(
                id = id,
                audioPath = files.newRecordingFile(id).absolutePath,
                recordedAtUtcMs = now - durationMs,
                durationMs = durationMs,
                latitude = null,
                longitude = null,
                locationAccuracyMeters = null,
                status = DraftStatus.RECORDING,
                modelId = null,
                modelVersion = null,
                createdAtUtcMs = now,
                updatedAtUtcMs = now,
            )
            val finished = base.copy(
                durationMs = durationMs,
                latitude = latitude ?: base.latitude,
                longitude = longitude ?: base.longitude,
                locationAccuracyMeters = accuracyMeters ?: base.locationAccuracyMeters,
                status = if (live) DraftStatus.PENDING_REVIEW else DraftStatus.PENDING_INFERENCE,
                modelId = if (live) modelId else null,
                modelVersion = if (live) modelVersion else null,
                updatedAtUtcMs = now,
            )
            if (existing == null) drafts.insert(finished) else drafts.update(finished)
            if (live) detectionDao.insertAll(detections.map { it.toEntity(id) })
        }
    }

    /** Drops the draft of a cancelled recording (the WAV is removed by the recorder); a finished draft is kept. */
    suspend fun discardRecording(id: String) = withContext(ioDispatcher) {
        runInTransaction {
            if (drafts.getById(id)?.status == DraftStatus.RECORDING) drafts.deleteById(id)
        }
    }

    /** Drafts still in [DraftStatus.RECORDING]: outside a live session, recordings that were cut off. */
    suspend fun interruptedRecordings(): List<DraftEntity> = withContext(ioDispatcher) {
        drafts.observeAll().first().filter { it.status == DraftStatus.RECORDING }
    }

    /** Turns a cut-off recording into a normal draft awaiting analysis. */
    suspend fun markInterrupted(id: String, durationMs: Long) = withContext(ioDispatcher) {
        runInTransaction {
            val d = drafts.getById(id)?.takeIf { it.status == DraftStatus.RECORDING } ?: return@runInTransaction
            drafts.update(
                d.copy(durationMs = durationMs, status = DraftStatus.PENDING_INFERENCE, updatedAtUtcMs = nowMs())
            )
        }
    }

    suspend fun attachDetections(
        draftId: String,
        modelId: String,
        modelVersion: String,
        items: List<AggregatedDetection>,
        promoteToReviewed: Boolean = false,
    ) = withContext(ioDispatcher) {
        val now = nowMs()
        val finalStatus = if (promoteToReviewed && items.isNotEmpty()) DraftStatus.REVIEWED else DraftStatus.PENDING_REVIEW
        runInTransaction {
            val current = drafts.getById(draftId) ?: error("draft $draftId missing")
            drafts.update(
                current.copy(
                    status = finalStatus,
                    modelId = modelId,
                    modelVersion = modelVersion,
                    updatedAtUtcMs = now,
                ),
            )
            val rejected = rejectedNames(draftId)
            detections.deleteForDraft(draftId)
            detections.insertAll(items.map { it.toEntity(draftId, rejected) })
        }
    }

    suspend fun setSelection(detectionId: Long, selected: Boolean) =
        withContext(ioDispatcher) { detections.setSelected(detectionId, selected) }

    suspend fun setRejected(draftId: String, scientificName: String, rejected: Boolean) =
        withContext(ioDispatcher) { detections.setRejected(draftId, scientificName, rejected) }

    /** Detection rows are re-created on every analysis; the user's "not there" marks are carried over by name. */
    private fun rejectedNames(draftId: String): Set<String> =
        detections.listForDraft(draftId).filter { it.isRejectedByUser }.mapTo(HashSet()) { it.taxonScientificName }

    suspend fun markReviewed(draftId: String) = withContext(ioDispatcher) {
        val affected = drafts.updateStatusConditional(
            draftId,
            DraftStatus.REVIEWED,
            DraftStatus.PENDING_REVIEW,
        )
        check(affected > 0) { "Status transition failed for draft $draftId — unexpected current status" }
    }

    suspend fun delete(draftId: String) = withContext(ioDispatcher) {
        drafts.deleteById(draftId) // cascade removes draft_photos rows automatically
        val deleted = files.deleteAllFor(draftId)
        if (!deleted) Log.w(TAG, "WAV file deletion failed for draft $draftId")
        photoStore?.deletePhotosFor(draftId) // files last — best-effort, irreversible
    }

    /**
     * Reads the existing detections for [draftId], merges them with [freshDetections]
     * using [mergeBySpecies], then atomically replaces the stored detections and
     * updates the draft's model lineage.
     *
     * Model lineage is accumulated rather than replaced: if the draft already has
     * `birdnet_v2_4` and a Perch run arrives, [attachDetections] is called with
     * `birdnet_v2_4,perch_v2` so the persisted `modelId` records both contributors.
     *
     * When [promoteToReviewed] is true and the merged set is non-empty the draft is
     * also marked REVIEWED inside the same [runInTransaction] block as the detection
     * insert, so the [observeWithDetections] flow never emits an intermediate
     * `PENDING_REVIEW` snapshot between the two writes.
     *
     * Serialised by [persistMutex] so concurrent BirdNET and Perch jobs do not race
     * the read-merge-write cycle. The full read-merge-write cycle runs inside a single
     * [runInTransaction] block so it cannot be interleaved with other writers.
     */
    suspend fun mergeAndPersist(
        draftId: String,
        newModelId: String,
        newModelVersion: String,
        freshDetections: List<AggregatedDetection>,
        promoteToReviewed: Boolean = false,
    ) = persistMutex.withLock {
        val now = nowMs()
        withContext(ioDispatcher) {
            runInTransaction {
                val draft = drafts.getById(draftId)
                    ?: error("draft $draftId missing in mergeAndPersist")
                val existing = detections.listForDraft(draftId).map { it.toAggregated() }
                val merged = mergeBySpecies(existing, freshDetections)
                val combinedModelId = combineModelIds(draft.modelId, newModelId)
                val combinedVersion = combineVersions(draft.modelVersion ?: "", newModelVersion)
                val finalStatus = if (promoteToReviewed && merged.isNotEmpty()) {
                    DraftStatus.REVIEWED
                } else {
                    DraftStatus.PENDING_REVIEW
                }
                drafts.update(
                    draft.copy(
                        status = finalStatus,
                        modelId = combinedModelId,
                        modelVersion = combinedVersion.trim('+'),
                        updatedAtUtcMs = now,
                    ),
                )
                val rejected = rejectedNames(draftId)
                detections.deleteForDraft(draftId)
                detections.insertAll(merged.map { it.toEntity(draftId, rejected) })
            }
        }
    }

    /**
     * Persists the per-detection regional status for a draft, keyed by scientific
     * name, in a single transaction. Species not present in the draft are ignored.
     * Called best-effort by [com.sound2inat.app.inference.InferenceQueue] after
     * analysis; absence of an entry leaves the existing value (null) untouched.
     */
    suspend fun updateRegionalStatuses(
        draftId: String,
        statusBySpecies: Map<String, RegionalStatus>,
    ) = withContext(ioDispatcher) {
        runInTransaction {
            statusBySpecies.forEach { (name, status) ->
                detections.updateRegionalStatusBySpecies(draftId, name, status.name)
            }
        }
    }

    /**
     * One-shot synchronous read of the draft's persisted detections (ordered by
     * maxConfidence DESC, via [DetectionDao.listForDraft]). Unlike
     * [observeWithDetections].first(), this does NOT go through a Flow with its own
     * [flowOn] dispatcher, so it cannot return a value staler than the most recent
     * [mergeAndPersist] on the same [ioDispatcher]. Used by the InferenceQueue
     * region-annotation step which runs immediately after persistence.
     */
    suspend fun listDetections(draftId: String): List<DetectionEntity> =
        withContext(ioDispatcher) { detections.listForDraft(draftId) }

    suspend fun updatePalette(id: String, name: String?) =
        withContext(ioDispatcher) { drafts.updatePalette(id, name, nowMs()) }

    suspend fun updateSpectrogramGain(id: String, gain: Float?) =
        withContext(ioDispatcher) { drafts.updateSpectrogramGain(id, gain, nowMs()) }

    private fun DetectionEntity.toAggregated(): AggregatedDetection {
        val fullStats = SourceStats.decode(sources)
        return AggregatedDetection(
            taxonScientificName = taxonScientificName,
            taxonCommonName = taxonCommonName,
            maxConfidence = maxConfidence,
            detectedWindows = detectedWindows,
            firstSeenMs = firstSeenMs,
            lastSeenMs = lastSeenMs,
            confidenceBySource = if (fullStats.isNotEmpty()) {
                fullStats.mapValues { it.value.maxConf }
            } else {
                SourceStats.decodeConfidenceOnly(sources)
            },
            windowsBySource = fullStats.mapValues { it.value.windows },
            firstSeenBySource = fullStats.mapValues { it.value.firstSeenMs },
            lastSeenBySource = fullStats.mapValues { it.value.lastSeenMs },
            fragmentRanges = FragmentRanges.decode(fragmentRanges),
            aggregatedConfidence = aggregatedConfidence,
            regionalStatus = regionalStatus?.let {
                runCatching { RegionalStatus.valueOf(it) }.getOrNull()
            },
        )
    }

    private fun combineModelIds(prior: String?, newId: String): String = when {
        prior.isNullOrBlank() -> newId
        prior.split(',', '+').contains(newId) -> prior
        else -> "$prior,$newId"
    }

    private fun combineVersions(prior: String, newVersion: String): String = when {
        prior.isBlank() -> newVersion
        newVersion.isBlank() -> prior
        prior.contains(newVersion) -> prior
        else -> "$prior+$newVersion"
    }

    /**
     * Merges two lists of [AggregatedDetection] by taxon name. For species that
     * appear in both lists the per-source confidence, window counts, and time
     * ranges are unioned; [maxConfidence] and window timestamps take the
     * max/min of both sides. Species that appear in only one list are kept
     * as-is. Result is sorted by [AggregatedDetection.maxConfidence] descending.
     */
    fun mergeBySpecies(
        existing: List<AggregatedDetection>,
        incoming: List<AggregatedDetection>,
    ): List<AggregatedDetection> {
        val byName = LinkedHashMap<String, AggregatedDetection>()
        for (d in existing) byName[d.taxonScientificName] = d
        for (d in incoming) {
            val prior = byName[d.taxonScientificName]
            if (prior == null) {
                byName[d.taxonScientificName] = d
                continue
            }
            val allSourceKeys = prior.confidenceBySource.keys + d.confidenceBySource.keys
            val mergedSources = allSourceKeys.associateWith { key ->
                maxOf(prior.confidenceBySource[key] ?: 0f, d.confidenceBySource[key] ?: 0f)
            }
            val mergedWindows = (prior.windowsBySource.keys + d.windowsBySource.keys)
                .associateWith { key ->
                    (prior.windowsBySource[key] ?: 0) + (d.windowsBySource[key] ?: 0)
                }
            val mergedFirstSeen = (prior.firstSeenBySource.keys + d.firstSeenBySource.keys)
                .associateWith { key ->
                    minOf(prior.firstSeenBySource[key] ?: Long.MAX_VALUE, d.firstSeenBySource[key] ?: Long.MAX_VALUE)
                }
            val mergedLastSeen = (prior.lastSeenBySource.keys + d.lastSeenBySource.keys)
                .associateWith { key ->
                    maxOf(prior.lastSeenBySource[key] ?: 0L, d.lastSeenBySource[key] ?: 0L)
                }
            byName[d.taxonScientificName] = AggregatedDetection(
                taxonScientificName = d.taxonScientificName,
                taxonCommonName = prior.taxonCommonName ?: d.taxonCommonName,
                maxConfidence = maxOf(prior.maxConfidence, d.maxConfidence),
                detectedWindows = prior.detectedWindows + d.detectedWindows,
                firstSeenMs = minOf(prior.firstSeenMs, d.firstSeenMs),
                lastSeenMs = maxOf(prior.lastSeenMs, d.lastSeenMs),
                confidenceBySource = mergedSources,
                windowsBySource = mergedWindows,
                firstSeenBySource = mergedFirstSeen,
                lastSeenBySource = mergedLastSeen,
                fragmentRanges = prior.fragmentRanges + d.fragmentRanges,
                aggregatedConfidence = maxOf(prior.aggregatedConfidence, d.aggregatedConfidence),
                // Preserve prior's regionalStatus: incoming fresh detections arrive with null
                // (annotation runs after mergeAndPersist), so losing prior's annotated value
                // would cause the card to lose regional dimming until re-annotation completes.
                regionalStatus = prior.regionalStatus ?: d.regionalStatus,
            )
        }
        return byName.values.sortedByDescending { it.maxConfidence }
    }

    private fun AggregatedDetection.toEntity(draftId: String, rejected: Set<String> = emptySet()): DetectionEntity = DetectionEntity(
        draftId = draftId,
        taxonScientificName = taxonScientificName,
        taxonCommonName = taxonCommonName,
        maxConfidence = maxConfidence,
        detectedWindows = detectedWindows,
        firstSeenMs = firstSeenMs,
        lastSeenMs = lastSeenMs,
        isSelectedByUser = false,
        sources = SourceStats.encode(
            confidenceBySource.mapValues { (src, conf) ->
                SourceStat(
                    maxConf = conf,
                    windows = windowsBySource[src] ?: 0,
                    firstSeenMs = firstSeenBySource[src] ?: this.firstSeenMs,
                    lastSeenMs = lastSeenBySource[src] ?: this.lastSeenMs,
                )
            },
        ),
        fragmentRanges = FragmentRanges.encode(fragmentRanges),
        aggregatedConfidence = aggregatedConfidence,
        regionalStatus = regionalStatus?.name,
        isRejectedByUser = taxonScientificName in rejected,
    )

    private companion object {
        const val TAG = "DraftRepository"
    }
}
