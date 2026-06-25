package com.realillust.common.domain

import com.realillust.auth.application.exception.RefreshTokenExpiredException
import com.realillust.auth.application.exception.RefreshTokenMissingException
import com.realillust.auth.application.exception.RefreshTokenRevokedException
import com.realillust.onboarding.application.exception.OnboardingAlreadyCompletedException
import com.realillust.onboarding.application.exception.OnboardingRequiredException
import com.realillust.user.application.exception.UserNotFoundException
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class BaseExceptionMessageTest {

    @Test
    fun `base exception defaults have Korean developer messages`() {
        UserNotFoundException().message shouldBe "사용자를 찾을 수 없습니다."
        RefreshTokenMissingException().message shouldBe "리프레시 토큰이 없거나 저장된 세션을 찾을 수 없습니다."
        RefreshTokenExpiredException().message shouldBe "리프레시 토큰이 만료되었습니다."
        RefreshTokenRevokedException().message shouldBe "이미 폐기된 리프레시 토큰입니다."
        OnboardingAlreadyCompletedException().message shouldBe "이미 온보딩을 완료한 사용자입니다."
        OnboardingRequiredException().message shouldBe "온보딩 완료가 필요한 사용자입니다."
    }
}
