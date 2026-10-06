package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.infra.oauth.AgentOAuthProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 외부 에이전트 OAuth 저장소의 쌓이는 행을 지운다(APP-885·886).
 *
 * - 인가 기록: 동의 전에 멈춘 것과 토큰이(refresh 까지) 모두 끝난 것은 [AgentOAuthProperties.authorizationRetention]
 *   뒤에, 코드가 교환되지 않은 채 만료된 것은 바로(그 위임·자격과 함께) 지운다
 * - 바뀐 refresh(APP-887): 옛 토큰의 원래 만료가 지나면 지운다
 * - 등록 클라이언트: 등록한 지 [AgentOAuthProperties.unusedClientTtl] 이 지났는데 인가 기록도 OAuth 연결도 없으면 지운다.
 *   claude.ai 처럼 연결할 때마다 새로 등록하는 클라이언트가 있어 쌓인다. 지워져도 다시 등록하면 된다
 * - 등록 시도: 상한의 가장 긴 창을 지나면 셀 일이 없다
 *
 * 인가 기록을 먼저 지운다 — 그래야 같은 회차에 기록이 없어진 미사용 등록도 함께 지워진다.
 */
@Service
class CleanupAgentOAuthStorageService(
    private val storageRepository: AgentOAuthStorageRepository,
    private val attemptRepository: AgentOAuthRegistrationAttemptRepository,
    private val properties: AgentOAuthProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke() {
        val now = clock.instant()
        val retainedSince = now.minus(properties.authorizationRetention)
        val abandoned = storageRepository.deleteAbandonedAuthorizations(retainedSince)
        val unexchanged = storageRepository.deleteUnexchangedAuthorizations(now)
        val finished = storageRepository.deleteFinishedAuthorizations(retainedSince)
        val retired = storageRepository.deleteExpiredRetiredRefreshTokens(now)
        val clients = storageRepository.deleteUnusedClientsIssuedBefore(now.minus(properties.unusedClientTtl))
        val window = maxOf(properties.registration.perIpWindow, properties.registration.totalWindow)
        val attempts = attemptRepository.deleteBefore(now.minus(window))
        if (abandoned + unexchanged + finished + retired + clients + attempts > 0) {
            log.info(
                "외부 에이전트 OAuth 저장소 정리 완료: abandonedCount={}, unexchangedCount={}, finishedCount={}, " +
                    "retiredRefreshCount={}, clientCount={}, attemptCount={}",
                abandoned,
                unexchanged,
                finished,
                retired,
                clients,
                attempts,
            )
        }
    }
}
