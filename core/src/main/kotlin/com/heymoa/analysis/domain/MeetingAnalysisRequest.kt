package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.shared.domain.MeetingAnalysisRegion
import java.time.Duration
import java.time.Instant

/**
 * 회의 분석 요청 하나와 그 콜백. 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `MeetingAnalysisRequestEntity` 가 한다(APP-983).
 * [createdAt]·[updatedAt] 은 저장 전에는 [Instant.EPOCH] 다(전에 감사 기반 클래스가 그랬다). 저장소의 `save` 가 돌려준 인스턴스에 채워진다.
 * 변경 감지로 저장되지 않으니 바꾼 서비스가 `save` 를 명시한다.
 * [expiredAt] 은 만료 스윕의 조건부 UPDATE 만 쓴다 — 모델은 읽기만 하고 `save` 가 쓰지 않는다.
 */
class MeetingAnalysisRequest private constructor(
    val id: String,
    val noteId: String,
    val requestedBy: String,
    val requestBody: String,
    /** 영역을 요청한 최신 요청을 본문을 읽지 않고 고르려고 영속 모듈이 본문의 `requestedRegions` 를 따로 둔다. */
    val requestedRegions: List<MeetingAnalysisRegion>,
    runId: String?,
    inputVersion: String?,
    callbackBody: String?,
    rejectedAt: Instant?,
    rejection: String?,
    val expiredAt: Instant?,
    lateCallbackAt: Instant?,
    settledAt: Instant?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val inputInvalidated: Boolean = false,
    val kind: MeetingAnalysisRequestKind = MeetingAnalysisRequestKind.ANALYSIS,
) {

    /** 평가를 요청한 것은 옛 모양(판 없음) 요청뿐입니다. 판 2 요청은 평가를 요청하지 않습니다. */
    val legacy: Boolean
        get() = MeetingAnalysisRegion.EVALUATION in requestedRegions

    /** 최신 요청 SQL 과 같은 (생성 시각, ID) 순서로 분석 주기를 구분합니다. */
    fun isNotOlderThan(other: MeetingAnalysisRequest): Boolean =
        compareValuesBy(this, other, { it.createdAt }, { it.id }) >= 0

    var runId: String? = runId
        private set

    var inputVersion: String? = inputVersion
        private set

    var callbackBody: String? = callbackBody
        private set

    /** 콜백을 계약 위반으로 거절한 시각. 흐름 상태가 상한을 기다리지 않고 분석 실패로 본다. */
    var rejectedAt: Instant? = rejectedAt
        private set

    /** 거절 사유 규칙과 깨진 필드 경로. 본문과 값은 담지 않는다. */
    var rejection: String? = rejection
        private set

    /** 한도를 넘긴 뒤 수락한 콜백의 시각. [expiredAt] 과 둘 다 있으면 만료로 보였다가 되돌아간 요청이다. */
    var lateCallbackAt: Instant? = lateCallbackAt
        private set

    /** 종결 콜백을 받은 시각입니다. 중간 콜백만 받은 동안은 비어 있어, 만료 스윕이 아직 끝나지 않은 요청으로 봅니다. */
    var settledAt: Instant? = settledAt
        private set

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
        fun create(
            id: String,
            noteId: String,
            requestedBy: String,
            body: String,
            requestedRegions: List<MeetingAnalysisRegion> = MeetingAnalysisSchema.LEGACY_REGIONS,
            kind: MeetingAnalysisRequestKind = MeetingAnalysisRequestKind.ANALYSIS,
        ): MeetingAnalysisRequest {
            require(requestedRegions.isNotEmpty()) { "요청 영역이 비었습니다." }
            return MeetingAnalysisRequest(
                id, noteId, requestedBy, body, requestedRegions.toList(),
                null, null, null, null, null, null, null, null, Instant.EPOCH, Instant.EPOCH, false, kind,
            )
        }

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            noteId: String,
            requestedBy: String,
            requestBody: String,
            requestedRegions: List<MeetingAnalysisRegion>,
            runId: String?,
            inputVersion: String?,
            callbackBody: String?,
            rejectedAt: Instant?,
            rejection: String?,
            expiredAt: Instant?,
            lateCallbackAt: Instant?,
            settledAt: Instant?,
            createdAt: Instant,
            updatedAt: Instant,
            inputInvalidated: Boolean = false,
            kind: MeetingAnalysisRequestKind = MeetingAnalysisRequestKind.ANALYSIS,
        ) = MeetingAnalysisRequest(
            id, noteId, requestedBy, requestBody, requestedRegions.toList(),
            runId, inputVersion, callbackBody, rejectedAt, rejection, expiredAt, lateCallbackAt, settledAt,
            createdAt, updatedAt, inputInvalidated, kind,
        )
    }
}
