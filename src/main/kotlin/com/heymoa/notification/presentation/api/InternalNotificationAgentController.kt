package com.heymoa.notification.presentation.api

import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.agentchat.presentation.api.AgentApi
import com.heymoa.agentchat.presentation.api.ApprovedAgentWrite
import com.heymoa.agentchat.presentation.api.dto.AgentWriteResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.notification.application.MarkNotificationReadService
import com.heymoa.notification.presentation.api.dto.MarkNotificationReadResponse
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 앱 안 에이전트가 사용자 이름으로 알림을 읽음으로 둡니다. 공개 [NotificationController] 를 거울로 옮겼습니다. */
@AgentApi
@RestController
class InternalNotificationAgentController(private val markNotificationReadService: MarkNotificationReadService) {
    @ApprovedAgentWrite(AgentWriteOperation.NOTIFICATION_READ, scope = AgentScopeTarget.NONE)
    @PutMapping("/internal/v1/notifications/{notificationId}/read")
    fun markNotificationRead(
        @PathVariable notificationId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
    ): ResponseEntity<AppResponse<AgentWriteResponse<MarkNotificationReadResponse>>> {
        markNotificationReadService(notificationId, requestedBy)
        val response = AgentWriteResponse.of(
            MarkNotificationReadResponse(notificationId),
            AgentWriteTargetKind.NOTIFICATION,
            notificationId,
        )
        return ResponseEntity.ok(AppResponse.success(response))
    }
}
