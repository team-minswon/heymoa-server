package com.realillust.user.presentation

import com.realillust.common.presentation.response.AppResponse
import com.realillust.common.presentation.security.UserPrincipal
import com.realillust.user.application.UserService
import com.realillust.user.application.dto.UserMeResult
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/users")
class UserV1Controller(
    private val userService: UserService
) {

    @GetMapping("/me")
    fun me(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<UserMeResult>> {
        val result = userService.getMe(principal.userId)

        return ResponseEntity.ok(AppResponse.success(result))
    }
}
