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

/** 내 알림 설정(PRO-67). 모든 워크스페이스에 같이 적용되고 경로에 사용자 id 를 받지 않는다. 바꾸는 요청은 바뀐 설정 전체를 돌려준다. */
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

    /** 광고성 정보 수신 동의(APP-1392). 멱등이다 — 같은 값을 다시 보내면 아무것도 바꾸지 않고 확인 메일도 보내지 않는다. */
    @PutMapping("/v1/notification-settings/marketing-email")
    fun updateMarketingConsent(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: UpdateMarketingConsentRequest,
    ): ResponseEntity<AppResponse<NotificationSettingsResponse>> {
        val settings = changeMarketingConsentService(principal.userId, requireNotNull(request.agreed))
        return ResponseEntity.ok(AppResponse.success(NotificationSettingsResponse.from(settings)))
    }

    /** 멱등이다. 두 번 불러도 결과가 같다. 광고성 정보 수신 동의는 건드리지 않는다. */
    @DeleteMapping("/v1/notification-settings")
    fun resetNotificationSettings(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<NotificationSettingsResponse>> {
        val settings = resetNotificationSettingsService(principal.userId)
        return ResponseEntity.ok(AppResponse.success(NotificationSettingsResponse.from(settings)))
    }
}
