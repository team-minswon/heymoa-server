package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.ScopeOutOfWorkspaceException
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * 경계는 **스트림을 열기 전** 동기 구간에서 강제된다. 여기서 통과한 값이 그대로 턴에 실리므로
 * 조회를 두 번 하지 않는다.
 *
 * 실 DB를 쓰는 이유가 있다 — 「노트는 프로젝트를 거쳐 워크스페이스에 매달린다」는 이 계층이 아니라
 * `ScopeQueryDaoImpl`의 조인이 지키는 규칙이고, 그 조인이 깨지면 남의 워크스페이스 노트가 통과한다.
 * 가짜 DAO로는 그 회귀를 못 잡는다.
 */
class ScopeAccessHandlerIT(private val handler: ScopeAccessHandler, private val fixtures: Fixtures) :
    AbstractIntegrationTest() {
    @Test
    fun `없는 id 와 남의 워크스페이스 id 가 같은 오류다`() {
        val mine = fixtures.memberWithNote()
        val other = fixtures.memberWithNote()

        val missing = assertThrows<ScopeOutOfWorkspaceException> {
            handler.resolveWithin(mine.workspaceId, listOf("없는id13자임"), emptyList())
        }
        val foreign = assertThrows<ScopeOutOfWorkspaceException> {
            handler.resolveWithin(mine.workspaceId, listOf(other.noteId), emptyList())
        }

        assertThat(foreign.message).isEqualTo(missing.message)
    }

    /** 갈라 답하면 존재가 샌다. */
    @Test
    fun `어느 id 가 빠졌는지를 메시지에 안 싣는다`() {
        val mine = fixtures.memberWithNote()
        val other = fixtures.memberWithNote()

        val thrown = assertThrows<ScopeOutOfWorkspaceException> {
            handler.resolveWithin(mine.workspaceId, listOf(other.noteId), emptyList())
        }

        assertThat(thrown.message).doesNotContain(other.noteId)
    }

    @Test
    fun `통과하면 제목까지 채워 돌아온다`() {
        val mine = fixtures.memberWithNote(title = "9월 킥오프")

        val resolved = handler.resolveWithin(mine.workspaceId, listOf(mine.noteId), emptyList())

        assertThat(resolved.single()).isEqualTo(ScopeRef(ScopeRefKind.NOTE, mine.noteId, "9월 킥오프"))
    }

    @Test
    fun `프로젝트도 제목까지 채워 돌아온다`() {
        val mine = fixtures.memberWithNote()

        val resolved = handler.resolveWithin(mine.workspaceId, emptyList(), listOf(mine.projectId))

        assertThat(resolved.single()).isEqualTo(ScopeRef(ScopeRefKind.PROJECT, mine.projectId, mine.project.name))
    }

    /** 노트와 프로젝트를 한 턴에 섞어도 두 축이 서로 안 삼킨다. */
    @Test
    fun `노트와 프로젝트를 같이 보내면 둘 다 돌아온다`() {
        val mine = fixtures.memberWithNote()

        val resolved = handler.resolveWithin(mine.workspaceId, listOf(mine.noteId), listOf(mine.projectId))

        assertThat(resolved.map { it.kind }).containsExactlyInAnyOrder(ScopeRefKind.NOTE, ScopeRefKind.PROJECT)
    }

    @Test
    fun `남의 워크스페이스 프로젝트도 같은 오류로 접힌다`() {
        val mine = fixtures.memberWithNote()
        val other = fixtures.memberWithNote()

        assertThrows<ScopeOutOfWorkspaceException> {
            handler.resolveWithin(mine.workspaceId, emptyList(), listOf(other.projectId))
        }
    }

    @Test
    fun `같은 id 를 두 번 보내도 한 번만 실린다`() {
        val mine = fixtures.memberWithNote()

        val resolved = handler.resolveWithin(mine.workspaceId, listOf(mine.noteId, mine.noteId), emptyList())

        assertThat(resolved).hasSize(1)
    }

    /** 범위 없는 질문도 유효하다 — 어디를 볼지는 ai가 정한다. */
    @Test
    fun `빈 범위는 통과한다`() {
        val mine = fixtures.memberWithNote()

        assertThat(handler.resolveWithin(mine.workspaceId, emptyList(), emptyList())).isEmpty()
    }
}
