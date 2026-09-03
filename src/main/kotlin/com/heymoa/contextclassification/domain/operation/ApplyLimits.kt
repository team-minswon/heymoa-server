package com.heymoa.contextclassification.domain.operation

/** 한 run 이 낼 수 있는 delta·의미 단위·인용·RESOLVE 결과의 상한. 계약값이다. */
object ApplyLimits {
    const val MAX_DELTAS = 7
    const val MAX_SEMANTIC_UNITS = 7
    const val MAX_CITATIONS = 3
    const val MAX_RESULTS = 3
}
