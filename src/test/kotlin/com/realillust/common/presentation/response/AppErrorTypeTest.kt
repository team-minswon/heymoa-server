package com.realillust.common.presentation.response

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class AppErrorTypeTest :
    StringSpec({
        "auth error messages are Korean" {
            AppErrorType.ACCESS_TOKEN_EXPIRED.message shouldBe "액세스 토큰이 만료되었습니다."
            AppErrorType.INVALID_ACCESS_TOKEN.message shouldBe "유효하지 않은 액세스 토큰입니다."
            AppErrorType.REFRESH_TOKEN_MISSING.message shouldBe "리프레시 토큰이 없습니다."
            AppErrorType.REFRESH_TOKEN_EXPIRED.message shouldBe "리프레시 토큰이 만료되었습니다."
            AppErrorType.REFRESH_TOKEN_REVOKED.message shouldBe "리프레시 토큰이 폐기되었습니다."
        }
    })
