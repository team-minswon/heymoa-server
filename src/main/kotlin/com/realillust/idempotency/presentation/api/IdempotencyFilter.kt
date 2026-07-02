package com.realillust.idempotency.presentation.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.realillust.common.presentation.api.response.AppErrorType
import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.apikey.ApiKeyPrincipal
import com.realillust.idempotency.application.IdempotencyClaimResult
import com.realillust.idempotency.application.IdempotencyCoordinator
import com.realillust.idempotency.application.IdempotencyFingerprint
import com.realillust.idempotency.application.IdempotencyRequestContext
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.MediaType
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.util.ContentCachingResponseWrapper
import java.nio.charset.Charset

@Component
class IdempotencyFilter(
    private val routePolicy: IdempotencyRoutePolicy,
    private val coordinator: IdempotencyCoordinator,
    private val objectMapper: ObjectMapper,
) : OncePerRequestFilter() {

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val operationId = routePolicy.resolveOperationId(request)
        val key = request.getHeader(IDEMPOTENCY_KEY_HEADER)?.trim()

        if (operationId == null || key.isNullOrBlank()) {
            filterChain.doFilter(request, response)
            return
        }

        if (key.length > MAX_KEY_LENGTH) {
            writeError(response, AppErrorType.IDEMPOTENCY_INVALID_KEY)
            return
        }

        val principal = SecurityContextHolder.getContext().authentication?.principal as? ApiKeyPrincipal
        if (principal == null) {
            filterChain.doFilter(request, response)
            return
        }

        val cachedRequest = CachedBodyHttpServletRequest(request)
        val requestFingerprint = IdempotencyFingerprint.create(
            method = cachedRequest.method,
            operationId = operationId,
            body = cachedRequest.cachedBody,
        )
        val context = IdempotencyRequestContext(
            organizationId = principal.organizationId,
            apiKeyId = principal.apiKeyId,
            idempotencyKey = key,
            requestFingerprint = requestFingerprint,
        )

        when (val claim = coordinator.claim(context)) {
            is IdempotencyClaimResult.Replay -> writeReplay(response, claim)
            IdempotencyClaimResult.Conflict -> writeError(response, AppErrorType.IDEMPOTENCY_CONFLICT)
            IdempotencyClaimResult.InProgress -> writeError(response, AppErrorType.IDEMPOTENCY_IN_PROGRESS)
            IdempotencyClaimResult.Claimed -> executeAndPersist(cachedRequest, response, filterChain, context)
        }
    }

    private fun executeAndPersist(
        request: CachedBodyHttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
        context: IdempotencyRequestContext,
    ) {
        val wrappedResponse = ContentCachingResponseWrapper(response)
        filterChain.doFilter(request, wrappedResponse)

        if (request.getAttribute(IdempotencyRequestAttributes.SKIP_PERSIST) != true) {
            coordinator.complete(
                context = context,
                statusCode = wrappedResponse.status,
                responseBody = String(
                    wrappedResponse.contentAsByteArray,
                    resolveCharset(wrappedResponse.characterEncoding),
                ),
                contentType = wrappedResponse.contentType,
            )
        }

        wrappedResponse.copyBodyToResponse()
    }

    private fun writeReplay(response: HttpServletResponse, replay: IdempotencyClaimResult.Replay) {
        response.status = replay.statusCode
        response.contentType = replay.contentType ?: MediaType.APPLICATION_JSON_VALUE
        response.writer.write(replay.responseBody)
    }

    private fun writeError(response: HttpServletResponse, errorType: AppErrorType) {
        response.status = errorType.status.value()
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        response.writer.write(objectMapper.writeValueAsString(AppResponse.error(errorType)))
    }

    private fun resolveCharset(characterEncoding: String?): Charset =
        characterEncoding?.let(Charset::forName) ?: Charsets.UTF_8

    companion object {
        private const val IDEMPOTENCY_KEY_HEADER = "Idempotency-Key"
        private const val MAX_KEY_LENGTH = 255
    }
}
