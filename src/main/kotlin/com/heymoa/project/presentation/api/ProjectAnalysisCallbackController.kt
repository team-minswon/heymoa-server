package com.heymoa.project.presentation.api

import com.heymoa.project.application.ReceiveProjectComparisonCallbackService
import com.heymoa.project.application.ReceiveProjectSummaryCallbackService
import io.hypersistence.tsid.TSID
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class ProjectAnalysisCallbackController(
    private val reader: ProjectAnalysisCallbackReader,
    private val receive: ReceiveProjectSummaryCallbackService,
    private val comparisons: ReceiveProjectComparisonCallbackService,
) {
    @PostMapping("/internal/v1/callbacks/project-analyses/{requestId}", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun receive(@PathVariable requestId: TSID, @RequestBody body: String): ResponseEntity<Unit> {
        when (val callback = reader.read(body)) {
            is ProjectAnalysisCallbackReader.Callback.Summary -> receive(requestId.toString(), callback.command)
            is ProjectAnalysisCallbackReader.Callback.Comparison -> comparisons(requestId.toString(), callback.command)
        }
        return ResponseEntity.noContent().build()
    }
}
