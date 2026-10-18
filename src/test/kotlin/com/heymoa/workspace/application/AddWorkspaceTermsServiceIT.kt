package com.heymoa.workspace.application

import com.heymoa.shared.domain.TermRejectReason
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.dto.AddWorkspaceTermsCommand
import com.heymoa.workspace.domain.WorkspaceTerm
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AddWorkspaceTermsServiceIT(
    private val addAll: AddWorkspaceTermsService,
    private val terms: WorkspaceTermRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `이미 있는 용어와 입력 안 중복과 긴 용어는 건너뛰고 나머지를 넣는다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.user().also { fixtures.member(workspace, it) }.id)
        val workspaceId = requireNotNull(workspace.id)
        terms.save(WorkspaceTerm.create(workspaceId, "Kafka"))

        val result = addAll(
            AddWorkspaceTermsCommand(
                userId,
                workspaceId,
                listOf("kafka", "Redis", "redis", "k8s", "가".repeat(41), " "),
            ),
        )

        assertThat(result.added.map { it.term }).containsExactly("Redis", "k8s")
        assertThat(result.existing.map { it.term }).containsExactly("Kafka")
        assertThat(result.rejected.map { it.reason }).containsExactly(TermRejectReason.TOO_LONG, TermRejectReason.BLANK)
        assertThat(terms.countByWorkspaceId(workspaceId)).isEqualTo(3)
    }

    @Test
    fun `한도 직전에 일괄 추가 두 개가 동시에 들어와도 한도를 넘지 않고 넘친 것은 LIMIT 으로 돌려준다`() {
        val workspace = fixtures.workspace()
        val first = fixtures.user().also { fixtures.member(workspace, it) }
        val second = fixtures.addMember(workspace)
        val workspaceId = requireNotNull(workspace.id)
        repeat(WorkspaceTerm.MAX_COUNT - 5) { terms.save(WorkspaceTerm.create(workspaceId, "용어$it")) }

        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val results = listOf(first to "가", second to "나").map { (user, prefix) ->
            pool.submit<Pair<Int, Int>> {
                start.await()
                val result = addAll(
                    AddWorkspaceTermsCommand(requireNotNull(user.id), workspaceId, (1..5).map { "$prefix$it" }),
                )
                result.added.size to result.rejected.count { it.reason == TermRejectReason.LIMIT }
            }
        }
        start.countDown()
        val outcomes = results.map { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()

        assertThat(outcomes.sumOf { it.first }).isEqualTo(5)
        assertThat(outcomes.sumOf { it.second }).isEqualTo(5)
        assertThat(terms.countByWorkspaceId(workspaceId)).isEqualTo(WorkspaceTerm.MAX_COUNT)
    }

    @Test
    fun `멤버가 아니면 일괄 추가할 수 없다`() {
        val workspace = fixtures.workspace()
        val outsider = requireNotNull(fixtures.user().id)
        val workspaceId = requireNotNull(workspace.id)

        assertThatThrownBy { addAll(AddWorkspaceTermsCommand(outsider, workspaceId, listOf("A"))) }
            .isInstanceOf(Exception::class.java)
        assertThat(terms.countByWorkspaceId(workspaceId)).isZero()
    }
}
