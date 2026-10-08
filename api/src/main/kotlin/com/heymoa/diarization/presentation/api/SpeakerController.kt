package com.heymoa.diarization.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.diarization.application.AssignNoteSpeakerService
import com.heymoa.diarization.application.AssignNoteSpeakersService
import com.heymoa.diarization.application.AssignSegmentSpeakerService
import com.heymoa.diarization.presentation.api.dto.AssignSegmentSpeakerRequest
import com.heymoa.diarization.presentation.api.dto.AssignSpeakerRequest
import com.heymoa.diarization.presentation.api.dto.AssignSpeakersRequest
import com.heymoa.diarization.presentation.api.dto.SegmentSpeakerResponse
import com.heymoa.diarization.presentation.api.dto.SpeakerListResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Pattern
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class SpeakerController(
    private val assignNoteSpeaker: AssignNoteSpeakerService,
    private val assignNoteSpeakers: AssignNoteSpeakersService,
    private val assignSegmentSpeaker: AssignSegmentSpeakerService,
) {
    /**
     * 화자 여럿을 한 번에 연결한다. **본문에 실린 라벨만 바꾼다** — 없는 라벨의 지정은 그대로다.
     *
     * 한 명씩 부르면 요청이 화자 수만큼 나가고 중간에 실패하면 절반만 붙은 상태가 남는다.
     */
    @PutMapping("/v1/notes/{noteId}/speakers")
    fun assignAll(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @RequestBody @Valid request: AssignSpeakersRequest,
    ): ResponseEntity<AppResponse<SpeakerListResponse>> {
        val diarization = assignNoteSpeakers(principal.userId, noteId, request.assignments.map { it.toCommand() })
        return ResponseEntity.ok(AppResponse.success(SpeakerListResponse.from(diarization)))
    }

    /**
     * **이것이 「이 화자의 모든 발화에 적용」이다.** 이 라벨에 달린 발화 단위 지정을 함께
     * 지운다 — 그래야 「모든」이 말 그대로가 된다. 몇 건이 지워지는지는 화면이 누르기 전에
     * 확인으로 보여준다.
     *
     * **응답이 화자 목록 전체다.** V41 이후로는 딸려 바뀌는 화자가 없지만, 화면이 이 응답
     * 하나로 목록을 갈아 끼우고 있어 모양을 유지한다.
     */
    @PutMapping("/v1/notes/{noteId}/speakers/{label}")
    fun assign(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        // **숫자로 시작할 수 있다.** 보통은 `SpeakerLabel` 이 `A`·`B` 로 옮겨 주지만, 모르는
        // 모양이 오면 받아낼 수 있는 글자만 남기는 경로가 있어 `9X` 같은 것이 저장될 수 있다.
        // 첫 글자를 문자로 강제하면 **분리는 됐는데 사람이 이름을 못 다는** 상태가 된다
        @PathVariable @Pattern(regexp = "^[A-Z0-9]{1,8}$") label: String,
        @RequestBody @Valid request: AssignSpeakerRequest,
    ): ResponseEntity<AppResponse<SpeakerListResponse>> {
        val diarization = assignNoteSpeaker(
            userId = principal.userId,
            noteId = noteId,
            label = label,
            targetParticipantId = request.participantId,
            targetUserId = request.userId,
            targetGuestId = request.guestId,
        )
        return ResponseEntity.ok(AppResponse.success(SpeakerListResponse.from(diarization)))
    }

    /**
     * **이것이 「현재 발화에만 적용」이다.** 라벨은 맞는데 그 줄 하나만 남의 말로 붙은 경우다.
     *
     * 대상이 없으면 개별 지정을 **해제**한다 — 그 발화는 다시 라벨의 지정을 따른다.
     * 라벨 지정의 「대상 없음」(「참석자 중에 없다」)과 뜻이 다르다.
     *
     * **응답이 그 발화 한 줄이다.** 라벨 지정과 달리 딸려 바뀌는 화자가 없다.
     */
    @PutMapping("/v1/notes/{noteId}/segments/{segmentId}/speaker")
    fun assignSegment(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @PathVariable segmentId: String,
        @RequestBody @Valid request: AssignSegmentSpeakerRequest,
    ): ResponseEntity<AppResponse<SegmentSpeakerResponse>> {
        val speaker = assignSegmentSpeaker(
            userId = principal.userId,
            noteId = noteId,
            segmentId = segmentId,
            targetParticipantId = request.participantId,
            targetUserId = request.userId,
            targetGuestId = request.guestId,
        )
        return ResponseEntity.ok(AppResponse.success(SegmentSpeakerResponse.from(speaker)))
    }
}
