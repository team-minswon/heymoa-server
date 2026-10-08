package com.heymoa.workspace.application

import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 임시 참여자를 지운다. **그 참여 기록과 거기 붙은 화자 연결이 함께 사라진다** —
 * `note_participants.guest_id` 와 `speaker_assignments.participant_id` 가 둘 다
 * `ON DELETE CASCADE` 라 DB가 연쇄로 지운다.
 *
 * 되돌릴 수 없으므로 **실제로 지운 회의 수를 돌려준다.** 화면은 누르기 전에 목록의 `noteCount`
 * 로 같은 숫자를 보여주지만, 그 사이에 누가 참여자를 바꿨으면 값이 달라진다.
 */
@Service
class DeleteWorkspaceGuestService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
    private val workspaceGuestQueryDao: WorkspaceGuestQueryDao,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(workspaceId: String, userId: String, guestId: String): Long {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)

        // **잠그고 읽는다.** 이 행을 지우면 참여 기록이 CASCADE 로 함께 사라지므로, 세는
        // 동안 다른 요청이 이 사람을 새 회의에 넣으면 그 회의가 영향 범위에 안 잡힌 채
        // 지워진다 — 사람이 확인한 숫자와 실제로 사라진 것이 갈린다.
        val guest = workspaceGuestRepository.findByIdForUpdate(guestId)
            ?.takeIf { it.workspaceId == workspaceId }
            ?: throw WorkspaceGuestNotFoundException("임시 참여자를 찾을 수 없습니다: guestId=$guestId")

        // 지우기 전에 센다. 지운 뒤에는 CASCADE 로 참여 기록이 사라져 0이 나온다.
        val affectedNoteCount = workspaceGuestQueryDao.countNotesByGuestId(guestId)
        workspaceGuestRepository.delete(guest)

        log.info(
            "임시 참여자 삭제 완료: workspaceId={}, userId={}, guestId={}, affectedNoteCount={}",
            workspaceId,
            userId,
            guestId,
            affectedNoteCount,
        )
        return affectedNoteCount
    }
}
