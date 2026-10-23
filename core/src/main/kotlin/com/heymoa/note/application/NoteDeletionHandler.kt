package com.heymoa.note.application

import com.heymoa.note.application.NoteAccessHandler.NoteWithProject
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.shared.infra.DiarizationProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

/**
 * 노트 하나를 물리 삭제한다. 회의 소유 데이터는 FK CASCADE 로 함께 지우고, 다른 도메인의 참조는 정리 포트가, DB 밖(S3·ai)은
 * 같은 트랜잭션의 아웃박스가 지운다. 사람 경로([DeleteNoteService], ADMIN 만)와 시스템 경로([deleteBySystem], 워크스페이스
 * 삭제)가 같은 연쇄를 탄다(PRO-69, APP-1377).
 *
 * 되돌릴 수 없다. 복구 요구가 생기면 휴지통으로 승격한다.
 */
@Component
class NoteDeletionHandler(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteRepository: NoteRepository,
    private val projectReader: ProjectReader,
    private val cleanups: List<NoteDeletionCleanup>,
    private val contributors: List<NoteDeletionContributor>,
    private val outboxEvents: OutboxEventRepository,
    private val diarization: DiarizationProperties,
    private val clock: Clock,
    private val hints: UserEventHints,
    private val reconnections: List<NoteDeletionReconnectionPort> = emptyList(),
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 사람 권한을 보지 않고 지운다. 이미 없으면 false — 같은 노트를 두 번 만나도 성공으로 넘어간다. 프로젝트째 사라지는 삭제라
     * 생존 회의 재연결을 걸지 않는다(ai 에 일을 만들지 않는다). [requestedBy] 는 정리 포트에 넘기는 행위자다.
     */
    @Transactional
    fun deleteBySystem(noteId: String, requestedBy: String): Boolean {
        val locked = noteAccessHandler.lockNoteForSystemDeletion(noteId) ?: return false
        delete(locked, requestedBy, reconnect = false)
        return true
    }

    /** 프로젝트 → 노트를 잠근 [locked] 를 지운다. 부르는 쪽의 트랜잭션 안에서만 부른다. */
    fun delete(locked: NoteWithProject, requestedBy: String, reconnect: Boolean) {
        val note = locked.note
        val noteId = requireNotNull(note.id)
        if (reconnect) reconnections.forEach { it.capture(noteId, note.projectId, requestedBy) }
        cleanups.forEach { it.deleteReferences(noteId, note.projectId, requestedBy) }
        // 정리가 승인 판을 올렸다. 오른 판을 다시 읽어 ai 에 싣는다
        val project = projectReader.findById(note.projectId) ?: throw ProjectNotFoundException()
        // 요청 행은 CASCADE 로 같이 사라진다. 지우기 전에 모아야 ai 가 요청 ID 로만 찾는 행을 지운다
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
        log.info(
            "노트 삭제 완료: userId={}, noteId={}, meetingStatus={}, bySystem={}",
            requestedBy,
            noteId,
            note.meetingStatus,
            !reconnect,
        )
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
