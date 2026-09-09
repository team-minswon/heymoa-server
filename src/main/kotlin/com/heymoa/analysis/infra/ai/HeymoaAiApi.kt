package com.heymoa.analysis.infra.ai

import com.heymoa.analysis.infra.ai.dto.AnalysisAcceptedApiResponse
import com.heymoa.analysis.infra.ai.dto.CreateAnalysisApiRequest
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.service.annotation.PostExchange

interface HeymoaAiApi {
    @PostExchange("/internal/v1/project-analyses", contentType = "application/json")
    fun createProjectAnalysis(@RequestBody request: String): String

    @PostExchange("/internal/v1/meeting-analyses", contentType = "application/json")
    fun createMeetingAnalysis(@RequestBody request: String): String

    @PostExchange("/internal/v1/analyses")
    fun createAnalysis(@RequestBody request: CreateAnalysisApiRequest): AnalysisAcceptedApiResponse
}
