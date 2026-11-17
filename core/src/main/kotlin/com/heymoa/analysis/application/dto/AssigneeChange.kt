package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.Assignee

/** 담당의 변경. `value` 가 null 이면 해제, 래퍼 자체가 없으면 미변경입니다. */
data class AssigneeChange(val value: Assignee?)
