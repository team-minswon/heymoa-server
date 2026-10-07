package com.heymoa.project.application.dto

import com.heymoa.project.domain.KnowledgeTaskStatus
import java.time.LocalDate

/**
 * 할 일 필터. 값이 없는 조건은 걸지 않고, 있는 조건은 모두 만족해야 한다(AND).
 * 「나」·「오늘」은 서비스가 사용자 ID·날짜로 풀어 넣는다.
 */
data class ProjectTaskFilter(
    val projectId: String? = null,
    val status: KnowledgeTaskStatus? = null,
    /** 담당이 없는 할 일만. */
    val unassigned: Boolean = false,
    /** 이 계정이 담당인 할 일만. */
    val assigneeUserId: String? = null,
    /** 기한이 이 날짜보다 앞선(같은 날은 제외) 할 일만. 기한 없는 할 일은 빠진다. */
    val dueBefore: LocalDate? = null,
    /** 기한이 없는 할 일만. */
    val dueMissing: Boolean = false,
)
