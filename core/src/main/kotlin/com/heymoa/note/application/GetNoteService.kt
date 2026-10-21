package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNoteService(
    private val noteAccessHandler: NoteAccessHandler,
    private val meetingStarterHandler: MeetingStarterHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteQueryDao: NoteQueryDao,
    private val followups: PausedMeetingFollowupHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): NoteResult {
        val (note, project) = noteAccessHandler.requireNoteWithProject(userId, noteId)
        return NoteResult.from(
            note,
            project,
            meetingStarterHandler.resolve(note, project.workspaceId),
            noteQueryDao.findTimingSnapshotByNoteId(noteId),
            noteParticipantHandler.resolve(noteId),
            // 후속 행 조회 하나가 는다(PRO-67 I19)
            followups.noteAutoEnd(note, project.workspaceId),
        )
    }
}
