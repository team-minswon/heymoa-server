package com.heymoa.common.presentation.api.validation

import com.heymoa.shared.domain.singleLine
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import jakarta.validation.Validation
import jakarta.validation.Validator
import jakarta.validation.constraints.NotBlank

/** NBSP 는 Java `Character.isWhitespace`(`@NotBlank`)는 공백이 아니라 보고, Kotlin `Char.isWhitespace()`(`trim`)는 공백으로 봅니다. */
private const val NBSP = " "

private const val IDEOGRAPHIC_SPACE = "　"

class NormalizedNotBlankTest :
    DescribeSpec({
        val validator: Validator = Validation.buildDefaultValidatorFactory().validator

        data class WithNotBlank(@field:NotBlank val value: String)
        data class WithNormalized(@field:NormalizedNotBlank val value: String)

        describe("표준 @NotBlank 는") {
            it("★ NBSP 만 있는 값을 통과시킨다 — 이것이 틈의 원인이다") {
                validator.validate(WithNotBlank(NBSP)).shouldBeEmpty()
            }

            it("ASCII 공백만 있는 값은 막는다") {
                validator.validate(WithNotBlank("   ")) shouldHaveSize 1
            }

            it("전각 공백은 막는다 — 여기는 틈이 아니다") {
                validator.validate(WithNotBlank(IDEOGRAPHIC_SPACE)) shouldHaveSize 1
            }
        }

        describe("도메인 정규화는") {
            it("★ NBSP 를 빈 문자열로 만든다 — 그래서 DTO 를 지난 값이 도메인 require 에서 막힌다") {
                singleLine(NBSP) shouldBe ""
            }
        }

        describe("@NormalizedNotBlank 는") {
            it("★ NBSP 를 막는다 — 도메인과 같은 함수로 판정하기 때문이다") {
                validator.validate(WithNormalized(NBSP)) shouldHaveSize 1
            }

            listOf(
                "   " to "ASCII 공백",
                "" to "빈 문자열",
                "\n\t" to "제어문자",
                IDEOGRAPHIC_SPACE to "전각 공백",
                "\u2007" to "figure space",
                "\u202F" to "narrow NBSP",
            ).forEach { (value, what) ->
                it("$what 도 막는다") {
                    validator.validate(WithNormalized(value)) shouldHaveSize 1
                }
            }

            it("글자가 하나라도 남으면 통과시킨다") {
                validator.validate(WithNormalized(" 제품팀 ")).shouldBeEmpty()
            }

            it("정규화가 접는 줄바꿈이 섞여 있어도 글자가 남으면 통과시킨다 — 접는 것은 도메인 몫이다") {
                validator.validate(WithNormalized("제품팀\n2팀")).shouldBeEmpty()
            }
        }
    })
