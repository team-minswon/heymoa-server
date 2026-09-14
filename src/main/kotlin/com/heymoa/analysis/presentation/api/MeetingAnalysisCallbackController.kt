package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.ReceiveMeetingAnalysisCallbackService
import io.hypersistence.tsid.TSID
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
    fun receive(@PathVariable requestId: TSID, @RequestBody body: String): ResponseEntity<Unit> {
        val id = requestId.toString()
        receive(id, reader.read(id, body))
        return ResponseEntity.noContent().build()
    }
}
