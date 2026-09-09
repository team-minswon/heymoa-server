package com.heymoa.common.presentation.api.validation

import jakarta.validation.Constraint
import jakarta.validation.Payload
import kotlin.reflect.KClass

/**
 * 13자리 TSID 문자열. null 은 통과하고 존재 여부는 `@NotNull` 이 본다. 정규식 대신 라이브러리 판정을 쓴다.
 *
 * 리스트 원소에는 쓰지 않는다. `List<@Tsid String>` 은 코틀린이 타입 인자 애노테이션을 바이트코드에 남기지 않아
 * validator 가 안 문다. 원소는 `@AssertTrue` 로 직접 본다 (`AgentChatRequests` 의 같은 함정 참고).
 */
@Target(
    AnnotationTarget.FIELD,
    AnnotationTarget.VALUE_PARAMETER,
    AnnotationTarget.PROPERTY_GETTER,
)
@Retention(AnnotationRetention.RUNTIME)
@Constraint(validatedBy = [TsidValidator::class])
annotation class Tsid(
    val message: String = "TSID 형식이 아닙니다.",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = [],
)
