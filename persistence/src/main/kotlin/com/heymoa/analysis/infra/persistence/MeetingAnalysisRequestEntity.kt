package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisRequestKind
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.shared.domain.MeetingAnalysisRegion
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 회의 분석 요청의 JPA 매핑이다. 규칙은 도메인 모델 [MeetingAnalysisRequest] 가 갖고, 여기는 열만 안다. */
@Entity
@Table(name = "meeting_analysis_requests")
class MeetingAnalysisRequestEntity private constructor(
    @Id @Column(length = 13) val id: String,
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val requestedBy: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val requestBody: String,
    /** 본문의 `requestedRegions` 와 같은 값이다. 영역을 요청한 최신 요청을 본문을 읽지 않고 고르려고 따로 둔다. */
    @Column(name = "requested_regions", columnDefinition = "TEXT", nullable = false, updatable = false)
    val requestedRegionNames: String,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    val kind: MeetingAnalysisRequestKind = MeetingAnalysisRequestKind.ANALYSIS,
) : AuditableJpaEntity() {
    @Column(length = 13, updatable = false)
    var invalidatedByNoteId: String? = null
        protected set

    @Column(length = 13)
    var runId: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var inputVersion: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var callbackBody: String? = null
        protected set

    var rejectedAt: Instant? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var rejection: String? = null
        protected set

    /** 만료 스윕의 조건부 UPDATE(`markExpired`)만 쓴다. 모델의 [reflect] 는 건드리지 않는다. */
    var expiredAt: Instant? = null
        protected set

    var lateCallbackAt: Instant? = null
        protected set

    var settledAt: Instant? = null
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. `updatable = false` 인 열과 [expiredAt] 은 건드리지 않는다. */
    fun reflect(request: MeetingAnalysisRequest) {
        runId = request.runId
        inputVersion = request.inputVersion
        callbackBody = request.callbackBody
        rejectedAt = request.rejectedAt
        rejection = request.rejection
        lateCallbackAt = request.lateCallbackAt
        settledAt = request.settledAt
    }

    fun toDomain(): MeetingAnalysisRequest = MeetingAnalysisRequest.restore(
        id = id,
        noteId = noteId,
        requestedBy = requestedBy,
        requestBody = requestBody,
        requestedRegions = requestedRegionNames.split(REGION_SEPARATOR).map(MeetingAnalysisRegion::valueOf),
        runId = runId,
        inputVersion = inputVersion,
        callbackBody = callbackBody,
        rejectedAt = rejectedAt,
        rejection = rejection,
        expiredAt = expiredAt,
        lateCallbackAt = lateCallbackAt,
        settledAt = settledAt,
        createdAt = createdAt,
        updatedAt = updatedAt,
        inputInvalidated = invalidatedByNoteId != null,
        kind = kind,
    )

    companion object {
        private const val REGION_SEPARATOR = ","

        fun from(request: MeetingAnalysisRequest): MeetingAnalysisRequestEntity = MeetingAnalysisRequestEntity(
            request.id,
            request.noteId,
            request.requestedBy,
            request.requestBody,
            request.requestedRegions.joinToString(REGION_SEPARATOR),
            request.kind,
        ).also { it.reflect(request) }
    }
}
