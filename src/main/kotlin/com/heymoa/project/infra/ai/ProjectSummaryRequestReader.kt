package com.heymoa.project.infra.ai

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeRelation
import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.proposal.domain.ProposalKey
import org.springframework.stereotype.Component

@Component
class ProjectSummaryRequestReader(mapper: ObjectMapper) {
    private val reader = mapper.readerFor(ProjectSummaryAnalysisApiRequest::class.java)

    fun read(body: String): ProjectKnowledgeSnapshot {
        val source = try {
            reader.readValue<ProjectSummaryAnalysisApiRequest>(body).inputs.project
        } catch (error: JsonProcessingException) {
            throw ProjectKnowledgeUnavailableException()
        }
        return ProjectKnowledgeSnapshot(
            source.projectId,
            source.description,
            source.descriptionRevision,
            source.approvalVersion,
            source.items.map {
                ProjectKnowledgeItem(
                    reference = it.reference.toReference(),
                    kind = it.kind,
                    content = it.content,
                    current = it.current,
                    taskStatus = it.taskStatus,
                    assigneeText = it.assigneeText,
                    dueText = it.dueText,
                    evidence = it.evidence,
                )
            },
            source.relations.map {
                ProjectKnowledgeRelation(
                    id = it.id,
                    source = it.source.toReference(),
                    target = it.target.toReference(),
                    kind = it.kind,
                    label = it.label,
                    definitionVersion = it.definitionVersion,
                    reason = it.reason,
                    conditions = it.conditions,
                    current = true,
                    evidence = it.evidence,
                )
            },
            source.evidence.map {
                ProjectKnowledgeEvidence(
                    id = it.id,
                    noteId = it.noteId,
                    segmentId = it.segmentId,
                    text = it.text,
                    originalProposalRef = it.originalProposalRef?.let { ref ->
                        ProposalKey(ref.proposalId, ref.revision)
                    },
                )
            },
        )
    }
}
