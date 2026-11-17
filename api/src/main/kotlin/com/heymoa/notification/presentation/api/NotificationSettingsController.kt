package com.heymoa.notification.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.notification.application.ChangeMarketingConsentService
import com.heymoa.notification.application.ChangeNotificationMutesService
import com.heymoa.notification.application.ChangeNotificationPreferenceService
import com.heymoa.notification.application.GetNotificationSettingsService
import com.heymoa.notification.application.ResetNotificationSettingsService
import com.heymoa.notification.presentation.api.dto.NotificationSettingsResponse
import com.heymoa.notification.presentation.api.dto.UpdateMarketingConsentRequest
import com.heymoa.notification.presentation.api.dto.UpdateNotificationMutesRequest
import com.heymoa.notification.presentation.api.dto.UpdateNotificationPreferenceRequest
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class NotificationSettingsController(
    private val getNotificationSettingsService: GetNotificationSettingsService,
    private val changeNotificationMutesService: ChangeNotificationMutesService,
    private val changeNotificationPreferenceService: ChangeNotificationPreferenceService,
    private val resetNotificationSettingsService: ResetNotificationSettingsService,
    private val changeMarketingConsentService: ChangeMarketingConsentService,
) {
    @GetMapping("/v1/notification-settings")
    fun getNotificationSettings(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<NotificationSettingsResponse>> {
        val settings = getNotificationSettingsService(principal.userId)
        return ResponseEntity.ok(AppResponse.success(NotificationSettingsResponse.from(settings)))
    }

    @PutMapping("/v1/notification-settings")
    fun updateNotificationMutes(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: UpdateNotificationMutesRequest,
    ): ResponseEntity<AppResponse<NotificationSettingsResponse>> {
        val settings = changeNotificationMutesService(
            principal.userId,
            requireNotNull(request.muteAll),
            requireNotNull(request.muteEmail),
        )
        return ResponseEntity.ok(AppResponse.success(NotificationSettingsResponse.from(settings)))
    }

    @PutMapping("/v1/notification-settings/items")
    fun updateNotificationPreference(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: UpdateNotificationPreferenceRequest,
    ): ResponseEntity<AppResponse<NotificationSettingsResponse>> {
        val settings = changeNotificationPreferenceService(
            principal.userId,
            requireNotNull(request.type),
            requireNotNull(request.channel),
            requireNotNull(request.enabled),
        )
        return ResponseEntity.ok(AppResponse.success(NotificationSettingsResponse.from(settings)))
    }

    @PutMapping("/v1/notification-settings/marketing-email")
    fun updateMarketingConsent(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: UpdateMarketingConsentRequest,
    ): ResponseEntity<AppResponse<NotificationSettingsResponse>> {
        val settings = changeMarketingConsentService(principal.userId, requireNotNull(request.agreed))
        return ResponseEntity.ok(AppResponse.success(NotificationSettingsResponse.from(settings)))
    }

    @DeleteMapping("/v1/notification-settings")
    fun resetNotificationSettings(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<NotificationSettingsResponse>> {
        val settings = resetNotificationSettingsService(principal.userId)
        return ResponseEntity.ok(AppResponse.success(NotificationSettingsResponse.from(settings)))
    }
}
