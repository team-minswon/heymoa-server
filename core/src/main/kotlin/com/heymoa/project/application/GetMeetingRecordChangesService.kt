package com.heymoa.project.application

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.project.application.dto.MeetingRecordChangesResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class GetMeetingRecordChangesService(
    private val read: ReadProjectKnowledgeHandler,
    private val dao: ProjectKnowledgeQueryDao,
    private val assignees: AssigneeHandler,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        since: Long,
        cursor: Pair<Long, String>?,
        limit: Int,
    ): MeetingRecordChangesResult {
        val project = read.requireProject(requestedBy, workspaceId, projectId, cursor?.first)
        val page = dao.meetingRecordChanges(projectId, since, cursor?.second, limit + 1).toKnowledgePage(limit) {
            it.itemId
        }
        val names = assignees.resolve(page.items.mapNotNull { it.assignee }, workspaceId)
        return MeetingRecordChangesResult(
            project.approvalVersion,
            page.items.map { MeetingRecordChangesResult.Item(it, it.assignee?.let(names::get)) },
            page.nextAfterId,
        )
    }
}
