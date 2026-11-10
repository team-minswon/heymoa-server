package com.heymoa.diarization.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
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
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant

/**
 * 화자 분리 잡의 JPA 매핑이다. 규칙은 도메인 모델 [DiarizationJob] 이 갖고, 여기는 열과 id 부여만 안다.
 *
 * 임대(lease)·합본·제출 기록은 조건부 UPDATE(`DiarizationJobJpaRepository.recordMerged`·`recordSubmitted`)와
 * `SKIP LOCKED` 집기가 영속 모듈 안에서 직접 쓴다. 모델은 그 갱신을 모르는 스냅샷이다.
 */
@Entity
@Table(name = "diarization_jobs")
class DiarizationJobEntity private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
    @Column
    val participantCount: Int? = null,
) : AuditableJpaEntity() {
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

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    var rawResult: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var rawResultOrigin: String? = null
        protected set

    @Column
    var rawResultAt: Instant? = null
        protected set

    @ElementCollection
    @CollectionTable(name = "diarization_segment_mappings", joinColumns = [JoinColumn(name = "job_id")])
    protected val mappings: MutableList<DiarizationSegmentMappingEmbeddable> = mutableListOf()

    /**
     * 도메인 모델에서 바뀔 수 있는 값을 옮긴다. 매핑 줄은 처리 완료·재대기와 함께만 바뀌므로(`mappedAt` 이 바뀔 때) 그때만 만진다 —
     * 안 바뀐 저장이 지연 로딩 컬렉션을 읽거나 수천 줄을 다시 쓰지 않게 한다 (APP-744).
     */
    fun reflect(job: DiarizationJob) {
        val mappingChanged = job.mappedAt != mappedAt
        stage = job.stage
        outcome = job.outcome
        mergedS3Key = job.mergedS3Key
        mergedSamples = job.mergedSamples
        mergedResampled = job.mergedResampled
        providerJobId = job.providerJobId
        submittedAt = job.submittedAt
        leaseOwner = job.leaseOwner
        leaseExpiresAt = job.leaseExpiresAt
        failureReason = job.failureReason
        mappedAt = job.mappedAt
        rawResult = job.rawResult
        rawResultOrigin = job.rawResultOrigin
        rawResultAt = job.rawResultAt
        if (mappingChanged) {
            mappings.clear()
            job.mappingResult?.mapTo(mappings, DiarizationSegmentMappingEmbeddable::from)
        }
    }

    fun toDomain(): DiarizationJob = DiarizationJob.restore(
        id = requireNotNull(id) { "저장되지 않은 화자 분리 잡 엔티티는 도메인 모델로 옮길 수 없습니다" },
        noteId = noteId,
        participantCount = participantCount,
        stage = stage,
        outcome = outcome,
        mergedS3Key = mergedS3Key,
        mergedSamples = mergedSamples,
        mergedResampled = mergedResampled,
        providerJobId = providerJobId,
        submittedAt = submittedAt,
        leaseOwner = leaseOwner,
        leaseExpiresAt = leaseExpiresAt,
        failureReason = failureReason,
        mappedAt = mappedAt,
        rawResult = rawResult,
        rawResultOrigin = rawResultOrigin,
        rawResultAt = rawResultAt,
        // 컬렉션을 지금 읽지 않는다. 모델이 처음 읽을 때(트랜잭션 안) 한 문장으로 싣는다
        mappings = { mappings.map { it.toDomain() } },
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(job: DiarizationJob): DiarizationJobEntity =
            DiarizationJobEntity(job.noteId, job.participantCount).also { it.reflect(job) }
    }
}
