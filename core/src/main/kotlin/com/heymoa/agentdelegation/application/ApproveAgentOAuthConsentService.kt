package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentAccessDisabledException
import com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException
import com.heymoa.agentdelegation.application.exception.AgentOAuthWriteScopeNotRequestedException
import com.heymoa.agentdelegation.domain.AgentCredential
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.agentdelegation.domain.AgentOAuthScopes
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.WorkspaceMemberChangeHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class ApproveAgentOAuthConsentService(
    private val authorizations: AgentOAuthAuthorizations,
    private val storageRepository: AgentOAuthStorageRepository,
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val delegationRepository: AgentDelegationRepository,
    private val credentialRepository: AgentCredentialRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, state: String, workspaceId: String, allowTaskChanges: Boolean = false): String {
        storageRepository.lockAuthorizationByState(state)
        val consent = authorizations.findPendingConsent(state, userId) ?: throw AgentOAuthRequestNotFoundException()
        if (allowTaskChanges &&
            AgentOAuthScopes.WRITE !in consent.scopes
        ) {
            throw AgentOAuthWriteScopeNotRequestedException()
        }
        val workspace = workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireMember(workspaceId, userId)
        if (!workspace.agentAccessAllowed) throw AgentAccessDisabledException()
        val delegation =
            delegationRepository.save(
                AgentDelegation.create(
                    userId,
                    workspaceId,
                    connectionName(consent),
                    clock.instant(),
                    AgentCredentialKind.OAUTH,
                    allowTaskChanges,
                ),
            )
        val delegationId = requireNotNull(delegation.id)
        val redirectUri = authorizations.approve(consent, userId, AgentOAuthScopes.granted(allowTaskChanges))
        credentialRepository.save(
            AgentCredential.oauth(delegationId, consent.registeredClientId, consent.authorizationId),
        )
        log.info(
            "외부 에이전트 OAuth 동의 허락 완료: userId={}, workspaceId={}, delegationId={}, clientId={}, allowTaskChanges={}",
            userId,
            workspaceId,
            delegationId,
            consent.clientId,
            allowTaskChanges,
        )
        return redirectUri
    }

    /** SAS 는 이름 없이 오면 클라이언트 id 로 채우지만 NBSP 같은 유니코드 공백만 담은 이름은 그대로 둡니다. 다듬어 비면 일반 이름을 씁니다. */
    private fun connectionName(consent: PendingAgentOAuthConsent): String =
        consent.clientName.trim().take(AgentDelegation.MAX_NAME_LENGTH).trim().ifEmpty { FALLBACK_NAME }

    private companion object {
        const val FALLBACK_NAME = "외부 에이전트"
    }
}
