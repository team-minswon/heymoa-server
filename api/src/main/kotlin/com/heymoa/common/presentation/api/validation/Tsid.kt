package com.heymoa.common.presentation.api.validation

import jakarta.validation.Constraint
import jakarta.validation.Payload
import kotlin.reflect.KClass

/**
 * 13자리 TSID 문자열. null 은 통과하고 존재 여부는 `@NotNull` 이 본다.
 *
 * **여기 붙는 것은 「저장되는」 식별자뿐이다.** 기존 행을 가리키는 식별자는 조회가 곧 검증이라
 * 형식을 안 봐도 404 로 끝난다 — 거기 붙이면 같은 사실을 두 번 보는 것이라 APP-639 에서 걷어냈다.
 * 그런데 클라이언트가 **새로 발급해 그대로 행 id 가 되는** 값은 조회가 막아 주지 않는다. 컬럼이
 * `VARCHAR(13)` 이라 형식을 안 보면 저장에서 터져 **400 이어야 할 것이 500 으로 나간다.**
 *
 * 리스트 원소에는 쓰지 않는다. `List<@Tsid String>` 은 코틀린이 타입 인자 애노테이션을 바이트코드에
 * 남기지 않아 validator 가 안 문다.
 */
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
