package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentKnowledgeSourceQuery
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.agentcontext.application.exception.AgentQueryItemNotFoundException
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.domain.Agenda
import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.project.application.UpdateProjectTaskService
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.application.ProposalRepository
import com.heymoa.proposal.domain.ProposalCitation
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

class GetAgentQuerySourcesServiceIT(
    private val raw: GetAgentProposalSourceService,
    private val approved: GetAgentKnowledgeSourceService,
    private val proposals: ProposalQueryDao,
    private val proposalRepository: ProposalRepository,
    private val reviews: MeetingReviewRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val queries: ProjectKnowledgeQueryDao,
    private val agendas: AgendaRepository,
    private val segments: TranscriptSegmentRepository,
    private val updateTask: UpdateProjectTaskService,
    private val fixtures: Fixtures,
    private val deleteNote: com.heymoa.note.application.DeleteNoteService,
    transactions: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactions)

    @Test
    fun `알려진 명제 판의 인용과 안건을 별도 위치로 이어 읽는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val key = fixtures.proposals(f.noteId, ProposalKind.DECISION to "결정").single()
        val original = proposals.findAllByProposalId(f.noteId, key.proposalId).single()
        val citation = proposals.findCitations(listOf(key.proposalId)).single()
        proposalRepository.saveCitationIfAbsent(
            ProposalCitation.of(
                original.key,
                citation.segmentId,
                CitationRole.REFERENCES,
                original.originChangeId,
                "{}",
            ),
        )
        tx.executeWithoutResult {
            agendas.replaceAll(
                f.noteId,
                listOf(
                    Agenda(null, f.noteId, "안건 1", false, listOf(key.proposalId)),
                    Agenda(null, f.noteId, "안건 2", false, listOf(key.proposalId)),
                ),
                1,
            )
        }
        val first = raw(f.noteId, key.proposalId, 1, null, 1, null, 1)
        assertThat(first.proposal.key).isEqualTo(original.key)
        assertThat(first.hasMoreEvidence).isTrue()
        assertThat(first.hasMoreAgendas).isTrue()
        val next = raw(f.noteId, key.proposalId, 1, first.nextCitationId, 1, first.nextAgendaId, 1)
        assertThat(next.hasMoreEvidence).isFalse()
        assertThat(next.hasMoreAgendas).isFalse()
        assertThat(first.citations.map { it.role } + next.citations.map { it.role })
            .containsExactlyInAnyOrder(CitationRole.SUPPORTS, CitationRole.REFERENCES)
        assertThat(
            first.agendas.map {
                it.agendaId
            } + next.agendas.map { it.agendaId },
        ).doesNotHaveDuplicates().hasSize(2)
        assertThatThrownBy { raw(requireNotNull(fixtures.noteOnly().id), key.proposalId, 1, null, 1, null, 1) }
            .isInstanceOf(AgentQueryItemNotFoundException::class.java)
    }

    @Test
    fun `천 건이 넘는 인용도 관계 페이지와 독립적으로 누락 중복 없이 제한 조회한다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val approval = fixtures.meetingApproval(f)
        val session = requireNotNull(fixtures.session(f.noteId).id)
        val proof = (1L..1001L).map { sequence ->
            requireNotNull(
                segments.save(
                    TranscriptSegment.create(
                        session,
                        f.noteId,
                        sequence,
                        "근거 $sequence",
                        sequence,
                        sequence + 1,
                    ),
                ).id,
            )
        }.sorted()
        val item = MeetingReviewItem(
            TSID.Factory.getTsid().toString(),
            1,
            ProposalKind.DECISION,
            "승인 결정",
            true,
            proof.map { ReviewCitation(it, CitationRole.SUPPORTS) },
            null,
            null,
            projectSelected = true,
        )
        val target = item.copy(itemId = TSID.Factory.getTsid().toString(), content = "연결 대상", citations = emptyList())
        reviews.save(MeetingReview.create(f.noteId, listOf(item, target)).apply { approve(approval.id) })
        knowledge.saveRelation(
            KnowledgeRelation.create(
                f.projectId, requireNotNull(approval.id), KnowledgeEndpoint(KnowledgeEndpointKind.NODE, item.itemId),
                KnowledgeEndpoint(KnowledgeEndpointKind.NODE, target.itemId), "CAUSES", "원인", 1, null,
                evidenceSegmentIds = listOf(proof.first(), proof.last()),
            ),
        )
        var after: String? = null
        val seen = mutableListOf<String>()
        var version: Long? = null
        do {
            val page =
                approved(
                    f.projectId,
                    item.itemId,
                    null,
                    AgentKnowledgeSourceQuery(approvalVersion = version, afterEvidenceId = after, evidenceLimit = 100),
                )
            assertThat(page.evidence.items.size).isLessThanOrEqualTo(100)
            assertThat(page.item.evidence).isEmpty()
            assertThat(page.origins.items.single().noteId).isEqualTo(f.noteId)
            seen += page.evidence.items.map { it.segmentId }
            version = page.approvalVersion
            after = page.evidence.nextAfterId
        } while (after != null)
        assertThat(seen).containsExactlyElementsOf(proof)
    }

    @Test
    fun `직접 근거와 관계 근거 위치는 읽되 다른 항목과 카드 밖 위치는 거절한다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val approval = fixtures.meetingApproval(f)
        val session = requireNotNull(fixtures.session(f.noteId).id)
        val proof = (1L..3L).map { sequence ->
            requireNotNull(
                segments.save(TranscriptSegment.create(session, f.noteId, sequence, "근거 $sequence", 0, 1)).id,
            )
        }
        val items = proof.map { segmentId ->
            MeetingReviewItem(
                TSID.Factory.getTsid().toString(),
                1,
                ProposalKind.DECISION,
                "결정 $segmentId",
                true,
                listOf(ReviewCitation(segmentId, CitationRole.SUPPORTS)),
                null,
                null,
                projectSelected = true,
            )
        }
        reviews.save(MeetingReview.create(f.noteId, items).apply { approve(approval.id) })
        val itemId = items[0].itemId
        knowledge.saveRelation(
            KnowledgeRelation.create(
                f.projectId, requireNotNull(approval.id), KnowledgeEndpoint(KnowledgeEndpointKind.NODE, itemId),
                KnowledgeEndpoint(KnowledgeEndpointKind.NODE, items[1].itemId), "CAUSES", "원인", 1, null,
                evidenceSegmentIds = listOf(proof[1]),
            ),
        )
        val allowed = setOf(f.noteId)
        val first = approved(f.projectId, itemId, allowed, AgentKnowledgeSourceQuery(evidenceLimit = 1))
        assertThat(first.evidence.items.map { it.id }).containsExactly(proof[0])
        assertThatThrownBy {
            approved(f.projectId, itemId, allowed, AgentKnowledgeSourceQuery(afterEvidenceId = proof[0]))
        }.isInstanceOf(AgentQueryInvalidException::class.java)
        val second = approved(
            f.projectId,
            itemId,
            allowed,
            AgentKnowledgeSourceQuery(
                approvalVersion = first.approvalVersion,
                afterEvidenceId = proof[0],
                evidenceLimit = 1,
            ),
        )
        assertThat(second.evidence.items.map { it.id }).containsExactly(proof[1])
        assertThat(
            approved(
                f.projectId,
                itemId,
                allowed,
                AgentKnowledgeSourceQuery(approvalVersion = first.approvalVersion, afterEvidenceId = proof[1]),
            )
                .evidence.items,
        ).isEmpty()
        assertThatThrownBy {
            approved(
                f.projectId,
                itemId,
                allowed,
                AgentKnowledgeSourceQuery(approvalVersion = first.approvalVersion, afterEvidenceId = proof[2]),
            )
        }.isInstanceOf(ProjectKnowledgePageInvalidException::class.java)

        val outsideNote = fixtures.note(f.project)
        val outside = fixtures.approvedNodes(f, ProposalKind.DECISION to "카드 밖 결정", note = outsideNote).single()
        val outsideRelation = fixtures.knowledgeRelation(
            f.projectId,
            approval.id,
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, itemId),
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, outside.itemId),
        )
        assertThat(queries.relationOfItemExists(f.projectId, itemId, requireNotNull(outsideRelation.id), null)).isTrue()
        assertThatThrownBy {
            approved(
                f.projectId,
                itemId,
                allowed,
                AgentKnowledgeSourceQuery(
                    approvalVersion = first.approvalVersion,
                    afterRelationId = outsideRelation.id,
                ),
            )
        }.isInstanceOf(ProjectKnowledgePageInvalidException::class.java)
        assertThat(queries.evidenceOfItemExists(f.projectId, itemId, proof[1], emptySet())).isFalse()
    }

    @Test
    fun `할 일의 지정한 과거 판을 읽고 노트 카드 밖 출처는 싣지 않는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val task = fixtures.task(f.projectId, "과거 내용")
        val taskId = requireNotNull(task.id)
        updateTask(
            UpdateProjectTaskCommand(
                f.userId, f.workspaceId, f.projectId, taskId, 1, "최신 내용", KnowledgeTaskStatus.OPEN, null, null,
            ),
        )
        val historical = approved(f.projectId, taskId, setOf(f.noteId), AgentKnowledgeSourceQuery(revision = 1))
        assertThat(historical.item.reference.revision).isEqualTo(1)
        assertThat(historical.item.content).isEqualTo("과거 내용")
        assertThat(historical.item.current).isFalse()
        val otherNote = fixtures.note(f.project)
        val outside = fixtures.approvedNodes(f, ProposalKind.DECISION to "밖의 원문", note = otherNote).single()
        assertThatThrownBy { approved(f.projectId, outside.itemId, setOf(f.noteId), AgentKnowledgeSourceQuery()) }
            .isInstanceOf(AgentQueryItemNotFoundException::class.java)
        assertThat(historical.origins.items).isEmpty()
    }

    @Test
    fun `출처 회의를 삭제해도 승인 항목의 출처 판을 null 회의로 조회한다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val item = fixtures.approvedNodes(f, ProposalKind.DECISION to "보존할 승인 결정").single()
        deleteNote(f.userId, f.noteId)
        val result = approved(f.projectId, item.itemId, null, AgentKnowledgeSourceQuery())
        assertThat(result.origins.items.single().content).isEqualTo("보존할 승인 결정")
        assertThat(result.origins.items.single().noteId).isNull()
        assertThat(result.origins.items.single().noteTitle).isNull()
        assertThat(queries.sourcePage(f.projectId, item.itemId, setOf(f.noteId), null, 10)).isEmpty()
    }
}
