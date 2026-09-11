package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.EndMeetingService
import com.heymoa.analysis.application.GetLatestAnalysisService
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
    private val getLatestAnalysisService: GetLatestAnalysisService,
) {
    @PostMapping("/v1/notes/{noteId}/meeting-end")
    fun endMeeting(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
    ): ResponseEntity<Void> {
        endMeetingService(principal.userId, noteId.toString())
        return ResponseEntity.noContent().build()
    }

    /** 지난 노트의 구형 분석 결과를 읽는다. 새로 만드는 경로는 없다. */
    @GetMapping("/v1/notes/{noteId}/analyses/latest")
    fun getLatestAnalysis(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
    ): ResponseEntity<AppResponse<AnalysisResultResponse>> {
        val view = getLatestAnalysisService(principal.userId, noteId.toString())
        return ResponseEntity.ok(AppResponse.success(AnalysisResultResponse.from(view)))
    }
}
