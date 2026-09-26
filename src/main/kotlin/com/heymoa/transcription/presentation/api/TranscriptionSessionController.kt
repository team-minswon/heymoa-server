package com.heymoa.transcription.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.transcription.application.GetCurrentTranscriptionSessionService
import com.heymoa.transcription.application.GetTranscriptionSessionService
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.presentation.api.dto.CurrentTranscriptionSessionResponse
import com.heymoa.transcription.presentation.api.dto.StartTranscriptionSessionRequest
import com.heymoa.transcription.presentation.api.dto.TranscriptionSessionResponse
import jakarta.validation.Valid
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
    private val getCurrentService: GetCurrentTranscriptionSessionService,
) {
    @PostMapping("/v1/notes/{noteId}/transcription-sessions")
    fun start(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @Valid @RequestBody(required = false) request: StartTranscriptionSessionRequest?,
    ): ResponseEntity<AppResponse<TranscriptionSessionResponse>> {
        val clientInstanceId = request?.clientInstanceId?.takeIf { it.isNotBlank() }
        val command = StartTranscriptionSessionCommand(principal.userId, noteId, clientInstanceId)
        val started = startService(command)
        val response = TranscriptionSessionResponse.from(started.session)
        // 같은 사람이 이미 연 세션이면 새로 만든 것이 없다. 브라우저는 둘을 가리지 않고 같은 세션에 붙는다
        val status = if (started.created) HttpStatus.CREATED else HttpStatus.OK
        return ResponseEntity.status(status).body(AppResponse.success(response))
    }

    @GetMapping("/v1/transcription-sessions/{sessionId}")
    fun get(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable sessionId: String,
    ): ResponseEntity<AppResponse<TranscriptionSessionResponse>> {
        val result = getService(principal.userId, sessionId)
        return ResponseEntity.ok(AppResponse.success(TranscriptionSessionResponse.from(result)))
    }

    @GetMapping("/v1/notes/{noteId}/transcription-sessions/current")
    fun getCurrent(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<CurrentTranscriptionSessionResponse?>> {
        val result = getCurrentService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(result?.let(CurrentTranscriptionSessionResponse::from)))
    }
}
