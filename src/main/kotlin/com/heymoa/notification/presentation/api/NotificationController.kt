package com.heymoa.notification.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.notification.application.GetNotificationsService
import com.heymoa.notification.application.MarkNotificationReadService
import com.heymoa.notification.presentation.api.dto.MarkNotificationReadResponse
import com.heymoa.notification.presentation.api.dto.NotificationListResponse
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class NotificationController(
    private val getNotificationsService: GetNotificationsService,
    private val markNotificationReadService: MarkNotificationReadService,
) {
    @GetMapping("/v1/notifications")
    fun getNotifications(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<NotificationListResponse>> {
        val result = getNotificationsService(principal.userId)
        return ResponseEntity.ok(AppResponse.success(NotificationListResponse.from(result)))
    }

    @PutMapping("/v1/notifications/{notificationId}/read")
    fun markNotificationRead(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) notificationId: String,
    ): ResponseEntity<AppResponse<MarkNotificationReadResponse>> {
        markNotificationReadService(notificationId, principal.userId)
        return ResponseEntity.ok(AppResponse.success(MarkNotificationReadResponse(notificationId)))
    }
}
