package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentDelegationResult
import com.heymoa.agentdelegation.application.dto.CreatedAgentDelegationResult
import com.heymoa.agentdelegation.application.exception.AgentAccessDisabledException
import com.heymoa.agentdelegation.domain.AgentCredential
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.WorkspaceMemberChangeHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class CreateAgentDelegationService(
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val delegationRepository: AgentDelegationRepository,
    private val credentialRepository: AgentCredentialRepository,
    private val tokenCodec: AgentTokenCodec,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(
        userId: String,
        workspaceId: String,
        name: String,
        allowTaskChanges: Boolean = false,
    ): CreatedAgentDelegationResult {
        val workspace = workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireMember(workspaceId, userId)
        if (!workspace.agentAccessAllowed) throw AgentAccessDisabledException()
        val now = clock.instant()
        val delegation = delegationRepository.save(
            AgentDelegation.create(
                userId,
                workspaceId,
                name,
                now,
                AgentCredentialKind.PERSONAL_TOKEN,
                allowTaskChanges,
            ),
        )
        val delegationId = requireNotNull(delegation.id)
        val issued = tokenCodec.issue()
        val credential = credentialRepository.save(
            AgentCredential.personalToken(delegationId, issued.digest, issued.hint),
        )
        log.info(
            "외부 에이전트 위임 생성 완료: userId={}, workspaceId={}, delegationId={}, allowTaskChanges={}",
            userId,
            workspaceId,
            delegationId,
            allowTaskChanges,
        )
        return CreatedAgentDelegationResult(
            delegation = AgentDelegationResult.from(delegation, workspace.name, credential, now),
            token = issued.token,
        )
    }
}
