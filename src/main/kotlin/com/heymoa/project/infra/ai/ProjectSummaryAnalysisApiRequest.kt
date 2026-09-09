package com.heymoa.project.infra.ai

import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.proposal.domain.ProposalKind

data class ProjectSummaryAnalysisApiRequest(
    val requestId: String,
    val callbackUrl: String,
    val inputs: Inputs,
    val purpose: ProjectAnalysisPurpose = ProjectAnalysisPurpose.CONCEPT_SUMMARY,
    val previousRunId: String? = null,
) {
    data class Inputs(val project: Project, val meeting: Nothing? = null)
    data class Project(
        val projectId: String,
        val description: String?,
        val descriptionRevision: Long,
        val approvalVersion: Long,
        val items: List<Item>,
        val relations: List<Relation>,
        val evidence: List<Evidence>,
        val complete: Boolean = true,
        val consistent: Boolean = true,
    )
    data class Item(
        val reference: Reference,
        val kind: ProposalKind,
        val content: String,
        val current: Boolean,
        val taskStatus: KnowledgeTaskStatus?,
        val assigneeText: String?,
        val dueText: String?,
        val evidence: List<String>,
    )
    data class Relation(
        val id: String,
        val source: Reference,
        val target: Reference,
        val kind: String,
        val label: String,
        val definitionVersion: Long,
        val reason: String,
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
}
