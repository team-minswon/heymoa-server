package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginResult
import com.heymoa.auth.domain.DesktopAuthFlow
import com.heymoa.integration.application.exception.InvalidDesktopAuthException
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.shared.infra.DesktopAuthProperties
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.util.Base64

@Component
class DesktopAuthHandler(
    private val repository: DesktopAuthFlowRepository,
    private val properties: DesktopAuthProperties,
    private val clock: Clock,
    private val issueSessionHandler: IssueSessionHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val productEvents: ProductEvents,
) {
    @Transactional
    fun deleteExpired(): Int = repository.deleteExpired(clock.instant(), properties.cleanupBatchSize)

    @Transactional
    fun deleteExpiredBatch(batchSize: Int): Int = repository.deleteExpired(clock.instant(), batchSize)

    @Transactional
    fun start(
        state: String,
        challenge: String?,
        userId: String? = null,
        workspaceId: String? = null,
        provider: ToolProvider? = null,
        language: Language? = null,
    ): String {
        if (!STATE.matches(state) ||
            (challenge != null && !CHALLENGE.matches(challenge))
        ) {
            throw InvalidDesktopAuthException()
        }
        if (workspaceId != null) workspaceAccessHandler.requireAdmin(workspaceId, requireNotNull(userId))
        val ticket = randomSecret()
        repository.save(
            DesktopAuthFlow.create(
                hash(ticket),
                state,
                challenge,
                workspaceId,
                provider?.name,
                userId,
                clock.instant().plus(properties.flowTtl),
                language,
            ),
        )
        return ticket
    }

    @Transactional
    fun launch(ticket: String): Language? {
        val flow = byTicket(ticket)
        flow.requirePhase("STARTED")
        flow.launch()
        repository.save(flow)
        return flow.language
    }

    @Transactional
    fun authenticate(ticket: String, userId: String): BrowserResult {
        val flow = byTicket(ticket)
        flow.requirePhase("LAUNCHED")
        if (flow.workspaceId != null) {
            if (flow.userId != userId) throw InvalidDesktopAuthException()
            workspaceAccessHandler.requireAdmin(requireNotNull(flow.workspaceId), userId)
            flow.authenticate(userId, null)
            repository.save(flow)
            return BrowserResult(
                flow.state,
                null,
                flow.workspaceId,
                ToolProvider.valueOf(requireNotNull(flow.provider)),
                flow.language,
            )
        }
        val code = randomSecret()
        flow.authenticate(userId, hash(code))
        repository.save(flow)
        return BrowserResult(flow.state, code, null, null, flow.language)
    }

    @Transactional
    fun awaitProvider(ticket: String, providerState: String) {
        val flow = byTicket(ticket)
        flow.requirePhase("AUTHENTICATED")
        flow.awaitProvider(hash(providerState))
        repository.save(flow)
    }

    @Transactional
    fun claimProvider(providerState: String, provider: ToolProvider): BrowserResult? {
        val flow = repository.findByProviderStateHashForUpdate(hash(providerState)) ?: return null
        flow.requirePhase("PROVIDER_PENDING")
        if (flow.provider != provider.name) throw InvalidDesktopAuthException()
        flow.consume()
        repository.save(flow)
        return BrowserResult(flow.state, null, flow.workspaceId, provider, flow.language)
    }

    @Transactional
    fun exchange(
        code: String,
        state: String,
        verifier: String,
        ipAddress: String?,
        userAgent: String?,
    ): OAuth2LoginResult {
        val flow = repository.findByCodeHashForUpdate(hash(code)) ?: throw InvalidDesktopAuthException()
        flow.requirePhase("AUTHENTICATED")
        if (!VERIFIER.matches(verifier) || !constantEquals(flow.state, state) ||
            !constantEquals(flow.codeChallenge.orEmpty(), challenge(verifier))
        ) {
            throw InvalidDesktopAuthException()
        }
        flow.consume()
        repository.save(flow)
        val userId = requireNotNull(flow.userId)
        // 데스크톱 앱 안에서 로그인을 마친 순간이다. web 의 `desktop_download_clicked` 다음 단계(APP-1071)
        productEvents.record(ProductEvent(ProductEventName.DESKTOP_LOGIN_COMPLETED, userId))
        return issueSessionHandler.issue(userId, ipAddress, userAgent)
    }

    @Transactional
    fun fail(ticket: String): BrowserResult? {
        val flow = repository.findByTicketHashForUpdate(hash(ticket)) ?: return null
        if (flow.phase == "CONSUMED") return null
        flow.consume()
        repository.save(flow)
        return BrowserResult(
            flow.state,
            null,
            flow.workspaceId,
            flow.provider?.let(ToolProvider::valueOf),
            flow.language,
        )
    }

    private fun byTicket(ticket: String): DesktopAuthFlow =
        repository.findByTicketHashForUpdate(hash(ticket)) ?: throw InvalidDesktopAuthException()
    private fun DesktopAuthFlow.requirePhase(expected: String) {
        if (phase != expected || expiresAt <= clock.instant()) throw InvalidDesktopAuthException()
    }
    private fun randomSecret(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(
        ByteArray(32).also {
            SecureRandom().nextBytes(it)
        },
    )
    private fun constantEquals(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    data class BrowserResult(
        val state: String,
        val code: String?,
        val workspaceId: String?,
        val provider: ToolProvider?,
        /** 인증 완료 화면을 그릴 언어. 흐름에 없으면 null(한국어) */
        val language: Language? = null,
    )
    companion object {
        private val STATE = Regex("[A-Za-z0-9_-]{32,128}")
        private val CHALLENGE = Regex("[A-Za-z0-9_-]{43}")
        private val VERIFIER = Regex("[A-Za-z0-9._~-]{43,128}")
        fun hash(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") {
                "%02x".format(it)
            }
        fun challenge(value: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray()),
        )
    }
}
