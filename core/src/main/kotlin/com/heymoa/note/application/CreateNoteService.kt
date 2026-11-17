package com.heymoa.note.application

import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateNoteService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteRepository: NoteRepository,
    private val noteParticipantRepository: NoteParticipantRepository,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateNoteCommand): NoteResult {
        val project = noteAccessHandler.requireProjectMemberForNoteCreation(command.userId, command.projectId)
        val note = noteRepository.save(Note.create(command.projectId, command.title))
        val noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." }
        noteParticipantRepository.saveAll(listOf(NoteParticipant.member(noteId, command.userId)))
        hints.publishAfterCommit(UserEventHint.NotesChanged(project.workspaceId, project.id))

        val result = NoteResult.from(
            note,
            project,
            meetingStartedBy = null,
            timingSnapshot = NoteTimingSnapshot.EMPTY,
            participants = noteParticipantHandler.resolve(noteId),
        )
        log.info(
            "노트 생성 완료: userId={}, projectId={}, noteId={}",
            command.userId,
            command.projectId,
            result.noteId,
        )
        return result
    }
}
