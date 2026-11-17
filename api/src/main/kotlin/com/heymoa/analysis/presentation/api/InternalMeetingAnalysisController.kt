package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.GetMeetingAnalysisRequestBodyService
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class InternalMeetingAnalysisController(
    private val getMeetingAnalysisRequestBodyService: GetMeetingAnalysisRequestBodyService,
) {
    /** 보관한 본문을 봉투 없이 그대로 돌려줍니다. ai 가 이 본문을 입력 판본으로 삼으므로 다시 직렬화하지 않습니다. */
    @GetMapping("/internal/v1/meeting-analyses/{requestId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getRequestBody(@PathVariable requestId: String): ResponseEntity<String> =
        ResponseEntity.ok(getMeetingAnalysisRequestBodyService(requestId))
}
