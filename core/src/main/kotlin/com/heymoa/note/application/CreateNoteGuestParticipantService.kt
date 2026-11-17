package com.heymoa.note.application

import com.heymoa.note.application.dto.CreateNoteGuestParticipantCommand
import com.heymoa.note.application.dto.CreatedNoteGuestParticipant
import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.domain.WorkspaceGuest
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateNoteGuestParticipantService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteParticipantRepository: NoteParticipantRepository,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateNoteGuestParticipantCommand): CreatedNoteGuestParticipant {
        val project = noteAccessHandler.requireNoteProjectForUpdate(command.userId, command.noteId)

        val guest = workspaceGuestRepository.save(
            WorkspaceGuest.create(workspaceId = project.workspaceId, displayName = command.displayName),
        )
        val guestId = requireNotNull(guest.id) { "저장된 임시 참여자 ID가 없습니다." }
        val created = noteParticipantRepository
            .saveAll(listOf(NoteParticipant.guest(command.noteId, guestId)))
            .single()
        val participantId = requireNotNull(created.id) { "저장된 참여 기록 ID가 없습니다." }

        hints.publishAfterCommit(UserEventHint.NotesChanged(project.workspaceId, project.id))
        log.info(
            "임시 참여자 생성 완료: userId={}, noteId={}, workspaceId={}, guestId={}",
            command.userId,
            command.noteId,
            project.workspaceId,
            guestId,
        )
        return CreatedNoteGuestParticipant(participantId, noteParticipantHandler.resolve(command.noteId))
    }
}
