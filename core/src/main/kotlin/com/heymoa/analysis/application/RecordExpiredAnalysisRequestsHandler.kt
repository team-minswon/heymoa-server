package com.heymoa.analysis.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.RecordNoteProductEventHandler
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.MeetingAnalysisLifecycle
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.shared.infra.AnalysisRequestMetrics
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * 한도를 넘겼는데 종결 콜백이 없는 분석 요청에 `expired_at` 을 한 번 적는다. 회의 분석은 중간 콜백만 받은 요청도 해당한다. 기록 전용이다 — 흐름 판정은 읽는 시점 계산
 * 그대로이고, 늦게 온 콜백은 여전히 수락된다(그쪽은 `late_callback_at` 을 스스로 적는다).
 *
 * 후보를 읽은 뒤 행마다 「만료 기록·콜백·거절이 아직 없음」 조건부 UPDATE 를 돌리고 바뀐 행만 센다. server 가 여러
 * 대라도 같은 행을 두 번 세지 않고, 후보를 읽은 뒤 콜백이 먼저 커밋된 행도 적지 않는다 — ShedLock 류 없이 행 잠금이 가른다.
 *
 * **노트마다 트랜잭션을 따로 열고 노트 → 요청 행 순서로 잠근다**(삭제 잠금 규칙, `NoteSessionLock.kt`). 한 트랜잭션에서 요청 행만
 * 오래된 순으로 잠그면 노트를 잠근 뒤 CASCADE 로 요청 행을 최신 순으로 지우는 삭제와 교착한다(APP-1397). 프로젝트 몫도 같은 이유로
 * 프로젝트마다 따로 잠근다 — 둘을 한 트랜잭션에 두면 노트 → 프로젝트 순서가 되어 전체 순서(프로젝트 → 노트)를 거스른다.
 */
@Component
class RecordExpiredAnalysisRequestsHandler(
    private val meetings: MeetingAnalysisRequestRepository,
    private val notes: NoteRepository,
    private val projects: ProjectAnalysisExpiryRecorder,
    private val properties: AnalysisProperties,
    private val metrics: AnalysisRequestMetrics,
    private val meetingLog: MeetingAnalysisLifecycle,
    private val changed: PublishMeetingAnalysisChangedHandler,
    private val productEvent: RecordNoteProductEventHandler,
    private val transactionTemplate: TransactionTemplate,
) {
    /** 새로 적은 행 수(회의 + 프로젝트). */
    fun record(now: Instant): Int {
        val byNote = meetings.findExpiryCandidateIds(now.minus(properties.requestTimeout))
            .mapNotNull { meetings.findById(it) }
            .groupBy({ it.noteId }, { it.id })
        val meeting = byNote.keys.sorted().sumOf { noteId ->
            withLogContext(LogContext.NOTE_ID to noteId) {
                transactionTemplate.execute { expireNote(noteId, byNote.getValue(noteId), now) } ?: 0
            }
        }
        // 부르는 쪽이 트랜잭션을 열었으면 노트마다의 커밋이 그 트랜잭션에 합쳐진다. 그 커밋 뒤에만 센다
        if (meeting > 0) {
            afterCommit { metrics.expired(AnalysisRequestMetrics.KIND_MEETING, meeting) }
            meetingLog.expired(meeting)
        }
        val project = projects.record(now)
        if (project > 0) afterCommit { metrics.expired(AnalysisRequestMetrics.KIND_PROJECT, project) }
        return meeting + project
    }

    private fun expireNote(noteId: String, requestIds: List<String>, now: Instant): Int {
        // 지워졌으면 요청 행도 CASCADE 로 사라졌다
        notes.findByIdForUpdate(noteId) ?: return 0
        val expired = requestIds.filter { meetings.markExpired(it, now) == 1 }
        if (expired.isEmpty()) return 0
        // 만료는 커밋이 아니라 시간이 바꾸는 상태이므로 기록하는 이 시점에 알립니다
        changed(noteId)
        expired.mapNotNull { meetings.findById(it) }.forEach {
            productEvent(
                ProductEventName.MEETING_ANALYSIS_FAILED,
                it.noteId,
                it.requestedBy,
                mapOf("reason" to "expired"),
            )
        }
        return expired.size
    }
}
