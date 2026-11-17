package com.heymoa.project.application

import com.heymoa.project.application.dto.WorkspaceTaskCursor
import com.heymoa.project.application.dto.WorkspaceTaskFilter
import com.heymoa.project.application.dto.WorkspaceTaskPage
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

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
        val after = afterTaskId?.let { WorkspaceTaskCursor(afterDue, it) }
        return tasks.workspaceTaskPage(workspaceId, filter, limit, after)
    }
}
