package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class ProjectKnowledgeRepositoryImplIT(
    private val knowledge: ProjectKnowledgeRepository,
    private val fixtures: Fixtures,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `고친 할 일은 저장해야 판과 값이 반영된다`() {
        val f = fixtures.memberWithNote()
        val taskId = requireNotNull(fixtures.task(f.projectId, "원래 내용").id)
        val task = requireNotNull(knowledge.findTask(f.projectId, taskId))

        task.revise(1, task.values().copy(content = "고친 내용"))
        assertThat(knowledge.findTask(f.projectId, taskId)?.content).isEqualTo("원래 내용")
        knowledge.saveTask(task)

        val read = requireNotNull(knowledge.findTask(f.projectId, taskId))
        assertThat(read.content).isEqualTo("고친 내용")
        assertThat(read.revision).isEqualTo(2)
    }

    @Test
    fun `닫은 관계는 저장해야 반영되고 닫히면 열린 원장 관계에서 빠진다`() {
        val f = fixtures.memberWithNote()
        val approval = fixtures.meetingApproval(f)
        val nodes = fixtures.approvedNodes(
            f,
            ProposalKind.DECISION to "결정 1",
            ProposalKind.DECISION to "결정 2",
            approval = approval,
        )
        val source = KnowledgeEndpoint(KnowledgeEndpointKind.NODE, nodes[0].itemId)
        val target = KnowledgeEndpoint(KnowledgeEndpointKind.NODE, nodes[1].itemId)
        val saved = knowledge.saveRelation(
            KnowledgeRelation.create(f.projectId, approval.id, source, target, "SUPPORTS", "뒷받침", 1, reason = null),
        )
        assertThat(saved.id).isNotNull()

        val open = knowledge.findOpenLedgerRelations(approval.id, source, target, "SUPPORTS").single()
        open.end(Instant.parse("2026-10-08T00:00:00Z"))
        assertThat(knowledge.findOpenLedgerRelations(approval.id, source, target, "SUPPORTS")).hasSize(1)
        knowledge.saveRelation(open)

        assertThat(knowledge.findOpenLedgerRelations(approval.id, source, target, "SUPPORTS")).isEmpty()
    }

    @Test
    fun `노드 종료 저장과 할 일 저장은 서로의 열을 덮지 않는다`() {
        val f = fixtures.memberWithNote()
        val approval = fixtures.meetingApproval(f)
        val nodeId = fixtures.approvedNodes(f, ProposalKind.DECISION to "결정", approval = approval).single().itemId
        val taskId = requireNotNull(fixtures.task(f.projectId, "원래 내용", approvalId = approval.id).id)
        val node = requireNotNull(knowledge.findNode(f.projectId, nodeId))
        val task = requireNotNull(knowledge.findTask(f.projectId, taskId))

        node.end(Instant.parse("2026-10-08T00:00:00Z"), approval.id)
        task.revise(1, task.values().copy(content = "고친 내용"))
        knowledge.saveTask(task)
        // 노드 종료는 읽은 엔티티에 옮기는 것이라 트랜잭션 안에서 저장한다(서비스는 늘 그렇다)
        TransactionTemplate(transactionManager).executeWithoutResult { knowledge.saveNode(node) }

        assertThat(requireNotNull(knowledge.findNode(f.projectId, nodeId)).endedByApprovalId).isEqualTo(approval.id)
        assertThat(requireNotNull(knowledge.findTask(f.projectId, taskId)).content).isEqualTo("고친 내용")
    }
}
