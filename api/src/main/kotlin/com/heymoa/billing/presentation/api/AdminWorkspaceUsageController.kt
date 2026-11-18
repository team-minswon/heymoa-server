package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.ListAdminWorkspaceUsageService
import com.heymoa.billing.presentation.api.dto.AdminWorkspaceUsageListResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

@RestController
class AdminWorkspaceUsageController(private val listAdminWorkspaceUsageService: ListAdminWorkspaceUsageService) {
    @GetMapping("/v1/admin/workspaces/usage")
    fun listWorkspaceUsage(
        @AuthenticationPrincipal principal: UserPrincipal,
        @RequestParam(required = false) afterCreatedAt: Instant?,
        @RequestParam(required = false) afterId: String?,
        @RequestParam(defaultValue = "100") @Min(1) @Max(500) limit: Int,
    ): ResponseEntity<AppResponse<AdminWorkspaceUsageListResponse>> {
        val page = listAdminWorkspaceUsageService(principal.userId, afterCreatedAt, afterId, limit)
        return ResponseEntity.ok(AppResponse.success(AdminWorkspaceUsageListResponse.from(page)))
    }
}
