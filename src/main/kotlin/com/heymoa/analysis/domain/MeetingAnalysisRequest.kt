package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Duration
import java.time.Instant

@Entity
@Table(name = "meeting_analysis_requests")
class MeetingAnalysisRequest private constructor(
    @Id @Column(length = 13) val id: String,
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val requestedBy: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val requestBody: String,
) : AuditableEntity() {
    @Column(length = 13)
    var runId: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var inputVersion: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var callbackBody: String? = null
        protected set

    /** 콜백을 계약 위반으로 거절한 시각. 흐름 상태가 상한을 기다리지 않고 분석 실패로 본다. */
    var rejectedAt: Instant? = null
        protected set

    /** 거절 사유 규칙과 깨진 필드 경로. 본문과 값은 담지 않는다. */
    @Column(columnDefinition = "TEXT")
    var rejection: String? = null
        protected set

    fun bindExecution(runId: String, inputVersion: String) {
        if ((this.runId != null && this.runId != runId) ||
            (this.inputVersion != null && this.inputVersion != inputVersion)
        ) {
            throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.EXECUTION_REBOUND)
        }
        this.runId = runId
        this.inputVersion = inputVersion
    }

    fun storeCallback(body: String) {
        check(callbackBody == null) { "종결 본문은 수신 경계에서 중복을 확인한 뒤 한 번 저장합니다." }
        callbackBody = body
    }

    /** 종결 본문이 이미 있으면 거절이 그것을 덮지 않는다. 여러 번 거절되면 처음 것을 남긴다. */
    fun reject(at: Instant, rejection: String): Boolean {
        if (callbackBody != null || rejectedAt != null) return false
        rejectedAt = at
        this.rejection = rejection
        return true
    }

    /** 흐름 상태와 본문 되받기가 같은 판정을 쓴다. 상한과 정확히 같은 시각은 아직 분석 중이다. */
    fun expired(timeout: Duration, now: Instant): Boolean = createdAt.plus(timeout).isBefore(now)

    companion object {
        fun create(id: String, noteId: String, requestedBy: String, body: String) =
            MeetingAnalysisRequest(id, noteId, requestedBy, body)
    }
}
