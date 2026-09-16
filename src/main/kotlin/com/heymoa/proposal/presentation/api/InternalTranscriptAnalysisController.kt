package com.heymoa.proposal.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.GetTranscriptAnalysisRunService
import com.heymoa.proposal.application.GetTranscriptAnalysisSnapshotService
import com.heymoa.proposal.application.dto.TranscriptAnalysisSnapshotQuery
import com.heymoa.proposal.presentation.api.dto.ApplyTranscriptAnalysisRunRequest
import com.heymoa.proposal.presentation.api.dto.TranscriptAnalysisRunResponse
import com.heymoa.proposal.presentation.api.dto.TranscriptAnalysisSnapshotResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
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
        @PathVariable noteId: String,
        @RequestParam @Min(0) afterSequence: Long,
        @RequestParam @Min(1) toSequence: Long,
        @RequestParam(required = false) @Min(1) contextFromSequence: Long?,
    ): ResponseEntity<AppResponse<TranscriptAnalysisSnapshotResponse>> = ResponseEntity.ok(
        AppResponse.success(
            TranscriptAnalysisSnapshotResponse.from(
                snapshotService(
                    noteId,
                    TranscriptAnalysisSnapshotQuery(afterSequence, toSequence, contextFromSequence),
                ),
            ),
        ),
    )

    @PutMapping("/internal/v1/notes/{noteId}/transcript-analysis-runs/{runId}")
    fun apply(
        @PathVariable noteId: String,
        @PathVariable runId: String,
        @Valid @RequestBody request: ApplyTranscriptAnalysisRunRequest,
    ): ResponseEntity<AppResponse<TranscriptAnalysisRunResponse>> = ResponseEntity.ok(
        AppResponse.success(
            TranscriptAnalysisRunResponse.from(applyService(request.toCommand(noteId, runId))),
        ),
    )

    @GetMapping("/internal/v1/notes/{noteId}/transcript-analysis-runs/{runId}")
    fun run(
        @PathVariable noteId: String,
        @PathVariable runId: String,
    ): ResponseEntity<AppResponse<TranscriptAnalysisRunResponse>> = ResponseEntity.ok(
        AppResponse.success(TranscriptAnalysisRunResponse.from(runService(noteId, runId))),
    )
}
