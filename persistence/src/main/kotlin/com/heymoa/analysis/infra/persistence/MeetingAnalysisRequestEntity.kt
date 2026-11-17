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

@Entity
@Table(name = "meeting_analysis_requests")
class MeetingAnalysisRequestEntity private constructor(
    @Id @Column(length = 13) val id: String,
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val requestedBy: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val requestBody: String,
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

    var expiredAt: Instant? = null
        protected set

    var lateCallbackAt: Instant? = null
        protected set

    var settledAt: Instant? = null
        protected set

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
