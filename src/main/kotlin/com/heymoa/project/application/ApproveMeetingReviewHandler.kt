package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.dto.KnowledgeReferenceType
import com.heymoa.project.application.dto.MeetingApprovalBasis
import com.heymoa.project.application.dto.MeetingApprovalReference
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.application.dto.ProjectApprovalUpdate
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.proposal.domain.ProposalKind
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * 회의 단위 확정의 트랜잭션 본체입니다. 같은 요청은 저장한 결과로 수렴하고, 최초 확정은 프로젝트 → 회의 → 검토본 →
 * 비교 요청 잠금 아래 할 일·노드 종료·관계·승인 기록을 한 트랜잭션으로 씁니다. 재확정은 지원하지 않습니다.
 * 경합(직렬화 실패)은 [ApproveMeetingReviewService] 가 트랜잭션 밖에서 받습니다.
 *
 * 프로젝트 지식을 복사하지 않습니다. 할 일이 아닌 포함 항목은 확정되는 순간 그 자체로 지식 노드이고, 이전 회의의
 * 노드가 바뀌면 그 노드를 고치지 않고 현재성을 끝냅니다 — 대체·보강은 옛 노드를, 재언급은 이번 회의의 노드를 끝냅니다.
 */
@Component
class ApproveMeetingReviewHandler(
    private val readBasis: ReadMeetingApprovalBasisHandler,
    private val reviews: MeetingReviewRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val record: RecordMeetingApprovalHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    operator fun invoke(command: ApproveMeetingReviewCommand): MeetingApprovalResult {
        readBasis.replay(command.basis, command.requestId, command.requestBody)?.let { return it }
        val basis = readBasis(command.basis)
        val review = reviews.findByNoteIdForUpdate(command.basis.noteId) ?: throw MeetingReviewNotFoundException()
        val result = record(
            basis.project,
            review,
            command.basis.approvalVersion,
            command.requestId,
            command.basis.requestedBy,
            command.requestBody,
        ) { approvalId ->
            val approval = Approval(command, basis, review, approvalId, clock.instant())
            approval.applyAdditions()
            approval.applyUpdates()
            approval.applyRelations()
        }
        log.info(
            "회의 승인 완료: noteId={}, projectId={}, approvalVersion={}, items={}, relations={}, evidence={}",
            command.basis.noteId,
            command.basis.projectId,
            result.approvalVersion,
            result.items.size,
            result.relationIds.size,
            result.evidenceIds.size,
        )
        return result
    }

    private inner class Approval(
        private val command: ApproveMeetingReviewCommand,
        basis: MeetingApprovalBasis,
        private val review: MeetingReview,
        private val approvalId: String,
        private val now: Instant,
    ) {
        private val projectId = command.basis.projectId
        private val included: Map<KnowledgeReference, MeetingReviewItem> =
            basis.review.items.filter { it.included }.associateBy { KnowledgeReference(it.itemId, it.revision) }
        private val utterances = basis.source.contents.utterances.map { it.segmentId }.toSet()
        private val resolved = mutableMapOf<KnowledgeReference, KnowledgeReference>()
        private val advanced = mutableMapOf<KnowledgeReference, KnowledgeReference>()
        private val absorbed = mutableSetOf<KnowledgeReference>()
        private val endpoints = mutableMapOf<KnowledgeReference, KnowledgeEndpoint>()
        private val endedHere = mutableSetOf<String>()

        init {
            val decided = command.effects.additions.map { it.source.review } +
                command.effects.updates.flatMap { update -> update.support.map { it.review } }
            if (decided.size != decided.toSet().size || decided.toSet() != included.keys) {
                throw ProjectKnowledgeConflictException()
            }
        }

        fun applyAdditions() = command.effects.additions.forEach { addition ->
            val item = requireNotNull(included[addition.source.review])
            requireUtterances(addition.source.citations)
            if (item.kind == ProposalKind.ACTION_ITEM) {
                val task = knowledge.saveTask(
                    ProjectTask.create(
                        projectId,
                        item.content,
                        assigneeText = addition.assigneeText ?: item.assigneeText,
                        dueText = addition.dueText ?: item.dueText,
                    ),
                )
                knowledge.saveTaskRevision(ProjectTaskRevision.byApproval(task, approvalId))
                val reference = KnowledgeReference(requireNotNull(task.id), task.revision)
                review.linkTask(item.itemId, reference.itemId, reference.revision)
                resolve(addition.source.review, reference, KnowledgeEndpointKind.TASK)
            } else {
                resolve(addition.source.review, addition.source.review, KnowledgeEndpointKind.NODE)
            }
        }

        fun applyUpdates() = command.effects.updates.forEach { update ->
            update.support.forEach { requireUtterances(it.citations) }
            val task = knowledge.findTask(projectId, update.target.itemId)
            if (task != null) updateTask(task, update) else updateNode(update)
        }

        private fun updateTask(task: ProjectTask, update: ProjectApprovalUpdate) {
            val current = task.values()
            val next = current.copy(
                content = update.content ?: current.content,
                current = update.current ?: current.current,
                taskStatus = update.taskStatus ?: current.taskStatus,
                assigneeText = if (update.assignee != null) update.assignee.value else current.assigneeText,
                dueText = if (update.due != null) update.due.value else current.dueText,
            )
            if (task.revise(update.target.revision, next, now, approvalId)) {
                knowledge.saveTaskRevision(ProjectTaskRevision.byApproval(task, approvalId))
                if (!task.current) endRelations(requireNotNull(task.id))
            }
            val revised = KnowledgeReference(requireNotNull(task.id), task.revision)
            advanced[update.target] = revised
            endpoints[revised] = KnowledgeEndpoint(KnowledgeEndpointKind.TASK, revised.itemId)
            update.support.forEach { support ->
                // 할 일 변경에 흡수된 지지 항목은 따로 노드로 남지 않는다. 할 일의 근거로 이어진다.
                review.linkTask(support.review.itemId, revised.itemId, revised.revision)
                if (requireNotNull(included[support.review]).kind != ProposalKind.ACTION_ITEM) endHere(support.review)
                resolved[support.review] = revised
                absorbed += support.review
            }
        }

        private fun updateNode(update: ProjectApprovalUpdate) {
            val node = knowledge.findNode(projectId, update.target.itemId) ?: throw ProjectKnowledgeConflictException()
            if (node.endedAt != null ||
                node.revision != update.target.revision
            ) {
                throw ProjectKnowledgeConflictException()
            }
            if (update.taskStatus != null || update.assignee != null || update.due != null) {
                throw ProjectKnowledgeItemInvalidException()
            }
            if (update.support.any { requireNotNull(included[it.review]).kind == ProposalKind.ACTION_ITEM }) {
                throw ProjectKnowledgeConflictException()
            }
            val changed = update.current == false || (update.content != null && update.content != node.content)
            if (changed) {
                // 대체·보강: 옛 노드를 끝내고 이번 회의의 지지 항목이 후속 노드가 된다.
                node.end(now, approvalId)
                endRelations(node.itemId)
                update.support.forEach { resolve(it.review, it.review, KnowledgeEndpointKind.NODE) }
                update.support.firstOrNull()?.let { advanced[update.target] = it.review }
            } else {
                // 재언급: 옛 노드가 현재로 남고 이번 회의의 지지 항목은 편입 즉시 끝난다.
                update.support.forEach { support ->
                    endHere(support.review)
                    resolved[support.review] = update.target
                    absorbed += support.review
                }
                advanced[update.target] = update.target
            }
        }

        fun applyRelations() = command.relations.forEach { relation ->
            val source = endpoint(relation.source)
            val target = endpoint(relation.target)
            if (source == target) {
                // 지지로 흡수된 검토 항목과 그 대상 사이의 관계(재언급)는 흡수가 이미 기록했다.
                if (relation.source.isAbsorbed() || relation.target.isAbsorbed()) return@forEach
                throw ProjectKnowledgeConflictException()
            }
            requireUtterances(relation.citations)
            if (!knowledge.segmentsInProject(
                    projectId,
                    relation.approvedEvidence,
                ).containsAll(relation.approvedEvidence)
            ) {
                throw ProjectKnowledgeConflictException()
            }
            knowledge.saveRelation(
                KnowledgeRelation.create(
                    projectId, approvalId, endpointOf(source), endpointOf(target), relation.kind, relation.label,
                    relation.definitionVersion, relation.reason, relation.conditions,
                    evidenceSegmentIds = (relation.citations + relation.approvedEvidence).distinct(),
                ),
            )
        }

        private fun resolve(review: KnowledgeReference, to: KnowledgeReference, kind: KnowledgeEndpointKind) {
            resolved[review] = to
            endpoints[to] = KnowledgeEndpoint(kind, to.itemId)
        }

        private fun endHere(reference: KnowledgeReference) {
            review.endItem(reference.itemId, now, approvalId)
            endedHere += reference.itemId
        }

        private fun endRelations(endpointId: String) =
            knowledge.findCurrentRelationsTouching(projectId, endpointId).forEach { it.end(now, approvalId) }

        private fun MeetingApprovalReference.isAbsorbed() =
            type == KnowledgeReferenceType.REVIEW && reference in absorbed

        private fun endpoint(reference: MeetingApprovalReference) = when (reference.type) {
            KnowledgeReferenceType.REVIEW -> resolved[reference.reference]
                ?: throw ProjectKnowledgeConflictException()

            KnowledgeReferenceType.APPROVED -> advanced[reference.reference] ?: reference.reference
        }

        /** 관계 끝점은 현재여야 하고 판이 맞아야 한다. 이번 확정에서 정해진 끝점이 먼저다. */
        private fun endpointOf(reference: KnowledgeReference): KnowledgeEndpoint {
            endpoints[reference]?.let { endpoint ->
                if (endpoint.id in endedHere) throw ProjectKnowledgeConflictException()
                return endpoint
            }
            knowledge.findTask(projectId, reference.itemId)?.let { task ->
                if (!task.current || task.revision != reference.revision) throw ProjectKnowledgeConflictException()
                return KnowledgeEndpoint(KnowledgeEndpointKind.TASK, reference.itemId)
            }
            val node = knowledge.findNode(projectId, reference.itemId) ?: throw ProjectKnowledgeConflictException()
            if (node.endedAt != null || node.revision != reference.revision) throw ProjectKnowledgeConflictException()
            return KnowledgeEndpoint(KnowledgeEndpointKind.NODE, reference.itemId)
        }

        private fun requireUtterances(segmentIds: List<String>) {
            if (!utterances.containsAll(segmentIds)) throw ProjectKnowledgeConflictException()
        }
    }
}
