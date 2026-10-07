package com.heymoa.shared.application

import com.heymoa.shared.domain.BaseException

/**
 * 깨진 규칙만 걸러 한 번에 던집니다. 규칙은 enum 사유이고 예외가 그 목록을 들고 갑니다.
 * `require`·`check` 는 프로그래밍 오류용이고, 외부 입력의 실패는 이것으로 `BaseException` 을 던집니다.
 */
inline fun <R : Enum<R>> reject(vararg violated: Pair<R, Boolean>, failure: (List<R>) -> BaseException) {
    val reasons = violated.filter { it.second }.map { it.first }
    if (reasons.isNotEmpty()) throw failure(reasons)
}
