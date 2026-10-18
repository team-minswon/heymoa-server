package com.heymoa.project.application

import com.heymoa.project.application.dto.AddProjectTermCommand
import com.heymoa.project.application.exception.TermInWorkspaceException
import com.heymoa.project.domain.ProjectTerm
import com.heymoa.shared.application.exception.TermLimitExceededException
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.AddWorkspaceTermService
import com.heymoa.workspace.application.dto.AddWorkspaceTermCommand
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AddProjectTermServiceIT(
    private val add: AddProjectTermService,
    private val get: GetProjectTermsService,
    private val addWorkspaceTerm: AddWorkspaceTermService,
    private val deleteProject: DeleteProjectService,
    private val terms: ProjectTermRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `워크스페이스에 있는 용어는 거절하고 나중에 워크스페이스에 생기면 표시만 한다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.user().also { fixtures.member(workspace, it) }.id)
        val workspaceId = requireNotNull(workspace.id)
        val projectId = requireNotNull(fixtures.project(workspace).id)
        addWorkspaceTerm(AddWorkspaceTermCommand(userId, workspaceId, "HeyMoa"))

        assertThatThrownBy { add(AddProjectTermCommand(userId, workspaceId, projectId, "heymoa")) }
            .isInstanceOf(TermInWorkspaceException::class.java)

        add(AddProjectTermCommand(userId, workspaceId, projectId, "Kafka"))
        addWorkspaceTerm(AddWorkspaceTermCommand(userId, workspaceId, "KAFKA"))

        val listed = get(userId, workspaceId, projectId)
        assertThat(listed.terms.map { it.term to it.inWorkspace }).containsExactly("Kafka" to true)
        assertThat(listed.limit).isEqualTo(ProjectTerm.MAX_COUNT)
    }

    @Test
    fun `프로젝트를 지우면 용어도 함께 사라진다`() {
        val workspace = fixtures.workspace()
        val userId =
            requireNotNull(fixtures.user().also { fixtures.member(workspace, it, WorkspaceMemberRole.ADMIN) }.id)
        val workspaceId = requireNotNull(workspace.id)
        val projectId = requireNotNull(fixtures.project(workspace).id)
        add(AddProjectTermCommand(userId, workspaceId, projectId, "Kafka"))

        deleteProject(userId, workspaceId, projectId)

        assertThat(terms.countByProjectId(projectId)).isZero()
    }

    @Test
    fun `한도 직전에 두 요청이 동시에 들어와도 한도를 넘지 않는다`() {
        val workspace = fixtures.workspace()
        val first = fixtures.user().also { fixtures.member(workspace, it) }
        val second = fixtures.addMember(workspace)
        val workspaceId = requireNotNull(workspace.id)
        val projectId = requireNotNull(fixtures.project(workspace).id)
        repeat(ProjectTerm.MAX_COUNT - 1) { terms.save(ProjectTerm.create(projectId, "용어$it")) }

        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val results = listOf(first to "동시1", second to "동시2").map { (user, term) ->
            pool.submit<Result<Boolean>> {
                start.await()
                runCatching {
                    add(AddProjectTermCommand(requireNotNull(user.id), workspaceId, projectId, term)).created
                }
            }
        }
        start.countDown()
        val outcomes = results.map { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()

        assertThat(outcomes.count { it.isSuccess }).isEqualTo(1)
        assertThat(
            outcomes.mapNotNull {
                it.exceptionOrNull()
            }.single(),
        ).isInstanceOf(TermLimitExceededException::class.java)
        assertThat(terms.countByProjectId(projectId)).isEqualTo(ProjectTerm.MAX_COUNT)
    }
}
