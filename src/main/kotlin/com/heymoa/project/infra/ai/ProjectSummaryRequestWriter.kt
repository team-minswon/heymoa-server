package com.heymoa.project.infra.ai

import com.heymoa.project.application.ProjectSummaryRequestWritePort
import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot
import com.heymoa.project.infra.ai.ProjectSummaryAnalysisApiRequest.Inputs
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

@Component
class ProjectSummaryRequestWriter(private val mapper: ObjectMapper, private val properties: AnalysisProperties) :
    ProjectSummaryRequestWritePort {
    override fun write(requestId: String, source: ProjectKnowledgeSnapshot): String {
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
