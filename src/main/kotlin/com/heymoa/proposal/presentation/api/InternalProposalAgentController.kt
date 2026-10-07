package com.heymoa.proposal.presentation.api

import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.presentation.api.AgentApi
import com.heymoa.agentchat.presentation.api.AgentRead
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.proposal.application.GetProposalRevisionsService
import com.heymoa.proposal.application.GetProposalsService
import com.heymoa.proposal.presentation.api.dto.ProposalRevisionHistoryResponse
import com.heymoa.proposal.presentation.api.dto.ProposalsResponse
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 앱 안 에이전트가 사용자 이름으로 읽는 제안과 제안 이력. 공개 경로를 거울로 옮겼다. */
@AgentApi
@RestController
class InternalProposalAgentController(
    private val getProposalsService: GetProposalsService,
    private val getProposalRevisionsService: GetProposalRevisionsService,
) {
    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v1/notes/{noteId}/proposals")
    fun getProposals(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<ProposalsResponse>> {
        val result = getProposalsService(requestedBy, noteId)
        return ResponseEntity.ok(AppResponse.success(ProposalsResponse.from(result)))
    }

    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v1/notes/{noteId}/proposals/{proposalId}/revisions")
    fun getProposalRevisions(
        @PathVariable noteId: String,
        @PathVariable proposalId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<ProposalRevisionHistoryResponse>> {
        val result = getProposalRevisionsService(requestedBy, noteId, proposalId)
        return ResponseEntity.ok(AppResponse.success(ProposalRevisionHistoryResponse.from(result)))
    }
}
