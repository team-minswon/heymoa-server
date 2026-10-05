package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.infra.oauth.AgentOAuthProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 쓰지 않은 외부 에이전트 클라이언트 등록과 지난 등록 시도를 지운다(APP-885).
 *
 * claude.ai 처럼 연결할 때마다 새로 등록하는 클라이언트가 있어 등록 행이 쌓인다. 등록한 지 [AgentOAuthProperties.unusedClientTtl]
 * 이 지났는데 인가 기록이 하나도 없으면 지운다 — 클라이언트는 보통 등록 직후 몇 분 안에 로그인하고, 지워져도 다시 등록하면
 * 된다. 등록 시도는 상한의 가장 긴 창을 지나면 셀 일이 없다.
 */
@Service
class CleanupUnusedAgentOAuthClientsService(
    private val clientRepository: AgentOAuthClientRepository,
    private val attemptRepository: AgentOAuthRegistrationAttemptRepository,
    private val properties: AgentOAuthProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke() {
        val now = clock.instant()
        val clients = clientRepository.deleteUnusedIssuedBefore(now.minus(properties.unusedClientTtl))
        val window = maxOf(properties.registration.perIpWindow, properties.registration.totalWindow)
        val attempts = attemptRepository.deleteBefore(now.minus(window))
        if (clients > 0 || attempts > 0) {
            log.info("외부 에이전트 클라이언트 정리 완료: clientCount={}, attemptCount={}", clients, attempts)
        }
    }
}
