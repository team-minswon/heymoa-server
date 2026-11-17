package com.heymoa.workspace.application

import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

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

        val guest = workspaceGuestRepository.findByIdForUpdate(guestId)
            ?.takeIf { it.workspaceId == workspaceId }
            ?: throw WorkspaceGuestNotFoundException("임시 참여자를 찾을 수 없습니다: guestId=$guestId")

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
