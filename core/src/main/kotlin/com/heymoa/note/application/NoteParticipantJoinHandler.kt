package com.heymoa.note.application

import com.heymoa.note.application.exception.ParticipantNotInNoteException
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.application.WorkspaceMemberRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class NoteParticipantJoinHandler(
    private val noteAccessHandler: NoteAccessHandler,
    private val participantRepository: NoteParticipantRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun resolveExisting(callerId: String, noteId: String, participantId: String): String {
        val participant = participantRepository.findByNoteIdAndId(noteId, participantId)
            ?: throw ParticipantNotInNoteException()
        val guestId = participant.guestId
        if (guestId != null) {
            val project = noteAccessHandler.requireNoteProjectForUpdate(callerId, noteId)
            workspaceGuestRepository
                .findAllByWorkspaceIdAndIdInForUpdate(project.workspaceId, listOf(guestId))
                .ifEmpty { throw ParticipantNotInNoteException() }
        }
        return requireNotNull(participant.id) { "참여 기록 ID가 없습니다." }
    }

    fun resolveOrJoin(callerId: String, noteId: String, targetUserId: String): String {
        participantRepository.findByNoteIdAndUserId(noteId, targetUserId)?.id?.let { return it }

        val project = noteAccessHandler.requireNoteProjectForUpdate(callerId, noteId)

        participantRepository.findByNoteIdAndUserId(noteId, targetUserId)?.id?.let { return it }

        workspaceMemberRepository.findByWorkspaceIdAndUserId(project.workspaceId, targetUserId)
            ?: throw ParticipantNotInNoteException()

        val joined = participantRepository
            .saveAll(listOf(NoteParticipant.member(noteId, targetUserId)))
            .single()
        log.info(
            "화자 지정 참여자 등록 완료: noteId={}, userId={}, targetUserId={}",
            noteId,
            callerId,
            targetUserId,
        )
        return requireNotNull(joined.id) { "저장된 참여 기록 ID가 없습니다." }
    }

    fun resolveOrJoinGuest(callerId: String, noteId: String, targetGuestId: String): String {
        val project = noteAccessHandler.requireNoteProjectForUpdate(callerId, noteId)
        workspaceGuestRepository
            .findAllByWorkspaceIdAndIdInForUpdate(project.workspaceId, listOf(targetGuestId))
            .ifEmpty { throw ParticipantNotInNoteException() }

        participantRepository.findByNoteIdAndGuestId(noteId, targetGuestId)?.id?.let { return it }

        val joined = participantRepository
            .saveAll(listOf(NoteParticipant.guest(noteId, targetGuestId)))
            .single()
        log.info(
            "화자 지정 임시 참여자 등록 완료: noteId={}, userId={}, targetGuestId={}",
            noteId,
            callerId,
            targetGuestId,
        )
        return requireNotNull(joined.id) { "저장된 참여 기록 ID가 없습니다." }
    }
}
