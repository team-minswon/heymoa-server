package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.UpdateNoteCommand
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateNoteService(
    private val noteAccessHandler: NoteAccessHandler,
    private val meetingStarterHandler: MeetingStarterHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteQueryDao: NoteQueryDao,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: UpdateNoteCommand): NoteResult {
        val (note, project) = noteAccessHandler.requireNoteWithProjectForUpdate(command.userId, command.noteId)
        note.updateTitle(command.title)
        val result = NoteResult.from(
            note,
            project,
            meetingStarterHandler.resolve(note),
            noteQueryDao.findTimingSnapshotByNoteId(command.noteId),
            noteParticipantHandler.resolve(command.noteId),
        )
        log.info("노트 수정 완료: userId={}, noteId={}", command.userId, command.noteId)
        return result
    }
}
