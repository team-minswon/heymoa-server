package com.realillust.analysis.presentation.api

import com.realillust.analysis.application.AnalysisQueryService
import com.realillust.analysis.application.AnalysisReceiptService
import com.realillust.analysis.application.dto.CreateAnalysisReceiptCommand
import com.realillust.analysis.application.exception.IdempotencyInProgressException
import com.realillust.analysis.presentation.api.dto.AnalysisReceiptResponse
import com.realillust.analysis.presentation.api.dto.AnalysisResponse
import com.realillust.analysis.presentation.api.dto.toResponse
import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.ApiKeyPrincipal
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.node.ObjectNode
import java.util.UUID

@RestController
@RequestMapping("/v1/analyses")
class AnalysisV1Controller(
    private val analysisReceiptService: AnalysisReceiptService,
    private val analysisQueryService: AnalysisQueryService,
) {

    @PostMapping
    fun create(
        @AuthenticationPrincipal principal: ApiKeyPrincipal,
        @RequestHeader("Idempotency-Key", required = false) idempotencyKey: String?,
        @RequestBody requestPayload: ObjectNode,
    ): ResponseEntity<AppResponse<AnalysisReceiptResponse>> {
        val command = CreateAnalysisReceiptCommand(
            organizationId = principal.organizationId,
            apiKeyId = principal.apiKeyId,
            requestPayload = requestPayload,
            idempotencyKey = idempotencyKey,
        )
        try {
            val result = analysisReceiptService.create(command)
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(AppResponse.Companion.success(result.toResponse()))
        } catch (e: DataIntegrityViolationException) {
            if (idempotencyKey != null) {
                throw IdempotencyInProgressException()
            }
            throw e
        }
    }

    @GetMapping("/{analysisId}")
    fun get(
        @AuthenticationPrincipal principal: ApiKeyPrincipal,
        @PathVariable analysisId: UUID,
    ): ResponseEntity<AppResponse<AnalysisResponse>> {
        val result = analysisQueryService.get(principal.organizationId, analysisId)
        return ResponseEntity.ok(AppResponse.Companion.success(result.toResponse()))
    }
}
