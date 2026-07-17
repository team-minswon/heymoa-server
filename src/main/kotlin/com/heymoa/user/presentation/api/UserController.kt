package com.heymoa.user.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.user.application.GetCurrentUserInfoService
import com.heymoa.user.presentation.api.dto.CurrentUserInfoResponse
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class UserController(private val getCurrentUserInfoService: GetCurrentUserInfoService) {

    @GetMapping("/v1/users/me")
    fun getCurrentUserInfo(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<CurrentUserInfoResponse>> {
        val projection = getCurrentUserInfoService(userId = principal.userId)
        val response = CurrentUserInfoResponse.from(projection)
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }
}
