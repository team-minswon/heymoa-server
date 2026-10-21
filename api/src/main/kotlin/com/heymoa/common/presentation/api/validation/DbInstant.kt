package com.heymoa.common.presentation.api.validation

import jakarta.validation.Constraint
import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext
import jakarta.validation.Payload
import java.time.Instant
import kotlin.reflect.KClass

/**
 * DB 가 다룰 수 있는 범위(1970-01-01T00:00:00Z ~ 9999-12-31T23:59:59.999999Z, 마이크로초 정밀도 상한 포함)의 시각. null 은 통과한다.
 *
 * `Instant` 는 연도 ±10억까지 파싱되지만 JDBC 는 그 밖을 못 바꿔, 쿼리에 실린 순간 `DateTimeException` 이
 * 되어 **400 이어야 할 것이 500 으로 나간다.** 시각을 쿼리 조건(커서)으로 쓰는 파라미터에 붙인다.
 */
@Target(AnnotationTarget.FIELD, AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.PROPERTY_GETTER)
@Retention(AnnotationRetention.RUNTIME)
@Constraint(validatedBy = [DbInstantValidator::class])
annotation class DbInstant(
    val message: String = "{heymoa.DbInstant.message}",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = [],
)

class DbInstantValidator : ConstraintValidator<DbInstant, Instant> {
    override fun isValid(value: Instant?, context: ConstraintValidatorContext): Boolean =
        value == null || (value >= MIN && value <= MAX)

    private companion object {
        val MIN: Instant = Instant.EPOCH
        val MAX: Instant = Instant.parse("9999-12-31T23:59:59.999999Z")
    }
}
