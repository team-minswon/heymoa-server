package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.application.dto.ReplaceNoteParticipantsCommand
import com.heymoa.note.application.exception.NotWorkspaceMemberException
import com.heymoa.note.application.exception.NoteParticipantsConflictException
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.note.domain.ParticipantReplacement
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.WorkspaceMemberQueryDao
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ReplaceNoteParticipantsService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteParticipantRepository: NoteParticipantRepository,
    private val workspaceMemberQueryDao: WorkspaceMemberQueryDao,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: ReplaceNoteParticipantsCommand): List<NoteParticipantInfo> {
        val project = noteAccessHandler.requireNoteProjectForUpdate(command.userId, command.noteId)
        val requested = command.participantUserIds.toSet()

        val memberIds = workspaceMemberQueryDao.findAllByWorkspaceId(project.workspaceId)
            .mapTo(mutableSetOf()) { it.userId }

        val currentUserIds = noteParticipantRepository.findAllByNoteId(command.noteId)
            .mapNotNullTo(mutableSetOf()) { it.userId }

        val replacement = ParticipantReplacement(requested, currentUserIds)
        val expected = command.expectedUserIds?.toSet()
        if (replacement.isStale(expected)) {
            throw NoteParticipantsConflictException(
                "참여자 목록이 요청 기준과 다릅니다: expectedCount=${expected?.size}, currentCount=${currentUserIds.size}",
            )
        }

        val notAllowed = replacement.notAllowed(memberIds)
        if (notAllowed.isNotEmpty()) {
            throw NotWorkspaceMemberException("워크스페이스 멤버도 참여자도 아닌 대상: $notAllowed")
        }
        val removed = replacement.removed
        val added = replacement.added

        if (removed.isNotEmpty()) noteParticipantRepository.deleteAllByNoteIdAndUserIdIn(command.noteId, removed)
        if (added.isNotEmpty()) {
            noteParticipantRepository.saveAll(added.map { NoteParticipant.member(command.noteId, it) })
        }

        hints.publishAfterCommit(UserEventHint.NotesChanged(project.workspaceId, project.id))
        log.info(
            "노트 참여자 교체 완료: userId={}, noteId={}, participantCount={}, addedCount={}, removedCount={}",
            command.userId,
            command.noteId,
            requested.size,
            added.size,
            removed.size,
        )
        return noteParticipantHandler.resolve(command.noteId)
    }
}
