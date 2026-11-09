package com.heymoa.auth.application

import com.heymoa.auth.domain.DesktopAuthFlow
import com.heymoa.auth.infra.persistence.DesktopAuthFlowEntity
import com.heymoa.auth.infra.persistence.DesktopAuthFlowJpaRepository
import com.heymoa.auth.infra.persistence.SessionJpaRepository
import com.heymoa.integration.application.CompleteToolConnectionService
import com.heymoa.integration.application.OAuthStateHandler
import com.heymoa.integration.application.exception.InvalidDesktopAuthException
import com.heymoa.integration.infra.OAuthStateCodec
import com.heymoa.integration.integrationProperties
import com.heymoa.integration.presentation.api.IntegrationController
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.shared.infra.DesktopAuthProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.mockk
import io.mockk.verify
import jakarta.servlet.http.Cookie
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DesktopAuthHandlerIT(
    private val handler: DesktopAuthHandler,
    private val repository: DesktopAuthFlowJpaRepository,
    private val fixtures: Fixtures,
    private val sessions: SessionJpaRepository,
    private val transactionManager: PlatformTransactionManager,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    private val state = "s".repeat(43)

    // RFC 7636 Appendix B: expected challenge is independent of production hashing.
    private val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
    private val challenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
    private fun authenticated(): DesktopAuthHandler.BrowserResult {
        val ticket = handler.start(state, challenge)
        handler.launch(ticket)
        return handler.authenticate(ticket, requireNotNull(fixtures.user().id))
    }

    @Test
    fun `시작할 때 받은 언어를 흐름에 남겨 성공과 실패 화면으로 넘긴다`() {
        val ticket = handler.start(state, challenge, language = Language.EN)
        val stored = jdbc.queryForObject(
            "select language from desktop_auth_flows where ticket_hash = ?",
            String::class.java,
            DesktopAuthHandler.hash(ticket),
        )
        assertThat(stored).isEqualTo("en")
        handler.launch(ticket)
        assertThat(handler.authenticate(ticket, requireNotNull(fixtures.user().id)).language).isEqualTo(Language.EN)

        val failed = handler.start("f".repeat(43), challenge, language = Language.EN)
        assertThat(handler.fail(failed)?.language).isEqualTo(Language.EN)
    }

    @Test
    fun `언어 없이 시작한 흐름은 언어가 없다`() {
        assertThat(authenticated().language).isNull()
    }

    @Test
    fun `잘못된 state와 verifier는 정상 code를 소비하지 않는다`() {
        val flow = authenticated()
        assertThatThrownBy { handler.exchange(flow.code!!, "x".repeat(43), verifier, null, null) }
            .isInstanceOf(InvalidDesktopAuthException::class.java)
        assertThatThrownBy { handler.exchange(flow.code!!, state, "x".repeat(43), null, null) }
            .isInstanceOf(InvalidDesktopAuthException::class.java)
        val result = handler.exchange(flow.code!!, state, verifier, null, null)
        assertThat(result.accessToken).isNotBlank()
        assertThat(result.refreshToken).isNotBlank()
        assertThatThrownBy { handler.exchange(flow.code!!, state, verifier, null, null) }
            .isInstanceOf(InvalidDesktopAuthException::class.java)
    }

    @Test
    fun `동시에 같은 code를 교환해도 한 요청만 session을 발급한다`() {
        val flow = authenticated()
        val sessionCount = sessions.count()
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val results = List(2) {
                executor.submit(
                    Callable {
                        ready.countDown()
                        check(start.await(10, TimeUnit.SECONDS)) { "교환 시작 barrier timeout" }
                        runCatching { handler.exchange(flow.code!!, state, verifier, null, null) }
                    },
                )
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            val completed = results.map { it.get(10, TimeUnit.SECONDS) }
            assertThat(completed.count { it.isSuccess }).isEqualTo(1)
            assertThat(completed.single { it.isFailure }.exceptionOrNull())
                .isInstanceOf(InvalidDesktopAuthException::class.java)
            assertThat(sessions.count()).isEqualTo(sessionCount + 1)
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `만료된 ticket과 임의 state는 거부한다`() {
        val ticket = "t".repeat(43)
        repository.saveAndFlush(
            DesktopAuthFlowEntity.from(
                DesktopAuthFlow.create(
                    DesktopAuthHandler.hash(ticket),
                    state,
                    challenge,
                    expiresAt = Instant.EPOCH,
                ),
            ),
        )
        assertThatThrownBy { handler.launch(ticket) }.isInstanceOf(InvalidDesktopAuthException::class.java)
        assertThatThrownBy { handler.start("https://evil.test", challenge) }
            .isInstanceOf(InvalidDesktopAuthException::class.java)
    }

    @Test
    fun `연결 ticket은 앱 계정과 같을 때만 provider 시작을 허용한다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN).id)
        val ticket = handler.start(state, null, userId, requireNotNull(workspace.id), ToolProvider.LINEAR)
        handler.launch(ticket)
        assertThatThrownBy { handler.authenticate(ticket, requireNotNull(fixtures.user().id)) }
            .isInstanceOf(InvalidDesktopAuthException::class.java)
        val result = handler.authenticate(ticket, userId)
        assertThat(result.workspaceId).isEqualTo(workspace.id)
        handler.awaitProvider(ticket, "provider-state")
        assertThat(handler.claimProvider("provider-state", ToolProvider.LINEAR)?.state).isEqualTo(state)
        assertThatThrownBy { handler.claimProvider("provider-state", ToolProvider.LINEAR) }
            .isInstanceOf(InvalidDesktopAuthException::class.java)
    }

    @Test
    fun `만료 flow cleanup은 batch 크기를 넘지 않고 활성 flow를 보존한다`() {
        val active = handler.start(state, challenge)
        val expired = List(2) {
            repository.saveAndFlush(
                DesktopAuthFlowEntity.from(
                    DesktopAuthFlow.create(
                        DesktopAuthHandler.hash("expired-$it"),
                        state,
                        challenge,
                        expiresAt = Instant.EPOCH,
                    ),
                ),
            )
        }
        val boundary = expired.maxOf { it.expiresAt }
        val removed = TransactionTemplate(transactionManager)
            .execute { repository.deleteExpired(boundary, 1) }
        assertThat(removed).isEqualTo(1)
        assertThat(expired.count { repository.existsById(requireNotNull(it.id)) }).isEqualTo(1)
        handler.launch(active)
    }

    @Test
    fun `실제 DB flow가 만료되고 cleanup되어도 서명된 callback은 연결을 저장하지 않는다`() {
        val properties = integrationProperties()
        val states = OAuthStateHandler(
            OAuthStateCodec(properties, Clock.fixed(Instant.parse("2026-10-05T00:00:00Z"), ZoneOffset.UTC)),
        )
        val issued = states.issueDesktop("workspace", "user", ToolProvider.LINEAR)
        val complete = mockk<CompleteToolConnectionService>()
        val controller = IntegrationController(
            mockk(),
            complete,
            mockk(),
            mockk(),
            properties,
            DesktopConnectionAdapter(handler, mockk(relaxed = true)),
            states,
            "https://api.test",
        )
        val flow = DesktopAuthFlow.create(
            DesktopAuthHandler.hash("expired-provider-ticket"),
            state,
            null,
            "workspace",
            ToolProvider.LINEAR.name,
            "user",
            Instant.EPOCH,
        ).apply {
            launch()
            authenticate("user", null)
            awaitProvider(DesktopAuthHandler.hash(issued.state))
        }
        val savedFlow = repository.saveAndFlush(DesktopAuthFlowEntity.from(flow))
        val request = MockHttpServletRequest().apply {
            setCookies(Cookie("integration_desktop_oauth_nonce_LINEAR", issued.nonce))
        }
        val expired = controller.callback("LINEAR", "code", issued.state, null, request)
        assertThat(expired.headers.location.toString()).isEqualTo(properties.webRedirectUri)
        handler.deleteExpired()
        assertThat(repository.existsById(requireNotNull(savedFlow.id))).isFalse()
        val deleted = controller.callback("LINEAR", "code", issued.state, null, request)
        assertThat(deleted.headers.location.toString()).isEqualTo(properties.webRedirectUri)
        verify(exactly = 0) { complete(any(), any(), any()) }
    }

    @Test
    fun `시작 ticket은 한 번만 Google 인증을 시작한다`() {
        val ticket = handler.start(state, challenge)
        handler.launch(ticket)
        assertThatThrownBy { handler.launch(ticket) }.isInstanceOf(InvalidDesktopAuthException::class.java)
    }

    @Test
    fun `다른 worker가 잠근 만료 flow를 기다리지 않고 나머지만 정리한다`() {
        val rows = List(2) { index ->
            repository.saveAndFlush(
                DesktopAuthFlowEntity.from(
                    DesktopAuthFlow.create(
                        DesktopAuthHandler.hash("locked-$index"),
                        state,
                        challenge,
                        expiresAt = Instant.EPOCH,
                    ),
                ),
            )
        }
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val locker = executor.submit(
                Callable {
                    TransactionTemplate(transactionManager).execute {
                        jdbc.queryForObject(
                            "select id from desktop_auth_flows where id = ? for update",
                            String::class.java,
                            rows[0].id,
                        )
                        locked.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                    }
                },
            )
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue()
            val cleanup = executor.submit(Callable { handler.deleteExpired() })
            assertThat(cleanup.get(3, TimeUnit.SECONDS)).isEqualTo(1)
            assertThat(repository.existsById(rows[0].id!!)).isTrue()
            assertThat(repository.existsById(rows[1].id!!)).isFalse()
            release.countDown()
            locker.get(10, TimeUnit.SECONDS)
            assertThat(handler.deleteExpired()).isEqualTo(1)
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `정리는 여러 배치를 커밋하되 실행당 배치 상한을 지키고 backlog를 보고한다`() {
        repeat(5) { index ->
            repository.saveAndFlush(
                DesktopAuthFlowEntity.from(
                    DesktopAuthFlow.create(
                        DesktopAuthHandler.hash("batch-$index"),
                        state,
                        challenge,
                        expiresAt = Instant.EPOCH,
                    ),
                ),
            )
        }
        val properties = DesktopAuthProperties(cleanupBatchSize = 2, cleanupMaxBatches = 2)
        val meters = SimpleMeterRegistry()
        val service = CleanupDesktopAuthService(handler, repository, properties, meters, Clock.systemUTC())
        assertThat(service()).isEqualTo(4)
        assertThat(repository.count()).isEqualTo(1)
        assertThat(meters.get("heymoa.desktop.login.cleanup.deleted").counter().count()).isEqualTo(4.0)
        assertThat(meters.get("heymoa.desktop.login.expired.backlog").gauge().value()).isEqualTo(1.0)
        assertThat(meters.get("heymoa.desktop.login.expired.oldest.seconds").gauge().value()).isPositive()
        assertThat(
            meters.get("heymoa.desktop.login.cleanup.runs").tag("result", "success").counter().count(),
        ).isEqualTo(1.0)
    }
}
