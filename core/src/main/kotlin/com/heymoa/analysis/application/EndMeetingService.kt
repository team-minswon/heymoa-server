package com.heymoa.analysis.application

import com.heymoa.note.application.MeetingStarterHandler
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteParticipantHandler
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.transcription.application.OpenTranscriptionSessionCleanupHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

@Service
class EndMeetingService(
    private val noteAccessHandler: NoteAccessHandler,
    private val meetingStarterHandler: MeetingStarterHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val openSessionCleanupHandler: OpenTranscriptionSessionCleanupHandler,
    private val endMeetingHandler: EndMeetingHandler,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(userId: String, noteId: String): NoteResult {
        noteAccessHandler.requireNoteMember(userId, noteId)
        openSessionCleanupHandler.reconcileStreamlessSession(noteId, caller = "end")
        return requireNotNull(transactionTemplate.execute { end(userId, noteId) })
    }

    private fun end(userId: String, noteId: String): NoteResult {
        val (locked, project) = noteAccessHandler.requireNoteWithProjectForUpdate(userId, noteId)
        val (note, timing) = endMeetingHandler.end(locked)
        log.info("회의 종료 완료: userId={}, noteId={}", userId, noteId)
        return NoteResult.from(
            note,
            project,
            meetingStarterHandler.resolve(note, project.workspaceId),
            timing,
            noteParticipantHandler.resolve(noteId),
        )
    }
}
