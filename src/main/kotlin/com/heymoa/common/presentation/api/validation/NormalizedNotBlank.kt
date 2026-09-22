package com.heymoa.common.presentation.api.validation

import com.heymoa.common.domain.singleLine
import jakarta.validation.Constraint
import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext
import jakarta.validation.Payload
import kotlin.reflect.KClass

/**
 * **정규화한 뒤에도 글자가 남아야 한다.**
 *
 * `@NotBlank` 를 쓰면 안 되는 자리가 있다. 그것은 Java `String.trim()` 기준이라 U+0020 이하만
 * 지우고 **전각 공백(U+3000) 같은 유니코드 공백은 통과시킨다.** 반면 도메인의 [singleLine] 은
 * Kotlin `trim()`(`Char.isWhitespace()`) 이라 지운다. 두 층이 「비어 있다」를 다르게 정의하면
 * 그 틈으로 들어온 값이 신뢰 경계를 지나 **도메인 `require` 에서 막히고**, 그러면 사용자 입력
 * 검증이 불변식 가드 자리에서 일어난다 (APP-665).
 *
 * 그래서 판정을 도메인과 **같은 함수**로 한다. 여기서 [singleLine] 을 직접 부르므로 정규화
 * 규칙이 바뀌어도 두 층이 갈리지 않는다.
 *
 * `@NotBlank` 를 함께 붙이지 않는다 — 이 제약이 그것을 포함한다(빈 문자열·ASCII 공백도 막는다).
 * 길이 상한은 별개라 `@Size` 를 따로 붙이고, 그 상한은 도메인 상수를 가리킨다.
 */
@Target(AnnotationTarget.FIELD, AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
@Constraint(validatedBy = [NormalizedNotBlankValidator::class])
annotation class NormalizedNotBlank(
    val message: String = "비울 수 없습니다.",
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
