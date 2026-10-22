package com.heymoa.notification.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.notification.application.GetNotificationsService
import com.heymoa.notification.application.GetUnreadNotificationCountService
import com.heymoa.notification.application.MarkAllNotificationsReadService
import com.heymoa.notification.application.MarkNotificationReadService
import com.heymoa.notification.application.dto.NotificationFilter
import com.heymoa.notification.presentation.api.dto.MarkAllNotificationsReadRequest
import com.heymoa.notification.presentation.api.dto.MarkAllNotificationsReadResponse
import com.heymoa.notification.presentation.api.dto.MarkNotificationReadResponse
import com.heymoa.notification.presentation.api.dto.NotificationListResponse
import com.heymoa.notification.presentation.api.dto.UnreadNotificationCountResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

@RestController
class NotificationController(
    private val getNotificationsService: GetNotificationsService,
    private val getUnreadNotificationCountService: GetUnreadNotificationCountService,
    private val markNotificationReadService: MarkNotificationReadService,
    private val markAllNotificationsReadService: MarkAllNotificationsReadService,
) {
    /**
     * 커서는 **둘을 함께** 보낸다. `(createdAt, id)` 가 정렬 축이고 같은 시각의 알림이 여럿일
     * 수 있어, 한쪽만 보내면 그중 일부가 조용히 빠진다. 둘 중 하나만 오면 처음부터로 본다.
     *
     * `schema` 는 새 web 이 붙이는 스키마 표식이다(APP-1337). [SCHEMA_WITH_NEW_TYPES] 이상일 때만 초대 밖의 종류와 원본이 사라진
     * 초대 알림을 낸다 — 표식이 없는 옛 번들은 초대 정보를 필수로 읽는다.
     */
    @GetMapping("/v1/notifications")
    fun getNotifications(
        @AuthenticationPrincipal principal: UserPrincipal,
        @RequestParam(required = false) afterCreatedAt: Instant?,
        @RequestParam(required = false) afterNotificationId: String?,
        @RequestParam(required = false) @Min(1) @Max(MAX_LIMIT) limit: Int?,
        @RequestParam(required = false) filter: NotificationFilter?,
        @RequestParam(required = false) schema: Int?,
    ): ResponseEntity<AppResponse<NotificationListResponse>> {
        val result = getNotificationsService(
            principal.userId,
            afterCreatedAt,
            afterNotificationId,
            limit ?: GetNotificationsService.DEFAULT_LIMIT,
            filter ?: NotificationFilter.ALL,
            withNewTypes(schema),
        )
        return ResponseEntity.ok(AppResponse.success(NotificationListResponse.from(result)))
    }

    @GetMapping("/v1/notifications/unread-count")
    fun getUnreadNotificationCount(
        @AuthenticationPrincipal principal: UserPrincipal,
        @RequestParam(required = false) schema: Int?,
    ): ResponseEntity<AppResponse<UnreadNotificationCountResponse>> {
        val count = getUnreadNotificationCountService(principal.userId, withNewTypes(schema))
        return ResponseEntity.ok(AppResponse.success(UnreadNotificationCountResponse(count)))
    }

    @PutMapping("/v1/notifications/read")
    fun markAllNotificationsRead(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: MarkAllNotificationsReadRequest,
    ): ResponseEntity<AppResponse<MarkAllNotificationsReadResponse>> {
        val readCount = markAllNotificationsReadService(principal.userId, request.upTo)
        return ResponseEntity.ok(AppResponse.success(MarkAllNotificationsReadResponse(readCount)))
    }

    @PutMapping("/v1/notifications/{notificationId}/read")
    fun markNotificationRead(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable notificationId: String,
    ): ResponseEntity<AppResponse<MarkNotificationReadResponse>> {
        markNotificationReadService(notificationId, principal.userId)
        return ResponseEntity.ok(AppResponse.success(MarkNotificationReadResponse(notificationId)))
    }

    private fun withNewTypes(schema: Int?): Boolean = schema != null && schema >= SCHEMA_WITH_NEW_TYPES

    companion object {
        const val MAX_LIMIT = 100L

        /** 새 종류와 원본 없는 초대 알림을 그릴 수 있는 web 이 붙이는 값. */
        const val SCHEMA_WITH_NEW_TYPES = 2
    }
}
