package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.PersistAnalysisResultService
import com.heymoa.analysis.presentation.api.dto.AnalysisCallbackRequest
import io.hypersistence.tsid.TSID
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class AnalysisCallbackController(private val service: PersistAnalysisResultService) {
    @PostMapping("/internal/v1/callbacks/analyses/{analysisId}")
    fun handle(
        @PathVariable analysisId: TSID,
        @Valid @RequestBody request: AnalysisCallbackRequest,
    ): ResponseEntity<Unit> {
        service(analysisId.toString(), request.toCommand())
        return ResponseEntity.noContent().build()
    }
}
