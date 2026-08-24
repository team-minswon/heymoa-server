package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.PersistAnalysisResultService
import com.heymoa.analysis.presentation.api.dto.AnalysisCallbackRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class AnalysisCallbackController(private val service: PersistAnalysisResultService) {
    @PostMapping("/internal/v1/callbacks/analyses/{analysisId}")
    fun handle(
        @PathVariable @Size(min = 13, max = 13) analysisId: String,
        @Valid @RequestBody request: AnalysisCallbackRequest,
    ): ResponseEntity<Unit> {
        service(analysisId, request)
        return ResponseEntity.noContent().build()
    }
}
