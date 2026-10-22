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

/**
 * 이름만으로 회의 참여자를 만든다. 임시 참여자는 **워크스페이스가 소유**하므로 같은
 * 워크스페이스의 다음 회의에서 다시 고를 수 있다.
 *
 * 만들기와 회의에 넣기를 한 요청으로 묶는다. 사람이 하는 일이 「이 회의에 이 사람이 있었다」
 * 하나라서, 나눠 두면 화면이 두 번 부르고 그 사이에 실패하면 **아무 회의에도 안 붙은 임시
 * 참여자**가 남는다.
 *
 * **같은 이름을 막지 않는다.** 동명이인이 정상 입력이고, 막으면 두 번째 사람을 못 만든다.
 */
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

        // 이름 정규화와 길이 검증은 여기가 아니라 WorkspaceGuest 가 한다. 모든 생성 경로가
        // 같은 불변식을 지나야 하고, DTO 의 @Size 는 신뢰 경계의 첫 관문일 뿐이다.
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
