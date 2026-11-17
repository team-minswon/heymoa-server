package com.heymoa.diarization.domain

import java.time.Duration
import java.time.Instant

class DiarizationJob private constructor(
    val id: String?,
    val noteId: String,
    val participantCount: Int?,
    stage: DiarizationStage,
    outcome: DiarizationOutcome?,
    mergedS3Key: String?,
    mergedSamples: Long?,
    mergedResampled: Boolean,
    providerJobId: String?,
    submittedAt: Instant?,
    leaseOwner: String?,
    leaseExpiresAt: Instant?,
    failureReason: String?,
    mappedAt: Instant?,
    rawResult: String?,
    rawResultOrigin: String?,
    rawResultAt: Instant?,
    mappings: Lazy<List<DiarizationSegmentMapping>>,
    val createdAt: Instant? = null,
    val updatedAt: Instant? = null,
) {
    var stage: DiarizationStage = stage
        private set

    var outcome: DiarizationOutcome? = outcome
        private set

    var mergedS3Key: String? = mergedS3Key
        private set

    var mergedSamples: Long? = mergedSamples
        private set

    var mergedResampled: Boolean = mergedResampled
        private set

    var providerJobId: String? = providerJobId
        private set

    var submittedAt: Instant? = submittedAt
        private set

    var leaseOwner: String? = leaseOwner
        private set

    var leaseExpiresAt: Instant? = leaseExpiresAt
        private set

    var failureReason: String? = failureReason
        private set

    var mappedAt: Instant? = mappedAt
        private set

    var rawResult: String? = rawResult
        private set

    // 운영자가 손으로 `shadow-rerun` 같은 값을 넣습니다. enum 으로 두면 그 행을 읽을 때 매핑이 던집니다.
    var rawResultOrigin: String? = rawResultOrigin
        private set

    var rawResultAt: Instant? = rawResultAt
        private set

    fun keepRawResult(raw: String, origin: String, at: Instant): Boolean {
        if (raw.toByteArray(Charsets.UTF_8).size > RAW_RESULT_MAX_BYTES) return false
        rawResult = raw
        rawResultOrigin = origin
        rawResultAt = at
        return true
    }

    private var mappings: Lazy<List<DiarizationSegmentMapping>> = mappings

    val mappingResult: List<DiarizationSegmentMapping>?
        get() = if (mappedAt == null) null else mappings.value

    fun completeMapping(result: List<DiarizationSegmentMapping>, at: Instant) {
        check(!isConcluded()) { "종결된 화자 처리 결과를 덮을 수 없습니다." }
        require(result.map { it.segmentId }.distinct().size == result.size) { "처리 대상 전사가 중복됐습니다." }
        conclude(DiarizationOutcome.SUCCEEDED)
        mappings = lazyOf(result.toList())
        mappedAt = at
    }

    fun startAssembling(owner: String, expiresAt: Instant) {
        stage = DiarizationStage.ASSEMBLING
        leaseOwner = owner
        leaseExpiresAt = expiresAt
    }

    fun recordMerged(s3Key: String, samples: Long, resampled: Boolean) {
        require(samples > 0) { "합본 샘플 수는 양수여야 합니다." }
        mergedS3Key = s3Key
        mergedSamples = samples
        mergedResampled = resampled
    }

    fun beginSubmit(owner: String): Boolean {
        if (leaseOwner != owner || stage != DiarizationStage.ASSEMBLING || mergedS3Key == null) return false
        stage = DiarizationStage.SUBMITTING
        return true
    }

    fun recordSubmitted(providerJobId: String, at: Instant) {
        require(providerJobId.isNotBlank()) { "업체 잡 ID는 비어 있을 수 없습니다." }
        this.providerJobId = providerJobId
        submittedAt = at
        stage = DiarizationStage.SUBMITTED
        clearLease()
    }

    fun conclude(outcome: DiarizationOutcome, failureReason: String? = null) {
        stage = DiarizationStage.AWAITING_REVIEW
        this.outcome = outcome
        this.failureReason = failureReason
        mappings = lazyOf(emptyList())
        mappedAt = null
        clearLease()
    }

    // 단계를 READY 로 되돌립니다. 집는 쿼리의 `lease_expires_at < :now` 는 NULL 이면 UNKNOWN 이라 lease 만 비우면 아무도 못 집습니다.
    fun requeue(owner: String): Boolean {
        if (leaseOwner != owner) return false
        stage = DiarizationStage.READY
        clearLease()
        return true
    }

    private fun clearLease() {
        leaseOwner = null
        leaseExpiresAt = null
    }

    fun interrupt(owner: String, reason: String): Interruption {
        if (leaseOwner != owner) return Interruption.NOT_OWNER
        if (stage == DiarizationStage.SUBMITTING) {
            conclude(DiarizationOutcome.FAILED, reason)
            return Interruption.FAILED
        }
        requeue(owner)
        return Interruption.RELEASED
    }

    enum class Interruption { RELEASED, FAILED, NOT_OWNER }

    fun waitSinceCreationIfNeverUpdated(now: Instant): Duration? {
        val created = createdAt ?: return null
        if (updatedAt != created) return null
        return Duration.between(created, now).coerceAtLeast(Duration.ZERO)
    }

    fun isConcluded(): Boolean = outcome != null

    companion object {
        const val RAW_RESULT_MAX_BYTES = 2 * 1024 * 1024
        const val ORIGIN_WEBHOOK = "webhook"
        const val ORIGIN_POLL = "poll"

        fun create(noteId: String, participantCount: Int? = null): DiarizationJob = DiarizationJob(
            id = null,
            noteId = noteId,
            participantCount = participantCount,
            stage = DiarizationStage.READY,
            outcome = null,
            mergedS3Key = null,
            mergedSamples = null,
            mergedResampled = false,
            providerJobId = null,
            submittedAt = null,
            leaseOwner = null,
            leaseExpiresAt = null,
            failureReason = null,
            mappedAt = null,
            rawResult = null,
            rawResultOrigin = null,
            rawResultAt = null,
            mappings = lazyOf(emptyList()),
        )

        fun restore(
            id: String,
            noteId: String,
            participantCount: Int?,
            stage: DiarizationStage,
            outcome: DiarizationOutcome?,
            mergedS3Key: String?,
            mergedSamples: Long?,
            mergedResampled: Boolean,
            providerJobId: String?,
            submittedAt: Instant?,
            leaseOwner: String?,
            leaseExpiresAt: Instant?,
            failureReason: String?,
            mappedAt: Instant?,
            rawResult: String?,
            rawResultOrigin: String?,
            rawResultAt: Instant?,
            mappings: () -> List<DiarizationSegmentMapping>,
            createdAt: Instant? = null,
            updatedAt: Instant? = null,
        ): DiarizationJob = DiarizationJob(
            id, noteId, participantCount, stage, outcome, mergedS3Key, mergedSamples, mergedResampled,
            providerJobId, submittedAt, leaseOwner, leaseExpiresAt, failureReason, mappedAt,
            rawResult, rawResultOrigin, rawResultAt, lazy(mappings), createdAt, updatedAt,
        )
    }
}
