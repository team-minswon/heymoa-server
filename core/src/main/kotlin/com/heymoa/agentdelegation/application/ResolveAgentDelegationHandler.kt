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

/**
 * 외부 에이전트가 들고 온 토큰이 지금 살아 있는 위임을 가리키는지 판정하고([resolve]), 받아들인 요청을 사용으로
 * 기록한다([markUsed]). MCP 인증 필터가 요청마다 부른다.
 *
 * 판정과 기록을 나눈 이유: 요청 상한은 판정한 위임으로 세는데, 상한에 걸려 거절된 요청까지 사용으로 세면 429 만
 * 받는 에이전트가 유휴 만료를 계속 미룬다 — 새어 나간 토큰이 상한에 막히면서도 영원히 산다.
 *
 * **토큰을 찾는 길은 둘, 위임 판정은 하나다**(APP-886). 개인 토큰(`hm_`)은 자격 digest 로, OAuth access 토큰(`hmo_`)은
 * SAS 인가 기록(살아 있는 토큰만)에서 자격으로 간다. 그 뒤 회수·유휴 만료·멤버십은 자격 종류와 상관없이 같다.
 * [oauthAuthorizations] 는 OAuth 가 꺼진 환경에 없다 — 그때 `hmo_` 토큰은 모르는 토큰이다.
 */
@Component
class ResolveAgentDelegationHandler(
    private val credentialRepository: AgentCredentialRepository,
    private val delegationRepository: AgentDelegationRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val tokenCodec: AgentTokenCodec,
    private val oauthAuthorizations: AgentOAuthAuthorizations?,
    private val productEvents: ProductEvents,
) {
    /**
     * 거절은 전부 null 이다 — 없는 토큰·회수·만료·멤버 아님을 부르는 쪽이 가르면 응답이 그 차이를 흘린다.
     *
     * 멤버십을 여기서 **다시** 본다. 떠나면 리스너가 위임을 회수하지만, 위임은 새 권한을 만들지 않으므로 그 시점 권한을
     * 직접 확인하는 쪽이 정의에 맞고, 회수가 어떤 이유로 빠져도 여기서 막힌다. 읽기만 하므로 잠그지 않는다.
     */
    @Transactional(readOnly = true)
    fun resolve(rawToken: String, now: Instant): ActiveAgentDelegation? = when {
        rawToken.startsWith(AgentTokenCodec.OAUTH_PREFIX) -> resolveOAuth(rawToken, now)

        rawToken.startsWith(AgentTokenCodec.PREFIX) ->
            credentialRepository.findByTokenDigest(tokenCodec.digest(rawToken))?.let { activeDelegationOf(it, now) }

        else -> null
    }

    /**
     * OAuth 인가 기록이 가리키는 위임을 같은 기준으로 판정한다(APP-887). refresh 갱신은 토큰 원문이 아니라 refresh 로 찾은
     * 인가 기록에서 시작하므로, 회수·유휴 만료·멤버십 판정을 refresh 수명보다 앞세우려고 이 길로 부른다.
     */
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

    /**
     * OAuth 토큰은 위임의 허용에 더해 **그 토큰의 범위**도 본다(APP-1461). 클라이언트가 refresh 로 스스로 좁힌 범위를 서버가
     * 넓히지 않는다. `mcp:read` 가 없는 토큰은 거절한다 — 모든 도구가 읽기를 전제하고, 쓰기 도구도 판을 읽은 뒤에 쓴다.
     * `mcp:read` 만 있는 토큰은 쓰기 연결이어도 쓰지 못한다.
     */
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

    /**
     * 받아들인 요청을 사용으로 센다 — 만료가 뒤로 밀린다([com.heymoa.agentdelegation.domain.AgentDelegation.touch]).
     *
     * **위임 행을 잠그고 쓴다.** 잠그지 않으면 이 기록이 위임을 읽은 뒤 회수가 커밋되고 그다음 이 기록이 커밋될 때 행
     * 전체가 다시 쓰여 회수가 지워진다 — 회수한 토큰이 되살아난다. 잠그면 회수가 이 기록 뒤에 줄 서거나, 먼저 끝난
     * 회수를 이 기록이 읽는다.
     *
     * 그래서 잠근 채 **다시 본다.** [resolve] 와 이 기록 사이에 회수가 커밋됐으면 false 이고 아무것도 쓰지 않는다 —
     * 부르는 쪽은 그 요청을 거절한다. 회수가 이 기록 뒤에 줄 섰다면 이 요청까지는 회수 전의 것이다.
     */
    @Transactional
    fun markUsed(delegationId: String, now: Instant): Boolean {
        val delegation = checkNotNull(delegationRepository.findByIdForUpdate(delegationId))
        if (!delegation.isActive(now)) return false
        // 위임 행을 잠근 채 보므로 동시 요청 둘이 같이 「처음」이 되지 않는다. 매 요청을 보내면 무료 상한을 넘긴다(APP-1071)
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
