package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.application.MeetingReviewSuggestionHandler
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewItemRecord
import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.project.domain.Project
import com.heymoa.project.domain.ProjectAnalysisOutboxEvent
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.proposal.application.ReadNoteRelationsHandler
import com.heymoa.shared.application.event.MeetingReviewConfirmedEvent
import com.heymoa.shared.domain.ProposalKind
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 회의 확정의 트랜잭션 본체입니다. 같은 요청은 저장한 결과로 수렴하고, 최초 확정은 프로젝트 → 회의 → 검토본 잠금 아래
 * 할 일 승격·기존 할 일 변경·종료할 노드·분석 관계·확정 기록을 한 트랜잭션으로 씁니다. 재확정은 지원하지 않습니다.
 * 경합(직렬화 실패)은 [ApproveMeetingReviewService] 가 트랜잭션 밖에서 받습니다.
 *
 * 프로젝트 지식을 복사하지 않습니다. 할 일이 아닌 포함 항목은 확정되는 순간 그 자체로 지식 노드이고, 이전 회의의
 * 노드는 사람이 검토에서 끝내기(END)로 저장한 것만 현재성을 끝냅니다.
 */
@Component
class ApproveMeetingReviewHandler(
    private val readBasis: ReadMeetingApprovalBasisHandler,
    private val reviews: MeetingReviewRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val suggestions: MeetingReviewSuggestionHandler,
    private val record: RecordMeetingApprovalHandler,
    private val ledger: ReadNoteRelationsHandler,
    private val clock: Clock,
    private val taskChanges: ApplyMeetingTaskChangesHandler,
    private val events: ApplicationEventPublisher,
    private val outbox: OutboxEventRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    operator fun invoke(command: ApproveMeetingReviewCommand): MeetingApprovalResult {
        readBasis.replay(command)?.let { return it }
        val basis = readBasis(command)
        val projectId = requireNotNull(basis.project.id)
        val review = reviews.findByNoteIdForUpdate(command.noteId) ?: throw MeetingReviewNotFoundException()
        val included = basis.review.items.filter { item -> item.isProjectIncluded() }
        val ends = endTargets(projectId, included, basis.relations)
        val result = record(basis.project, review, command.requestId, command.requestedBy, command.requestBody) {
            val now = clock.instant()
            val endpoints = included.associate { item -> item.itemId to promote(basis.project, review, item, it) }
            taskChanges(basis.project, command.noteId, included, basis.relations, it)
            ends.forEach { node ->
                node.end(now, it)
                knowledge.saveNode(node)
            }
            saveRelations(command.noteId, projectId, it, basis.relations, included, endpoints)
        }
        approved(basis.project, command, result.approvalVersion)
        events.publishEvent(MeetingReviewConfirmedEvent(command.noteId))
        log.info(
            "회의 확정 완료: noteId={}, projectId={}, approvalVersion={}, itemCount={}, endedNodeCount={}, relationCount={}",
            command.noteId,
            projectId,
            result.approvalVersion,
            result.items.size,
            ends.count { it.endedByApprovalId == command.requestId },
            result.relationIds.size,
        )
        return result
    }

    /**
     * ai 가 이 프로젝트의 지식·회의록 색인을 따라잡게 승인 사건을 같은 트랜잭션에 남깁니다(APP-1459). 승인이 롤백되면 사건도
     * 없고, 같은 요청의 재생은 위에서 일찍 끝나 두 번 쓰지 않습니다. 식별자와 판·시각만 싣습니다.
     */
    private fun approved(project: Project, command: ApproveMeetingReviewCommand, approvalVersion: Long) {
        val projectId = requireNotNull(project.id)
        val now = clock.instant()
        outbox.save(
            OutboxEvent.of(
                eventType = ProjectAnalysisOutboxEvent.MEETING_REVIEW_APPROVED.name,
                aggregateId = projectId,
                payload = mapOf(
                    "projectId" to projectId,
                    "workspaceId" to project.workspaceId,
                    "noteId" to command.noteId,
                    "approvalVersion" to approvalVersion,
                    "approvedBy" to command.requestedBy,
                    "approvedAt" to now.toString(),
                ),
                now = now,
            ),
        )
    }

    /**
     * 포함된 검토 항목에서 사람이 끝내기(END)로 저장한 노드입니다. 제외된 항목은 노드가 되지 않아 대체할 것이 없습니다.
     * 재분석으로 사라진 제안의 선택은 충돌로 돌려주며, 선택을 지운 뒤 다시 확정할 수 있습니다.
     * 이 프로젝트에 없는 노드는 불변식 위반입니다. 다른 확정이 먼저 끝낸 노드는 [MeetingReviewItemRecord.end] 가 건너뜁니다.
     */
    private fun endTargets(
        projectId: String,
        included: List<MeetingReviewItem>,
        relations: MeetingRelationsResult,
    ): List<MeetingReviewItemRecord> {
        val suggested = suggestions.suggestionsOf(relations, included)
        return included.flatMap { item ->
            val replaced = suggested[item.itemId]?.replacements.orEmpty().map { it.target.itemId }.toSet()
            item.decisions.filter { it.decision == MeetingSuggestionDecision.END }.map { decision ->
                if (decision.targetId !in replaced) throw ProjectKnowledgeConflictException()
                decision.targetId
            }
        }.distinct().map { nodeId ->
            checkNotNull(knowledge.findNode(projectId, nodeId)) { "끝낼 노드가 이 프로젝트에 없습니다: nodeId=$nodeId" }
        }
    }

    /** 할 일 항목은 할 일로 승격해 그 할 일이, 나머지는 검토 항목 자신이 관계 끝점이 됩니다. */
    private fun promote(
        project: Project,
        review: MeetingReview,
        item: MeetingReviewItem,
        approvalId: String,
    ): KnowledgeEndpoint {
        if (item.kind != ProposalKind.ACTION_ITEM) return KnowledgeEndpoint(KnowledgeEndpointKind.NODE, item.itemId)
        val task = knowledge.saveTask(
            ProjectTask.create(requireNotNull(project.id), item.content, assignee = item.assignee, due = item.due),
        )
        // 확정 기록(RecordMeetingApprovalHandler)이 판을 먼저 올린 뒤 이 블록을 부릅니다
        knowledge.saveTaskRevision(ProjectTaskRevision.byApproval(task, approvalId, project.approvalVersion))
        val taskId = requireNotNull(task.id)
        review.linkTask(item.itemId, taskId, task.revision)
        return KnowledgeEndpoint(KnowledgeEndpointKind.TASK, taskId)
    }

    /**
     * 끝점이 풀리는 관계만 저장합니다. 회의 안 관계는 두 끝점이 포함된 검토 항목이어야 하고, 프로젝트 관계는 출발이 포함된 검토 항목이고
     * 도착이 이 프로젝트의 노드나 할 일이어야 합니다. 사람이 뺀 항목에 닿는 관계는 버립니다.
     *
     * 노트에 관계 원장 사건이 있으면, 회의 안 관계는 지금 열린 원장 관계를 판과 무관하게 `proposalId` 로 붙여 이유와 근거 없이
     * 저장합니다. 원장 사건에는 판정 이유가 없고, 값을 지어내지 않습니다. 확정 뒤 원장에 온 사건은 이미 저장한 관계를 바꾸지 않습니다.
     * 원장 사건이 없는 옛 노트는 분석이 제안한(PROPOSED) 관계를 검토 항목이 기억한 원장 판으로 찾습니다.
     */
    private fun saveRelations(
        noteId: String,
        projectId: String,
        approvalId: String,
        result: MeetingRelationsResult,
        included: List<MeetingReviewItem>,
        endpoints: Map<String, KnowledgeEndpoint>,
    ) {
        fun endpoint(reference: MeetingAnalysisReference): KnowledgeEndpoint? = included.singleOrNull {
            it.originalProposalRef == ReviewOriginalProposalRef(reference.proposalId, reference.revision)
        }?.let { endpoints[it.itemId] }

        val fromLedger = ledger.hasEvents(noteId)
        if (fromLedger) {
            fun byProposal(proposalId: String): KnowledgeEndpoint? =
                included.singleOrNull { it.originalProposalRef?.proposalId == proposalId }?.let { endpoints[it.itemId] }

            ledger.open(noteId).forEach { relation ->
                val source = byProposal(relation.source.proposalId) ?: return@forEach
                val target = byProposal(relation.target.proposalId) ?: return@forEach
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
                        reason = null,
                    ),
                )
            }
        }
        val legacy = result.relations.takeUnless { fromLedger }.orEmpty()
        legacy.filter { it.judgment == MeetingRelationJudgment.PROPOSED }.forEach { relation ->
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
