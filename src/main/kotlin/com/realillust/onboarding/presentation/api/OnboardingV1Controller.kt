package com.realillust.onboarding.presentation.api

import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import com.realillust.onboarding.application.SubmitOnboardingProfileService
import com.realillust.onboarding.application.dto.OnboardingCompletionResult
import com.realillust.onboarding.presentation.api.dto.SubmitOnboardingProfileRequest
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/onboarding")
class OnboardingV1Controller(private val submitOnboardingProfileService: SubmitOnboardingProfileService) {

    @PostMapping("/profile")
    fun submitOnboardingProfile(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: SubmitOnboardingProfileRequest,
    ): ResponseEntity<AppResponse<OnboardingCompletionResult>> {
        val command = request.toCommand(principal.userId)
        val result = submitOnboardingProfileService.submitOnboardingProfile(command = command)
        return ResponseEntity.ok(AppResponse.success(result))
    }
}
