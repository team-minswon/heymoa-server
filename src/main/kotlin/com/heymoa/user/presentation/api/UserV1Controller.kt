package com.heymoa.user.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.user.application.GetCurrentUserInfoService
import com.heymoa.user.application.dto.CurrentUserInfoProjection
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/users")
class UserV1Controller(private val getCurrentUserInfoService: GetCurrentUserInfoService) {

    @GetMapping("/me")
    fun getCurrentUserInfo(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<CurrentUserInfoProjection>> {
        val projection = getCurrentUserInfoService(userId = principal.userId)

        return ResponseEntity.ok(AppResponse.success(projection))
    }
}
