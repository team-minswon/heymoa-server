package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.ActiveAgentDelegation
import com.heymoa.agentdelegation.domain.AgentCredential
import com.heymoa.agentdelegation.domain.AgentOAuthScopes
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.workspace.application.WorkspaceMemberRepository
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Component
class ResolveAgentDelegationHandler(
    private val credentialRepository: AgentCredentialRepository,
    private val delegationRepository: AgentDelegationRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val tokenCodec: AgentTokenCodec,
    private val oauthAuthorizations: AgentOAuthAuthorizations?,
    private val productEvents: ProductEvents,
) {
    @Transactional(readOnly = true)
    fun resolve(rawToken: String, now: Instant): ActiveAgentDelegation? = when {
        rawToken.startsWith(AgentTokenCodec.OAUTH_PREFIX) -> resolveOAuth(rawToken, now)

        rawToken.startsWith(AgentTokenCodec.PREFIX) ->
            credentialRepository.findByTokenDigest(tokenCodec.digest(rawToken))?.let { activeDelegationOf(it, now) }

        else -> null
    }

    @Transactional(readOnly = true)
    fun resolveByOAuthAuthorization(authorizationId: String, now: Instant): ActiveAgentDelegation? =
        credentialRepository.findByOauthAuthorizationId(authorizationId)?.let { activeDelegationOf(it, now) }

    private fun activeDelegationOf(credential: AgentCredential, now: Instant): ActiveAgentDelegation? {
        val delegation = checkNotNull(delegationRepository.findById(credential.delegationId))
        if (!delegation.isActive(now)) return null
        workspaceMemberRepository.findByWorkspaceIdAndUserId(delegation.workspaceId, delegation.userId) ?: return null
        return ActiveAgentDelegation(
            requireNotNull(delegation.id),
            delegation.userId,
            delegation.workspaceId,
            delegation.allowsTaskChanges,
        )
    }

    private fun resolveOAuth(rawToken: String, now: Instant): ActiveAgentDelegation? {
        val token = oauthAuthorizations?.findActiveAccessToken(rawToken, now) ?: return null
        if (AgentOAuthScopes.READ !in token.scopes) return null
        val credential = credentialRepository.findByOauthAuthorizationId(token.authorizationId) ?: return null
        val delegation = activeDelegationOf(credential, now) ?: return null
        return delegation.copy(
            allowsTaskChanges =
            delegation.allowsTaskChanges && AgentOAuthScopes.WRITE in token.scopes,
        )
    }

    @Transactional
    fun markUsed(delegationId: String, now: Instant): Boolean {
        val delegation = checkNotNull(delegationRepository.findByIdForUpdate(delegationId))
        if (!delegation.isActive(now)) return false
        val first = delegation.lastUsedAt == null
        delegation.touch(now)
        delegationRepository.save(delegation)
        if (first) {
            productEvents.record(
                ProductEvent(ProductEventName.AGENT_FIRST_USED, delegation.userId, delegation.workspaceId),
            )
        }
        return true
    }
}
