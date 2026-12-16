package com.heymoa.project.application

import com.heymoa.project.application.dto.CreateProjectDecisionCommand
import com.heymoa.project.application.dto.ProjectDecisionRef
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.domain.Project
import com.heymoa.project.domain.ProjectDecision
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class WriteProjectDecisionHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun create(command: CreateProjectDecisionCommand): String {
        val project = advance(lock(command.userId, command.workspaceId, command.projectId))
        val decision = ProjectDecision.create(command.projectId, command.content, command.userId)
        store(decision, project, command.userId)
        return decision.id
    }

    fun revise(ref: ProjectDecisionRef, content: String) {
        val project = lock(ref.userId, ref.workspaceId, ref.projectId)
        val decision = load(ref, project)
        if (!decision.revise(ref.expectedRevision, content)) return
        advance(project)
        knowledge.saveDecision(decision, project.approvalVersion)
        knowledge.saveDecisionRevision(decision, ref.userId)
        logWrite("수정", ref.userId, project, decision)
    }

    fun end(ref: ProjectDecisionRef, reason: String) {
        val project = lock(ref.userId, ref.workspaceId, ref.projectId)
        end(ref, project, ProjectDecision.End(clock.instant(), userId = ref.userId, reason = reason))
    }

    fun supersede(ref: ProjectDecisionRef, content: String): String {
        val project = lock(ref.userId, ref.workspaceId, ref.projectId)
        val next = ProjectDecision.create(ref.projectId, content, ref.userId)
        end(ref, project, ProjectDecision.End(clock.instant(), userId = ref.userId, supersededBy = next.id))
        store(next, project, ref.userId)
        return next.id
    }

    private fun end(ref: ProjectDecisionRef, project: Project, end: ProjectDecision.End) {
        val decision = load(ref, project)
        decision.end(ref.expectedRevision, end)
        advance(project)
        knowledge.saveDecision(decision, project.approvalVersion)
        knowledge.findNode(ref.projectId, ref.decisionId)?.let {
            it.end(end.at, null)
            knowledge.saveNode(it)
        }
        logWrite("종료", ref.userId, project, decision)
    }

    private fun store(decision: ProjectDecision, project: Project, userId: String) {
        knowledge.saveDecision(decision, project.approvalVersion)
        knowledge.saveDecisionRevision(decision, userId)
        logWrite("생성", userId, project, decision)
    }

    private fun lock(userId: String, workspaceId: String, projectId: String): Project {
        access.requireMember(workspaceId, userId)
        return projects.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId) ?: throw ProjectNotFoundException()
    }

    private fun advance(project: Project): Project {
        project.advanceApproval()
        projects.save(project)
        return project
    }

    private fun load(ref: ProjectDecisionRef, project: Project): ProjectDecision {
        knowledge.findDecision(ref.projectId, ref.decisionId)?.let { return it }
        val node = knowledge.findNode(ref.projectId, ref.decisionId)?.takeIf { it.kind == ProposalKind.DECISION }
            ?: throw ProjectKnowledgeItemNotFoundException()
        val decision = ProjectDecision.ofMeeting(ref.projectId, node)
        decision.requireOpen(ref.expectedRevision)
        knowledge.saveDecision(decision, project.approvalVersion)
        knowledge.saveDecisionRevision(decision, null)
        return decision
    }

    private fun logWrite(action: String, userId: String, project: Project, decision: ProjectDecision) = log.info(
        "결정 {} 완료: userId={}, projectId={}, decisionId={}, revision={}, approvalVersion={}",
        action,
        userId,
        project.id,
        decision.id,
        decision.revision,
        project.approvalVersion,
    )
}
