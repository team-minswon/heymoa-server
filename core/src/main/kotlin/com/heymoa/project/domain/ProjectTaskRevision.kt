package com.heymoa.project.domain

import com.heymoa.analysis.domain.Assignee
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.Instant
import java.time.LocalDate

/**
 * 할 일 한 판의 스냅샷. 추가만 합니다. 판을 만든 출처는 확정 기록([approvalId])이나 바꾼 사람([changedBy]) 중
 * 하나이고, 저장 시각은 [createdAt] 입니다. [approvalVersion] 은 이 판을 만들며 오른 프로젝트 승인 판입니다. 칼럼이 생기기
 * 전에 사람이 만든 판만 비어 있습니다. 저장하는 값은 [storedChangeSource] 이고, 그것이 비어 있으면(칼럼 추가 전 행·확정이
 * 만든 판) [changeSource] 는 [ProjectTaskChangeSource.MEMBER] 로 읽습니다. [delegationId] 는 외부 에이전트가 만든 판에만 있고
 * 그 위임을 가리킵니다 — 위임 행보다 오래 남아야 해서 외래 키가 없습니다(APP-1461).
 *
 * JPA 를 모르는 도메인 모델이다. 매핑은 영속 모듈의 `ProjectTaskRevisionEntity` 가 하고, [id]·[createdAt] 은 저장 전에는
 * 비어 있다(`Instant.EPOCH`).
 */
class ProjectTaskRevision private constructor(
    val id: String?,
    val taskId: String,
    val revision: Long,
    val approvalId: String?,
    val changedBy: String?,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assignee: Assignee?,
    val due: LocalDate?,
    val approvalVersion: Long?,
    val storedChangeSource: ProjectTaskChangeSource?,
    val delegationId: String?,
    val createdAt: Instant,
) {
    val changeSource: ProjectTaskChangeSource
        get() = storedChangeSource ?: ProjectTaskChangeSource.MEMBER

    companion object {
        /** 회의 확정이 만든 판입니다. [approvalVersion] 은 그 확정의 판입니다. */
        fun byApproval(task: ProjectTask, approvalId: String, approvalVersion: Long) =
            capture(task, approvalId, null, approvalVersion, null, null)

        /**
         * 사람이 프로젝트에서, 에이전트 채팅이 사람의 승인을 받아, 또는 외부 에이전트가 맡긴 사람의 이름으로 만들거나 바꾼
         * 판입니다. [source] 가 그 경로이고 [userId] 는 바꾼(승인한·맡긴) 사람, [approvalVersion] 은 이 변경으로 오른 판입니다.
         * [delegationId] 는 외부 에이전트 판에만 있습니다.
         */
        fun byChange(
            source: ProjectTaskChangeSource,
            task: ProjectTask,
            userId: String,
            approvalVersion: Long,
            delegationId: String? = null,
        ): ProjectTaskRevision {
            require((source == ProjectTaskChangeSource.EXTERNAL_AGENT) == (delegationId != null))
            return capture(task, null, userId, approvalVersion, source, delegationId)
        }

        private fun capture(
            task: ProjectTask,
            approvalId: String?,
            changedBy: String?,
            approvalVersion: Long,
            source: ProjectTaskChangeSource?,
            delegationId: String?,
        ) = ProjectTaskRevision(
            null,
            requireNotNull(task.id),
            task.revision,
            approvalId,
            changedBy,
            task.content,
            task.taskStatus,
            task.assignee,
            task.due,
            approvalVersion,
            source,
            delegationId,
            Instant.EPOCH,
        )

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            taskId: String,
            revision: Long,
            approvalId: String?,
            changedBy: String?,
            content: String,
            taskStatus: KnowledgeTaskStatus,
            assignee: Assignee?,
            due: LocalDate?,
            approvalVersion: Long?,
            changeSource: ProjectTaskChangeSource?,
            delegationId: String?,
            createdAt: Instant,
        ) = ProjectTaskRevision(
            id,
            taskId,
            revision,
            approvalId,
            changedBy,
            content,
            taskStatus,
            assignee,
            due,
            approvalVersion,
            changeSource,
            delegationId,
            createdAt,
        )
    }
}
