package com.heymoa.diarization.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.diarization.application.AssignNoteSpeakerService
import com.heymoa.diarization.application.AssignSegmentSpeakerService
import com.heymoa.diarization.application.UnassignSegmentSpeakerService
import com.heymoa.diarization.domain.SpeakerLabel
import com.heymoa.diarization.presentation.api.dto.AssignSegmentSpeakerRequest
import com.heymoa.diarization.presentation.api.dto.AssignSpeakerRequest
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
    private val assignSegmentSpeaker: AssignSegmentSpeakerService,
    private val unassignSegmentSpeaker: UnassignSegmentSpeakerService,
) {
    @PutMapping("/v1/notes/{noteId}/speakers/{label}")
    fun assign(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @PathVariable @Pattern(regexp = SpeakerLabel.PATTERN) label: String,
        @RequestBody @Valid request: AssignSpeakerRequest,
    ): ResponseEntity<AppResponse<SpeakerListResponse>> {
        val diarization = assignNoteSpeaker(
            userId = principal.userId,
            noteId = noteId,
            label = label,
            assignment = request.toAssignment(),
        )
        return ResponseEntity.ok(AppResponse.success(SpeakerListResponse.from(diarization)))
    }

    @PutMapping("/v1/notes/{noteId}/segments/{segmentId}/speaker")
    fun assignSegment(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @PathVariable segmentId: String,
        @RequestBody @Valid request: AssignSegmentSpeakerRequest,
    ): ResponseEntity<AppResponse<SegmentSpeakerResponse>> {
        val target = request.toTarget()
        val speaker = if (target == null) {
            unassignSegmentSpeaker(principal.userId, noteId, segmentId)
        } else {
            assignSegmentSpeaker(principal.userId, noteId, segmentId, target)
        }
        return ResponseEntity.ok(AppResponse.success(SegmentSpeakerResponse.from(speaker)))
    }
}
