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

    /** 화면 언어를 바꾸고 바뀐 내 정보를 돌려준다. 같은 값을 다시 보내도 결과가 같다(PRO-65). */
    @PatchMapping("/v1/users/me")
    fun updateCurrentUser(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: UpdateCurrentUserRequest,
    ): ResponseEntity<AppResponse<CurrentUserResponse>> {
        changeUserLanguageService(principal.userId, request.toLanguage())
        val result = getCurrentUserInfoService(userId = principal.userId)
        return ResponseEntity.ok(AppResponse.success(CurrentUserResponse.from(result)))
    }

    /** 멱등이다. 같은 버전을 다시 보내도 기록은 하나이고 처음 동의한 시각이 남는다. 본문 없이 204 다. */
    @PostMapping("/v1/users/me/consents")
    fun recordConsents(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: RecordConsentRequest,
    ): ResponseEntity<Unit> {
        recordConsentService(principal.userId, request.consents.map { it.toDomain() })
        return ResponseEntity.noContent().build()
    }
}
