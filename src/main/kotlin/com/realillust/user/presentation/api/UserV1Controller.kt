package com.realillust.user.presentation.api

import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import com.realillust.user.application.GetCurrentUserService
import com.realillust.user.application.dto.UserMeResult
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/users")
class UserV1Controller(private val getCurrentUserService: GetCurrentUserService) {

    @GetMapping("/me")
    fun getCurrentUser(@AuthenticationPrincipal principal: UserPrincipal): ResponseEntity<AppResponse<UserMeResult>> {
        val result = getCurrentUserService.getCurrentUser(userId = principal.userId)

        return ResponseEntity.ok(AppResponse.success(result))
    }
}
