package com.heymoa.project.application

import com.heymoa.project.application.dto.WorkspaceTaskCursor
import com.heymoa.project.application.dto.WorkspaceTaskPage
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

/**
 * 에이전트가 조건으로 거른 할 일을 한 번에 읽습니다. 담당은 [AssigneeQuery](없음·요청자·계정)이고,
 * `overdue` 는 「미완료이고 기한이 오늘([com.heymoa.shared.domain.SERVICE_ZONE])보다 앞」입니다.
 *
 * 화면의 워크스페이스 할 일 목록과 같은 거르기([com.heymoa.project.application.dto.WorkspaceTaskFilter])를 씁니다. 그래서 담당이 계정인 조건은 회의 라벨 담당이 그
 * 계정으로 풀리는 할 일도 듭니다(「내 할 일」 규칙). 순서도 화면과 같습니다 — 기한 오름차순·기한 없음 뒤, ID 오름차순.
 *
 * [limit] 이 없으면 전건입니다(앱 안 챗봇). 외부 에이전트는 쪽 크기와 화면과 같은 커서([WorkspaceTaskCursor])로 이어 읽습니다.
 */
@Service
class GetAgentTasksService(
    private val access: WorkspaceAccessHandler,
    private val queryHandler: AgentTaskQueryHandler,
    private val tasks: ProjectTaskQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        query: Query,
        limit: Int? = null,
        after: WorkspaceTaskCursor? = null,
    ): WorkspaceTaskPage {
        access.requireMember(workspaceId, userId)
        val filter = queryHandler.filter(userId, workspaceId, query)
        // 커서가 이 범위의 할 일이 아니면 거절한다. 기한·ID 대소만 보면 남의 커서가 앞쪽 할 일을 조용히 건너뛴다
        if (after != null && !tasks.taskInScope(workspaceId, query.projectId, after.taskId)) {
            throw ProjectKnowledgePageInvalidException()
        }
        return tasks.workspaceTaskPage(workspaceId, filter, limit, after)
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
