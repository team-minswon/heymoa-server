package com.realillust.user.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

class UserTest :
    DescribeSpec({
        describe("OAuth 프로필 갱신") {
            it("프로필 정보를 최신 값으로 교체한다") {
                val user = User(
                    name = "Old Name",
                    email = "old@example.com",
                    emailVerified = false,
                    image = null,
                )

                user.updateProfile(
                    name = "New Name",
                    email = "new@example.com",
                    emailVerified = true,
                    image = "https://example.com/new.png",
                )

                user.name shouldBe "New Name"
                user.email shouldBe "new@example.com"
                user.emailVerified.shouldBeTrue()
                user.image shouldBe "https://example.com/new.png"
            }
        }
    })
