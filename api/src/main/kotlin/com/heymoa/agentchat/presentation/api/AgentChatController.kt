package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.CancelAgentChatTurnService
import com.heymoa.agentchat.application.CreateAgentChatService
import com.heymoa.agentchat.application.DeleteAgentChatService
import com.heymoa.agentchat.application.GetAgentChatMessagesService
import com.heymoa.agentchat.application.GetAgentChatsService
import com.heymoa.agentchat.application.RenameAgentChatService
import com.heymoa.agentchat.application.ResolveToolApprovalService
import com.heymoa.agentchat.application.SendAgentChatMessageService
import com.heymoa.agentchat.presentation.api.dto.AgentChatMessagesResponse
import com.heymoa.agentchat.presentation.api.dto.AgentChatResponse
import com.heymoa.agentchat.presentation.api.dto.AgentChatTurnStartedResponse
import com.heymoa.agentchat.presentation.api.dto.AgentChatsResponse
import com.heymoa.agentchat.presentation.api.dto.CreateAgentChatRequest
import com.heymoa.agentchat.presentation.api.dto.RenameAgentChatRequest
import com.heymoa.agentchat.presentation.api.dto.ResolveToolApprovalRequest
import com.heymoa.agentchat.presentation.api.dto.SendAgentChatMessageRequest
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.common.presentation.api.validation.DbInstant
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

@RestController
class AgentChatController(
    private val createAgentChatService: CreateAgentChatService,
    private val getAgentChatMessagesService: GetAgentChatMessagesService,
    private val getAgentChatsService: GetAgentChatsService,
    private val sendAgentChatMessageService: SendAgentChatMessageService,
    private val resolveToolApprovalService: ResolveToolApprovalService,
    private val cancelAgentChatTurnService: CancelAgentChatTurnService,
    private val deleteAgentChatService: DeleteAgentChatService,
    private val renameAgentChatService: RenameAgentChatService,
) {
    @PostMapping("/v1/workspaces/{workspaceId}/agent-chats")
    fun create(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: CreateAgentChatRequest,
    ): ResponseEntity<AppResponse<AgentChatResponse>> {
        val result = createAgentChatService(principal.userId, workspaceId, request.toCommand())
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(AgentChatResponse.from(result)))
    }

    @GetMapping("/v1/workspaces/{workspaceId}/agent-chats")
    fun chats(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @RequestParam(required = false) @Min(1) @Max(MAX_LIMIT) limit: Int?,
        @RequestParam(required = false) @DbInstant afterUpdatedAt: Instant?,
        @RequestParam(required = false) afterChatId: String?,
    ): ResponseEntity<AppResponse<AgentChatsResponse>> {
        val chats = AgentChatsResponse.from(
            getAgentChatsService(principal.userId, workspaceId, limit, afterUpdatedAt, afterChatId),
        )
        return ResponseEntity.ok(AppResponse.success(chats))
    }

    @PostMapping("/v1/agent-chats/{chatId}/messages")
    fun sendMessage(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable chatId: String,
        @Valid @RequestBody request: SendAgentChatMessageRequest,
    ): ResponseEntity<AppResponse<AgentChatTurnStartedResponse>> {
        val turnId =
            sendAgentChatMessageService(principal.userId, chatId, request.message, request.noteIds, request.projectIds)
        return accepted(turnId)
    }

    @PostMapping("/v1/agent-chats/{chatId}/turns/{turnId}/cancel")
    fun cancelTurn(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable chatId: String,
        @PathVariable turnId: String,
    ): ResponseEntity<Unit> {
        cancelAgentChatTurnService(principal.userId, chatId, turnId)
        return ResponseEntity.noContent().build()
    }

    @PostMapping("/v1/agent-chats/{chatId}/approvals/{approvalId}/resolve")
    fun resolveApproval(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable chatId: String,
        @PathVariable approvalId: String,
        @Valid @RequestBody request: ResolveToolApprovalRequest,
    ): ResponseEntity<AppResponse<AgentChatTurnStartedResponse>> {
        val turnId = resolveToolApprovalService(principal.userId, chatId, approvalId, request.toDecision())
        return accepted(turnId)
    }

    @DeleteMapping("/v1/agent-chats/{chatId}")
    fun delete(@AuthenticationPrincipal principal: UserPrincipal, @PathVariable chatId: String): ResponseEntity<Unit> {
        deleteAgentChatService(principal.userId, chatId)
        return ResponseEntity.noContent().build()
    }

    @PatchMapping("/v1/agent-chats/{chatId}")
    fun rename(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable chatId: String,
        @Valid @RequestBody request: RenameAgentChatRequest,
    ): ResponseEntity<AppResponse<AgentChatResponse>> {
        val result = renameAgentChatService(principal.userId, chatId, request.title)
        return ResponseEntity.ok(AppResponse.success(AgentChatResponse.from(result)))
    }

    @GetMapping("/v1/agent-chats/{chatId}/messages")
    fun history(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable chatId: String,
    ): ResponseEntity<AppResponse<AgentChatMessagesResponse>> {
        val messages = AgentChatMessagesResponse.from(getAgentChatMessagesService(principal.userId, chatId))
        return ResponseEntity.ok(AppResponse.success(messages))
    }

    private companion object {
        const val MAX_LIMIT = 100L
    }

    private fun accepted(turnId: String): ResponseEntity<AppResponse<AgentChatTurnStartedResponse>> =
        ResponseEntity.status(HttpStatus.ACCEPTED).body(AppResponse.success(AgentChatTurnStartedResponse(turnId)))
}
