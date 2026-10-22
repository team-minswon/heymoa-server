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

/**
 * 이 회의의 **임시 참여자만** 통째로 갈아끼운다. 계정 참여자는 [ReplaceNoteParticipantsService]가
 * 따로 맡는다 (APP-490).
 *
 * 엔드포인트를 둘로 나눈 이유는 한 요청에 섞으면 멤버 하나를 바꿀 때마다 임시 참여자가 함께
 * 지워지고, 그 참여 기록에 붙어 있던 화자 연결이 `ON DELETE CASCADE` 로 같이 날아가기 때문이다.
 *
 * **저장은 차집합이다 (APP-480과 같은 이유).** 남는 사람의 `NoteParticipant.id` 를 안 건드려야
 * 화자 연결이 산다.
 */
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

        // **넣을 사람과 뺄 사람을 함께 잠근다.**
        //
        // 넣는 쪽만 잠그면 `guestIds=[]` 처럼 **빼기만 하는 요청이 잠금을 하나도 안 잡는다.**
        // 그 사이 연동이 그 임시 참여자를 잠그고 병합 계획을 세워 두었다면, 여기서 참여 기록을
        // 지우는 순간 그 계획이 가리키던 행이 사라진다 — 연동은 바뀐 회의 수만 올리거나 화자를
        // 옮기다 FK 오류로 죽고, **두 요청의 결과가 어느 직렬 순서와도 안 맞는다.**
        //
        // 노트는 위에서 이미 잠갔으므로 교체끼리는 안 겹친다. 여기서 막는 것은 연동·삭제다.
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

        // 잠그기 전에 읽은 값이라 다시 본다. 그 사이 연동이 참여 기록을 옮겼을 수 있다.
        val currentGuestIds = noteParticipantRepository.findAllByNoteId(command.noteId)
            .mapNotNullTo(mutableSetOf()) { it.guestId }

        // 계정 참여자 교체와 같은 이유로 잠근 뒤의 값과 견준다 (APP-777). 연동·삭제가 그 사이 바꾼 것도 여기서 잡힌다.
        // **아래 「모르는 임시 참여자」 검사보다 먼저다** — 낡은 화면이 그 사이 삭제된 사람을 실어 보내면 404 가 아니라
        // 409 를 받아야 다시 읽고 맞출 수 있다
        val expected = command.expectedGuestIds?.toSet()
        if (expected != null && expected != currentGuestIds && requested != currentGuestIds) {
            throw NoteParticipantsConflictException(
                "임시 참여자 목록이 요청 기준과 다릅니다: expectedCount=${expected.size}, currentCount=${currentGuestIds.size}",
            )
        }

        // **다른 워크스페이스의 임시 참여자를 넣지 못하게 막는다.** 식별자만 있으면 부를 수 있는
        // 자리라 신뢰 경계다. 조회를 워크스페이스로 걸러 개수가 모자라면 거절한다.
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
