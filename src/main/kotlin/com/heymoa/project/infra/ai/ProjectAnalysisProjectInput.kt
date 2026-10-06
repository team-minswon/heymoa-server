package com.heymoa.project.infra.ai

import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.proposal.domain.ProposalKind
import java.time.LocalDate

data class ProjectAnalysisProjectInput(
    val projectId: String,
    val description: String?,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    val items: List<Item>,
    val relations: List<Relation>,
    val evidence: List<Evidence>,
    val complete: Boolean = true,
    val consistent: Boolean = true,
) {
    data class Item(
        val reference: Reference,
        val kind: ProposalKind,
        val content: String,
        val current: Boolean,
        val taskStatus: KnowledgeTaskStatus?,
        val assignee: ProjectAssigneeBody?,
        val due: LocalDate?,
        val evidence: List<String>,
    )
    data class Relation(
        val id: String,
        val source: Reference,
        val target: Reference,
        val kind: String,
        val label: String,
        val definitionVersion: Long,
        val reason: String?,
        val conditions: String?,
        val evidence: List<String>,
    )
    data class Evidence(
        val id: String,
        val noteId: String,
        val segmentId: String,
        val text: String,
        val originalProposalRef: ProposalReference?,
    )
    data class ProposalReference(val proposalId: String, val revision: Long)
    data class Reference(val itemId: String, val revision: Long, val type: ReferenceType = ReferenceType.APPROVED) {
        fun toReference() = KnowledgeReference(itemId, revision)
    }
    enum class ReferenceType { APPROVED }
    companion object {
        fun from(source: ProjectKnowledgeSnapshot): ProjectAnalysisProjectInput {
            val current = source.current()
            return ProjectAnalysisProjectInput(
                current.projectId,
                current.description,
                current.descriptionRevision,
                current.approvalVersion,
                current.items.map {
                    Item(
                        Reference(it.reference.itemId, it.reference.revision),
                        it.kind,
                        it.content,
                        it.current,
                        it.taskStatus,
                        it.assignee?.let(ProjectAssigneeBody::from),
                        it.due,
                        it.evidence,
                    )
                },
                current.relations.map {
                    Relation(
                        it.id,
                        Reference(
                            it.source.itemId,
                            it.source.revision,
                        ),
                        Reference(
                            it.target.itemId,
                            it.target.revision,
                        ),
                        it.kind, it.label, it.definitionVersion, it.reason, it.conditions, it.evidence,
                    )
                },
                current.evidence.map {
                    Evidence(
                        it.id,
                        it.noteId,
                        it.segmentId,
                        it.text,
                        it.originalProposalRef?.let { ref ->
                            ProposalReference(ref.proposalId, ref.revision)
                        },
                    )
                },
            )
        }
    }
}
