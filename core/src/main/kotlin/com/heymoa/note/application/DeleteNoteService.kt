package com.heymoa.note.application

import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.shared.infra.DiarizationProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

/**
 * 회의 상태와 무관하게 노트를 물리 삭제합니다. 회의 소유 데이터는 FK CASCADE로 함께 지웁니다.
 *
 * 되돌릴 수 없다. 복구 요구가 생기면 휴지통으로 승격한다.
 */
@Service
class DeleteNoteService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteRepository: NoteRepository,
    private val cleanups: List<NoteDeletionCleanup>,
    private val contributors: List<NoteDeletionContributor>,
    private val outboxEvents: OutboxEventRepository,
    private val diarization: DiarizationProperties,
    private val clock: Clock,
    private val hints: UserEventHints,
    private val reconnections: List<NoteDeletionReconnectionPort> = emptyList(),
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, noteId: String) {
        val note = noteAccessHandler.requireNoteMemberForDeletion(userId, noteId)
        reconnections.forEach { it.capture(noteId, note.projectId, userId) }
        cleanups.forEach { it.deleteReferences(noteId, note.projectId, userId) }
        // 요청 행은 CASCADE 로 같이 사라진다. 지우기 전에 모아야 ai 가 요청 ID 로만 찾는 행을 지운다
        val project = noteAccessHandler.requireProjectMember(userId, note.projectId)
        writeOutbox(
            noteId,
            note.projectId,
            project.approvalVersion,
            contributors.flatMap {
                it.analysisRequestIds(noteId)
            },
        )
        noteRepository.delete(note)
        hints.publishAfterCommit(UserEventHint.NotesChanged(project.workspaceId, project.id))
        log.info("노트 삭제 완료: userId={}, noteId={}, meetingStatus={}", userId, noteId, note.meetingStatus)
    }

    /** 같은 트랜잭션에 쓴다. 삭제가 롤백되면 정리도 없다. */
    private fun writeOutbox(noteId: String, projectId: String, projectApprovalVersion: Long, requestIds: List<String>) {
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
                    "projectId" to projectId,
                    "projectApprovalVersion" to projectApprovalVersion,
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

        /** 2,048자에서 프로젝트 판을 포함한 나머지 필드 몫을 뺀 것. */
        const val REQUEST_IDS_BUDGET = 1_600
    }
}
