package com.heymoa.analysis.application.dto

/** 담당·기한 원문의 변경. `value` 가 null 이면 해제다. 래퍼 자체가 없으면 미변경이다. */
data class ReviewTextChange(val value: String?)
