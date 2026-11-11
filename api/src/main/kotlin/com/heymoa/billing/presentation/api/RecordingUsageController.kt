package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.GetRecordingUsageService
import com.heymoa.billing.presentation.api.dto.RecordingUsageResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

/** 공간의 녹음 사용량(APP-1562). 멤버 누구나 본다. */
@RestController
class RecordingUsageController(private val getRecordingUsageService: GetRecordingUsageService) {
    @GetMapping("/v1/workspaces/{workspaceId}/billing/usage")
    fun getRecordingUsage(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
    ): ResponseEntity<AppResponse<RecordingUsageResponse>> {
        val result = getRecordingUsageService(workspaceId, principal.userId)
        return ResponseEntity.ok(AppResponse.success(RecordingUsageResponse.from(result)))
    }
}
