package com.heymoa.common.presentation.api.validation

import jakarta.validation.Constraint
import jakarta.validation.Payload
import kotlin.reflect.KClass

/** 13자리 TSID 문자열이고 null 은 통과합니다. 리스트 원소에는 못 씁니다 — 코틀린이 `List<@Tsid String>` 의 타입 인자 애노테이션을 바이트코드에 남기지 않습니다. */
@Target(
    AnnotationTarget.FIELD,
    AnnotationTarget.VALUE_PARAMETER,
    AnnotationTarget.PROPERTY_GETTER,
)
@Retention(AnnotationRetention.RUNTIME)
@Constraint(validatedBy = [TsidValidator::class])
annotation class Tsid(
    val message: String = "{heymoa.Tsid.message}",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = [],
)
