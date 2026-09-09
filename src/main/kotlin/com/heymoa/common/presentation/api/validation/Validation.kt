package com.heymoa.common.presentation.api.validation

import com.heymoa.common.domain.BaseException
import jakarta.validation.Validator

/**
 * `@Valid` 가 안 걸리는 경로(원문 String 으로 받는 callback)에서 같은 validator 단을 돌립니다.
 * 위반 메시지는 사유 코드이고, 부르는 쪽이 자기 enum 으로 옮깁니다.
 */
fun Validator.check(target: Any, failure: (List<String>) -> BaseException) {
    val codes = validate(target).map { it.message }.distinct()
    if (codes.isNotEmpty()) throw failure(codes)
}
