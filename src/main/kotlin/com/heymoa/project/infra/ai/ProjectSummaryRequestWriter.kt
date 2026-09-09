package com.heymoa.project.infra.ai

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot
import com.heymoa.project.infra.ai.ProjectSummaryAnalysisApiRequest.Inputs
import org.springframework.stereotype.Component

@Component
class ProjectSummaryRequestWriter(private val mapper: ObjectMapper, private val properties: AnalysisProperties) {
    fun write(requestId: String, source: ProjectKnowledgeSnapshot): String {
        val project = ProjectAnalysisProjectInput.from(source)
        return mapper.writeValueAsString(
            ProjectSummaryAnalysisApiRequest(
                requestId,
                "${properties.ai.callbackBaseUrl}/internal/v1/callbacks/project-analyses/$requestId",
                Inputs(project),
            ),
        )
    }
}
