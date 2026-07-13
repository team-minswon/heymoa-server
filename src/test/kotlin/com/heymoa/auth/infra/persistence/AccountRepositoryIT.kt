package com.heymoa.auth.infra.persistence

import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException

class AccountRepositoryIT(
    private val accountJpaRepository: AccountJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `같은 OAuth 제공자와 계정 식별자는 중복 저장할 수 없다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("공용 워크스페이스"))
        val workspaceId = requireNotNull(workspace.id)
        val firstUser = userJpaRepository.saveAndFlush(User("첫 사용자", "first-account@example.com", null, workspaceId))
        val secondUser = userJpaRepository.saveAndFlush(User("둘째 사용자", "second-account@example.com", null, workspaceId))
        accountJpaRepository.saveAndFlush(
            Account(requireNotNull(firstUser.id), AccountProvider.GOOGLE, "duplicated-google-id"),
        )

        assertThatThrownBy {
            accountJpaRepository.saveAndFlush(
                Account(requireNotNull(secondUser.id), AccountProvider.GOOGLE, "duplicated-google-id"),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
