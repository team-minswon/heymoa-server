package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.shared.domain.MeetingAnalysisRegion
import java.time.Duration
import java.time.Instant

class MeetingAnalysisRequest private constructor(
    val id: String,
    val noteId: String,
    val requestedBy: String,
    val requestBody: String,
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

    val legacy: Boolean
        get() = MeetingAnalysisRegion.EVALUATION in requestedRegions

    fun isNotOlderThan(other: MeetingAnalysisRequest): Boolean =
        compareValuesBy(this, other, { it.createdAt }, { it.id }) >= 0

    var runId: String? = runId
        private set

    var inputVersion: String? = inputVersion
        private set

    var callbackBody: String? = callbackBody
        private set

    var rejectedAt: Instant? = rejectedAt
        private set

    var rejection: String? = rejection
        private set

    var lateCallbackAt: Instant? = lateCallbackAt
        private set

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

    fun storeCallback(body: String, settledAt: Instant?) {
        check(callbackBody == null) { "첫 본문은 수신 경계에서 중복을 확인한 뒤 한 번 저장합니다." }
        callbackBody = body
        this.settledAt = settledAt
    }

    fun replaceCallback(body: String, settledAt: Instant?) {
        check(callbackBody != null && rejectedAt == null) { "저장한 본문이 있고 거절되지 않은 요청만 바꿉니다." }
        callbackBody = body
        this.settledAt = settledAt
    }

    fun reject(at: Instant, rejection: String): Boolean {
        if (rejectedAt != null) return false
        rejectedAt = at
        this.rejection = rejection
        return true
    }

    fun expired(timeout: Duration, now: Instant): Boolean = createdAt.plus(timeout).isBefore(now)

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
