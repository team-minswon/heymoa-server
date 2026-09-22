package com.heymoa.common.presentation.api.validation

import jakarta.validation.Constraint
import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext
import jakarta.validation.Payload
import kotlin.reflect.KClass

/**
 * **양끝 공백을 걷어낸 길이**가 상한 이하여야 한다.
 *
 * `@Size` 를 그대로 쓰면 안 되는 자리가 있다. 도메인은 이름·설명을 **정규화한 뒤** 길이를 재는데
 * (`singleLine` 이나 `trim`), `@Size` 는 받은 그대로 잰다. 그래서 상한을 꽉 채운 값에 공백이 하나만
 * 딸려 와도 DTO 가 거절한다 — 붙여넣기로 딸려온 공백까지 막을 이유가 없고, 지금 동작은 그것을
 * 허용한다(APP-665 에서 기존 검사가 이 차이를 잡아냈다).
 *
 * 판정을 `trim()` 기준으로 둔다. 도메인의 `singleLine` 은 제어문자 **연속**을 공백 하나로 접으므로
 * 그 결과 길이는 `trim()` 결과 길이보다 **항상 같거나 짧다.** 그래서 여기를 통과한 값은 도메인도
 * 통과한다 — 신뢰 경계가 도메인보다 느슨해지는 방향이 아니다.
 *
 * 비어 있는지는 이 제약이 안 본다. 그건 [NormalizedNotBlank] 의 몫이고, 설명처럼 비어도 되는
 * 필드에는 그것을 안 붙인다.
 *
 * ### 쓰면 안 되는 자리
 *
 * **도메인이 정규화하지 않고 받은 값을 그대로 저장하는 필드**에는 쓰지 않는다. 거기서는 컬럼
 * 상한이 곧 원문 상한이라 표준 `@Size` 가 맞다. 이것을 쓰면 공백 하나 붙은 상한값이 DTO 를
 * 통과해 DB 쓰기에서 터지고, 400 이어야 할 것이 500 이 된다 — `NoteAgenda` 가 그런 자리다.
 */
@Target(AnnotationTarget.FIELD, AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
@Constraint(validatedBy = [TrimmedSizeValidator::class])
annotation class TrimmedSize(
    val max: Int,
    val message: String = "길이가 상한을 넘습니다.",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = [],
)

class TrimmedSizeValidator : ConstraintValidator<TrimmedSize, CharSequence> {
    private var max: Int = Int.MAX_VALUE

    override fun initialize(constraintAnnotation: TrimmedSize) {
        max = constraintAnnotation.max
    }

    /** `null` 은 통과시킨다. 있어야 하는지는 `@NotNull` 이 정한다 — 표준 제약들과 같은 규약이다. */
    override fun isValid(value: CharSequence?, context: ConstraintValidatorContext): Boolean =
        value == null || value.toString().trim().length <= max
}
