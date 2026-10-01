package com.heymoa.integration.application

import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

/**
 * 워크스페이스를 떠난 사람이 연결해 둔 연동을 거둔다 (APP-782).
 *
 * 연동 토큰은 연결한 ADMIN 의 OAuth 계정 것이다. 남겨 두면 워크스페이스가 떠난 사람의 이름으로 Linear·GitHub 에
 * 계속 쓴다. 떠난 본인은 해제할 권한(ADMIN)도 없다.
 *
 * **동기 리스너다** — 멤버 행을 지운 트랜잭션과 워크스페이스 락 안에서 돈다. 커밋 뒤(`AFTER_COMMIT`)로 미루면
 * 그 사이에 끝난 OAuth 콜백이 다시 저장할 틈이 생긴다. 반대쪽 틈은 [PersistToolConnectionHandler] 가 같은 락을 잡아 막는다.
 */
@Component
class RevokeToolConnectionsOnMembershipEnded(private val repository: ToolConnectionRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(event: WorkspaceMembershipEndedEvent) {
        repository.deleteByWorkspaceIdAndConnectedByUserId(event.workspaceId, event.userId).forEach { provider ->
            log.info(
                "떠난 멤버의 도구 연동 해제: workspaceId={}, provider={}, connectedByUserId={}, cause={}",
                event.workspaceId,
                provider,
                event.userId,
                event.cause.name.lowercase(),
            )
        }
    }
}
