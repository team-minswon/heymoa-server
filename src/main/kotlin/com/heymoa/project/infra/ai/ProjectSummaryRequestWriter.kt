package com.heymoa.project.infra.ai

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot
import com.heymoa.project.infra.ai.ProjectSummaryAnalysisApiRequest.Evidence
import com.heymoa.project.infra.ai.ProjectSummaryAnalysisApiRequest.Inputs
import com.heymoa.project.infra.ai.ProjectSummaryAnalysisApiRequest.Item
import com.heymoa.project.infra.ai.ProjectSummaryAnalysisApiRequest.Project
import com.heymoa.project.infra.ai.ProjectSummaryAnalysisApiRequest.ProposalReference
import com.heymoa.project.infra.ai.ProjectSummaryAnalysisApiRequest.Reference
import com.heymoa.project.infra.ai.ProjectSummaryAnalysisApiRequest.Relation
import org.springframework.stereotype.Component

@Component
class ProjectSummaryRequestWriter(private val mapper: ObjectMapper, private val properties: AnalysisProperties) {
    fun write(requestId: String, source: ProjectKnowledgeSnapshot): String {
        val current = source.current()
        val project = Project(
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
                    it.assigneeText,
                    it.dueText,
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
        return mapper.writeValueAsString(
            ProjectSummaryAnalysisApiRequest(
                requestId,
                "${properties.ai.callbackBaseUrl}/internal/v1/callbacks/project-analyses/$requestId",
                Inputs(project),
            ),
        )
    }
}
