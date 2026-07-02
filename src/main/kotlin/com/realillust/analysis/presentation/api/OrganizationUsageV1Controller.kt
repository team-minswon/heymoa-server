package com.realillust.analysis.presentation.api

import com.realillust.analysis.application.GetUsageSummaryService
import com.realillust.analysis.presentation.api.dto.UsageSummaryResponse
import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/organizations/{organizationPublicId}/usage")
class OrganizationUsageV1Controller(private val getUsageSummaryService: GetUsageSummaryService) {
    @GetMapping("/current")
    fun getCurrentUsage(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
    ): ResponseEntity<AppResponse<UsageSummaryResponse>> {
        val result = getUsageSummaryService(
            userId = principal.userId,
            organizationPublicId = organizationPublicId,
        )
        val response = UsageSummaryResponse.from(result)

        return ResponseEntity.ok(AppResponse.success(response))
    }
}
