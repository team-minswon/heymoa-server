package com.realillust.analysis.presentation.api

import com.realillust.analysis.application.CaffeineRateLimitGate
import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import com.realillust.analysis.application.exception.RateLimitExceededException
import com.realillust.common.presentation.api.response.AppErrorType
import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.apikey.ApiKeyPrincipal
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.MediaType
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.NullNode

@Component
class RateLimitingFilter(private val rateLimitGate: CaffeineRateLimitGate, private val objectMapper: ObjectMapper) :
    OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.servletPath
        return path != ANALYSIS_API_PATH_PREFIX && !path.startsWith("$ANALYSIS_API_PATH_PREFIX/")
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val principal = SecurityContextHolder.getContext().authentication?.principal as? ApiKeyPrincipal
        if (principal == null) {
            filterChain.doFilter(request, response)
            return
        }

        val context = AnalysisAdmissionContext(
            organizationId = principal.organizationId,
            apiKeyId = principal.apiKeyId,
            requestPayload = NullNode.getInstance(),
        )

        try {
            rateLimitGate.check(context)
            filterChain.doFilter(request, response)
        } catch (e: RateLimitExceededException) {
            writeError(response, AppErrorType.RATE_LIMIT_EXCEEDED)
        }
    }

    private fun writeError(response: HttpServletResponse, errorType: AppErrorType) {
        response.status = errorType.status.value()
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        response.writer.write(objectMapper.writeValueAsString(AppResponse.error(errorType)))
    }

    companion object {
        private const val ANALYSIS_API_PATH_PREFIX = "/v1/analyses"
    }
}
