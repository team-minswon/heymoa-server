package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class ReadProjectKnowledgeService(private val read: ReadProjectKnowledgeHandler) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        projectId: String,
        approvalVersion: Long? = null,
    ): ProjectKnowledgeSnapshot = read(userId, workspaceId, projectId, approvalVersion)
}
