package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.domain.Note
import com.heymoa.shared.domain.ProjectView
import org.springframework.stereotype.Component

@Component
class NoteDetailHandler(
    private val meetingStarterHandler: MeetingStarterHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteQueryDao: NoteQueryDao,
    private val followups: PausedMeetingFollowupHandler,
) {
    fun read(note: Note, project: ProjectView): NoteResult {
        val noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." }
        return NoteResult.from(
            note,
            project,
            meetingStarterHandler.resolve(note, project.workspaceId),
            noteQueryDao.findTimingSnapshotByNoteId(noteId),
            noteParticipantHandler.resolve(noteId),
            followups.noteAutoEnd(note, project.workspaceId),
        )
    }
}
