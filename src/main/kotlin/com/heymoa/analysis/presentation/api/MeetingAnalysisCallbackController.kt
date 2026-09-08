package com.heymoa.analysis.presentation.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.ReceiveMeetingAnalysisCallbackService
import com.heymoa.analysis.presentation.api.dto.MeetingAnalysisCallbackRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.Pattern
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class MeetingAnalysisCallbackController(
    private val receive: ReceiveMeetingAnalysisCallbackService,
    private val mapper: ObjectMapper,
) {
    @PostMapping("/internal/v1/callbacks/meeting-analyses/{requestId}")
    fun receive(
        @PathVariable @Pattern(regexp = "^[0-9A-HJKMNP-TV-Z]{13}$") requestId: String,
        @Valid @RequestBody request: MeetingAnalysisCallbackRequest,
    ): ResponseEntity<Unit> {
        receive(requestId, mapper.valueToTree(request))
        return ResponseEntity.noContent().build()
    }
}
