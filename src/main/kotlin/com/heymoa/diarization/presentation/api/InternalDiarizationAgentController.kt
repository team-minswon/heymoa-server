package com.heymoa.diarization.presentation.api

import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.agentchat.presentation.api.AgentApi
import com.heymoa.agentchat.presentation.api.ApprovedAgentWrite
import com.heymoa.agentchat.presentation.api.dto.AgentWriteResponse
import com.heymoa.common.presentation.api.response.AppResponse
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
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 앱 안 에이전트가 사용자 이름으로 하는 화자 지정입니다. 공개 [SpeakerController] 를 거울로 옮겼고, 지정 결과로 덮어씁니다. */
@AgentApi
@RestController
class InternalDiarizationAgentController(
    private val assignNoteSpeaker: AssignNoteSpeakerService,
    private val assignNoteSpeakers: AssignNoteSpeakersService,
    private val assignSegmentSpeaker: AssignSegmentSpeakerService,
) {
    @ApprovedAgentWrite(AgentWriteOperation.SPEAKERS_ASSIGN, scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @PutMapping("/internal/v1/notes/{noteId}/speakers")
    fun assignAll(
        @PathVariable noteId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @RequestBody @Valid request: AssignSpeakersRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<SpeakerListResponse>>> {
        val diarization = assignNoteSpeakers(requestedBy, noteId, request.assignments.map { it.toCommand() })
        val response =
            AgentWriteResponse.of(SpeakerListResponse.from(diarization), AgentWriteTargetKind.SPEAKERS, noteId)
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @ApprovedAgentWrite(
        AgentWriteOperation.SPEAKER_LABEL_ASSIGN,
        scope = AgentScopeTarget.NOTE,
        scopeVariable = "noteId",
    )
    @PutMapping("/internal/v1/notes/{noteId}/speakers/{label}")
    fun assign(
        @PathVariable noteId: String,
        // 공개 경로와 같은 제약입니다. 이유는 `SpeakerController.assign` 에 있습니다
        @PathVariable @Pattern(regexp = "^[A-Z0-9]{1,8}$") label: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @RequestBody @Valid request: AssignSpeakerRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<SpeakerListResponse>>> {
        val diarization = assignNoteSpeaker(
            userId = requestedBy,
            noteId = noteId,
            label = label,
            targetParticipantId = request.participantId,
            targetUserId = request.userId,
            targetGuestId = request.guestId,
        )
        val response =
            AgentWriteResponse.of(SpeakerListResponse.from(diarization), AgentWriteTargetKind.SPEAKERS, noteId)
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @ApprovedAgentWrite(
        AgentWriteOperation.SEGMENT_SPEAKER_ASSIGN,
        scope = AgentScopeTarget.NOTE,
        scopeVariable = "noteId",
    )
    @PutMapping("/internal/v1/notes/{noteId}/segments/{segmentId}/speaker")
    fun assignSegment(
        @PathVariable noteId: String,
        @PathVariable segmentId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @RequestBody @Valid request: AssignSegmentSpeakerRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<SegmentSpeakerResponse>>> {
        val speaker = assignSegmentSpeaker(
            userId = requestedBy,
            noteId = noteId,
            segmentId = segmentId,
            targetParticipantId = request.participantId,
            targetUserId = request.userId,
            targetGuestId = request.guestId,
        )
        val response =
            AgentWriteResponse.of(SegmentSpeakerResponse.from(speaker), AgentWriteTargetKind.SEGMENT, segmentId)
        return ResponseEntity.ok(AppResponse.success(response))
    }
}
