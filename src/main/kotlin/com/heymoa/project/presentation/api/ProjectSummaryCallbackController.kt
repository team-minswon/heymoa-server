package com.heymoa.project.presentation.api

import com.heymoa.project.application.ReceiveProjectSummaryCallbackService
import jakarta.validation.constraints.Pattern
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class ProjectSummaryCallbackController(
    private val reader: ProjectSummaryCallbackReader,
    private val receive: ReceiveProjectSummaryCallbackService,
) {
    @PostMapping("/internal/v1/callbacks/project-analyses/{requestId}", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun receive(
        @PathVariable @Pattern(regexp = "^[0-9A-HJKMNP-TV-Z]{13}$") requestId: String,
        @RequestBody body: String,
    ): ResponseEntity<Unit> {
        receive(requestId, reader.read(body))
        return ResponseEntity.noContent().build()
    }
}
