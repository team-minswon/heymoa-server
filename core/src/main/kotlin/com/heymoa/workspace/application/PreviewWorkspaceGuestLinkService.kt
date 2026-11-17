package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.GuestLinkResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class PreviewWorkspaceGuestLinkService(private val linkHandler: WorkspaceGuestLinkHandler) {
    @Transactional(readOnly = true)
    operator fun invoke(
        workspaceId: String,
        actorUserId: String,
        guestId: String,
        targetUserId: String,
    ): GuestLinkResult = linkHandler.plan(workspaceId, actorUserId, guestId, targetUserId).toResult()
}
