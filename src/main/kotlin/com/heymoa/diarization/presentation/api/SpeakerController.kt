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
        // **숫자로 시작할 수 있다.** 업체가 `SPEAKER_00` 을 주면 저장되는 라벨이 `00` 이라
        // (`ReceiveDiarizationResultService.normalize`), 첫 글자를 문자로 강제하면
        // **분리는 됐는데 사람이 이름을 못 다는** 상태가 된다
        @PathVariable @Pattern(regexp = "^[A-Z0-9]{1,8}$") label: String,
        @RequestBody @Valid request: AssignSpeakerRequest,
    ): ResponseEntity<AppResponse<SpeakerListResponse>> {
        val diarization = assignNoteSpeaker(principal.userId, noteId, label, request.userId)
        return ResponseEntity.ok(AppResponse.success(SpeakerListResponse.from(diarization)))
    }
}
