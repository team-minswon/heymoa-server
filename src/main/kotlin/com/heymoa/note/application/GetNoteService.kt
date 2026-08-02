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
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): NoteResult {
        val note = noteAccessHandler.requireNoteMember(userId, noteId)
        return NoteResult.from(
            note,
            meetingStarterHandler.resolve(note),
            noteQueryDao.findTimingSnapshotByNoteId(noteId),
            noteParticipantHandler.resolve(noteId),
        )
    }
}
