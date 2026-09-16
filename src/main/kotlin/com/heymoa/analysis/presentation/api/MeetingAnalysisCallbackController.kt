package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.ReceiveMeetingAnalysisCallbackService
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class MeetingAnalysisCallbackController(
    private val receive: ReceiveMeetingAnalysisCallbackService,
    private val reader: MeetingAnalysisCallbackReader,
) {
    @PostMapping("/internal/v1/callbacks/meeting-analyses/{requestId}")
    fun receive(@PathVariable requestId: String, @RequestBody body: String): ResponseEntity<Unit> {
        receive(requestId, reader.read(requestId, body))
        return ResponseEntity.noContent().build()
    }
}
