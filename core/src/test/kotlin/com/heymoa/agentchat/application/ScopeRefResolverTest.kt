package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ScopeTitleProjection
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * 히스토리 재검증은 **대화 하나에 쿼리 한 벌**이다. 메시지마다 부르면 스무 줄짜리 대화가 마흔 번
 * 조회한다 — 눈에 안 띄고 느려지는 종류라, 호출 횟수를 세는 검사가 그것을 붙든다.
 */
class ScopeRefResolverTest {
    private class CountingDao(private val alive: Map<String, String>) : ScopeQueryDao {
        var noteCalls = 0
        var projectCalls = 0

        override fun findNotesWithin(workspaceId: String, noteIds: Collection<String>): List<ScopeTitleProjection> {
            noteCalls++
            return noteIds.mapNotNull { id -> alive[id]?.let { ScopeTitleProjection(id, it) } }
        }

        override fun findProjectsWithin(
            workspaceId: String,
            projectIds: Collection<String>,
        ): List<ScopeTitleProjection> {
            projectCalls++
            return projectIds.mapNotNull { id -> alive[id]?.let { ScopeTitleProjection(id, it) } }
        }

        override fun findProjectIdsOfNotes(noteIds: Collection<String>): Set<String> = emptySet()
    }

    private fun note(id: String) = ScopeRef(ScopeRefKind.NOTE, id, "저장 당시 제목")

    @Test
    fun `메시지가 몇 줄이든 쿼리는 한 벌이다`() {
        val dao = CountingDao(mapOf("n1" to "킥오프", "n2" to "회고"))
        val batches = List(20) { listOf(note("n1"), note("n2")) }

        ScopeRefResolver(dao).resolveAll("w1", batches)

        assertThat(dao.noteCalls).isEqualTo(1)
        assertThat(dao.projectCalls).isEqualTo(1)
    }

    @Test
    fun `죽은 id 는 제목이 지워진다`() {
        val dao = CountingDao(mapOf("n1" to "킥오프"))

        val resolved = ScopeRefResolver(dao).resolveAll("w1", listOf(listOf(note("n1"), note("삭제된노트"))))

        assertThat(resolved.single()!![0].title).isEqualTo("킥오프")
        assertThat(resolved.single()!![1].title).isNull()
    }

    /** 제목은 **읽을 때** 다시 붙는다 — 저장 당시 값이 아니라 지금 값이다. */
    @Test
    fun `살아 있는 id 의 제목은 지금 값으로 갈린다`() {
        val dao = CountingDao(mapOf("n1" to "이름이 바뀐 회의"))

        val resolved = ScopeRefResolver(dao).resolveAll("w1", listOf(listOf(note("n1"))))

        assertThat(resolved.single()!!.single().title).isEqualTo("이름이 바뀐 회의")
    }

    @Test
    fun `범위 없는 메시지만 있으면 조회를 아예 안 한다`() {
        val dao = CountingDao(emptyMap())

        val resolved = ScopeRefResolver(dao).resolveAll("w1", listOf(null, null))

        assertThat(dao.noteCalls).isZero()
        assertThat(dao.projectCalls).isZero()
        assertThat(resolved).containsExactly(null, null)
    }

    @Test
    fun `범위 있는 줄과 없는 줄이 섞여도 자리를 안 잃는다`() {
        val dao = CountingDao(mapOf("n1" to "킥오프"))

        val resolved = ScopeRefResolver(dao).resolveAll("w1", listOf(null, listOf(note("n1")), null))

        assertThat(resolved).hasSize(3)
        assertThat(resolved[0]).isNull()
        assertThat(resolved[1]!!.single().title).isEqualTo("킥오프")
        assertThat(resolved[2]).isNull()
    }
}
