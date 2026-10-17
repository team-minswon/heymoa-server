package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentProposalQuery
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.domain.Agenda
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.application.ProposalRepository
import com.heymoa.proposal.domain.ProposalCitation
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

class GetAgentProposalPageServiceIT(
    private val service: GetAgentProposalPageService,
    private val headers: GetAgentAgendaPageService,
    private val proposals: ProposalQueryDao,
    private val repository: ProposalRepository,
    private val agendas: AgendaRepository,
    private val fixtures: Fixtures,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)

    @Test
    fun `최신 판과 전체 판을 구분하고 ID와 판 위치로 빠짐없이 이어 읽는다`() {
        val f = fixtures.memberWithNote()
        val first = fixtures.proposals(f.noteId, ProposalKind.DECISION to "처음 결정", ProposalKind.QUESTION to "질문")
        val original = proposals.findAllByProposalId(f.noteId, first.first().proposalId).single()
        repository.saveProposal(original.revise(original.originChangeId, "수정한 결정", "{}"))
        val heads = service(f.noteId, AgentProposalQuery(limit = 10))
        assertThat(heads.proposals.map { it.content }).containsExactlyInAnyOrder("수정한 결정", "질문")
        val found = mutableListOf<ProposalKey>()
        var after: ProposalKey? = null
        do {
            val page = service(f.noteId, AgentProposalQuery(currentOnly = false, after = after, limit = 1))
            found += page.proposals.map { it.key }
            after = page.next
        } while (after != null)
        assertThat(found).hasSize(3).doesNotHaveDuplicates()
        assertThat(found).contains(original.key, original.key.next(), ProposalKey(first.last().proposalId, 1))
    }

    @Test
    fun `안건 소속에서 철회된 명제를 제외하고 다른 노트의 판은 직접 읽지 않는다`() {
        val f = fixtures.memberWithNote()
        val items = fixtures.proposals(f.noteId, ProposalKind.DECISION to "남길 결정", ProposalKind.QUESTION to "철회할 질문")
        val retracted = proposals.findAllByProposalId(f.noteId, items.last().proposalId).single()
        repository.saveProposal(retracted.close(retracted.originChangeId, ProposalCloseReason.RETRACTED, "{}"))
        val agenda = tx.execute {
            agendas.replaceAll(f.noteId, listOf(Agenda(null, f.noteId, "주제", false, items.map { it.proposalId })), 1)
        }!!.single()
        val selected = service(f.noteId, AgentProposalQuery(agendaId = agenda.id))
        assertThat(selected.proposals.map { it.key.proposalId }).containsExactly(items.first().proposalId)
        val foreignNote = requireNotNull(fixtures.noteOnly().id)
        assertThat(
            proposals.revisionsByKeys(
                foreignNote,
                listOf(
                    items.first().let {
                        ProposalKey(it.proposalId, 1)
                    },
                ),
            ),
        ).isEmpty()
    }

    @Test
    fun `같은 전사 줄의 서로 다른 인용 역할도 ID 커서로 빠짐없이 읽는다`() {
        val f = fixtures.memberWithNote()
        val item = fixtures.proposals(f.noteId, ProposalKind.DECISION to "근거 있는 결정").single()
        val key = ProposalKey(item.proposalId, 1)
        val original = proposals.findAllByProposalId(f.noteId, item.proposalId).single()
        val citation = proposals.findCitations(listOf(item.proposalId)).single()
        repository.saveCitationIfAbsent(
            ProposalCitation.of(key, citation.segmentId, CitationRole.REFERENCES, original.originChangeId, "{}"),
        )
        val first = proposals.citationPage(f.noteId, key, null, 1).single()
        val second = proposals.citationPage(f.noteId, key, first.citationId, 1).single()
        assertThat(
            listOf(first.role, second.role),
        ).containsExactlyInAnyOrder(CitationRole.SUPPORTS, CitationRole.REFERENCES)
        assertThat(first.sequence).isEqualTo(second.sequence)
        assertThat(proposals.citationPage(f.noteId, key, second.citationId, 1)).isEmpty()
        assertThat(proposals.citationPage(requireNotNull(fixtures.noteOnly().id), key, null, 10)).isEmpty()
    }

    @Test
    fun `안건 제목 페이지는 소속 명제 전건을 응답에 싣지 않고 이어 읽는다`() {
        val f = fixtures.memberWithNote()
        tx.executeWithoutResult {
            agendas.replaceAll(
                f.noteId,
                (1..3).map {
                    Agenda(null, f.noteId, "주제 $it", false, (1..100).map { "명제 $it" })
                },
                1,
            )
        }
        val first = headers(f.noteId, null, 2)
        val second = headers(f.noteId, first.nextAgendaId, 2)
        assertThat(first.hasMore).isTrue()
        assertThat(second.hasMore).isFalse()
        assertThat((first.agendas + second.agendas).map { it.title }).containsExactlyInAnyOrder("주제 1", "주제 2", "주제 3")
    }
}
