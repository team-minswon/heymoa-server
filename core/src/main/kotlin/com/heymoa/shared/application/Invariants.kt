package com.heymoa.shared.application

import com.heymoa.shared.domain.BaseException

inline fun <R : Enum<R>> reject(vararg violated: Pair<R, Boolean>, failure: (List<R>) -> BaseException) {
    val reasons = violated.filter { it.second }.map { it.first }
    if (reasons.isNotEmpty()) throw failure(reasons)
}
