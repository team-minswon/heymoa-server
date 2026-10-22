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

/**
 * 참여자를 통째로 갈아끼운다. web의 선택 UI가 체크박스 목록이라 늘 최종 상태를 알고 있어서,
 * add/remove를 따로 두지 않고 전체 교체 하나로 받는다.
 *
 * **받는 것만 전체 교체고, 저장은 차집합이다 (APP-480).** 전부 지우고 다시 넣으면 안 바뀐
 * 사람도 `NoteParticipant.id` 가 새로 발급되는데, `speaker_assignments.participant_id` 가
 * 이 id를 `ON DELETE CASCADE` 로 가리켜서 **한 명만 추가해도 그 노트의 화자 연결이 전부
 * 지워졌다.** CASCADE 는 「회의에서 빠진 사람의 연결을 끊는다」가 맞는 동작이라 그대로 두고,
 * 남는 사람의 행을 건드리지 않아 그 CASCADE 가 헛불이지 않게 한다.
 *
 * **회의 상태로 막지 않는다.** 참여자는 라이프사이클이 아니라 메타데이터이고 수정이 되돌릴 수
 * 있어서, IN_PROGRESS든 ENDED든 언제나 편집할 수 있다. 삭제(APP-335)가 IN_PROGRESS를 막은 것과
 * 다른 판단이다.
 *
 * **다루는 것은 계정 참여자뿐이다 (APP-490).** 요청·응답 모양은 그대로지만 뜻이 좁아졌다 —
 * 임시 참여자는 이 전체 교체에 실리지 않고 [CreateNoteGuestParticipantService]가 따로 맡는다.
 * 한 요청에 섞으면 멤버 하나를 빼고 넣을 때마다 임시 참여자가 함께 지워지고, 그 참여 기록에
 * 붙어 있던 화자 연결이 `ON DELETE CASCADE` 로 같이 날아간다.
 */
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

        // ponytail: 워크스페이스 멤버를 통째로 읽어 메모리에서 검증한다. 워크스페이스 하나의
        // 멤버 수가 팀 규모라 지금은 이게 가장 싸다. 수천 명이 되면 IN 절 조회로 바꾼다.
        val memberIds = workspaceMemberQueryDao.findAllByWorkspaceId(project.workspaceId)
            .mapTo(mutableSetOf()) { it.userId }

        // mapNotNullTo 로 임시 참여자를 걸러 낸다. 섞으면 requested 에 없는 임시 참여자가
        // 전부 removed 로 잡혀 매 저장마다 지워진다.
        val currentUserIds = noteParticipantRepository.findAllByNoteId(command.noteId)
            .mapNotNullTo(mutableSetOf()) { it.userId }

        // **노트를 잠근 뒤에 본다.** 전체 교체라 요청 목록이 곧 결과인데, 그 목록을 만든 화면이 낡았으면
        // 남이 방금 넣은 사람이 빠지고 그 화자 연결이 CASCADE 로 같이 지워진다. 잠그기 전에 비교하면
        // 줄 선 두 요청이 같은 옛 목록을 보고 둘 다 통과한다 (APP-777).
        // 결과가 지금과 같으면 덮을 것이 없으므로 통과시킨다 — 응답을 잃고 같은 요청을 다시 보낸 경우다
        val replacement = ParticipantReplacement(requested, currentUserIds)
        val expected = command.expectedUserIds?.toSet()
        if (replacement.isStale(expected)) {
            throw NoteParticipantsConflictException(
                "참여자 목록이 요청 기준과 다릅니다: expectedCount=${expected?.size}, currentCount=${currentUserIds.size}",
            )
        }

        // **이미 이 회의의 참여자면 멤버가 아니어도 남길 수 있다.**
        //
        // 멤버를 내보내도 참여 기록은 남는다 — 그 회의록은 그 사람이 실제로 참여한 기록이고
        // 전사의 화자 연결이 그 위에 선다. 그런데 이건 **전체 교체**라 남길 사람도 요청에
        // 실어야 하고, 「현재 멤버」만 통과시키면 나간 사람이 낀 회의록은 참여자를 아무것도
        // 못 고치게 된다 — 다른 멤버 하나 더하는 저장까지 거절된다.
        //
        // **새로 붙이는 길은 여전히 막혀 있다.** 조건이 「이미 참여자」라, 참여자가 아니었던
        // 회의록에는 나간 사람을 넣을 수 없다.
        val notAllowed = replacement.notAllowed(memberIds)
        if (notAllowed.isNotEmpty()) {
            throw NotWorkspaceMemberException("워크스페이스 멤버도 참여자도 아닌 대상: $notAllowed")
        }
        val removed = replacement.removed
        val added = replacement.added

        // 삭제 집합과 삽입 집합이 겹치지 않으므로 uk_note_participants_note_user 와 부딪히지
        // 않는다. 전체 교체 시절 필요했던 flush 가 여기서 사라진 이유다.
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
