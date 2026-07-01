package com.realillust.user.application

import com.realillust.user.application.dto.UserMeResult
import com.realillust.user.application.exception.UserNotFoundException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

class GetCurrentUserServiceTest :
    DescribeSpec({
        describe("내 정보 조회") {
            it("사용자 정보를 반환한다") {
                val userDao = mockk<UserDao>()
                val userService = GetCurrentUserService(userDao)
                every { userDao.findMeById(1L) } returns UserMeResult(
                    id = 1L,
                    email = "me@example.com",
                    name = "Me",
                    image = "https://example.com/me.png",
                    onboardingCompleted = true,
                )

                val result = userService.getCurrentUser(1L)

                result.email shouldBe "me@example.com"
                result.onboardingCompleted.shouldBeTrue()
            }

            it("조회 대상 사용자가 없으면 예외를 던진다") {
                val userDao = mockk<UserDao>()
                val userService = GetCurrentUserService(userDao)
                every { userDao.findMeById(1L) } returns null

                shouldThrow<UserNotFoundException> {
                    userService.getCurrentUser(1L)
                }
            }
        }
    })
