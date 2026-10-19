package com.heymoa.project.application.dto

import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.LocalDate

/**
 * 워크스페이스 할 일 목록의 거르기. 전부 선택이다.
 *
 * [assigneeUserId] 는 **조회 시점에 푼 담당이 그 계정인 것**이다 — 저장된 USER 담당에 더해, 회의 라벨 담당이 한 참여자(그 계정)로
 * 풀리는 것도 든다. 화면의 「내 할 일」 규칙과 같다.
 *
 * [unassigned]·[dueBefore]·[dueMissing] 은 에이전트의 할 일 검색이 씁니다. 기본값이면 걸지 않아 화면 목록은 그대로입니다.
 */
data class WorkspaceTaskFilter(
    val status: KnowledgeTaskStatus? = null,
    val assigneeUserId: String? = null,
    val projectId: String? = null,
    /** 담당이 없는 할 일만. */
    val unassigned: Boolean = false,
    /** 기한이 이 날짜보다 앞선(같은 날은 제외) 할 일만. 기한 없는 할 일은 빠집니다. */
    val dueBefore: LocalDate? = null,
    /** 기한이 없는 할 일만. */
    val dueMissing: Boolean = false,
    /** 카드가 허용한 프로젝트 집합입니다. null은 제한 없음, 빈 집합은 허용 없음입니다. */
    val projectIds: Set<String>? = null,
)

/**
 * 이어 읽기 위치. 정렬 축 `(due 오름차순·기한 없음 뒤, taskId 오름차순)` 에서 **이보다 뒤**부터 읽는다.
 * [due] 가 null 이면 기한 없는 행 뒤다.
 */
data class WorkspaceTaskCursor(val due: LocalDate?, val taskId: String)

/** 상태별 개수. 상태를 뺀 같은 거르기 안에서 센다. */
data class TaskStatusCounts(val open: Long, val completed: Long, val cancelled: Long) {
    fun of(status: KnowledgeTaskStatus): Long = when (status) {
        KnowledgeTaskStatus.OPEN -> open
        KnowledgeTaskStatus.COMPLETED -> completed
        KnowledgeTaskStatus.CANCELLED -> cancelled
    }
}

/**
 * 워크스페이스 할 일 한 쪽. [hasMore] 는 한 건 더 읽어서 정한다. 쪽 크기를 안 정하면 커서 뒤의 전건이라 [hasMore] 는 늘 false 다.
 * [totalCount] 는 커서·쪽과 무관한 현재 거르기(상태 포함)의 전체 수, [counts] 는 상태만 뺀 거르기의 상태별 전체 수다.
 */
data class WorkspaceTaskPage(
    val tasks: List<ProjectTaskResult>,
    val totalCount: Long,
    val counts: TaskStatusCounts,
    val hasMore: Boolean,
    val nextCursor: WorkspaceTaskCursor?,
)
