package com.realillust.analysis.presentation

import com.realillust.common.presentation.response.AppResponse
import com.realillust.common.presentation.security.ApiKeyPrincipal
import com.realillust.analysis.application.AnalysisQueryService
import com.realillust.analysis.application.AnalysisReceiptService
import com.realillust.analysis.application.dto.CreateAnalysisReceiptCommand
import com.realillust.analysis.presentation.dto.AnalysisResponse
import com.realillust.analysis.presentation.dto.AnalysisReceiptResponse
import com.realillust.analysis.presentation.dto.toResponse
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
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
        @RequestBody requestPayload: ObjectNode,
    ): ResponseEntity<AppResponse<AnalysisReceiptResponse>> {
        val command = CreateAnalysisReceiptCommand(
            organizationId = principal.organizationId,
            apiKeyId = principal.apiKeyId,
            requestPayload = requestPayload,
        )
        val result = analysisReceiptService.create(command)

        return ResponseEntity.status(HttpStatus.ACCEPTED).body(AppResponse.success(result.toResponse()))
    }

    @GetMapping("/{analysisId}")
    fun get(
        @AuthenticationPrincipal principal: ApiKeyPrincipal,
        @PathVariable analysisId: UUID,
    ): ResponseEntity<AppResponse<AnalysisResponse>> {
        val result = analysisQueryService.get(principal.organizationId, analysisId)
        return ResponseEntity.ok(AppResponse.success(result.toResponse()))
    }
}
