package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.infra.oauth.AgentOAuthProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * OAuth refresh 갱신의 판단(APP-887). SAS 갱신 처리를 감싸는 쪽이 인가 기록을 잠근 트랜잭션 안에서 부른다.
 *
 * - 갱신 전에 그 인가 기록의 위임이 살아 있는지 본다 — 회수·유휴 만료·멤버십 판정이 refresh 수명보다 앞선다
 * - 교체가 끝나면 옛 refresh 를 「바뀐 refresh」로 남긴다
 * - 현재 refresh 가 아닌 값이 오면, 바뀐 refresh 일 때 재사용으로 보고 그 위임을 회수한다. 바뀐 지
 *   [AgentOAuthProperties.refreshReuseGrace] 안이면 재시도·동시 요청으로 보고 회수하지 않는다
 */
@Component
class AgentOAuthRefreshHandler(
    private val resolveHandler: ResolveAgentDelegationHandler,
    private val storageRepository: AgentOAuthStorageRepository,
    private val credentialRepository: AgentCredentialRepository,
    private val delegationRepository: AgentDelegationRepository,
    private val properties: AgentOAuthProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun isDelegationActive(authorizationId: String, now: Instant): Boolean =
        resolveHandler.resolveByOAuthAuthorization(authorizationId, now) != null

    fun retire(storedRefreshToken: String, authorizationId: String, expiresAt: Instant, now: Instant) {
        storageRepository.retireRefreshToken(RetiredRefreshToken(storedRefreshToken, authorizationId, now, expiresAt))
    }

    /**
     * 현재 refresh 가 아닌 값이 왔다. 모르는 값이면 아무것도 하지 않는다. 바뀐 refresh 면 유예 밖에서 그 위임을 사유
     * [AgentDelegationRevokeReason.REFRESH_TOKEN_REUSED] 로 회수한다 — 이미 회수됐으면 처음 사유를 둔다. 위임 행은 다른
     * 회수와 같이 잠그고 쓴다. 부르는 쪽은 어느 경우든 거절한다.
     */
    fun onStaleRefreshToken(storedRefreshToken: String, now: Instant) {
        val retired = storageRepository.findRetiredRefreshToken(storedRefreshToken) ?: return
        if (now.isBefore(retired.retiredAt.plus(properties.refreshReuseGrace))) {
            log.info(
                "외부 에이전트 OAuth refresh 재시도 거절: authorizationId={}, reason=within_grace",
                retired.authorizationId,
            )
            return
        }
        val delegationId = credentialRepository.findByOauthAuthorizationId(retired.authorizationId)?.delegationId
        delegationId?.let(delegationRepository::findByIdForUpdate)
            ?.revoke(AgentDelegationRevokeReason.REFRESH_TOKEN_REUSED, now)
        log.warn(
            "외부 에이전트 OAuth refresh 재사용 회수: delegationId={}, authorizationId={}, reason=refresh_token_reused",
            delegationId,
            retired.authorizationId,
        )
    }
}
