package com.heymoa.agentdelegation.application

import com.heymoa.shared.infra.AgentOAuthProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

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
