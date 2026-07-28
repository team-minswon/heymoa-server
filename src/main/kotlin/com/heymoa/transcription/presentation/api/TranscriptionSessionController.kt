package com.heymoa.transcription.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.transcription.application.GetCurrentTranscriptionSessionService
import com.heymoa.transcription.application.GetTranscriptionSessionService
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.presentation.api.dto.CurrentTranscriptionSessionResponse
import com.heymoa.transcription.presentation.api.dto.TranscriptionSessionResponse
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class TranscriptionSessionController(
    private val startService: StartTranscriptionSessionService,
    private val getService: GetTranscriptionSessionService,
    private val getCurrentService: GetCurrentTranscriptionSessionService,
) {
    @PostMapping("/v1/notes/{noteId}/transcription-sessions")
    fun start(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<TranscriptionSessionResponse>> {
        val command = StartTranscriptionSessionCommand(principal.userId, noteId)
        val result = startService(command)
        val response = TranscriptionSessionResponse.from(result)
        val body = AppResponse.success(response)

        return ResponseEntity.status(HttpStatus.CREATED).body(body)
    }

    @GetMapping("/v1/transcription-sessions/{sessionId}")
    fun get(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) sessionId: String,
    ): ResponseEntity<AppResponse<TranscriptionSessionResponse>> {
        val result = getService(principal.userId, sessionId)
        val response = TranscriptionSessionResponse.from(result)
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }

    @GetMapping("/v1/notes/{noteId}/transcription-sessions/current")
    fun getCurrent(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<CurrentTranscriptionSessionResponse?>> {
        val result = getCurrentService(principal.userId, noteId)
        val response = result?.let(CurrentTranscriptionSessionResponse::from)
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }
}
