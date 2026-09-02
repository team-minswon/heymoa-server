package com.heymoa.contextclassification.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.contextclassification.application.GetProposalChangesService
import com.heymoa.contextclassification.presentation.api.dto.ProposalChangeCursorCodec
import com.heymoa.contextclassification.presentation.api.dto.ProposalChangesResponse
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class InternalProposalChangeController(private val getProposalChangesService: GetProposalChangesService) {
    @GetMapping("/internal/v1/notes/{noteId}/proposal-changes")
    fun changes(
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @RequestParam(required = false) @Pattern(regexp = ProposalChangeCursorCodec.PATTERN) since: String?,
        @RequestParam(defaultValue = DEFAULT_LIMIT) @Min(1) @Max(MAX_LIMIT) limit: Int,
    ): ResponseEntity<AppResponse<ProposalChangesResponse>> {
        val changes = getProposalChangesService(noteId, since?.let(ProposalChangeCursorCodec::decode), limit)
        return ResponseEntity.ok(AppResponse.success(ProposalChangesResponse.from(changes)))
    }

    companion object {
        const val DEFAULT_LIMIT = "100"
        const val MAX_LIMIT = 500L
    }
}
