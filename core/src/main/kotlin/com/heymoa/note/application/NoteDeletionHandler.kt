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

    @Transactional
    fun deleteBySystem(noteId: String, requestedBy: String): Boolean {
        val locked = noteAccessHandler.lockNoteForSystemDeletion(noteId) ?: return false
        delete(locked, requestedBy, reconnect = false)
        return true
    }

    fun delete(locked: NoteWithProject, requestedBy: String, reconnect: Boolean) {
        val note = locked.note
        val noteId = requireNotNull(note.id)
        if (reconnect) reconnections.forEach { it.capture(noteId, note.projectId, requestedBy) }
        cleanups.forEach { it.deleteReferences(noteId, note.projectId, requestedBy) }
        val project = projectReader.findById(note.projectId) ?: throw ProjectNotFoundException()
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

    private fun writeOutbox(noteId: String, projectId: String, projectApprovalVersion: Long, requestIds: List<String>) {
        val now = clock.instant()
        fun event(type: NoteOutboxEvent, payload: Map<String, Any?>) =
            OutboxEvent.of(eventType = type.name, aggregateId = noteId, payload = payload, now = now)

        val purge = mapOf("deletedAt" to now.toString())
        outboxEvents.save(event(NoteOutboxEvent.NOTE_AUDIO_PURGE, purge))
        outboxEvents.save(
            event(NoteOutboxEvent.NOTE_AUDIO_PURGE, purge).also {
                it.deferUntil(now.plus(diarization.leaseDuration).plus(ORPHAN_MERGE_MARGIN))
            },
        )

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

        const val ID_JSON_OVERHEAD = 4

        const val REQUEST_IDS_BUDGET = 1_600
    }
}
