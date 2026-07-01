package com.realillust.idempotency.presentation.api

import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpMethod
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import org.springframework.security.web.util.matcher.RequestMatcher
import org.springframework.stereotype.Component

@Component
class IdempotencyRoutePolicy {
    private val requestMatcherBuilder = PathPatternRequestMatcher.withDefaults()

    private val operations = listOf(
        IdempotencyOperationMatcher(
            matcher = requestMatcherBuilder.matcher(HttpMethod.POST, ANALYSES_PATH),
            operationId = ANALYSIS_CREATE_OPERATION_ID,
        ),
    )

    fun resolveOperationId(request: HttpServletRequest): String? =
        operations.firstOrNull { it.matcher.matches(request) }?.operationId

    companion object {
        private const val ANALYSES_PATH = "/v1/analyses"
        private const val ANALYSIS_CREATE_OPERATION_ID = "analysis.create"
    }
}

private data class IdempotencyOperationMatcher(val matcher: RequestMatcher, val operationId: String)
