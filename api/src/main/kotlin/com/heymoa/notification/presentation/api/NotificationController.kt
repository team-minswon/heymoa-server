package com.heymoa.notification.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.notification.application.GetNotificationsService
import com.heymoa.notification.application.MarkNotificationReadService
import com.heymoa.notification.presentation.api.dto.MarkNotificationReadResponse
import com.heymoa.notification.presentation.api.dto.NotificationListResponse
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

@RestController
class NotificationController(
    private val getNotificationsService: GetNotificationsService,
    private val markNotificationReadService: MarkNotificationReadService,
) {
    /**
     * 커서는 **둘을 함께** 보낸다. `(createdAt, id)` 가 정렬 축이고 같은 시각의 알림이 여럿일
     * 수 있어, 한쪽만 보내면 그중 일부가 조용히 빠진다. 둘 중 하나만 오면 처음부터로 본다.
     */
    @GetMapping("/v1/notifications")
    fun getNotifications(
        @AuthenticationPrincipal principal: UserPrincipal,
        @RequestParam(required = false) afterCreatedAt: Instant?,
        @RequestParam(required = false) afterNotificationId: String?,
    ): ResponseEntity<AppResponse<NotificationListResponse>> {
        val result = getNotificationsService(principal.userId, afterCreatedAt, afterNotificationId)
        return ResponseEntity.ok(AppResponse.success(NotificationListResponse.from(result)))
    }

    @PutMapping("/v1/notifications/{notificationId}/read")
    fun markNotificationRead(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable notificationId: String,
    ): ResponseEntity<AppResponse<MarkNotificationReadResponse>> {
        markNotificationReadService(notificationId, principal.userId)
        return ResponseEntity.ok(AppResponse.success(MarkNotificationReadResponse(notificationId)))
    }
}
