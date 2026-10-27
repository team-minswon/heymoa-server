package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentMeetingQueryDao
import com.heymoa.agentdelegation.application.dto.AgentNoteScope
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AgentMeetingQueryDaoImplIT(private val dao: AgentMeetingQueryDao, private val fixtures: Fixtures) :
    AbstractIntegrationTest() {
    @Test
    fun `검색 범위는 그 워크스페이스의 노트만이고 프로젝트를 주면 그 프로젝트의 노트만이다`() {
        val workspace = fixtures.workspace()
        val launch = fixtures.project(workspace, "출시")
        val pricing = fixtures.project(workspace, "가격")
        val launchNotes = List(2) { fixtures.note(launch, "출시 회의 $it") }
        val pricingNote = fixtures.note(pricing, "가격 회의")
        fixtures.note(fixtures.project(fixtures.workspace("남의 팀")))

        val whole = dao.findNoteScope(requireNotNull(workspace.id), null)
        val onlyLaunch = dao.findNoteScope(requireNotNull(workspace.id), launch.id)

        assertThat(whole).containsExactlyInAnyOrder(
            *(
                launchNotes.map { AgentNoteScope(requireNotNull(it.id), requireNotNull(launch.id), it.title) } +
                    AgentNoteScope(requireNotNull(pricingNote.id), requireNotNull(pricing.id), pricingNote.title)
                ).toTypedArray(),
        )
        assertThat(onlyLaunch).containsExactlyInAnyOrder(
            *launchNotes.map {
                AgentNoteScope(requireNotNull(it.id), requireNotNull(launch.id), it.title)
            }.toTypedArray(),
        )
    }

    @Test
    fun `다른 워크스페이스의 프로젝트를 주면 비어 있다`() {
        val workspace = fixtures.workspace()
        val foreign = fixtures.project(fixtures.workspace("남의 팀"))
        fixtures.note(foreign)

        assertThat(dao.findNoteScope(requireNotNull(workspace.id), foreign.id)).isEmpty()
    }
}
