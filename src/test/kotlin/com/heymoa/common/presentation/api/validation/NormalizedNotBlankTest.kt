package com.heymoa.common.presentation.api.validation

import com.heymoa.common.domain.singleLine
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import jakarta.validation.Validation
import jakarta.validation.Validator
import jakarta.validation.constraints.NotBlank

/**
 * 줄바꿈 없는 공백(NBSP). **Java 와 Kotlin 이 갈리는 문자다** — `Character.isWhitespace` 는 거짓,
 * `Character.isSpaceChar` 는 참이고, Kotlin 의 `Char.isWhitespace()` 는 둘을 OR 한다.
 * 웹·문서에서 복사해 붙이면 흔히 딸려 온다.
 */
private const val NBSP = " "

/** 전각 공백. 이쪽은 양쪽 다 공백으로 봐서 틈이 아니다 — 대조군으로 둔다. */
private const val IDEOGRAPHIC_SPACE = "　"

/**
 * ★ **두 층이 「비어 있다」를 다른 함수로 정의하면 그 틈이 사용자에게 열린다.**
 *
 * DTO 의 `@NotBlank` 는 Java `String.isBlank()`(`Character.isWhitespace`) 기준이고, 도메인의
 * [singleLine] 은 Kotlin `trim()`(`Char.isWhitespace()` = `isWhitespace || isSpaceChar`) 기준이다.
 * 둘이 갈리는 문자가 있다 — NBSP(U+00A0)·figure space(U+2007)·narrow NBSP(U+202F) 는 **Java 가
 * 공백으로 안 보고 Kotlin 은 본다.** 그래서 그것만 보내면 **DTO 는 통과하고 도메인 `require` 가
 * 막는다** — 신뢰 경계를 지나 도메인 불변식이 사용자 입력을 거르는 자리가 된다(APP-665).
 *
 * 전각 공백(U+3000)은 양쪽 다 공백으로 봐서 틈이 아니다. 처음엔 그쪽이 원인이라고 적었는데
 * 이 검사가 아니라고 말했다 — 그래서 대조군으로 남긴다.
 */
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
