package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.analysis.domain.MeetingAnalysisOutboxEvent
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.MeetingAnalysisLifecycleLog
import com.heymoa.analysis.infra.ai.MeetingAnalysisPayloadFactory
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 회의 분석 요청을 보관합니다. 요청은 매번 새 요청 ID 로 모든 영역을 담고 이전 실행을 재사용하지 않습니다.
 * 권한은 원본 읽기가 확인하고, JSON 의 모양은 infra Factory 만 압니다.
 *
 * 요청 행과 발행 이벤트를 같은 트랜잭션에 씁니다. 커밋되면 아웃박스가 큐로 보내고 ai 가 본문을 되받아 가므로,
 * 보관한 요청은 재배포에도 사라지지 않습니다.
 */
@Component
class CaptureMeetingAnalysisRequestHandler(
    private val reader: ReadMeetingAnalysisSourceHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val payloads: MeetingAnalysisPayloadFactory,
    private val lifecycle: MeetingAnalysisLifecycleLog,
    private val notes: NoteRepository,
    private val flow: ReadMeetingAnalysisFlowHandler,
    private val outbox: OutboxEventRepository,
    private val changed: PublishMeetingAnalysisChangedHandler,
    private val clock: Clock,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(userId: String, noteId: String, requestId: String): String = capture(userId, noteId, requestId)

    /** 종료·봉인·화자·발화 완료 계기가 겹쳐도 자동 요청은 노트당 한 번만 보관한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED, propagation = Propagation.REQUIRES_NEW)
    fun automatic(userId: String, noteId: String, requestId: String): Boolean {
        notes.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        if (requests.findLatestByNoteId(noteId) != null) return false
        capture(userId, noteId, requestId)
        return true
    }

    /** 두 재요청이 같은 이전 상태를 읽지 않도록 노트를 잠그고 READ_COMMITTED에서 다시 판정한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED, propagation = Propagation.REQUIRES_NEW)
    fun retryable(userId: String, noteId: String, requestId: String): String {
        notes.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        if (flow(noteId) !in RETRYABLE) {
            throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.FLOW_NOT_RETRYABLE)
        }
        return capture(userId, noteId, requestId)
    }

    private fun capture(userId: String, noteId: String, requestId: String): String {
        val body = payloads.create(requestId, reader(userId, noteId), userId)
        requests.save(MeetingAnalysisRequest.create(requestId, noteId, userId, body))
        val now = clock.instant()
        // 본문(전사)은 싣지 않는다. 큐와 DLQ 에 남는 것은 식별자뿐이어야 한다
        outbox.save(
            OutboxEvent.of(
                eventType = MeetingAnalysisOutboxEvent.MEETING_ANALYSIS_REQUESTED.name,
                aggregateId = requestId,
                payload = mapOf("requestId" to requestId, "noteId" to noteId, "requestedAt" to now.toString()),
                now = now,
            ),
        )
        lifecycle.captured(requestId, noteId)
        changed(noteId)
        return body
    }

    private companion object {
        val RETRYABLE = setOf(MeetingAnalysisFlowStatus.ANALYSIS_FAILED, MeetingAnalysisFlowStatus.NOT_REQUESTED)
    }
}
