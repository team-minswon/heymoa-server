package com.heymoa.common.presentation.api.validation

import jakarta.validation.Constraint
import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext
import jakarta.validation.Payload
import kotlin.reflect.KClass

/**
 * 양끝 공백을 걷어낸 길이가 상한 이하여야 합니다. 도메인은 정규화한 뒤 길이를 재는데 `@Size` 는 받은 그대로 재서, 상한값에 공백 하나만 붙어도 거절합니다.
 * `singleLine` 결과는 `trim()` 결과보다 늘 같거나 짧아 여기를 통과한 값은 도메인도 통과합니다.
 * 도메인이 정규화하지 않고 그대로 저장하는 필드에는 쓰지 않습니다(DB 쓰기에서 500 이 됩니다). 비어 있는지는 [NormalizedNotBlank] 가 봅니다.
 */
@Target(AnnotationTarget.FIELD, AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
@Constraint(validatedBy = [TrimmedSizeValidator::class])
annotation class TrimmedSize(
    val max: Int,
    val message: String = "{heymoa.TrimmedSize.message}",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = [],
)

class TrimmedSizeValidator : ConstraintValidator<TrimmedSize, CharSequence> {
    private var max: Int = Int.MAX_VALUE

    override fun initialize(constraintAnnotation: TrimmedSize) {
        max = constraintAnnotation.max
    }

    override fun isValid(value: CharSequence?, context: ConstraintValidatorContext): Boolean =
        value == null || value.toString().trim().length <= max
}
