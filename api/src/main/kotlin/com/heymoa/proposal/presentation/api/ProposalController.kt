package com.heymoa.proposal.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.proposal.application.GetProposalRevisionsService
import com.heymoa.proposal.application.GetProposalsService
import com.heymoa.proposal.presentation.api.dto.ProposalRevisionHistoryResponse
import com.heymoa.proposal.presentation.api.dto.ProposalsResponse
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
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<ProposalsResponse>> {
        val result = getProposalsService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(ProposalsResponse.from(result)))
    }

    @GetMapping("/v1/notes/{noteId}/proposals/{proposalId}/revisions")
    fun getProposalRevisions(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @PathVariable proposalId: String,
    ): ResponseEntity<AppResponse<ProposalRevisionHistoryResponse>> {
        val result = getProposalRevisionsService(principal.userId, noteId, proposalId)
        return ResponseEntity.ok(AppResponse.success(ProposalRevisionHistoryResponse.from(result)))
    }
}
