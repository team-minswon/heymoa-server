package com.heymoa.project.application

import com.heymoa.analysis.application.ProjectKnowledgeReader
import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import org.springframework.stereotype.Component

@Component
class ProjectKnowledgeReaderImpl(
    private val knowledge: ProjectKnowledgeRepository,
    private val dao: ProjectKnowledgeQueryDao,
) : ProjectKnowledgeReader {
    override fun hasNode(projectId: String, itemId: String): Boolean =
        knowledge.findNode(projectId, itemId) != null || knowledge.findDecision(projectId, itemId) != null

    override fun hasTask(projectId: String, taskId: String): Boolean = knowledge.findTask(projectId, taskId) != null

    override fun nodeOrigins(projectId: String, itemIds: Collection<String>): List<KnowledgeNodeOrigin> =
        dao.nodeOrigins(projectId, itemIds)

    override fun taskOrigins(projectId: String, taskIds: Collection<String>): Map<String, ReviewOriginalProposalRef> =
        dao.taskOrigins(projectId, taskIds)
}
