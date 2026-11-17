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
        mappings = { mappings.map { it.toDomain() } },
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(job: DiarizationJob): DiarizationJobEntity =
            DiarizationJobEntity(job.noteId, job.participantCount).also { it.reflect(job) }
    }
}
