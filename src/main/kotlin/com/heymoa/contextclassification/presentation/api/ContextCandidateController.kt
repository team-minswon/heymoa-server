package com.heymoa.contextclassification.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.contextclassification.application.GetContextCandidateRevisionsService
import com.heymoa.contextclassification.application.GetContextCandidatesService
import com.heymoa.contextclassification.presentation.api.dto.ContextCandidateRevisionHistoryResponse
import com.heymoa.contextclassification.presentation.api.dto.ContextCandidateSnapshotResponse
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class ContextCandidateController(
    private val getContextCandidatesService: GetContextCandidatesService,
    private val getContextCandidateRevisionsService: GetContextCandidateRevisionsService,
) {
    @GetMapping("/v1/notes/{noteId}/context-candidates")
    fun getContextCandidates(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<ContextCandidateSnapshotResponse>> {
        val response = ContextCandidateSnapshotResponse.from(getContextCandidatesService(principal.userId, noteId))
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @GetMapping("/v1/notes/{noteId}/context-candidates/{candidateId}/revisions")
    fun getContextCandidateRevisions(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @PathVariable @Size(min = 13, max = 13) candidateId: String,
    ): ResponseEntity<AppResponse<ContextCandidateRevisionHistoryResponse>> {
        val response = ContextCandidateRevisionHistoryResponse.from(
            getContextCandidateRevisionsService(principal.userId, noteId, candidateId),
        )
        return ResponseEntity.ok(AppResponse.success(response))
    }
}
