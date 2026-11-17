package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.PatchNoteCommand
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.Patched
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.ProjectView
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class PatchNoteHandler(
    private val noteAccessHandler: NoteAccessHandler,
    private val meetingStarterHandler: MeetingStarterHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteQueryDao: NoteQueryDao,
    private val noteRepository: NoteRepository,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: PatchNoteCommand): Patched<NoteResult> {
        val locked = noteAccessHandler.requireNoteWithProjectForUpdate(command.userId, command.noteId)
        val overwritten = listOfNotNull(command.title.overwritten(locked.note.title))
        return Patched(rename(command.userId, locked, command.title.value), overwritten)
    }

    fun rename(userId: String, locked: NoteAccessHandler.NoteWithProject, title: String): NoteResult {
        val (note, project) = locked
        note.updateTitle(title)
        val result = saveAndResult(noteRepository.save(note), project)
        hints.publishAfterCommit(UserEventHint.NotesChanged(project.workspaceId, project.id))
        log.info("노트 수정 완료: userId={}, noteId={}", userId, result.noteId)
        return result
    }

    fun saveAndResult(saved: Note, project: ProjectView): NoteResult {
        val noteId = requireNotNull(saved.id)
        return NoteResult.from(
            saved,
            project,
            meetingStarterHandler.resolve(saved, project.workspaceId),
            noteQueryDao.findTimingSnapshotByNoteId(noteId),
            noteParticipantHandler.resolve(noteId),
        )
    }
}
