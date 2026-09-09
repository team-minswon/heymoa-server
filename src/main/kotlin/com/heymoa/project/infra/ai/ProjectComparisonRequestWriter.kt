package com.heymoa.project.infra.ai

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.analysis.infra.ai.MeetingAnalysisPayloadFactory
import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot
import org.springframework.stereotype.Component

@Component
class ProjectComparisonRequestWriter(
    private val mapper: ObjectMapper,
    private val properties: AnalysisProperties,
    private val meetings: MeetingAnalysisPayloadFactory,
) {
    fun write(
        requestId: String,
        project: ProjectKnowledgeSnapshot,
        meeting: MeetingAnalysisSource,
        review: MeetingReviewSnapshot,
    ): String = mapper.writeValueAsString(
        ProjectComparisonAnalysisApiRequest(
            requestId,
            "${properties.ai.callbackBaseUrl}/internal/v1/callbacks/project-analyses/$requestId",
            ProjectComparisonAnalysisApiRequest.Inputs(
                ProjectAnalysisProjectInput.from(project),
                meetings.inputs(meeting, review),
            ),
        ),
    )
}
