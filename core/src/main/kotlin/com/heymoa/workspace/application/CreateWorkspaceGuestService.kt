package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceGuestProjection
import com.heymoa.workspace.domain.WorkspaceGuest
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateWorkspaceGuestService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(workspaceId: String, userId: String, displayName: String): WorkspaceGuestProjection {
        workspaceAccessHandler.requireMemberForShare(workspaceId, userId)

        val saved = workspaceGuestRepository.save(WorkspaceGuest.create(workspaceId, displayName))
        val guestId = requireNotNull(saved.id) { "저장된 임시 참여자 ID가 없습니다." }

        log.info("임시 참여자 생성 완료: workspaceId={}, userId={}, guestId={}", workspaceId, userId, guestId)
        return WorkspaceGuestProjection(
            guestId = guestId,
            displayName = saved.displayName,
            noteCount = 0,
            createdAt = requireNotNull(saved.createdAt) { "저장된 임시 참여자에 createdAt 이 없습니다." },
        )
    }
}
