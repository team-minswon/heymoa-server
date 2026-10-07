package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.shared.domain.MeetingAnalysisRegion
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
    /** 본문의 `requestedRegions` 와 같은 값입니다. 영역을 요청한 최신 요청을 본문을 읽지 않고 고르려고 따로 둡니다. */
    @Column(name = "requested_regions", columnDefinition = "TEXT", nullable = false, updatable = false)
    protected val requestedRegionNames: String,
) : AuditableEntity() {
    val requestedRegions: List<MeetingAnalysisRegion>
        get() = requestedRegionNames.split(REGION_SEPARATOR).map(MeetingAnalysisRegion::valueOf)

    /** 평가를 요청한 것은 옛 모양(판 없음) 요청뿐입니다. 판 2 요청은 평가를 요청하지 않습니다. */
    val legacy: Boolean
        get() = MeetingAnalysisRegion.EVALUATION in requestedRegions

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

    /** 1분 스윕이 한도를 넘겼는데 종결 콜백이 없는 행에 한 번 적는다. 기록이지 상태가 아니다 — 흐름 판정은 [expired] 를 그대로 쓴다. */
    var expiredAt: Instant? = null
        protected set

    /** 한도를 넘긴 뒤 수락한 콜백의 시각. [expiredAt] 과 둘 다 있으면 만료로 보였다가 되돌아간 요청이다. */
    var lateCallbackAt: Instant? = null
        protected set

    /** 종결 콜백을 받은 시각입니다. 중간 콜백만 받은 동안은 비어 있어, 만료 스윕이 아직 끝나지 않은 요청으로 봅니다. */
    var settledAt: Instant? = null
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

    /** [settledAt] 은 종결 콜백이면 받은 시각, 중간 콜백이면 null 입니다. */
    fun storeCallback(body: String, settledAt: Instant?) {
        check(callbackBody == null) { "첫 본문은 수신 경계에서 중복을 확인한 뒤 한 번 저장합니다." }
        callbackBody = body
        this.settledAt = settledAt
    }

    /** 정해진 영역이 늘어난 누적 콜백으로 바꿉니다. 영역이 늘었는지, 겹친 영역이 같은지는 수신 경계에서 확인합니다. */
    fun replaceCallback(body: String, settledAt: Instant?) {
        check(callbackBody != null && rejectedAt == null) { "저장한 본문이 있고 거절되지 않은 요청만 바꿉니다." }
        callbackBody = body
        this.settledAt = settledAt
    }

    /** 저장한 본문은 지우지 않습니다. 이미 화면에 나간 영역이 뒤 콜백의 위반 때문에 사라지면 안 됩니다. 여러 번 거절되면 처음 것을 남깁니다. */
    fun reject(at: Instant, rejection: String): Boolean {
        if (rejectedAt != null) return false
        rejectedAt = at
        this.rejection = rejection
        return true
    }

    /** 흐름 상태와 본문 되받기가 같은 판정을 쓴다. 상한과 정확히 같은 시각은 아직 분석 중이다. */
    fun expired(timeout: Duration, now: Instant): Boolean = createdAt.plus(timeout).isBefore(now)

    /**
     * 수락하는 콜백이 지각이면 그 시각을 적는다. 스윕이 아직 안 지나갔어도 한도를 넘겼으면 지각이다 — 스윕과 콜백이
     * 경합해도 콜백 쪽이 스스로 판정하므로 놓치지 않는다. 만료 전 콜백에는 아무것도 남기지 않는다.
     */
    fun recordLateCallback(timeout: Duration, now: Instant): Boolean {
        if (expiredAt == null && !expired(timeout, now)) return false
        lateCallbackAt = now
        return true
    }

    companion object {
        private const val REGION_SEPARATOR = ","

        fun create(
            id: String,
            noteId: String,
            requestedBy: String,
            body: String,
            requestedRegions: List<MeetingAnalysisRegion> = MeetingAnalysisSchema.LEGACY_REGIONS,
        ): MeetingAnalysisRequest {
            require(requestedRegions.isNotEmpty()) { "요청 영역이 비었습니다." }
            return MeetingAnalysisRequest(
                id,
                noteId,
                requestedBy,
                body,
                requestedRegions.joinToString(REGION_SEPARATOR),
            )
        }
    }
}
