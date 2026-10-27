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

    /**
     * 위임과 개인 토큰을 만들고 토큰 원문을 이 한 번만 돌려준다.
     *
     * **멤버 확인 전에 워크스페이스를 잠근다.** 멤버 내보내기도 같은 락을 잡고 그 트랜잭션 안에서 위임을 회수한다.
     * 락 없이 확인하면, 확인과 저장 사이에 내보내진 사람의 위임이 회수를 비켜 살아남는다(APP-782 의 연동 저장과 같은 틈).
     * 외부 에이전트 끄기도 같은 락을 잡고 회수하므로, 허용 여부도 락 뒤에 본다(APP-939).
     */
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
