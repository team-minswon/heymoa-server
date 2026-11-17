package com.heymoa.user.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.user.application.ChangeUserLanguageService
import com.heymoa.user.application.GetCurrentUserInfoService
import com.heymoa.user.application.RecordConsentService
import com.heymoa.user.presentation.api.dto.CurrentUserResponse
import com.heymoa.user.presentation.api.dto.RecordConsentRequest
import com.heymoa.user.presentation.api.dto.UpdateCurrentUserRequest
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class UserController(
    private val getCurrentUserInfoService: GetCurrentUserInfoService,
    private val recordConsentService: RecordConsentService,
    private val changeUserLanguageService: ChangeUserLanguageService,
) {

    @GetMapping("/v1/users/me")
    fun getCurrentUserInfo(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<CurrentUserResponse>> {
        val result = getCurrentUserInfoService(userId = principal.userId)
        return ResponseEntity.ok(AppResponse.success(CurrentUserResponse.from(result)))
    }

    @PatchMapping("/v1/users/me")
    fun updateCurrentUser(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: UpdateCurrentUserRequest,
    ): ResponseEntity<AppResponse<CurrentUserResponse>> {
        changeUserLanguageService(principal.userId, request.toLanguage())
        val result = getCurrentUserInfoService(userId = principal.userId)
        return ResponseEntity.ok(AppResponse.success(CurrentUserResponse.from(result)))
    }

    @PostMapping("/v1/users/me/consents")
    fun recordConsents(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: RecordConsentRequest,
    ): ResponseEntity<Unit> {
        recordConsentService(principal.userId, request.consents.map { it.toDomain() })
        return ResponseEntity.noContent().build()
    }
}
