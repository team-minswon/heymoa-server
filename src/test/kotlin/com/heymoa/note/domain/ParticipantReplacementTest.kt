package com.heymoa.note.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class ParticipantReplacementTest :
    DescribeSpec({
        describe("더해지고 빠지는 사람을 가를 때") {
            it("현재에 없는 요청은 추가하고 요청에 없는 현재는 제거한다") {
                val replacement = ParticipantReplacement(requested = setOf("a", "b"), current = setOf("b", "c"))

                replacement.added shouldBe setOf("a")
                replacement.removed shouldBe setOf("c")
            }

            it("요청이 현재와 같으면 둘 다 비어 있다") {
                val replacement = ParticipantReplacement(requested = setOf("a"), current = setOf("a"))

                replacement.added shouldBe emptySet()
                replacement.removed shouldBe emptySet()
            }
        }

        describe("호출자가 본 목록이 낡았는지 볼 때") {
            val replacement = ParticipantReplacement(requested = setOf("a", "b"), current = setOf("b", "c"))

            it("expected 가 없으면 충돌이 아니다") {
                replacement.isStale(null) shouldBe false
            }

            it("expected 가 현재와 같으면 충돌이 아니다") {
                replacement.isStale(setOf("c", "b")) shouldBe false
            }

            it("expected 가 현재와 다르면 충돌이다") {
                replacement.isStale(setOf("b")) shouldBe true
            }

            it("expected 가 현재와 달라도 요청이 현재와 같으면 재전송이라 충돌이 아니다") {
                val retried = ParticipantReplacement(requested = setOf("b", "c"), current = setOf("b", "c"))

                retried.isStale(setOf("b")) shouldBe false
            }
        }

        describe("허용되지 않는 사람을 가를 때") {
            val replacement = ParticipantReplacement(requested = setOf("m", "p", "x"), current = setOf("p", "q"))

            it("멤버도 현재 참여자도 아닌 요청만 돌려준다") {
                replacement.notAllowed(memberIds = setOf("m")) shouldBe listOf("x")
            }

            it("현재 참여자는 멤버가 아니어도 허용한다") {
                replacement.notAllowed(memberIds = setOf("m", "x")) shouldBe emptyList()
            }
        }
    })
