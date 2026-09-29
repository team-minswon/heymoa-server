package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.GetMeetingAnalysisRequestBodyService
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

// heymoa-ai 전용. 호출자 검증은 InternalTokenAuthenticationFilter 가 경로 단위로 한다
@RestController
class InternalMeetingAnalysisController(
    private val getMeetingAnalysisRequestBodyService: GetMeetingAnalysisRequestBodyService,
) {
    /**
     * 예전에 POST 로 보내던 본문을 **봉투 없이** 그대로 준다. ai 가 그 본문을 입력 판본으로 삼으므로 다시 직렬화하지
     * 않는다 — 한 글자라도 바뀌면 같은 요청의 재수신이 다른 입력이 된다.
     */
    @GetMapping("/internal/v1/meeting-analyses/{requestId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getRequestBody(@PathVariable requestId: String): ResponseEntity<String> =
        ResponseEntity.ok(getMeetingAnalysisRequestBodyService(requestId))
}
