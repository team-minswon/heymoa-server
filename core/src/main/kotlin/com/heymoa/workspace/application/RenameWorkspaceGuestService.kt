package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceGuestProjection
import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 임시 참여자의 이름을 고친다 (APP-1193). 오타 때문에 지우고 다시 만들면 화자 연결이 CASCADE 로
 * 사라지므로, **같은 행의 이름만 바꾼다** — `id` 가 그대로라 참석자 연결과 화자 지정은 건드리지 않는다.
 *
 * **같은 이름을 막지 않는다.** 만들 때와 같은 규칙이다(동명이인이 정상 입력).
 * 정규화와 길이 판정은 도메인 [com.heymoa.workspace.domain.WorkspaceGuest.rename] 이 한다.
 *
 * 이름은 사람이 쓴 글이라 로그에 남기지 않는다.
 */
@Service
class RenameWorkspaceGuestService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
    private val workspaceGuestQueryDao: WorkspaceGuestQueryDao,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(
        workspaceId: String,
        userId: String,
        guestId: String,
        displayName: String,
    ): WorkspaceGuestProjection {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)

        // 잠그고 읽는다. 삭제와 겹치면 저장이 지워진 행을 되살릴 수 있다.
        val guest = workspaceGuestRepository.findByIdForUpdate(guestId)
            ?.takeIf { it.workspaceId == workspaceId }
            ?: throw WorkspaceGuestNotFoundException("임시 참여자를 찾을 수 없습니다: guestId=$guestId")

        guest.rename(displayName)
        val saved = workspaceGuestRepository.save(guest)

        log.info("임시 참여자 이름 변경 완료: workspaceId={}, userId={}, guestId={}", workspaceId, userId, guestId)
        return WorkspaceGuestProjection(
            guestId = guestId,
            displayName = saved.displayName,
            noteCount = workspaceGuestQueryDao.countNotesByGuestId(guestId),
            createdAt = requireNotNull(saved.createdAt) { "저장된 임시 참여자에 createdAt 이 없습니다." },
        )
    }
}
