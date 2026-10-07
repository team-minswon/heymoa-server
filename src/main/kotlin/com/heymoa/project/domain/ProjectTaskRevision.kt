package com.heymoa.project.domain

import com.heymoa.analysis.domain.Assignee
import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDate

/**
 * 할 일 한 판의 스냅샷. 추가만 합니다. 판을 만든 출처는 확정 기록([approvalId])이나 바꾼 사람([changedBy]) 중
 * 하나이고, 저장 시각은 `createdAt` 입니다. [approvalVersion] 은 이 판을 만들며 오른 프로젝트 승인 판입니다. 칼럼이 생기기
 * 전에 사람이 만든 판만 비어 있습니다. [changeSource] 가 비어 있으면(칼럼 추가 전 행) [ProjectTaskChangeSource.MEMBER] 로 읽습니다.
 */
@Entity
@Table(name = "project_task_revisions")
class ProjectTaskRevision private constructor(
    @Column(length = 13, nullable = false, updatable = false) val taskId: String,
    @Column(nullable = false, updatable = false) val revision: Long,
    @Column(length = 13, updatable = false) val approvalId: String?,
    @Column(length = 13, updatable = false) val changedBy: String?,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val content: String,
    @Enumerated(EnumType.STRING) @Column(length = 16, nullable = false, updatable = false)
    val taskStatus: KnowledgeTaskStatus,
    @Embedded val assignee: Assignee?,
    @Column(name = "due_date", updatable = false) val due: LocalDate?,
    @Column(updatable = false) val approvalVersion: Long?,
    @Enumerated(EnumType.STRING) @Column(name = "change_source", length = 16, updatable = false)
    private val storedChangeSource: ProjectTaskChangeSource?,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    val changeSource: ProjectTaskChangeSource
        get() = storedChangeSource ?: ProjectTaskChangeSource.MEMBER

    companion object {
        /** 회의 확정이 만든 판입니다. [approvalVersion] 은 그 확정의 판입니다. */
        fun byApproval(task: ProjectTask, approvalId: String, approvalVersion: Long) =
            capture(task, approvalId, null, approvalVersion, null)

        /** 사람이 프로젝트에서 만들거나 바꾼 판입니다. [approvalVersion] 은 이 변경으로 오른 판입니다. */
        fun byMember(task: ProjectTask, userId: String, approvalVersion: Long) =
            capture(task, null, userId, approvalVersion, ProjectTaskChangeSource.MEMBER)

        /** 에이전트 채팅이 사용자의 승인을 받아 만들거나 바꾼 판입니다. [userId] 는 승인한 사용자입니다. */
        fun byAgent(task: ProjectTask, userId: String, approvalVersion: Long) =
            capture(task, null, userId, approvalVersion, ProjectTaskChangeSource.AGENT_CHAT)

        /** 변경 경로로 [byMember] 와 [byAgent] 를 고릅니다. */
        fun by(source: ProjectTaskChangeSource, task: ProjectTask, userId: String, approvalVersion: Long) =
            when (source) {
                ProjectTaskChangeSource.MEMBER -> byMember(task, userId, approvalVersion)
                ProjectTaskChangeSource.AGENT_CHAT -> byAgent(task, userId, approvalVersion)
            }

        private fun capture(
            task: ProjectTask,
            approvalId: String?,
            changedBy: String?,
            approvalVersion: Long,
            source: ProjectTaskChangeSource?,
        ) = ProjectTaskRevision(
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
        )
    }
}
