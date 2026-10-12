package com.heymoa.analysis.application

import com.heymoa.note.application.RecordNoteProductEventHandler
import com.heymoa.shared.application.MeetingAnalysisLifecycle
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.shared.infra.AnalysisRequestMetrics
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * 한도를 넘겼는데 종결 콜백이 없는 분석 요청에 `expired_at` 을 한 번 적는다. 회의 분석은 중간 콜백만 받은 요청도 해당한다. 기록 전용이다 — 흐름 판정은 읽는 시점 계산
 * 그대로이고, 늦게 온 콜백은 여전히 수락된다(그쪽은 `late_callback_at` 을 스스로 적는다).
 *
 * 후보를 읽은 뒤 행마다 「만료 기록·콜백·거절이 아직 없음」 조건부 UPDATE 를 돌리고 바뀐 행만 센다. server 가 여러
 * 대라도 같은 행을 두 번 세지 않고, 후보를 읽은 뒤 콜백이 먼저 커밋된 행도 적지 않는다 — ShedLock 류 없이 행 잠금이 가른다.
 */
@Component
class RecordExpiredAnalysisRequestsHandler(
    private val meetings: MeetingAnalysisRequestRepository,
    private val projects: ProjectAnalysisExpiryRecorder,
    private val properties: AnalysisProperties,
    private val metrics: AnalysisRequestMetrics,
    private val meetingLog: MeetingAnalysisLifecycle,
    private val changed: PublishMeetingAnalysisChangedHandler,
    private val productEvent: RecordNoteProductEventHandler,
) {
    /** 새로 적은 행 수(회의 + 프로젝트). */
    @Transactional
    fun record(now: Instant): Int {
        val expired = meetings.findExpiryCandidateIds(now.minus(properties.requestTimeout))
            .filter { meetings.markExpired(it, now) == 1 }
        val meeting = expired.size
        // 만료는 커밋이 아니라 시간이 바꾸는 상태이므로 기록하는 이 시점에 알립니다
        val expiredRequests = expired.mapNotNull { meetings.findById(it) }
        expiredRequests.map { it.noteId }.distinct().forEach(changed::invoke)
        expiredRequests.forEach {
            productEvent(
                ProductEventName.MEETING_ANALYSIS_FAILED,
                it.noteId,
                it.requestedBy,
                mapOf("reason" to "expired"),
            )
        }
        // 카운터는 커밋 뒤에만 올린다 — 롤백되면 행에 남는 것이 없는데 수만 늘면 다음 주기가 같은 행을 또 센다
        if (meeting > 0) {
            afterCommit { metrics.expired(AnalysisRequestMetrics.KIND_MEETING, meeting) }
            meetingLog.expired(meeting)
        }
        // 프로젝트 몫은 같은 트랜잭션에서 프로젝트가 기록하고 수명주기 로그도 거기서 남긴다
        val project = projects.record(now)
        if (project > 0) afterCommit { metrics.expired(AnalysisRequestMetrics.KIND_PROJECT, project) }
        return meeting + project
    }
}
