package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentChatTurnMetrics
import com.heymoa.agentchat.application.AgentChatTurnStreamAccessHandler
import com.heymoa.agentchat.application.exception.AgentChatSubscriptionRejectedException
import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_SUBSCRIPTION_EXECUTOR
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.http.MediaType
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter

@RestController
class AgentChatTurnEventsController(
    private val streamAccessHandler: AgentChatTurnStreamAccessHandler,
    private val pump: AgentChatStreamPump,
    private val metrics: AgentChatTurnMetrics,
    @Qualifier(AGENT_CHAT_SUBSCRIPTION_EXECUTOR) private val subscriptionExecutor: TaskExecutor,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 헤더를 쓴 뒤에는 상태 코드를 못 내므로 검증이 끝난 뒤 emitter 를 만듭니다. `Last-Event-ID` 와 `after` 가 둘 다 있으면 `after` 입니다. */
    @GetMapping("/v1/agent-chats/{chatId}/turns/{turnId}/events", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun subscribe(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable chatId: String,
        @PathVariable turnId: String,
        @RequestParam(required = false) after: String?,
        @RequestHeader(name = "Last-Event-ID", required = false) lastEventId: String?,
        response: HttpServletResponse,
    ): SseEmitter {
        streamAccessHandler.require(principal.userId, chatId, turnId)
        val afterCursor = after?.takeIf { it.isNotBlank() }
        val lastEventCursor = lastEventId?.takeIf { it.isNotBlank() }
        val cursor = afterCursor ?: lastEventCursor

        response.disableProxyBuffering()
        val emitter = SseEmitter(SSE_TIMEOUT_MS)
        try {
            subscriptionExecutor.execute { pump.run(chatId, turnId, cursor, emitter) }
            metrics.streamAttached(
                when {
                    afterCursor != null -> AgentChatTurnMetrics.CURSOR_AFTER
                    lastEventCursor != null -> AgentChatTurnMetrics.CURSOR_LAST_EVENT_ID
                    else -> AgentChatTurnMetrics.CURSOR_NONE
                },
            )
        } catch (e: TaskRejectedException) {
            log.warn(
                "agent 채팅 구독 거절: chatId={}, turnId={}, reason=subscription_limit, exception={}",
                chatId,
                turnId,
                e.javaClass.simpleName,
            )
            throw AgentChatSubscriptionRejectedException()
        }
        return emitter
    }

    companion object {
        /** 좀비 스트림 회수용 절대 상한입니다. keepalive 로 리셋되지 않습니다. */
        internal const val SSE_TIMEOUT_MS = 30 * 60 * 1000L
    }
}
