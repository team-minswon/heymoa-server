package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.WorkspaceTaskFilter
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

/**
 * 에이전트가 조건으로 거른 할 일을 한 번에 읽습니다. 담당은 [AssigneeQuery](없음·요청자·계정)이고,
 * `overdue` 는 「미완료이고 기한이 오늘([SERVICE_ZONE])보다 앞」입니다.
 *
 * 화면의 워크스페이스 할 일 목록과 같은 거르기([WorkspaceTaskFilter])를 씁니다. 그래서 담당이 계정인 조건은 회의 라벨 담당이 그
 * 계정으로 풀리는 할 일도 듭니다(「내 할 일」 규칙). 순서도 화면과 같습니다 — 기한 오름차순·기한 없음 뒤, ID 오름차순.
 */
@Service
class GetAgentTasksService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val tasks: ProjectTaskQueryDao,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, query: Query): List<ProjectTaskResult> {
        access.requireMember(workspaceId, userId)
        // 다른 워크스페이스의 프로젝트를 주면 빈 목록이 아니라 404 로 알립니다
        query.projectId?.let { projects.findByIdAndWorkspaceId(it, workspaceId) ?: throw ProjectNotFoundException() }
        val today = LocalDate.now(clock.withZone(SERVICE_ZONE))
        val (status, dueBefore) = if (query.overdue) {
            KnowledgeTaskStatus.OPEN to minOf(today, query.dueBefore ?: today)
        } else {
            query.status to query.dueBefore
        }
        val assigneeUserId = when (val assignee = query.assignee) {
            AssigneeQuery.Me -> userId
            is AssigneeQuery.User -> assignee.userId
            AssigneeQuery.Unassigned, null -> null
        }
        val filter = WorkspaceTaskFilter(
            projectId = query.projectId,
            status = status,
            unassigned = query.assignee == AssigneeQuery.Unassigned,
            assigneeUserId = assigneeUserId,
            dueBefore = dueBefore,
            dueMissing = query.dueMissing,
        )
        return tasks.workspaceTaskPage(workspaceId, filter, null, null).tasks
    }

    data class Query(
        val projectId: String?,
        val status: KnowledgeTaskStatus?,
        val assignee: AssigneeQuery?,
        val dueBefore: LocalDate?,
        val dueMissing: Boolean,
        val overdue: Boolean,
    )

    /** 담당 조건입니다. 질의 문자열(`none`·`me`·계정 ID)은 presentation 이 풉니다. */
    sealed interface AssigneeQuery {
        /** 담당이 없는 할 일입니다. */
        data object Unassigned : AssigneeQuery

        /** 요청자 본인입니다. */
        data object Me : AssigneeQuery

        data class User(val userId: String) : AssigneeQuery
    }
}
