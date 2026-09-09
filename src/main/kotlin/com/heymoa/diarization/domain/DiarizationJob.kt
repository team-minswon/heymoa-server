package com.heymoa.diarization.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.Table
import java.time.Instant

/**
 * 회의 하나의 화자 분리 (APP-419). **이 행이 큐다** — SQS 를 안 쓴다.
 *
 * **모든 외부 작업 전에 상태를 먼저 쓴다.** Spring graceful shutdown 이 20초이고 Docker 가
 * 30초에 죽이는데 조립은 몇 분이라, **장시간 조립은 배포할 때마다 반드시 중단된다.**
 * 그래서 설계의 중심이 「빠르게 하기」가 아니라 **「어디까지 갔는지 남기기」**다.
 */
@Entity
@Table(name = "diarization_jobs")
class DiarizationJob private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false)
    var stage: DiarizationStage = DiarizationStage.READY
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    var outcome: DiarizationOutcome? = null
        protected set

    @Column(name = "merged_s3_key", columnDefinition = "TEXT")
    var mergedS3Key: String? = null
        protected set

    @Column
    var mergedSamples: Long? = null
        protected set

    @Column(nullable = false)
    var mergedResampled: Boolean = false
        protected set

    @Column(columnDefinition = "TEXT")
    var providerJobId: String? = null
        protected set

    @Column
    var submittedAt: Instant? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var leaseOwner: String? = null
        protected set

    @Column
    var leaseExpiresAt: Instant? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var failureReason: String? = null
        protected set

    @Column
    var mappedAt: Instant? = null
        protected set

    @ElementCollection
    @CollectionTable(name = "diarization_segment_mappings", joinColumns = [JoinColumn(name = "job_id")])
    protected val mappings: MutableList<DiarizationSegmentMapping> = mutableListOf()

    /** null은 처리 출처 부재, 빈 목록은 실제로 검사한 전사가 없음을 뜻합니다. */
    val mappingResult: List<DiarizationSegmentMapping>?
        get() = if (mappedAt == null) null else mappings.toList()

    fun completeMapping(result: List<DiarizationSegmentMapping>, at: Instant = Instant.now()) {
        check(!hasResult()) { "종결된 화자 처리 결과를 덮을 수 없습니다." }
        require(result.map { it.segmentId }.distinct().size == result.size) { "처리 대상 전사가 중복됐습니다." }
        awaitReview(DiarizationOutcome.SUCCEEDED)
        mappings.addAll(result)
        mappedAt = at
    }

    /** 조립을 시작한다. lease 는 CAS 로 이미 잡혀 있다. */
    fun startAssembling(owner: String, expiresAt: Instant) {
        stage = DiarizationStage.ASSEMBLING
        leaseOwner = owner
        leaseExpiresAt = expiresAt
    }

    /**
     * 합본이 S3 에 올라갔다. **여기서 죽으면 조립만 다시 한다** — 입력이 불변이라 같은
     * 결과가 나오고, S3 에 남는 고아 객체는 수명주기가 청소한다.
     */
    fun recordMerged(s3Key: String, samples: Long, resampled: Boolean) {
        require(samples > 0) { "합본 샘플 수는 양수여야 합니다." }
        mergedS3Key = s3Key
        mergedSamples = samples
        mergedResampled = resampled
    }

    /**
     * 업체에 보냈다. **HTTP 응답을 받은 다음 줄에서 부른다.**
     *
     * 제출은 됐는데 이 값을 못 쓰고 죽는 것이 가장 나쁘다 — 잡이 도는데 우리가 모르고,
     * 재개하면 **다시 제출해서 중복 과금**이 난다.
     */
    fun recordSubmitted(providerJobId: String, at: Instant) {
        require(providerJobId.isNotBlank()) { "업체 잡 ID는 비어 있을 수 없습니다." }
        this.providerJobId = providerJobId
        submittedAt = at
        stage = DiarizationStage.SUBMITTED
        // **조립은 여기서 끝난다.** 이 뒤의 기다림은 워치독의 몫이라 lease 를 들고 있을
        // 이유가 없고, 들고 있으면 만료된 owner 가 행에 남아 「누가 잡고 있나」를 흐린다
        releaseLease()
    }

    /**
     * 사람이 이름을 달 차례로 보낸다. **화자가 없어도, 실패해도 여기로 온다** —
     * 그래야 화자 없이 흐름이 끝난다.
     */
    fun awaitReview(outcome: DiarizationOutcome, failureReason: String? = null) {
        stage = DiarizationStage.AWAITING_REVIEW
        this.outcome = outcome
        this.failureReason = failureReason
        mappings.clear()
        mappedAt = null
        releaseLease()
    }

    fun confirm() {
        stage = DiarizationStage.CONFIRMED
    }

    /** lease 를 놓는다. 다음 주기에 누구든 집을 수 있다. */
    fun releaseLease() {
        leaseOwner = null
        leaseExpiresAt = null
    }

    /** 이미 결과를 받은 잡인가. webhook 이 두 번 와도 turn 을 다시 안 쓰게 가른다. */
    fun hasResult(): Boolean = outcome != null

    companion object {
        fun create(noteId: String): DiarizationJob {
            require(noteId.length == 13) { "노트 ID는 13자리여야 합니다." }
            return DiarizationJob(noteId)
        }
    }
}
