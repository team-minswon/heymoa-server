package com.heymoa.agentchat.application

import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent.Cause
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

/**
 * 워크스페이스를 떠난 사람(나가기·추방·탈퇴 중 나가기)의 그 워크스페이스 대화를 지운다(APP-1415). 남겨 두면 기한 없이 쌓이고 다시
 * 초대받으면 다시 보인다.
 *
 * **동기 리스너다** — 멤버 행을 지운 트랜잭션과 워크스페이스 락 안에서 돈다(워크스페이스 → 멤버 → 대화 순서). 대화 만들기는 멤버 행을
 * `FOR SHARE` 로 읽고([CreateAgentChatService]) 턴 생성은 대화 행을 `FOR KEY SHARE` 로 잡으므로, 떠나는 사이에 새 대화·질문이
 * 끼어들지 못한다. 도는 턴은 커밋 뒤 취소 키로 멈춘다.
 *
 * 워크스페이스 삭제([Cause.WORKSPACE_DELETED])는 건너뛴다 — 멤버 전원의 대화를 삭제 시작 트랜잭션 하나에서 지우지 않고, 기존 단계
 * 분할대로 마지막 걸음이 워크스페이스 전체를 같은 [AgentChatDeletionHandler] 로 지운다. 그때까지 멤버가 없어 아무도 못 연다.
 */
@Component
class DeleteAgentChatsOnMembershipEnded(private val deletion: AgentChatDeletionHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(event: WorkspaceMembershipEndedEvent) {
        if (event.cause == Cause.WORKSPACE_DELETED) return
        val deleted = deletion.delete(AgentChatDeletionTarget.OwnedIn(event.userId, event.workspaceId))
        if (deleted.isEmpty()) return
        log.info(
            "떠난 멤버 에이전트 챗 삭제 완료: workspaceId={}, targetUserId={}, chatCount={}, reason={}",
            event.workspaceId,
            event.userId,
            deleted.size,
            event.cause.name.lowercase(),
        )
    }
}
