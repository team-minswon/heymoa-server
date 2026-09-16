package com.heymoa.transcription.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.transcription.application.GetNoteTranscriptService
import com.heymoa.transcription.presentation.api.dto.TranscriptResponse
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class TranscriptController(private val getNoteTranscriptService: GetNoteTranscriptService) {
    @GetMapping("/v1/notes/{noteId}/transcript")
    fun get(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<TranscriptResponse>> {
        val transcript = getNoteTranscriptService(principal.userId, noteId)
        val body = AppResponse.success(TranscriptResponse.from(transcript))

        return ResponseEntity.ok(body)
    }
}
