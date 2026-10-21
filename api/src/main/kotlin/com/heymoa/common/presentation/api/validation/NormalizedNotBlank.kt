package com.heymoa.common.presentation.api.validation

import com.heymoa.shared.domain.singleLine
import jakarta.validation.Constraint
import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext
import jakarta.validation.Payload
import kotlin.reflect.KClass

/**
 * **정규화한 뒤에도 글자가 남아야 한다.**
 *
 * `@NotBlank` 를 쓰면 안 되는 자리가 있다. 그것은 Java `String.isBlank()` 기준이라
 * `Character.isWhitespace` 만 보는데, 도메인의 [singleLine] 은 Kotlin `trim()` 이라
 * `Char.isWhitespace()`(= `isWhitespace || isSpaceChar`) 를 본다. 그래서 **NBSP(U+00A0)·
 * figure space(U+2007)·narrow NBSP(U+202F) 를 `@NotBlank` 는 통과시키고 도메인은 지운다.**
 * 전각 공백(U+3000)은 양쪽 다 공백으로 보므로 틈이 아니다.
 *
 * 두 층이 「비어 있다」를 다르게 정의하면 그 틈으로 들어온 값이 신뢰 경계를 지나 **도메인
 * `require` 에서 막히고**, 그러면 사용자 입력 검증이 불변식 가드 자리에서 일어난다 (APP-665).
 * NBSP 는 웹·문서에서 복사해 붙이면 흔히 딸려 온다.
 *
 * 그래서 판정을 도메인과 **같은 함수**로 한다. 여기서 [singleLine] 을 직접 부르므로 정규화
 * 규칙이 바뀌어도 두 층이 갈리지 않는다.
 *
 * 도메인이 정규화하지 않는 필드(`AgentChatMessage.content`)에 붙으면 이 제약이
 * 도메인보다 **조금 엄격하다** — 제어문자만 있는 값을 도메인은 받지만 여기서 막는다. 거절이 느는
 * 방향이라 500 이 되지는 않고, 저장할 가치가 없는 값이라 그대로 둔다.
 *
 * `@NotBlank` 를 함께 붙이지 않는다 — 이 제약이 그것을 포함한다(빈 문자열·ASCII 공백도 막는다).
 * 길이 상한은 별개라 `@Size` 를 따로 붙이고, 그 상한은 도메인 상수를 가리킨다.
 */
@Target(AnnotationTarget.FIELD, AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
@Constraint(validatedBy = [NormalizedNotBlankValidator::class])
annotation class NormalizedNotBlank(
    val message: String = "{heymoa.NormalizedNotBlank.message}",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = [],
)

class NormalizedNotBlankValidator : ConstraintValidator<NormalizedNotBlank, CharSequence> {
    /**
     * `null` 은 통과시킨다. Jakarta 의 제약은 「값이 있으면 그 값이 규칙을 만족하는가」만 보고,
     * 있어야 하는지는 `@NotNull` 이 정한다 — 표준 제약들이 전부 그렇게 동작한다.
     * 코틀린의 non-null 필드에는 애초에 `null` 이 안 들어온다(역직렬화가 먼저 막는다).
     */
    override fun isValid(value: CharSequence?, context: ConstraintValidatorContext): Boolean =
        value == null || singleLine(value.toString()).isNotEmpty()
}
