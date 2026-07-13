package com.heymoa.transcription.presentation.api

import com.heymoa.common.presentation.api.openapi.OpenApiConfig
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.transcription.application.GetNoteTranscriptService
import com.heymoa.transcription.presentation.api.dto.TranscriptResponse
import com.heymoa.transcription.presentation.api.dto.TranscriptResponse.TranscriptSegmentResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class TranscriptController(private val getNoteTranscriptService: GetNoteTranscriptService) {
    @GetMapping("/v1/notes/{noteId}/transcript")
    @Operation(summary = "노트 확정 전사 조회")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    fun get(
        @Parameter(hidden = true) @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<TranscriptResponse>> {
        val segments = getNoteTranscriptService(principal.userId, noteId).map(TranscriptSegmentResponse::from)
        return ResponseEntity.ok(AppResponse.success(TranscriptResponse(segments)))
    }
}
