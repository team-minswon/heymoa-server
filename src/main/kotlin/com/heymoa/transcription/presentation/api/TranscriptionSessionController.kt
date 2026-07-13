package com.heymoa.transcription.presentation.api

import com.heymoa.common.presentation.api.openapi.OpenApiConfig
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.transcription.application.GetTranscriptionSessionService
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.dto.AudioFormat
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.presentation.api.dto.StartTranscriptionSessionRequest
import com.heymoa.transcription.presentation.api.dto.TranscriptionSessionResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
@Tag(name = "Transcription Session", description = "실시간 전사 세션 API")
class TranscriptionSessionController(
    private val startService: StartTranscriptionSessionService,
    private val getService: GetTranscriptionSessionService,
) {
    @PostMapping("/v1/notes/{noteId}/transcription-sessions")
    @Operation(summary = "전사 세션 생성")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    fun start(
        @Parameter(hidden = true) @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @Valid @RequestBody request: StartTranscriptionSessionRequest,
    ): ResponseEntity<AppResponse<TranscriptionSessionResponse>> {
        val format = request.audioFormat
        val result = startService(
            StartTranscriptionSessionCommand(
                principal.userId,
                noteId,
                AudioFormat(format.mimeType, format.sampleRate, format.channels),
            ),
        )
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(AppResponse.success(TranscriptionSessionResponse.from(result)))
    }

    @GetMapping("/v1/transcription-sessions/{sessionId}")
    @Operation(summary = "전사 세션 상태 조회")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    fun get(
        @Parameter(hidden = true) @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) sessionId: String,
    ): ResponseEntity<AppResponse<TranscriptionSessionResponse>> = ResponseEntity.ok(
        AppResponse.success(TranscriptionSessionResponse.from(getService(principal.userId, sessionId))),
    )
}
