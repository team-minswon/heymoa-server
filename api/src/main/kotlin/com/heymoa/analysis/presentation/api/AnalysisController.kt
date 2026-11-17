package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.EndMeetingService
import com.heymoa.analysis.application.GetLatestAnalysisService
import com.heymoa.analysis.application.GetMeetingAnalysisFlowService
import com.heymoa.analysis.application.RequestMeetingAnalysisService
import com.heymoa.analysis.presentation.api.dto.AnalysisResultResponse
import com.heymoa.analysis.presentation.api.dto.MeetingAnalysisFlowResponse
import com.heymoa.analysis.presentation.api.dto.MeetingAnalysisRequestResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.note.presentation.api.dto.NoteResponse
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class AnalysisController(
    private val endMeetingService: EndMeetingService,
    private val getLatestAnalysisService: GetLatestAnalysisService,
    private val getAnalysisFlowService: GetMeetingAnalysisFlowService,
    private val requestAnalysisService: RequestMeetingAnalysisService,
) {
    @PostMapping("/v1/notes/{noteId}/meeting-end")
    fun endMeeting(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<NoteResponse>> {
        val result = endMeetingService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(NoteResponse.from(result)))
    }

    @GetMapping("/v1/notes/{noteId}/analyses/flow")
    fun getAnalysisFlow(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<MeetingAnalysisFlowResponse>> {
        val flow = getAnalysisFlowService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(MeetingAnalysisFlowResponse.from(noteId, flow)))
    }

    @PostMapping("/v1/notes/{noteId}/analyses")
    fun requestAnalysis(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<MeetingAnalysisRequestResponse>> {
        val result = requestAnalysisService(principal.userId, noteId)
        return ResponseEntity.status(HttpStatus.ACCEPTED)
            .body(AppResponse.success(MeetingAnalysisRequestResponse.from(noteId, result)))
    }

    @GetMapping("/v1/notes/{noteId}/analyses/latest")
    fun getLatestAnalysis(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<AnalysisResultResponse>> {
        val view = getLatestAnalysisService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(AnalysisResultResponse.from(view)))
    }
}
