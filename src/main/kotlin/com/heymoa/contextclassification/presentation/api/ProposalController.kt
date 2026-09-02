package com.heymoa.contextclassification.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.contextclassification.application.GetProposalRevisionsService
import com.heymoa.contextclassification.application.GetProposalsService
import com.heymoa.contextclassification.presentation.api.dto.ProposalRevisionHistoryResponse
import com.heymoa.contextclassification.presentation.api.dto.ProposalsResponse
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class ProposalController(
    private val getProposalsService: GetProposalsService,
    private val getProposalRevisionsService: GetProposalRevisionsService,
) {
    @GetMapping("/v1/notes/{noteId}/proposals")
    fun getProposals(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<ProposalsResponse>> =
        ResponseEntity.ok(AppResponse.success(ProposalsResponse.from(getProposalsService(principal.userId, noteId))))

    @GetMapping("/v1/notes/{noteId}/proposals/{proposalId}/revisions")
    fun getProposalRevisions(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @PathVariable @Size(min = 13, max = 13) proposalId: String,
    ): ResponseEntity<AppResponse<ProposalRevisionHistoryResponse>> = ResponseEntity.ok(
        AppResponse.success(
            ProposalRevisionHistoryResponse.from(getProposalRevisionsService(principal.userId, noteId, proposalId)),
        ),
    )
}
