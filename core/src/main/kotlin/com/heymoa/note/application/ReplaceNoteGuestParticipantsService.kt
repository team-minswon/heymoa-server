package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.application.dto.ReplaceNoteGuestParticipantsCommand
import com.heymoa.note.application.exception.NoteParticipantsConflictException
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ReplaceNoteGuestParticipantsService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteParticipantRepository: NoteParticipantRepository,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: ReplaceNoteGuestParticipantsCommand): List<NoteParticipantInfo> {
        val project = noteAccessHandler.requireNoteProjectForUpdate(command.userId, command.noteId)
        val requested = command.guestIds.toSet()

        val before = noteParticipantRepository.findAllByNoteId(command.noteId)
            .mapNotNullTo(mutableSetOf()) { it.guestId }
        val toLock = requested + before
        val found = if (toLock.isEmpty()) {
            emptySet()
        } else {
            workspaceGuestRepository
                .findAllByWorkspaceIdAndIdInForUpdate(project.workspaceId, toLock)
                .mapNotNullTo(mutableSetOf()) { it.id }
        }

        val currentGuestIds = noteParticipantRepository.findAllByNoteId(command.noteId)
            .mapNotNullTo(mutableSetOf()) { it.guestId }

        val expected = command.expectedGuestIds?.toSet()
        if (expected != null && expected != currentGuestIds && requested != currentGuestIds) {
            throw NoteParticipantsConflictException(
                "임시 참여자 목록이 요청 기준과 다릅니다: expectedCount=${expected.size}, currentCount=${currentGuestIds.size}",
            )
        }

        val unknown = requested - found
        if (unknown.isNotEmpty()) {
            throw WorkspaceGuestNotFoundException("워크스페이스의 임시 참여자가 아닙니다: $unknown")
        }
        val removed = currentGuestIds - requested
        val added = requested - currentGuestIds

        if (removed.isNotEmpty()) noteParticipantRepository.deleteAllByNoteIdAndGuestIdIn(command.noteId, removed)
        if (added.isNotEmpty()) {
            noteParticipantRepository.saveAll(added.map { NoteParticipant.guest(command.noteId, it) })
        }

        hints.publishAfterCommit(UserEventHint.NotesChanged(project.workspaceId, project.id))
        log.info(
            "노트 임시 참여자 교체 완료: userId={}, noteId={}, guestCount={}, addedCount={}, removedCount={}",
            command.userId,
            command.noteId,
            requested.size,
            added.size,
            removed.size,
        )
        return noteParticipantHandler.resolve(command.noteId)
    }
}
