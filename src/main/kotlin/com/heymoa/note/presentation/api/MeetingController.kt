package com.heymoa.note.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.note.application.PauseMeetingService
import com.heymoa.note.application.ResumeMeetingService
import com.heymoa.note.presentation.api.dto.MeetingStatusResponse
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class MeetingController(
    private val pauseMeetingService: PauseMeetingService,
    private val resumeMeetingService: ResumeMeetingService,
) {
    @PostMapping("/v1/notes/{noteId}/meeting-pause")
    fun pauseMeeting(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<MeetingStatusResponse>> {
        val meetingStatus = pauseMeetingService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(MeetingStatusResponse(meetingStatus)))
    }

    @PostMapping("/v1/notes/{noteId}/meeting-resume")
    fun resumeMeeting(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<MeetingStatusResponse>> {
        val meetingStatus = resumeMeetingService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(MeetingStatusResponse(meetingStatus)))
    }
}
