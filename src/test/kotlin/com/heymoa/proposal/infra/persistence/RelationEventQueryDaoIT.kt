package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.RelationEventQueryDao
import com.heymoa.proposal.application.RelationEventRepository
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventDraft
import com.heymoa.proposal.domain.RelationEventType
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class RelationEventQueryDaoIT(
    private val dao: RelationEventQueryDao,
    private val repository: RelationEventRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `열림 닫힘 재개방과 판정 당시 판을 구분하고 이력도 함께 읽는다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val source = ProposalKey("0HZX2K7M9Q4AC", 1)
        val target = ProposalKey("0HZX2K7M9Q4AD", 2)
        val events = listOf(RelationEventType.ASSERTED, RelationEventType.WITHDRAWN, RelationEventType.ASSERTED)
            .mapIndexed { index, type ->
                RelationEvent.create(
                    noteId,
                    index + 1L,
                    "cycle-$index",
                    RelationEventDraft(type, RelationEventActor.AI, source, target, "CAUSES", 1, "원인", null, null),
                )
            }
        repository.saveAll(events)
        val current = dao.touching(noteId, listOf(source.proposalId), true, false, emptyList(), true, 0, 10)
        assertThat(current.map { it.event.sequence }).containsExactly(3)
        assertThat(current.single().event.target.revision).isEqualTo(2)
        val first = dao.touching(noteId, listOf(source.proposalId), true, false, emptyList(), false, 0, 1).single()
        val next = dao.touching(
            noteId,
            listOf(source.proposalId),
            true,
            false,
            emptyList(),
            false,
            first.event.sequence,
            1,
        ).single()
        assertThat(first.current).isFalse()
        assertThat(next.current).isTrue()
        assertThat(listOf(first.event.sequence, next.event.sequence)).containsExactly(1, 3)
        assertThat(dao.touching(noteId, listOf(source.proposalId), false, true, emptyList(), false, 0, 10)).isEmpty()
        assertThat(
            dao.touching(noteId, listOf(target.proposalId), false, true, listOf("OTHER"), false, 0, 10),
        ).isEmpty()
    }
}
