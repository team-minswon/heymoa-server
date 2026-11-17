package com.heymoa.user.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.user.application.ListAdminUsersService
import com.heymoa.user.presentation.api.dto.AdminUserListResponse
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

@RestController
class AdminUserController(private val listAdminUsersService: ListAdminUsersService) {
    @GetMapping("/v1/admin/users")
    fun listUsers(
        @AuthenticationPrincipal principal: UserPrincipal,
        @RequestParam(required = false) afterCreatedAt: Instant?,
        @RequestParam(required = false) afterUserId: String?,
        @RequestParam(defaultValue = "100") @Min(1) @Max(500) limit: Int,
    ): ResponseEntity<AppResponse<AdminUserListResponse>> {
        val page = listAdminUsersService(principal.userId, afterCreatedAt, afterUserId, limit)
        return ResponseEntity.ok(AppResponse.success(AdminUserListResponse.from(page)))
    }
}
