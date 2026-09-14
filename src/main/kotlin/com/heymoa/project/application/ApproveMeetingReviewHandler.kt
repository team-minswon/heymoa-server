package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.application.event.ProjectKnowledgeChangedEvent
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.project.domain.MeetingApprovalConflictReason
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.proposal.domain.ProposalKind
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * 회의 확정의 트랜잭션 본체입니다. 같은 요청은 저장한 결과로 수렴하고, 최초 확정은 프로젝트 → 회의 → 검토본 잠금 아래
 * 할 일 승격·종료할 노드·분석 관계·확정 기록을 한 트랜잭션으로 씁니다. 재확정은 지원하지 않습니다.
 * 경합(직렬화 실패)은 [ApproveMeetingReviewService] 가 트랜잭션 밖에서 받습니다.
 *
 * 프로젝트 지식을 복사하지 않습니다. 할 일이 아닌 포함 항목은 확정되는 순간 그 자체로 지식 노드이고, 이전 회의의
 * 노드는 사람이 고른 것만 현재성을 끝냅니다.
 */
@Component
class ApproveMeetingReviewHandler(
    private val readBasis: ReadMeetingApprovalBasisHandler,
    private val reviews: MeetingReviewRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val record: RecordMeetingApprovalHandler,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    operator fun invoke(command: ApproveMeetingReviewCommand): MeetingApprovalResult {
        readBasis.replay(command)?.let { return it }
        val basis = readBasis(command)
        val projectId = requireNotNull(basis.project.id)
        val review = reviews.findByNoteIdForUpdate(command.noteId) ?: throw MeetingReviewNotFoundException()
        val result = record(basis.project, review, command.requestId, command.requestedBy, command.requestBody) {
            val now = clock.instant()
            val included = basis.review.items.filter { item -> item.included }
            val endpoints = included.associate { item -> item.itemId to promote(projectId, review, item, it) }
            command.endNodeIds.forEach { nodeId -> end(projectId, nodeId, now, it) }
            saveRelations(projectId, it, basis.relations, included, endpoints)
        }
        // 개념 요약은 승인 사실의 파생 설명이라 확정 조건이 아닙니다. 커밋 뒤 계기가 다시 요청합니다
        events.publishEvent(ProjectKnowledgeChangedEvent(projectId, command.requestedBy))
        log.info(
            "회의 확정 완료: noteId={}, projectId={}, approvalVersion={}, items={}, endedNodes={}, relations={}",
            command.noteId,
            projectId,
            result.approvalVersion,
            result.items.size,
            command.endNodeIds.size,
            result.relationIds.size,
        )
        return result
    }

    /** 할 일 항목은 할 일로 승격해 그 할 일이, 나머지는 검토 항목 자신이 관계 끝점이 됩니다. */
    private fun promote(
        projectId: String,
        review: MeetingReview,
        item: MeetingReviewItem,
        approvalId: String,
    ): KnowledgeEndpoint {
        if (item.kind != ProposalKind.ACTION_ITEM) return KnowledgeEndpoint(KnowledgeEndpointKind.NODE, item.itemId)
        val task = knowledge.saveTask(
            ProjectTask.create(projectId, item.content, assignee = item.assignee, due = item.due),
        )
        knowledge.saveTaskRevision(ProjectTaskRevision.byApproval(task, approvalId))
        val taskId = requireNotNull(task.id)
        review.linkTask(item.itemId, taskId, task.revision)
        return KnowledgeEndpoint(KnowledgeEndpointKind.TASK, taskId)
    }

    private fun end(projectId: String, nodeId: String, at: Instant, approvalId: String) {
        val node = knowledge.findNode(projectId, nodeId)
        if (node == null || node.endedAt != null) {
            throw ProjectKnowledgeConflictException(listOf(MeetingApprovalConflictReason.NODE_NOT_CURRENT))
        }
        node.end(at, approvalId)
    }

    /**
     * 분석이 제안한(PROPOSED) 관계 중 끝점이 풀리는 것만 저장합니다. 회의 안 관계는 두 끝점이 포함된 검토 항목이어야 하고, 프로젝트
     * 관계는 출발이 포함된 검토 항목이고 도착이 이 프로젝트의 노드나 할 일이어야 합니다. 원장 명제 참조는 검토 항목이 기억한 원장 판으로
     * 찾습니다. 사람이 뺐거나 판이 달라진 항목에 닿는 관계는 버립니다.
     */
    private fun saveRelations(
        projectId: String,
        approvalId: String,
        result: MeetingRelationsResult,
        included: List<MeetingReviewItem>,
        endpoints: Map<String, KnowledgeEndpoint>,
    ) {
        fun endpoint(reference: MeetingAnalysisReference): KnowledgeEndpoint? = included.singleOrNull {
            it.originalProposalRef == ReviewOriginalProposalRef(reference.proposalId, reference.revision)
        }?.let { endpoints[it.itemId] }

        result.relations.filter { it.judgment == MeetingRelationJudgment.PROPOSED }.forEach { relation ->
            val source = endpoint(relation.source) ?: return@forEach
            val target = endpoint(relation.target) ?: return@forEach
            if (source == target) return@forEach
            knowledge.saveRelation(
                KnowledgeRelation.create(
                    projectId,
                    approvalId,
                    source,
                    target,
                    relation.kind,
                    relation.label,
                    relation.definitionVersion,
                    relation.reason,
                    evidenceSegmentIds = relation.citations.distinct(),
                ),
            )
        }
        result.projectRelations.filter { it.judgment == MeetingRelationJudgment.PROPOSED }.forEach { relation ->
            val source = endpoint(relation.source) ?: return@forEach
            val targetId = relation.target.itemId
            val target =
                knowledge.findNode(projectId, targetId)?.let { KnowledgeEndpoint(KnowledgeEndpointKind.NODE, targetId) }
                    ?: knowledge.findTask(projectId, targetId)?.let {
                        KnowledgeEndpoint(KnowledgeEndpointKind.TASK, targetId)
                    }
                    ?: return@forEach
            if (source == target) return@forEach
            knowledge.saveRelation(
                KnowledgeRelation.create(
                    projectId,
                    approvalId,
                    source,
                    target,
                    relation.kind,
                    relation.label,
                    relation.definitionVersion,
                    relation.reason,
                    relation.conditions,
                    relation.citations.distinct(),
                ),
            )
        }
    }
}
