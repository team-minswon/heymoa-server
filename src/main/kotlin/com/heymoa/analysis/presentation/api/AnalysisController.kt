package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.AnalysisDispatchHandler
import com.heymoa.analysis.application.EndMeetingService
import com.heymoa.analysis.application.GetLatestAnalysisService
import com.heymoa.analysis.application.RequestAnalysisService
import com.heymoa.analysis.presentation.api.dto.AnalysisResponse
import com.heymoa.analysis.presentation.api.dto.AnalysisResultResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import io.hypersistence.tsid.TSID
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class AnalysisController(
    private val endMeetingService: EndMeetingService,
    private val requestAnalysisService: RequestAnalysisService,
    private val analysisDispatchHandler: AnalysisDispatchHandler,
    private val getLatestAnalysisService: GetLatestAnalysisService,
) {
    @PostMapping("/v1/notes/{noteId}/meeting-end")
    fun endMeeting(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
    ): ResponseEntity<AppResponse<AnalysisResponse>> {
        val result = endMeetingService(principal.userId, noteId.toString())
        analysisDispatchHandler.dispatchAsync(result)
        return ResponseEntity.accepted().body(AppResponse.success(AnalysisResponse.from(result)))
    }

    @PostMapping("/v1/notes/{noteId}/analyses")
    fun requestAnalysis(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
    ): ResponseEntity<AppResponse<AnalysisResponse>> {
        val result = requestAnalysisService(principal.userId, noteId.toString())
        analysisDispatchHandler.dispatchAsync(result)
        return ResponseEntity.accepted().body(AppResponse.success(AnalysisResponse.from(result)))
    }

    @GetMapping("/v1/notes/{noteId}/analyses/latest")
    fun getLatestAnalysis(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
    ): ResponseEntity<AppResponse<AnalysisResultResponse>> {
        val view = getLatestAnalysisService(principal.userId, noteId.toString())
        return ResponseEntity.ok(AppResponse.success(AnalysisResultResponse.from(view)))
    }
}
