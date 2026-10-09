package com.heymoa.project.application

import com.heymoa.project.application.dto.WorkspaceTaskCursor
import com.heymoa.project.application.dto.WorkspaceTaskFilter
import com.heymoa.project.application.dto.WorkspaceTaskPage
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

/**
 * 워크스페이스의 할 일. [limit] 이 없으면 거르기 안의 **전건**이다 — 프로젝트 목록 같은 전건 호출이 있어 기본을 쪽으로 자르지 않는다.
 *
 * 프로젝트 단위 경로는 남는다 — 프로젝트 하나만 보는 화면이 따로 있고, 경로 템플릿을 POST 와
 * 공유해 GET 만 지워도 경로 수가 안 준다. 그쪽은 쪽으로 자르지 않는다(APP-1043).
 */
@Service
class GetWorkspaceTasksService(private val access: WorkspaceAccessHandler, private val tasks: ProjectTaskQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        filter: WorkspaceTaskFilter = WorkspaceTaskFilter(),
        limit: Int? = null,
        afterDue: LocalDate? = null,
        afterTaskId: String? = null,
    ): WorkspaceTaskPage {
        access.requireMember(workspaceId, userId)
        // 커서는 afterTaskId 가 정한다. afterDue 만 오면 처음부터다. afterDue 가 없는 커서는 「기한 없는 행 뒤」다.
        val after = afterTaskId?.let { WorkspaceTaskCursor(afterDue, it) }
        return tasks.workspaceTaskPage(workspaceId, filter, limit, after)
    }
}
