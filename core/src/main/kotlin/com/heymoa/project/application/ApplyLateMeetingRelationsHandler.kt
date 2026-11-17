package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.proposal.application.ReadNoteRelationsHandler
import com.heymoa.shared.application.event.RelationChangedEvent
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class ApplyLateMeetingRelationsHandler(
    private val notes: NoteRepository,
    private val projects: ProjectRepository,
    private val reviews: MeetingReviewRepository,
    private val approvals: MeetingApprovalRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val ledger: ReadNoteRelationsHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(event: RelationChangedEvent) {
        if (!reviews.existsByNoteId(event.noteId)) return
        val projectId = notes.findById(event.noteId)?.projectId ?: return
        val workspaceId = projects.findById(projectId)?.workspaceId ?: return
        val project = projects.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId) ?: return
        val approval = approvals.findByNoteId(event.noteId) ?: return
        val endpoints = knowledge.approvedEndpoints(event.noteId)
        val opening = ledger.open(event.noteId).associateBy { it.relationKey }
        val now = clock.instant()
        var opened = 0
        var closed = 0
        event.relations.forEach { change ->
            val source = endpoints[change.key.sourceProposalId] ?: return@forEach
            val target = endpoints[change.key.targetProposalId] ?: return@forEach
            if (source == target) return@forEach
            val existing = knowledge.findOpenLedgerRelations(approval.id, source, target, change.key.kind)
            if (!change.open) {
                existing.forEach {
                    it.end(now)
                    knowledge.saveRelation(it)
                }
                closed += existing.size
                return@forEach
            }
            val assertion = opening[change.key] ?: return@forEach
            if (existing.isNotEmpty()) return@forEach
            knowledge.saveRelation(
                KnowledgeRelation.create(
                    projectId,
                    approval.id,
                    source,
                    target,
                    assertion.kind,
                    assertion.label,
                    assertion.definitionVersion,
                    reason = null,
                ),
            )
            opened++
        }
        if (opened + closed == 0) return
        project.advanceApproval()
        projects.save(project)
        log.info(
            "확정 뒤 회의 관계 반영 완료: noteId={}, approvalId={}, openedCount={}, closedCount={}, approvalVersion={}",
            event.noteId,
            approval.id,
            opened,
            closed,
            project.approvalVersion,
        )
    }
}
