package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.WorkspaceMemberChangeHandler
import com.heymoa.workspace.application.WorkspaceRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 워크스페이스 ADMIN 이 외부 에이전트 연결을 켜고 끈다(APP-939).
 *
 * **끄면 같은 트랜잭션에서 그 워크스페이스의 회수 안 된 위임을 모두 회수한다** — 누가 맡겼는지, 개인 토큰인지 OAuth 인지
 * 상관없다. 위임 만들기 두 길([CreateAgentDelegationService]·[ApproveAgentOAuthConsentService])이 같은 워크스페이스 잠금
 * 뒤에서 허용 여부를 보므로, 끄기와 겹쳐도 끈 뒤에 회수 안 된 위임이 남지 않는다. 그래서 `/mcp` 요청마다 허용 여부를
 * 다시 보지 않는다.
 *
 * 모델은 영속성 컨텍스트에 붙지 않으므로 잠가 읽은 워크스페이스와 위임을 바꾼 뒤 각각 `save` 한다(APP-999).
 *
 * 켜면 허용 여부만 바꾼다. 회수된 위임은 되살리지 않는다 — 되살리면 ADMIN 이 모르는 사이 예전 연결이 다시 열린다.
 */
@Service
class ChangeWorkspaceAgentAccessService(
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceRepository: WorkspaceRepository,
    private val delegationRepository: AgentDelegationRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, workspaceId: String, allowed: Boolean) {
        val workspace = workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        workspace.changeAgentAccess(allowed)
        workspaceRepository.save(workspace)
        val revokedCount = if (allowed) 0 else revokeAll(workspaceId)
        log.info(
            "외부 에이전트 허용 변경 완료: userId={}, workspaceId={}, allowed={}, count={}",
            userId,
            workspaceId,
            allowed,
            revokedCount,
        )
    }

    private fun revokeAll(workspaceId: String): Int {
        val now = clock.instant()
        val unrevoked = delegationRepository.findUnrevokedByWorkspaceIdForUpdate(workspaceId)
        unrevoked.forEach {
            it.revoke(AgentDelegationRevokeReason.AGENT_ACCESS_DISABLED, now)
            delegationRepository.save(it)
        }
        return unrevoked.size
    }
}
