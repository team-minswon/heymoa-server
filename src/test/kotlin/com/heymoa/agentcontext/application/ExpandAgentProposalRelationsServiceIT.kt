package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentProposalGraphQuery
import com.heymoa.agentcontext.application.exception.AgentQueryItemNotFoundException
import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.project.application.dto.RelationDirection
import com.heymoa.proposal.application.RelationEventRepository
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventDraft
import com.heymoa.proposal.domain.RelationEventType
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ExpandAgentProposalRelationsServiceIT(
    private val service: ExpandAgentProposalRelationsService,
    private val events: RelationEventRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `중간 명제와 순환을 보존하고 두 홉 뒤 목표에서 멈춘다`() {
        val f = fixtures.memberWithNote()
        val keys = fixtures.proposals(
            f.noteId,
            ProposalKind.DECISION to "시작",
            ProposalKind.QUESTION to "중간",
            ProposalKind.ACTION_ITEM to "목표",
        )
            .map { ProposalKey(it.proposalId, 1) }
        val pairs = listOf(keys[0] to keys[1], keys[1] to keys[2], keys[2] to keys[0])
        saveRelations(f.noteId, pairs)
        val result =
            service(
                f.noteId,
                AgentProposalGraphQuery(
                    listOf(keys[0].proposalId),
                    RelationDirection.OUTGOING,
                    hops = 3,
                    targetKind = ProposalKind.ACTION_ITEM,
                ),
            )
        assertThat(result.stopReason).isEqualTo(KnowledgeTraversalStop.TARGET_FOUND)
        assertThat(result.reachedDepth).isEqualTo(2)
        assertThat(result.relations.map { it.hop }).containsExactly(1, 2)
        assertThat(result.proposals.map { it.key }).containsExactlyInAnyOrderElementsOf(keys)
        assertThat(result.matchedProposalIds).containsExactly(keys[2].proposalId)
        val whole =
            service(f.noteId, AgentProposalGraphQuery(listOf(keys[0].proposalId), RelationDirection.OUTGOING, hops = 3))
        assertThat(whole.relations.map { it.relation.event.sequence }).containsExactly(1, 2, 3)
        assertThat(whole.continuations).isEmpty()
    }

    @Test
    fun `한도에 걸린 원본 관계는 순번으로 이어 읽고 다른 노트의 시작점은 거절한다`() {
        val f = fixtures.memberWithNote()
        val keys = fixtures.proposals(
            f.noteId,
            ProposalKind.DECISION to "시작",
            ProposalKind.QUESTION to "하나",
            ProposalKind.QUESTION to "둘",
        )
            .map { ProposalKey(it.proposalId, 1) }
        saveRelations(f.noteId, keys.drop(1).map { keys[0] to it })
        val query = AgentProposalGraphQuery(listOf(keys[0].proposalId), RelationDirection.OUTGOING, limit = 1)
        val first = service(f.noteId, query)
        assertThat(first.stopReason).isEqualTo(KnowledgeTraversalStop.LIMIT)
        val next = service(f.noteId, query.copy(afterSequence = first.continuations.single().afterSequence))
        assertThat(
            first.relations.map {
                it.relation.event.sequence
            } + next.relations.map { it.relation.event.sequence },
        ).containsExactly(1, 2)
        assertThat(next.continuations).isEmpty()
        assertThat(service(f.noteId, query).relations.map { it.relation.event.sequence }).containsExactly(1)
        assertThatThrownBy {
            service(requireNotNull(fixtures.noteOnly().id), query)
        }.isInstanceOf(AgentQueryItemNotFoundException::class.java)
    }
    private fun saveRelations(noteId: String, pairs: List<Pair<ProposalKey, ProposalKey>>) {
        val rows = pairs.mapIndexed { index, (source, target) ->
            val draft = RelationEventDraft(
                RelationEventType.ASSERTED,
                RelationEventActor.AI,
                source,
                target,
                "CAUSES",
                1,
                "원인",
                null,
                null,
            )
            RelationEvent.create(noteId, index + 1L, "cycle-$index", draft)
        }
        events.saveAll(rows)
    }
}
