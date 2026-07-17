package com.heymoa.invitation.infra.persistence

import com.heymoa.invitation.application.WorkspaceInvitationRepository
import com.heymoa.invitation.domain.WorkspaceInvitation
import com.heymoa.invitation.domain.WorkspaceInvitationRole
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.hibernate.exception.ConstraintViolationException
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant

@Transactional
class WorkspaceInvitationRepositoryIT(
    private val repository: WorkspaceInvitationRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val entityManager: EntityManager,
) : AbstractIntegrationTest() {
    private lateinit var workspaceId: String
    private lateinit var inviterUserId: String

    @BeforeEach
    fun setUp() {
        val workspace = workspaceJpaRepository.save(Workspace.create("초대 저장소 테스트"))
        workspaceId = requireNotNull(workspace.id)
        val inviter = userJpaRepository.save(
            User(
                name = "초대자",
                email = "inviter@example.com",
                image = null,
                defaultWorkspaceId = workspaceId,
            ),
        )
        inviterUserId = requireNotNull(inviter.id)
    }

    @Test
    fun `초대를 저장하고 digest로 조회한다`() {
        val saved = repository.save(invitation(digest = "a".repeat(64)))
        entityManager.flush()
        entityManager.clear()

        val found = repository.findByTokenDigest("a".repeat(64))

        assertThat(found?.id).isEqualTo(saved.id)
        assertThat(found?.workspaceId).isEqualTo(workspaceId)
        assertThat(found?.inviteeEmail).isEqualTo("invitee@example.com")
    }

    @Test
    fun `토큰 회전 후 이전 digest로 조회되지 않는다`() {
        val saved = repository.save(invitation(digest = "a".repeat(64)))
        saved.rotateToken(
            newTokenDigest = "b".repeat(64),
            now = Instant.parse("2026-07-18T00:01:00Z"),
            ttl = Duration.ofDays(7),
        )
        entityManager.flush()
        entityManager.clear()

        assertThat(repository.findByTokenDigest("a".repeat(64))).isNull()
        assertThat(repository.findByTokenDigest("b".repeat(64))?.id).isEqualTo(saved.id)
    }

    @Test
    fun `같은 워크스페이스와 이메일의 PENDING 중복은 DB에서 거부한다`() {
        repository.save(invitation(digest = "a".repeat(64)))
        entityManager.flush()

        repository.save(invitation(digest = "b".repeat(64)))

        assertThatThrownBy { entityManager.flush() }
            .isInstanceOf(ConstraintViolationException::class.java)
    }

    private fun invitation(digest: String): WorkspaceInvitation = WorkspaceInvitation.create(
        workspaceId = workspaceId,
        inviterUserId = inviterUserId,
        inviteeEmail = "invitee@example.com",
        role = WorkspaceInvitationRole.MEMBER,
        tokenDigest = digest,
        now = Instant.parse("2026-07-18T00:00:00Z"),
        ttl = Duration.ofDays(7),
    )
}
