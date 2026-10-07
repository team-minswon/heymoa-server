package com.heymoa.project.infra.ai

import com.heymoa.common.infra.ai.storedAiResult
import com.heymoa.project.application.ProjectSummaryRequestReadPort
import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeRelation
import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot
import com.heymoa.proposal.domain.ProposalKey
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

/** 보관한 개념 요약 요청 본문에서 callback 출처를 대조할 프로젝트 지식을 읽습니다. 서버가 쓴 본문이라 못 읽으면 불변식 위반입니다. */
@Component
class ProjectSummaryRequestReader(mapper: ObjectMapper) : ProjectSummaryRequestReadPort {
    private val reader = mapper.readerFor(ProjectSummaryAnalysisApiRequest::class.java)

    override fun read(body: String): ProjectKnowledgeSnapshot {
        val source = storedAiResult { reader.readValue<ProjectSummaryAnalysisApiRequest>(body) }.inputs.project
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
                    assignee = it.assignee?.toResolved(),
                    due = it.due,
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
