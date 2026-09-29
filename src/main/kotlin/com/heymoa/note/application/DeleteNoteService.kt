package com.heymoa.note.application

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.diarization.infra.DiarizationProperties
import com.heymoa.note.application.exception.MeetingInProgressException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

/**
 * 노트를 물리 삭제한다. 전사·요약·채팅·도구 승인은 FK의 `ON DELETE CASCADE`(V18)가 같이 지운다.
 *
 * 되돌릴 수 없다. 복구 요구가 생기면 휴지통으로 승격한다.
 */
@Service
class DeleteNoteService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteRepository: NoteRepository,
    private val guards: List<NoteDeletionGuard>,
    private val analysisRequests: MeetingAnalysisRequestRepository,
    private val outboxEvents: OutboxEventRepository,
    private val diarization: DiarizationProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, noteId: String) {
        // 비관적 락으로 읽는다 — `StartTranscriptionSessionService`가 같은 락을 잡으므로
        // 상태 확인과 삭제 사이에 회의가 시작되는 경합이 직렬화된다.
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        if (note.meetingStatus == MeetingStatus.IN_PROGRESS) throw MeetingInProgressException()
        guards.forEach { it.check(noteId) }
        // 요청 행은 CASCADE 로 같이 사라진다. 지우기 전에 모아야 ai 가 요청 ID 로만 찾는 행을 지운다
        writeOutbox(noteId, analysisRequests.findIdsByNoteId(noteId))
        noteRepository.delete(note)
        log.info("노트 삭제 완료: userId={}, noteId={}, meetingStatus={}", userId, noteId, note.meetingStatus)
    }

    /** 같은 트랜잭션에 쓴다. 삭제가 롤백되면 정리도 없다. */
    private fun writeOutbox(noteId: String, requestIds: List<String>) {
        val now = clock.instant()
        fun event(type: NoteOutboxEvent, payload: Map<String, Any?>) =
            OutboxEvent.of(eventType = type.name, aggregateId = noteId, payload = payload, now = now)

        val purge = mapOf("deletedAt" to now.toString())
        outboxEvents.save(event(NoteOutboxEvent.NOTE_AUDIO_PURGE, purge))
        // 삭제 순간 조립 중이던 잡은 lease 안에 합본을 올린다. 그 고아를 줍는다
        outboxEvents.save(
            event(NoteOutboxEvent.NOTE_AUDIO_PURGE, purge).also {
                it.deferUntil(now.plus(diarization.leaseDuration).plus(ORPHAN_MERGE_MARGIN))
            },
        )

        // 페이로드는 DB 가 2,048자에서 거절한다. 넘으면 ai 가 스냅샷의 note id 로 찾는 느린 길을 탄다
        val truncated = requestIds.sumOf { it.length + ID_JSON_OVERHEAD } > REQUEST_IDS_BUDGET
        outboxEvents.save(
            event(
                NoteOutboxEvent.NOTE_DELETED,
                mapOf(
                    "noteId" to noteId,
                    "deletedAt" to now.toString(),
                    "analysisRequestIds" to if (truncated) emptyList() else requestIds,
                    "analysisRequestIdsTruncated" to truncated,
                ),
            ),
        )
    }

    private companion object {
        val ORPHAN_MERGE_MARGIN: Duration = Duration.ofMinutes(5)

        /** jsonb 가 원소마다 붙이는 따옴표 둘과 `, `. */
        const val ID_JSON_OVERHEAD = 4

        /** 2,048자에서 나머지 필드 몫(200자 안쪽)을 뺀 것. */
        const val REQUEST_IDS_BUDGET = 1_800
    }
}
