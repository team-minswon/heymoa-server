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
import com.heymoa.project.domain.ProjectDecision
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
import java.time.Instant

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
            ends.forEach { target -> end(target, now, it, basis.project.approvalVersion) }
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
            ends.count { it.endedBy(command.requestId) },
            result.relationIds.size,
        )
        return result
    }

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

    private fun endTargets(
        projectId: String,
        included: List<MeetingReviewItem>,
        relations: MeetingRelationsResult,
    ): List<EndTarget> {
        val suggested = suggestions.suggestionsOf(relations, included)
        return included.flatMap { item ->
            val replaced = suggested[item.itemId]?.replacements.orEmpty().map { it.target.itemId }.toSet()
            item.decisions.filter { it.decision == MeetingSuggestionDecision.END }.map { decision ->
                if (decision.targetId !in replaced) throw ProjectKnowledgeConflictException()
                decision.targetId
            }
        }.distinct().map { nodeId ->
            EndTarget(knowledge.findNode(projectId, nodeId), knowledge.findDecision(projectId, nodeId)).also {
                check(it.node != null || it.decision != null) { "끝낼 노드가 이 프로젝트에 없습니다: nodeId=$nodeId" }
            }
        }
    }

    private fun end(target: EndTarget, now: Instant, approvalId: String, approvalVersion: Long) {
        target.node?.let {
            it.end(now, approvalId)
            knowledge.saveNode(it)
        }
        target.decision?.let {
            it.endByApproval(now, approvalId)
            knowledge.saveDecision(it, approvalVersion)
        }
    }

    private data class EndTarget(val node: MeetingReviewItemRecord?, val decision: ProjectDecision?) {
        fun endedBy(approvalId: String) = (node?.endedByApprovalId ?: decision?.end?.approvalId) == approvalId
    }

    private fun hasNode(projectId: String, itemId: String) =
        knowledge.findNode(projectId, itemId) != null || knowledge.findDecision(projectId, itemId) != null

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
        knowledge.saveTaskRevision(ProjectTaskRevision.byApproval(task, approvalId, project.approvalVersion))
        val taskId = requireNotNull(task.id)
        review.linkTask(item.itemId, taskId, task.revision)
        return KnowledgeEndpoint(KnowledgeEndpointKind.TASK, taskId)
    }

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
                KnowledgeEndpoint(KnowledgeEndpointKind.NODE, targetId).takeIf { hasNode(projectId, targetId) }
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
