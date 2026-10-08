package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.WorkspaceAgentDelegationProjection
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 워크스페이스 ADMIN 이 그 워크스페이스에 살아 있는 외부 에이전트 연결을 본다(APP-940). 누가 맡겼든 다 나온다. */
@Service
class GetWorkspaceAgentDelegationsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val queryDao: AgentDelegationQueryDao,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String): List<WorkspaceAgentDelegationProjection> {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        return queryDao.findActiveByWorkspaceId(workspaceId, clock.instant())
    }
}
