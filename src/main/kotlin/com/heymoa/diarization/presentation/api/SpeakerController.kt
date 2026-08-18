package com.heymoa.diarization.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.diarization.application.AssignNoteSpeakerService
import com.heymoa.diarization.presentation.api.dto.AssignSpeakerRequest
import com.heymoa.diarization.presentation.api.dto.SpeakerListResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class SpeakerController(private val assignNoteSpeaker: AssignNoteSpeakerService) {
    /**
     * **응답이 화자 목록 전체다.** 한 명을 연결하면 다른 화자에게서 그 사람이 떨어지므로
     * 부분 응답으로는 화면이 안 맞는다.
     */
    @PutMapping("/v1/notes/{noteId}/speakers/{label}")
    fun assign(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @PathVariable @Pattern(regexp = "^[A-Z][A-Z0-9]{0,7}$") label: String,
        @RequestBody @Valid request: AssignSpeakerRequest,
    ): ResponseEntity<AppResponse<SpeakerListResponse>> {
        val diarization = assignNoteSpeaker(principal.userId, noteId, label, request.userId)
        return ResponseEntity.ok(AppResponse.success(SpeakerListResponse.from(diarization)))
    }
}
