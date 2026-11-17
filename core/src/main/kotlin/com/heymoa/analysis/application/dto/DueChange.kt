package com.heymoa.analysis.application.dto

import java.time.LocalDate

/** 기한의 변경. `value` 가 null 이면 해제, 래퍼 자체가 없으면 미변경입니다. */
data class DueChange(val value: LocalDate?)
