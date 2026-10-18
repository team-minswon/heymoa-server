package com.heymoa.workspace.application

import com.heymoa.shared.application.exception.TermLimitExceededException
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.dto.AddWorkspaceTermCommand
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.domain.WorkspaceTerm
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AddWorkspaceTermServiceIT(
    private val add: AddWorkspaceTermService,
    private val get: GetWorkspaceTermsService,
    private val delete: DeleteWorkspaceTermService,
    private val terms: WorkspaceTermRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `대소문자만 다른 용어는 한 항목이고 두 번째 요청은 그 항목을 돌려준다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.user().also { fixtures.member(workspace, it) }.id)
        val workspaceId = requireNotNull(workspace.id)

        val first = add(AddWorkspaceTermCommand(userId, workspaceId, "  HeyMoa\n"))
        val second = add(AddWorkspaceTermCommand(userId, workspaceId, "heymoa"))

        assertThat(first.created).isTrue()
        assertThat(first.term.term).isEqualTo("HeyMoa")
        assertThat(second.created).isFalse()
        assertThat(second.term.termId).isEqualTo(first.term.termId)
        assertThat(get(userId, workspaceId).terms.map { it.term }).containsExactly("HeyMoa")
    }

    @Test
    fun `지운 용어를 다시 지워도 성공이고 다른 워크스페이스의 용어는 지우지 않는다`() {
        val a = fixtures.workspace("가")
        val b = fixtures.workspace("나")
        val userId = requireNotNull(
            fixtures.user().also {
                fixtures.member(a, it)
                fixtures.member(b, it)
            }.id,
        )
        val termOfB = add(AddWorkspaceTermCommand(userId, requireNotNull(b.id), "Kafka")).term.termId

        delete(userId, requireNotNull(a.id), termOfB)
        delete(userId, requireNotNull(a.id), "0000000000000")

        assertThat(terms.findAllByWorkspaceId(requireNotNull(b.id)).map { it.id }).containsExactly(termOfB)
        delete(userId, requireNotNull(b.id), termOfB)
        delete(userId, requireNotNull(b.id), termOfB)
        assertThat(terms.countByWorkspaceId(requireNotNull(b.id))).isZero()
    }

    @Test
    fun `한도 직전에 두 요청이 동시에 들어와도 한도를 넘지 않는다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user().also { fixtures.member(workspace, it, WorkspaceMemberRole.ADMIN) }
        val other = fixtures.addMember(workspace)
        val workspaceId = requireNotNull(workspace.id)
        repeat(WorkspaceTerm.MAX_COUNT - 1) { terms.save(WorkspaceTerm.create(workspaceId, "용어$it")) }

        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val results = listOf(admin to "동시1", other to "동시2").map { (user, term) ->
            pool.submit<Result<Boolean>> {
                start.await()
                runCatching { add(AddWorkspaceTermCommand(requireNotNull(user.id), workspaceId, term)).created }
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
        assertThat(terms.countByWorkspaceId(workspaceId)).isEqualTo(WorkspaceTerm.MAX_COUNT)
    }

    @Test
    fun `같은 용어를 동시에 지워도 둘 다 성공한다`() {
        val workspace = fixtures.workspace()
        val user = fixtures.user().also { fixtures.member(workspace, it) }
        val workspaceId = requireNotNull(workspace.id)
        val userId = requireNotNull(user.id)
        val termId = add(AddWorkspaceTermCommand(userId, workspaceId, "Kafka")).term.termId

        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val results = List(2) {
            pool.submit<Result<Unit>> {
                start.await()
                runCatching { delete(userId, workspaceId, termId) }
            }
        }
        start.countDown()
        val outcomes = results.map { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()

        assertThat(outcomes.map { it.exceptionOrNull() }).containsOnlyNulls()
        assertThat(terms.countByWorkspaceId(workspaceId)).isZero()
    }
}
