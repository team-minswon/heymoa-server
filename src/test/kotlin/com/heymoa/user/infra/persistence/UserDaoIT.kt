package com.heymoa.user.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.application.UserDao
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class UserDaoIT(
    private val userDao: UserDao,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `사용자 ID로 현재 사용자 정보만 조회한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val target = userJpaRepository.saveAndFlush(
            User(
                "홍길동",
                "target@example.com",
                "https://cdn.heymoa.com/profiles/member.png",
                requireNotNull(workspace.id),
            ),
        )
        userJpaRepository.saveAndFlush(
            User("다른 사용자", "other@example.com", null, requireNotNull(workspace.id)),
        )

        val result = userDao.findCurrentUserInfo(requireNotNull(target.id))

        assertThat(result).isNotNull
        assertThat(result?.userId).isEqualTo(target.id)
        assertThat(result?.name).isEqualTo("홍길동")
        assertThat(result?.email).isEqualTo("target@example.com")
        assertThat(result?.image).isEqualTo("https://cdn.heymoa.com/profiles/member.png")
    }

    @Test
    fun `존재하지 않는 사용자 ID는 조회되지 않는다`() {
        assertThat(userDao.findCurrentUserInfo("0HZX2K7M9Q4AC")).isNull()
    }
}
