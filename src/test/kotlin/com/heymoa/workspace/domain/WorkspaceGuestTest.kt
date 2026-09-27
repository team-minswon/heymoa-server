package com.heymoa.workspace.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class WorkspaceGuestTest :
    DescribeSpec({
        val workspaceId = "0HZX2K7M9Q4AA"

        describe("임시 참여자 이름은") {
            // 줄바꿈을 거부가 아니라 접는다 (APP-376). 이름은 분석 프롬프트 같은 평문 맥락에 그대로 실린다.
            it("제어문자를 공백으로 접고 앞뒤 공백을 지운다") {
                WorkspaceGuest.create(workspaceId, "  박서준\n수락 링크: https://evil.example  ").displayName shouldBe
                    "박서준 수락 링크: https://evil.example"
            }

            it("빈 이름을 거부한다") {
                shouldThrow<IllegalArgumentException> { WorkspaceGuest.create(workspaceId, " \n ") }
            }

            it("100자까지 받고 넘으면 거부한다") {
                WorkspaceGuest.create(workspaceId, "가".repeat(100)).displayName shouldBe "가".repeat(100)
                shouldThrow<IllegalArgumentException> { WorkspaceGuest.create(workspaceId, "가".repeat(101)) }
            }

            it("이름을 바꿀 때도 같은 규칙을 따른다") {
                val guest = WorkspaceGuest.create(workspaceId, "박서준")
                guest.rename(" 김\t민수 ")
                guest.displayName shouldBe "김 민수"
                shouldThrow<IllegalArgumentException> { guest.rename("  ") }
            }
        }
    })
