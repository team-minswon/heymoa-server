package com.heymoa.project.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component

@Component
class ReadProjectKnowledgeHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val dao: ProjectKnowledgeQueryDao,
    private val notes: NoteRepository,
    private val segments: TranscriptSegmentRepository,
    private val proposals: ProposalQueryDao,
) {
    operator fun invoke(
        userId: String,
        workspaceId: String,
        projectId: String,
        approvalVersion: Long? = null,
    ): ProjectKnowledgeSnapshot {
        access.requireMember(workspaceId, userId)
        val project = projects.findByIdAndWorkspaceId(projectId, workspaceId) ?: throw ProjectNotFoundException()
        if (approvalVersion != null &&
            project.approvalVersion != approvalVersion
        ) {
            throw ProjectKnowledgeConflictException()
        }
        val items = dao.items(projectId)
        val relations = dao.relations(projectId)
        val evidence = dao.evidence(projectId)
        val references = items.associateBy { it.reference }
        val evidenceIds = evidence.map { it.id }.toSet()
        fun valid(condition: Boolean) {
            if (!condition) throw ProjectKnowledgeUnavailableException()
        }
        valid(project.approvalVersion > 0 || (items.isEmpty() && relations.isEmpty() && evidence.isEmpty()))
        items.forEach { valid(it.evidence.all { id -> id in evidenceIds }) }
        val itemIds = items.map { it.reference.itemId }.toSet()
        relations.forEach {
            valid(it.source.itemId in itemIds && it.target.itemId in itemIds)
            if (it.current) valid(references[it.source]?.current == true && references[it.target]?.current == true)
            valid(it.evidence.all { id -> id in evidenceIds })
        }
        evidence.forEach {
            valid(notes.findById(it.noteId)?.projectId == projectId)
            valid(segments.findByNoteIdAndId(it.noteId, it.segmentId)?.text == it.text)
            it.originalProposalRef?.let { original ->
                valid(
                    proposals.findAllByProposalId(it.noteId, original.proposalId).any { proposal ->
                        proposal.key == original
                    },
                )
            }
        }
        return ProjectKnowledgeSnapshot(
            projectId,
            project.description,
            project.descriptionRevision,
            project.approvalVersion,
            items,
            relations,
            evidence,
        )
    }
}
