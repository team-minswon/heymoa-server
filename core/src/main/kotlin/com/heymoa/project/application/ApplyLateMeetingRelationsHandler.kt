package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.event.ProjectKnowledgeChangedEvent
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.proposal.application.ReadNoteRelationsHandler
import com.heymoa.shared.application.event.RelationChangedEvent
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 확정 뒤 원장에 덧붙은 회의 안 관계를 승인 지식에 옮깁니다. 회의 끝의 관계 판정이 확정보다 늦게 도착하면 확정 때 원장을 읽어도
 * 그 관계가 없어, 여기서 옮기지 않으면 영영 빠집니다.
 *
 * 덧붙이기와 같은 트랜잭션에서 돕니다. 원장이 열면 지식 관계를 이유 · 근거 없이 저장하고, 닫으면 회의 원장에서 온 관계만 닫습니다 —
 * 확정 때 원장 관계를 옮기는 규칙과 같습니다. 양 끝이 그 확정의 포함 항목이 아니면 건너뜁니다.
 *
 * 프로젝트를 잠근 뒤 확정 여부를 읽어, 진행 중인 확정이 끝나기를 기다립니다. 확정이 원장을 읽은 뒤 커밋되기 전에 덧붙은 사건도
 * 확정 커밋 뒤 여기서 옮겨집니다.
 */
@Component
class ApplyLateMeetingRelationsHandler(
    private val notes: NoteRepository,
    private val projects: ProjectRepository,
    private val reviews: MeetingReviewRepository,
    private val approvals: MeetingApprovalRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val ledger: ReadNoteRelationsHandler,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(event: RelationChangedEvent) {
        // 검토본은 회의가 끝난 뒤 첫 콜백 때 생기고, 그 전에는 확정이 있을 수 없습니다. 회의 중 덧붙이기는 프로젝트를 잠그지 않습니다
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
        events.publishEvent(ProjectKnowledgeChangedEvent(projectId, approval.approvedBy))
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
