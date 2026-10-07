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

    /** 회의 뒤 분석 흐름 상태. 화면이 이 값으로 분석 중·검토 가능·재요청 버튼을 가른다. */
    @GetMapping("/v1/notes/{noteId}/analyses/flow")
    fun getAnalysisFlow(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<MeetingAnalysisFlowResponse>> {
        val flow = getAnalysisFlowService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(MeetingAnalysisFlowResponse.from(noteId, flow)))
    }

    /** 분석 실패·요청 전 노트의 분석을 **멤버 누구나** 다시 요청한다. 결과는 콜백으로 오므로 202 다. */
    @PostMapping("/v1/notes/{noteId}/analyses")
    fun requestAnalysis(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<MeetingAnalysisRequestResponse>> {
        val result = requestAnalysisService(principal.userId, noteId)
        return ResponseEntity.status(HttpStatus.ACCEPTED)
            .body(AppResponse.success(MeetingAnalysisRequestResponse.from(noteId, result)))
    }

    /** 지난 노트의 구형 분석 결과를 읽는다. 새로 만드는 경로는 없다. */
    @GetMapping("/v1/notes/{noteId}/analyses/latest")
    fun getLatestAnalysis(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<AnalysisResultResponse>> {
        val view = getLatestAnalysisService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(AnalysisResultResponse.from(view)))
    }
}
