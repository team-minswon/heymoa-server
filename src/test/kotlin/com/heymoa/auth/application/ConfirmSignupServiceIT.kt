package com.heymoa.auth.application

import com.heymoa.auth.application.dto.ConfirmSignupCommand
import com.heymoa.auth.application.exception.ConsumedSignupTicketException
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.Session
import com.heymoa.auth.domain.SignupTicket
import com.heymoa.auth.infra.persistence.AccountJpaRepository
import com.heymoa.auth.infra.persistence.SignupTicketJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import com.ninjasquad.springmockk.MockkBean
import io.mockk.clearMocks
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ConfirmSignupServiceIT(
    private val confirmSignupService: ConfirmSignupService,
    private val signupTicketTokenHandler: SignupTicketTokenHandler,
    private val signupTicketJpaRepository: SignupTicketJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val accountJpaRepository: AccountJpaRepository,
) : AbstractIntegrationTest() {
    @MockkBean
    private lateinit var sessionRepository: SessionRepository

    @BeforeEach
    fun resetSessionRepository() {
        clearMocks(sessionRepository)
    }

    @Test
    fun `가입 확정은 사용자 계정 기본 워크스페이스 OWNER 멤버십과 티켓 소비를 원자적으로 만든다`() {
        val rawToken = "success-signup-ticket"
        saveTicket(rawToken)
        every { sessionRepository.save(any()) } answers { firstArg<Session>() }

        val result = confirmSignupService(command(rawToken))

        assertThat(userJpaRepository.count()).isEqualTo(1)
        assertThat(workspaceJpaRepository.count()).isEqualTo(1)
        assertThat(workspaceMemberJpaRepository.count()).isEqualTo(1)
        assertThat(accountJpaRepository.count()).isEqualTo(1)
        val user = userJpaRepository.findAll().single()
        val workspace = workspaceJpaRepository.findAll().single()
        val member = workspaceMemberJpaRepository.findAll().single()
        assertThat(result.userId).isEqualTo(user.id)
        assertThat(result.defaultWorkspaceId).isEqualTo(workspace.id)
        assertThat(user.defaultWorkspaceId).isEqualTo(workspace.id)
        assertThat(member.userId).isEqualTo(user.id)
        assertThat(member.workspaceId).isEqualTo(workspace.id)
        assertThat(member.role).isEqualTo(WorkspaceMemberRole.OWNER)
        assertThat(signupTicketJpaRepository.findAll().single().consumedAt).isNotNull()
    }

    @Test
    fun `세션 저장 실패 시 가입 데이터와 티켓 소비를 모두 롤백한다`() {
        val rawToken = "rollback-signup-ticket"
        saveTicket(rawToken)
        every { sessionRepository.save(any()) } throws IllegalStateException("세션 저장 실패")

        assertThatThrownBy { confirmSignupService(command(rawToken)) }
            .isInstanceOf(IllegalStateException::class.java)

        assertThat(userJpaRepository.count()).isZero()
        assertThat(workspaceJpaRepository.count()).isZero()
        assertThat(workspaceMemberJpaRepository.count()).isZero()
        assertThat(accountJpaRepository.count()).isZero()
        assertThat(signupTicketJpaRepository.findAll().single().consumedAt).isNull()
    }

    @Test
    fun `같은 티켓의 동시 가입 확정은 정확히 한 번만 성공한다`() {
        val rawToken = "concurrent-signup-ticket"
        saveTicket(rawToken)
        every { sessionRepository.save(any()) } answers { firstArg<Session>() }
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)

        val exceptions = try {
            (1..2).map {
                executor.submit<Throwable?> {
                    barrier.await(5, TimeUnit.SECONDS)
                    runCatching { confirmSignupService(command(rawToken)) }.exceptionOrNull()
                }
            }.map { it.get(10, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }

        assertThat(exceptions.count { it == null }).isEqualTo(1)
        assertThat(exceptions.filterNotNull()).singleElement()
            .isInstanceOf(ConsumedSignupTicketException::class.java)
        assertThat(userJpaRepository.count()).isEqualTo(1)
        assertThat(workspaceJpaRepository.count()).isEqualTo(1)
        assertThat(workspaceMemberJpaRepository.count()).isEqualTo(1)
        assertThat(accountJpaRepository.count()).isEqualTo(1)
    }

    private fun saveTicket(rawToken: String) {
        signupTicketJpaRepository.saveAndFlush(
            SignupTicket.create(
                provider = AccountProvider.GOOGLE,
                providerAccountId = "google-$rawToken",
                email = "$rawToken@example.com",
                name = "Google 이름",
                image = null,
                invitationId = null,
                tokenDigest = signupTicketTokenHandler.digest(rawToken),
                now = Instant.now(),
                ttl = Duration.ofMinutes(10),
            ),
        )
    }

    private fun command(rawToken: String) = ConfirmSignupCommand(
        rawSignupTicket = rawToken,
        name = "가입 사용자",
        ipAddress = "127.0.0.1",
        userAgent = "test-agent",
    )
}
