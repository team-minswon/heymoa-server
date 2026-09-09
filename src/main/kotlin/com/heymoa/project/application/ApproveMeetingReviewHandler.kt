package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.dto.KnowledgeReferenceType
import com.heymoa.project.application.dto.MeetingApprovalBasis
import com.heymoa.project.application.dto.MeetingApprovalReference
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.application.dto.ProjectApprovalSupport
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.ApprovedKnowledgeEvidence
import com.heymoa.project.domain.ApprovedKnowledgeItem
import com.heymoa.project.domain.ApprovedKnowledgeItemRevision
import com.heymoa.project.domain.ApprovedKnowledgeRelation
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.domain.MeetingApproval
import com.heymoa.project.domain.MeetingApprovedItem
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.ProposalKind
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/**
 * 회의 단위 확정의 트랜잭션 본체입니다. 같은 요청은 저장한 결과로 수렴하고, 최초 확정은 프로젝트 → 회의 → 검토본 →
 * 비교 요청 잠금 아래 근거·항목·효과·관계·승인 기록을 한 트랜잭션으로 씁니다. 재확정은 지원하지 않습니다.
 * 경합(직렬화 실패)은 [ApproveMeetingReviewService] 가 트랜잭션 밖에서 받습니다.
 */
@Component
class ApproveMeetingReviewHandler(
    private val readBasis: ReadMeetingApprovalBasisHandler,
    private val reviews: MeetingReviewRepository,
    private val knowledge: ApprovedKnowledgeRepository,
    private val writeItem: WriteApprovedKnowledgeItemHandler,
    private val writeRelation: WriteApprovedKnowledgeRelationHandler,
    private val record: RecordMeetingApprovalHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    operator fun invoke(command: ApproveMeetingReviewCommand): MeetingApprovalResult {
        readBasis.replay(command.basis, command.requestId, command.requestBody)?.let { return it }
        val basis = readBasis(command.basis)
        val recorded = record.open(
            basis.project,
            command.basis.approvalVersion,
            command.requestId,
            command.basis.noteId,
            command.basis.requestedBy,
            command.requestBody,
        )
        val approval = Approval(command, basis, recorded)
        approval.applyAdditions()
        approval.applyUpdates()
        approval.applyRelations()
        val review = reviews.findByNoteIdForUpdate(command.basis.noteId) ?: throw MeetingReviewNotFoundException()
        val result = record.close(recorded, review, approval.items())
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
        recorded: MeetingApproval,
    ) {
        private val approvalId = recorded.id
        private val projectId = command.basis.projectId
        private val noteId = command.basis.noteId
        private val included: Map<KnowledgeReference, MeetingReviewItem> =
            basis.review.items.filter { it.included }.associateBy { KnowledgeReference(it.itemId, it.revision) }
        private val utterances = basis.source.contents.utterances.associateBy { it.segmentId }
        private val evidenceBySegment = mutableMapOf<String, String>()
        private val resolved = mutableMapOf<KnowledgeReference, KnowledgeReference>()
        private val advanced = mutableMapOf<KnowledgeReference, KnowledgeReference>()
        private val absorbed = mutableSetOf<KnowledgeReference>()

        init {
            val decided = command.effects.additions.map { it.source.review } +
                command.effects.updates.flatMap { update -> update.support.map { it.review } }
            if (decided.size != decided.toSet().size || decided.toSet() != included.keys) {
                throw ProjectKnowledgeConflictException()
            }
        }

        fun applyAdditions() = command.effects.additions.forEach { addition ->
            val item = requireNotNull(included[addition.source.review])
            val saved = knowledge.saveItem(
                ApprovedKnowledgeItem.create(
                    projectId,
                    item.kind,
                    item.content,
                    true,
                    if (item.kind == ProposalKind.ACTION_ITEM) KnowledgeTaskStatus.OPEN else null,
                    addition.assigneeText ?: item.assigneeText,
                    addition.dueText ?: item.dueText,
                    evidence(addition.source),
                ),
            )
            knowledge.saveRevision(ApprovedKnowledgeItemRevision.capture(saved, approvalId))
            resolved[addition.source.review] = KnowledgeReference(requireNotNull(saved.id), saved.revision)
        }

        fun applyUpdates() = command.effects.updates.forEach { update ->
            val existing =
                knowledge.findItem(projectId, update.target.itemId) ?: throw ProjectKnowledgeConflictException()
            val current = existing.values()
            val next = current.copy(
                content = update.content ?: current.content,
                current = update.current ?: current.current,
                taskStatus = update.taskStatus ?: current.taskStatus,
                assigneeText = if (update.assignee != null) update.assignee.value else current.assigneeText,
                dueText = if (update.due != null) update.due.value else current.dueText,
                evidenceIds = (current.evidenceIds + update.support.flatMap { evidence(it) }).distinct(),
            )
            val revised = writeItem(projectId, update.target, next, approvalId)
            advanced[update.target] = revised
            update.support.forEach {
                resolved[it.review] = revised
                absorbed += it.review
            }
        }

        fun applyRelations() = command.relations.forEach { relation ->
            val source = endpoint(relation.source)
            val target = endpoint(relation.target)
            if (source == target) {
                // update 의 support 로 흡수된 검토 항목과 그 대상 사이의 관계(재언급)는 update 의 근거로 이미 기록됐다.
                if (relation.source.isAbsorbed() || relation.target.isAbsorbed()) return@forEach
                throw ProjectKnowledgeConflictException()
            }
            val citations = relation.citations.map { evidence(it, null) }
            writeRelation(
                ApprovedKnowledgeRelation.create(
                    projectId, approvalId, source, target, relation.kind, relation.label,
                    relation.definitionVersion, relation.reason, relation.conditions,
                    evidenceIds = (citations + relation.approvedEvidence).distinct(),
                ),
            )
        }

        fun items() = resolved.map { (review, approved) -> MeetingApprovedItem(review, approved) }

        private fun MeetingApprovalReference.isAbsorbed() =
            type == KnowledgeReferenceType.REVIEW && reference in absorbed

        private fun endpoint(reference: MeetingApprovalReference) = when (reference.type) {
            KnowledgeReferenceType.REVIEW -> resolved[reference.reference]
                ?: throw ProjectKnowledgeConflictException()

            KnowledgeReferenceType.APPROVED -> advanced[reference.reference] ?: reference.reference
        }

        private fun evidence(support: ProjectApprovalSupport): List<String> {
            val origin = requireNotNull(included[support.review]).originalProposalRef
                ?.let { ProposalKey(it.proposalId, it.revision) }
            return support.citations.map { evidence(it, origin) }
        }

        private fun evidence(segmentId: String, origin: ProposalKey?): String = evidenceBySegment.getOrPut(segmentId) {
            val utterance = utterances[segmentId] ?: throw ProjectKnowledgeConflictException()
            requireNotNull(
                knowledge.saveEvidence(
                    ApprovedKnowledgeEvidence.create(projectId, approvalId, noteId, segmentId, utterance.text, origin),
                ).id,
            )
        }
    }
}
