package com.heymoa.common.domain

/**
 * 깨진 규칙만 걸러 한 번에 던집니다. 규칙 이름은 로그용이라 사용자가 쓴 값을 넣지 않습니다.
 * `require`·`check` 는 프로그래밍 오류용이고, 외부 입력의 실패는 이것으로 `BaseException` 을 던집니다.
 */
inline fun reject(vararg violated: Pair<String, Boolean>, failure: (List<String>) -> BaseException) {
    val reasons = violated.filter { it.second }.map { it.first }
    if (reasons.isNotEmpty()) throw failure(reasons)
}
