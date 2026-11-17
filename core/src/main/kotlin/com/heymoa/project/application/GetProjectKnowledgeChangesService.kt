package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeChangesResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class GetProjectKnowledgeChangesService(
    private val read: ReadProjectKnowledgeHandler,
    private val dao: ProjectKnowledgeQueryDao,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        since: Long,
        cursor: Pair<Long, String>?,
        limit: Int,
    ): ProjectKnowledgeChangesResult {
        val project = read.requireProject(requestedBy, workspaceId, projectId, cursor?.first)
        val full = since < dao.unversionedCeiling(projectId, project.approvalVersion)
        val page = dao.changes(projectId, since.takeUnless { full }, cursor?.second, limit + 1).toKnowledgePage(limit) {
            it.itemId
        }
        val (ended, changed) = page.items.partition { it.ended }
        return ProjectKnowledgeChangesResult(
            project.approvalVersion,
            dao.itemsByIds(projectId, changed.map { it.itemId }),
            ended.map { it.itemId },
            page.nextAfterId,
        )
    }
}
