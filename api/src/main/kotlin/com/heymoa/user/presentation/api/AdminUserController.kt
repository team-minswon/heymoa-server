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

/** 운영자 전용 사용자 목록(APP-1615). 운영자가 아니면 [OperatorAccessInterceptor] 가 없는 경로와 같은 404 로 끝낸다. */
@RestController
class AdminUserController(private val listAdminUsersService: ListAdminUsersService) {
    /** 탈퇴하지 않은 사용자를 가입 최신순으로. 커서는 둘을 함께 보낸다 — 하나만 오면 처음부터다. */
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
