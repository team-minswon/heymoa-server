package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeListResult
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class ListProjectKnowledgeService(private val read: ReadProjectKnowledgeHandler) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        approvalVersion: Long? = null,
        afterItemId: String? = null,
        limit: Int = 50,
        currentOnly: Boolean = true,
    ): ProjectKnowledgeListResult {
        if (afterItemId != null && approvalVersion == null) throw ProjectKnowledgePageInvalidException()
        val snapshot = read(requestedBy, workspaceId, projectId, approvalVersion)
        val items = snapshot.items.filter { !currentOnly || it.current }
        return ProjectKnowledgeListResult(
            snapshot.approvalVersion,
            knowledgePage(items, limit, afterItemId) {
                it.reference.itemId
            },
        )
    }
}
