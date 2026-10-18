package com.heymoa.shared.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class TermTextTest :
    DescribeSpec({
        describe("정규화") {
            it("앞뒤 공백과 줄바꿈을 지운다") {
                TermText.normalize("  \n Soniox\t ") shouldBe "Soniox"
            }

            it("빈 값과 40자 초과는 거절한다") {
                shouldThrow<IllegalArgumentException> { TermText.normalize(" \n ") }
                shouldThrow<IllegalArgumentException> { TermText.normalize("a".repeat(41)) }
                TermText.normalize("a".repeat(40)) shouldBe "a".repeat(40)
            }
        }

        describe("비교 키") {
            it("대소문자를 무시한다") {
                TermText.key("HeyMoa") shouldBe TermText.key("heymoa")
            }

            it("대소문자를 무시하면 같은 글자는 같은 키다 — 그리스어 시그마·독일어 ß") {
                TermText.key("ΟΔΟΣ") shouldBe TermText.key("οδος")
                TermText.key("ΟΔΟΣ") shouldBe TermText.key("οδοσ")
                TermText.key("STRASSE") shouldBe TermText.key("Straße")
            }

            it("키가 늘어나도 컬럼 상한 안이다") {
                (TermText.key("ﬃ".repeat(TermText.MAX_LENGTH)).length <= TermText.MAX_KEY_LENGTH) shouldBe true
            }
        }
    })
