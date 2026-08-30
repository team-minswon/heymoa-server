package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.GuestLinkResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 연동하면 어느 회의가 바뀌는가 (APP-492 · V41 이후 건너뛰는 회의는 없다). **아무것도 안 바꾼다.**
 *
 * 연동은 여러 회의에 한 번에 번지고 되돌릴 수 없다. 되돌리기를 안 만들기로 한 근거가
 * 「미리보기로 앞에서 막는다」이므로, **이 조회가 실행만큼 이 이슈의 산출물이다.**
 */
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
