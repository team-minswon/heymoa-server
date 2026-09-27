package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.ReceiveMeetingAnalysisCallbackService
import com.heymoa.analysis.application.RecordMeetingAnalysisRejectionHandler
import com.heymoa.common.application.exception.AiResultInvalidException
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class MeetingAnalysisCallbackController(
    private val receive: ReceiveMeetingAnalysisCallbackService,
    private val reader: MeetingAnalysisCallbackReader,
    private val rejection: RecordMeetingAnalysisRejectionHandler,
) {
    @PostMapping("/internal/v1/callbacks/meeting-analyses/{requestId}")
    fun receive(@PathVariable requestId: String, @RequestBody body: String): ResponseEntity<Unit> {
        try {
            receive(requestId, reader.read(requestId, body))
        } catch (error: AiResultInvalidException) {
            // 읽기의 모양 검사와 수신의 규칙 검사가 모두 여기로 온다. ai 는 400 뒤 다시 보내지 않는다
            rejection(requestId, error)
            throw error
        }
        return ResponseEntity.noContent().build()
    }
}
