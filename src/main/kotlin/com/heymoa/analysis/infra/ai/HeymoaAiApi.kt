package com.heymoa.analysis.infra.ai

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.service.annotation.PostExchange

interface HeymoaAiApi {
    @CircuitBreaker(name = "heymoa-ai-analysis")
    @PostExchange("/internal/v1/project-analyses", contentType = "application/json")
    fun createProjectAnalysis(@RequestBody request: String): String

    @CircuitBreaker(name = "heymoa-ai-analysis")
    @PostExchange("/internal/v1/meeting-analyses", contentType = "application/json")
    fun createMeetingAnalysis(@RequestBody request: String): String
}
