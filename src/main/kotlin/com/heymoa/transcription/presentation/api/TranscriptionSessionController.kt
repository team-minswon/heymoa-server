package com.heymoa.transcription.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.transcription.application.GetTranscriptionSessionService
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.dto.AudioFormat
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.presentation.api.dto.StartTranscriptionSessionRequest
import com.heymoa.transcription.presentation.api.dto.TranscriptionSessionResponse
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
class TranscriptionSessionController(
    private val startService: StartTranscriptionSessionService,
    private val getService: GetTranscriptionSessionService,
) {
    @PostMapping("/v1/notes/{noteId}/transcription-sessions")
    fun start(
        @AuthenticationPrincipal principal: UserPrincipal,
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
    fun get(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) sessionId: String,
    ): ResponseEntity<AppResponse<TranscriptionSessionResponse>> = ResponseEntity.ok(
        AppResponse.success(TranscriptionSessionResponse.from(getService(principal.userId, sessionId))),
    )
}
