package com.heymoa.user.presentation.api

import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.user.application.GetCurrentUserInfoService
import com.heymoa.user.application.dto.CurrentUserInfoProjection
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

class UserV1ControllerTest :
    DescribeSpec({
        val service = mockk<GetCurrentUserInfoService>()
        val controller = UserV1Controller(service)

        describe("현재 사용자 조회") {
            it("application projection을 presentation response로 변환한다") {
                every { service(userId = 1L) } returns CurrentUserInfoProjection(
                    userId = 1L,
                    name = "홍길동",
                    email = "user@example.com",
                )

                val result = controller.getCurrentUserInfo(UserPrincipal(userId = 1L))

                result.statusCode.value() shouldBe 200
                result.body?.data?.userId shouldBe 1L
                result.body?.data?.name shouldBe "홍길동"
                result.body?.data?.email shouldBe "user@example.com"
            }
        }
    })
