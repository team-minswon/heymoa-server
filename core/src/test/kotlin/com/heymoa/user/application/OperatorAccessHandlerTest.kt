package com.heymoa.user.application

import com.heymoa.shared.infra.OperatorProperties
import com.heymoa.user.application.exception.NotOperatorException
import com.heymoa.user.domain.User
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import java.time.Instant

class OperatorAccessHandlerTest :
    DescribeSpec({
        val now = Instant.parse("2026-11-14T00:00:00Z")
        val users = mockk<UserRepository>()
        every { users.findById(any()) } returns null
        every { users.findById("ACTIVE") } returns
            User.restore("ACTIVE", "운영자", " Team.MinsWon@Gmail.com ", null, now, now)
        every { users.findById("GONE") } returns
            User.restore("GONE", "탈퇴", "team.minswon@gmail.com", null, now, now, deletedAt = now)
        every { users.findById("OTHER") } returns User.restore("OTHER", "남", "other@example.com", null, now, now)

        fun handler(vararg emails: String) = OperatorAccessHandler(users, OperatorProperties(emails.toList()))

        describe("운영자 판정은") {
            it("목록의 이메일과 대소문자·앞뒤 공백이 달라도 운영자로 본다") {
                handler("  team.minswon@gmail.COM").isOperator("ACTIVE") shouldBe true
                shouldNotThrowAny { handler("team.minswon@gmail.com").require("ACTIVE") }
            }

            it("목록에 없는 이메일·탈퇴한 계정·없는 사용자는 운영자가 아니다") {
                val operators = handler("team.minswon@gmail.com")
                operators.isOperator("OTHER") shouldBe false
                operators.isOperator("GONE") shouldBe false
                operators.isOperator("MISSING") shouldBe false
                shouldThrow<NotOperatorException> { operators.require("OTHER") }
            }

            it("목록이 비거나 빈 값뿐이면 아무도 운영자가 아니다") {
                handler().isOperator("ACTIVE") shouldBe false
                handler(" ", "").isOperator("ACTIVE") shouldBe false
            }
        }
    })
