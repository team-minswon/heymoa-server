package com.heymoa.contextclassification.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.contextclassification.application.ApplyTranscriptAnalysisRunService
import com.heymoa.contextclassification.application.GetTranscriptAnalysisRunService
import com.heymoa.contextclassification.application.GetTranscriptAnalysisSnapshotService
import com.heymoa.contextclassification.presentation.api.dto.ApplyTranscriptAnalysisRunRequest
import com.heymoa.contextclassification.presentation.api.dto.TranscriptAnalysisRunResponse
import com.heymoa.contextclassification.presentation.api.dto.TranscriptAnalysisSnapshotResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class InternalTranscriptAnalysisController(
    private val snapshotService: GetTranscriptAnalysisSnapshotService,
    private val applyService: ApplyTranscriptAnalysisRunService,
    private val runService: GetTranscriptAnalysisRunService,
) {
    @GetMapping("/internal/v1/notes/{noteId}/transcript-analysis-snapshot")
    fun snapshot(
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @RequestParam @Min(0) afterSequence: Long,
        @RequestParam @Min(1) toSequence: Long,
        @RequestParam(required = false) @Min(1) contextFromSequence: Long?,
    ): ResponseEntity<AppResponse<TranscriptAnalysisSnapshotResponse>> = ResponseEntity.ok(
        AppResponse.success(
            TranscriptAnalysisSnapshotResponse.from(
                snapshotService(noteId, afterSequence, toSequence, contextFromSequence),
            ),
        ),
    )

    @PutMapping("/internal/v1/notes/{noteId}/transcript-analysis-runs/{runId}")
    fun apply(
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @PathVariable @Pattern(regexp = TSID) runId: String,
        @Valid @RequestBody request: ApplyTranscriptAnalysisRunRequest,
    ): ResponseEntity<AppResponse<TranscriptAnalysisRunResponse>> = ResponseEntity.ok(
        AppResponse.success(TranscriptAnalysisRunResponse.from(applyService(request.toCommand(noteId, runId)))),
    )

    @GetMapping("/internal/v1/notes/{noteId}/transcript-analysis-runs/{runId}")
    fun run(
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @PathVariable @Pattern(regexp = TSID) runId: String,
    ): ResponseEntity<AppResponse<TranscriptAnalysisRunResponse>> = ResponseEntity.ok(
        AppResponse.success(TranscriptAnalysisRunResponse.from(runService(noteId, runId))),
    )

    companion object {
        const val TSID = "^[0-9A-HJKMNP-TV-Z]{13}$"
    }
}
