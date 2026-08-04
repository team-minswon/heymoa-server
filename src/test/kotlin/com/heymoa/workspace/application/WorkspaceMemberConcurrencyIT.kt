package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class WorkspaceMemberConcurrencyIT(
    private val changeWorkspaceMemberRoleService: ChangeWorkspaceMemberRoleService,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `관리자 둘이 서로를 동시에 강등해도 관리자가 한 명은 남는다`() {
        val workspace = fixtures.workspace()
        val first = fixtures.user(workspace)
        fixtures.member(workspace, first, WorkspaceMemberRole.ADMIN)
        val second = fixtures.user(workspace)
        fixtures.member(workspace, second, WorkspaceMemberRole.ADMIN)

        val workspaceId = requireNotNull(workspace.id)
        val firstId = requireNotNull(first.id)
        val secondId = requireNotNull(second.id)

        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val failures = java.util.Collections.synchronizedList(mutableListOf<Throwable>())

        val demote = { actorId: String, targetId: String ->
            Runnable {
                ready.countDown()
                go.await()
                runCatching {
                    changeWorkspaceMemberRoleService(workspaceId, actorId, targetId, WorkspaceMemberRole.MEMBER)
                }.onFailure { failures.add(it) }
            }
        }

        executor.submit(demote(firstId, secondId))
        executor.submit(demote(secondId, firstId))

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue()
        go.countDown()
        try {
            executor.shutdown()
            assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).isTrue()
        } finally {
            executor.shutdown()
        }

        val admins = workspaceMemberJpaRepository.countByWorkspaceIdAndRole(workspaceId, WorkspaceMemberRole.ADMIN)
        assertThat(admins).isEqualTo(1L)
        assertThat(failures).hasSize(1)
        assertThat(failures[0]).isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }
}
