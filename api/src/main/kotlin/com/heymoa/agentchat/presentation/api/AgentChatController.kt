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

/**
 * 명령 셋(질문·승인·중지)과 조회. 프레임은 여기서 안 나간다 — `202` 가 준 turnId 로
 * [AgentChatTurnEventsController] 에 붙는다.
 */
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
    /** 컬렉션은 소유자 아래 중첩한다. 요청 본문에 `workspaceId` 가 없다 — 경로가 말한다. */
    @PostMapping("/v1/workspaces/{workspaceId}/agent-chats")
    fun create(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: CreateAgentChatRequest,
    ): ResponseEntity<AppResponse<AgentChatResponse>> {
        val result = createAgentChatService(principal.userId, workspaceId, request.toCommand())
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(AgentChatResponse.from(result)))
    }

    /**
     * 그 워크스페이스의 내 대화 목록. 대화는 개인 것이라 첫 축이 유저다. 권한은 404 다.
     *
     * 커서는 `afterUpdatedAt`·`afterChatId` 를 함께 보낸다. 유효한 값 중 하나만 오면 처음부터 읽고, 범위 밖 시각은
     * 짝 여부와 무관하게 먼저 400 이다. `limit` 이 없으면 50개다.
     */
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

    /** 접수하고 끝난다. ai 호출이 실패해도 `202` 다 — 턴이 `FAILED` 로 굳고 스트림의 첫 프레임이 `turn_failed` 다. */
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

    /** 「중지」. 본문이 없고 204 를 준다. 턴 행은 `CANCELLED` 로 남고 화면이 그것을 읽는다. */
    @PostMapping("/v1/agent-chats/{chatId}/turns/{turnId}/cancel")
    fun cancelTurn(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable chatId: String,
        @PathVariable turnId: String,
    ): ResponseEntity<Unit> {
        cancelAgentChatTurnService(principal.userId, chatId, turnId)
        return ResponseEntity.noContent().build()
    }

    /**
     * 본문은 `decision` 한 필드뿐이다. 질문도 범위도 그 턴의 `USER` 행에서 다시 읽는다. 경로 끝이
     * `resolve` 인 것은 이 저장소가 상태 전이를 마지막 세그먼트에 적기 때문이다.
     */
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

    /** 내 대화를 지운다. 본문이 없고 204 다. 없거나 남의 대화면 404 — 두 번 눌러도 둘째는 404 다. */
    @DeleteMapping("/v1/agent-chats/{chatId}")
    fun delete(@AuthenticationPrincipal principal: UserPrincipal, @PathVariable chatId: String): ResponseEntity<Unit> {
        deleteAgentChatService(principal.userId, chatId)
        return ResponseEntity.noContent().build()
    }

    /**
     * 내 대화의 이름을 바꾼다(APP-1431). 바꾼 뒤로는 첫 질문·AI 제목이 덮지 않는다. 같은 이름이면 그대로 200 이고, 목록 정렬 시각은
     * 안 바뀐다. 없거나 남의 대화면 404.
     */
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
