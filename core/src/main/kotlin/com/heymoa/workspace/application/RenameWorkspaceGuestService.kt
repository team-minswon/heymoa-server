package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceGuestProjection
import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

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
