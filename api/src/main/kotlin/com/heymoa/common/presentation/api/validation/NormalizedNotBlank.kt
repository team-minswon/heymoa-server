package com.heymoa.common.presentation.api.validation

import com.heymoa.shared.domain.singleLine
import jakarta.validation.Constraint
import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext
import jakarta.validation.Payload
import kotlin.reflect.KClass

/**
 * 정규화한 뒤에도 글자가 남아야 합니다. `@NotBlank` 는 Java `isBlank()`(`Character.isWhitespace`)라 NBSP(U+00A0)·U+2007·U+202F 를 통과시키는데,
 * 도메인의 [singleLine] 은 Kotlin `trim()`(`isWhitespace || isSpaceChar`)이라 지웁니다. 그 틈의 값이 도메인 `require` 에서 막히지 않게 같은 함수로
 * 판정합니다.
 * `@NotBlank` 를 함께 붙이지 않습니다. 길이 상한은 `@Size` 를 따로 붙입니다.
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
    override fun isValid(value: CharSequence?, context: ConstraintValidatorContext): Boolean =
        value == null || singleLine(value.toString()).isNotEmpty()
}
