package com.realillust.analysis.presentation.api

import com.realillust.analysis.application.AnalysisQueryService
import com.realillust.analysis.application.AnalysisReceiptService
import com.realillust.analysis.application.dto.AnalysisReceiptResult
import com.realillust.analysis.application.dto.AnalysisResult
import com.realillust.analysis.application.dto.CreateAnalysisReceiptCommand
import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.ApiKeyPrincipal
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
import java.util.*

@RestController
@RequestMapping("/v1/analyses")
class AnalysisV1Controller(
    private val analysisReceiptService: AnalysisReceiptService,
    private val analysisQueryService: AnalysisQueryService,
) {

    @PostMapping
    fun createAnalysis(
        @AuthenticationPrincipal principal: ApiKeyPrincipal,
        @RequestHeader("Idempotency-Key", required = false) idempotencyKey: String?,
        @RequestBody requestPayload: ObjectNode,
    ): ResponseEntity<AppResponse<AnalysisReceiptResult>> {
        val command = CreateAnalysisReceiptCommand(
            organizationId = principal.organizationId,
            apiKeyId = principal.apiKeyId,
            requestPayload = requestPayload,
            idempotencyKey = idempotencyKey,
        )
        val result = analysisReceiptService.createAnalysisReceipt(command = command)

        return ResponseEntity
            .status(HttpStatus.ACCEPTED)
            .body(AppResponse.success(result))
    }

    @GetMapping("/{analysisId}")
    fun getAnalysis(
        @AuthenticationPrincipal principal: ApiKeyPrincipal,
        @PathVariable analysisId: UUID,
    ): ResponseEntity<AppResponse<AnalysisResult>> {
        val result = analysisQueryService.getAnalysis(
            organizationId = principal.organizationId,
            analysisId = analysisId,
        )
        return ResponseEntity.ok(AppResponse.success(result))
    }
}
