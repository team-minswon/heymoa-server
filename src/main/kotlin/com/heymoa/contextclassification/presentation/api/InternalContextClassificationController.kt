package com.heymoa.contextclassification.presentation.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.contextclassification.application.ApplyContextClassificationRunService
import com.heymoa.contextclassification.application.GetContextClassificationRunService
import com.heymoa.contextclassification.application.GetContextClassificationSnapshotService
import com.heymoa.contextclassification.presentation.api.dto.ApplyRunPayloadCodec
import com.heymoa.contextclassification.presentation.api.dto.ApplyRunRequest
import com.heymoa.contextclassification.presentation.api.dto.ContextClassificationRunResponse
import com.heymoa.contextclassification.presentation.api.dto.ContextClassificationSnapshotResponse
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
class InternalContextClassificationController(
    private val snapshotService: GetContextClassificationSnapshotService,
    private val applyService: ApplyContextClassificationRunService,
    private val runService: GetContextClassificationRunService,
    private val payloadCodec: ApplyRunPayloadCodec,
    private val objectMapper: ObjectMapper,
) {
    @GetMapping("/internal/v1/notes/{noteId}/context-classification/snapshot")
    fun snapshot(
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @RequestParam @Min(0) afterSequence: Long,
        @RequestParam @Min(1) toSequence: Long,
        @RequestParam(required = false) @Min(1) contextFromSequence: Long?,
    ): ResponseEntity<AppResponse<ContextClassificationSnapshotResponse>> = ResponseEntity.ok(
        AppResponse.success(
            ContextClassificationSnapshotResponse.from(
                snapshotService(noteId, afterSequence, toSequence, contextFromSequence),
            ),
        ),
    )

    @PutMapping("/internal/v1/notes/{noteId}/context-classification/runs/{runKey}")
    fun apply(
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @PathVariable @Pattern(regexp = "^[A-Za-z0-9_-]{1,64}$") runKey: String,
        @RequestBody rawBody: String,
    ): ResponseEntity<AppResponse<ContextClassificationRunResponse>> {
        val canonical = payloadCodec.canonicalize(rawBody)
        val command = ApplyRunRequest(objectMapper.readTree(rawBody)).toCommand(noteId, runKey, canonical.sha256)
        return ResponseEntity.ok(AppResponse.success(ContextClassificationRunResponse.from(applyService(command))))
    }

    @GetMapping("/internal/v1/notes/{noteId}/context-classification/runs/{runKey}")
    fun run(
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @PathVariable @Pattern(regexp = "^[A-Za-z0-9_-]{1,64}$") runKey: String,
    ): ResponseEntity<AppResponse<ContextClassificationRunResponse>> = ResponseEntity.ok(
        AppResponse.success(ContextClassificationRunResponse.from(runService(noteId, runKey))),
    )
}
