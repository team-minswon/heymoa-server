package com.realillust.onboarding.presentation.api

import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import com.realillust.onboarding.application.OnboardingService
import com.realillust.onboarding.presentation.api.dto.OnboardingCompletionResponse
import com.realillust.onboarding.presentation.api.dto.SubmitOnboardingProfileRequest
import com.realillust.onboarding.presentation.api.dto.toResponse
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/onboarding")
class OnboardingV1Controller(private val onboardingService: OnboardingService) {

    @PostMapping("/profile")
    fun submitProfile(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: SubmitOnboardingProfileRequest,
    ): ResponseEntity<AppResponse<OnboardingCompletionResponse>> {
        val result = onboardingService.submitProfile(request.toCommand(principal.userId))
        return ResponseEntity.ok(AppResponse.success(result.toResponse()))
    }
}
