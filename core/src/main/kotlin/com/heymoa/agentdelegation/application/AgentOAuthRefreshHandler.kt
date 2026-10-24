package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.shared.infra.AgentOAuthProperties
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
    private val revocation: AgentDelegationRevocationHandler,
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
     *
     * **요청한 클라이언트가 그 refresh 를 받은 클라이언트일 때만 회수한다.** 다른 등록 클라이언트의 `client_id` 로 남의 바뀐
     * refresh 를 보내 그 연결을 끊게 할 수 있어서다 — 기밀 클라이언트의 비밀을 몰라도 공개 클라이언트 하나만 등록하면 된다.
     * [requestingClientId] 는 인증된 등록 클라이언트의 id(`oauth2_registered_client.id`)다.
     */
    fun onStaleRefreshToken(storedRefreshToken: String, requestingClientId: String, now: Instant) {
        val retired = storageRepository.findRetiredRefreshToken(storedRefreshToken) ?: return
        val credential = credentialRepository.findByOauthAuthorizationId(retired.authorizationId)
        if (credential?.oauthRegisteredClientId != requestingClientId) {
            log.info(
                "외부 에이전트 OAuth refresh 거절: authorizationId={}, reason=client_mismatch",
                retired.authorizationId,
            )
            return
        }
        if (now.isBefore(retired.retiredAt.plus(properties.refreshReuseGrace))) {
            log.info(
                "외부 에이전트 OAuth refresh 재시도 거절: authorizationId={}, reason=within_grace",
                retired.authorizationId,
            )
            return
        }
        val delegationId = credential.delegationId
        delegationRepository.findByIdForUpdate(delegationId)?.let { delegation ->
            revocation.revoke(listOf(delegation), AgentDelegationRevokeReason.REFRESH_TOKEN_REUSED, now)
        }
        log.warn(
            "외부 에이전트 OAuth refresh 재사용 회수: delegationId={}, authorizationId={}, reason=refresh_token_reused",
            delegationId,
            retired.authorizationId,
        )
    }
}
