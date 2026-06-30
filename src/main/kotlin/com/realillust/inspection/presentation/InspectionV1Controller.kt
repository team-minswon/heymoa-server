package com.realillust.inspection.presentation

import com.realillust.common.presentation.response.AppResponse
import com.realillust.common.presentation.security.ApiKeyPrincipal
import com.realillust.inspection.application.InspectionReceiptService
import com.realillust.inspection.application.dto.CreateInspectionReceiptCommand
import com.realillust.inspection.presentation.dto.InspectionReceiptResponse
import com.realillust.inspection.presentation.dto.toResponse
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.node.ObjectNode

@RestController
@RequestMapping("/v1/inspections")
class InspectionV1Controller(private val inspectionReceiptService: InspectionReceiptService) {

    @PostMapping
    fun create(
        @AuthenticationPrincipal principal: ApiKeyPrincipal,
        @RequestBody requestPayload: ObjectNode,
    ): ResponseEntity<AppResponse<InspectionReceiptResponse>> {
        val command = CreateInspectionReceiptCommand(
            organizationId = principal.organizationId,
            apiKeyId = principal.apiKeyId,
            requestPayload = requestPayload,
        )
        val result = inspectionReceiptService.create(command)

        return ResponseEntity.status(HttpStatus.ACCEPTED).body(AppResponse.success(result.toResponse()))
    }
}
