package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.exception.AgentQueryItemNotFoundException
import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.ProjectTaskQueryDao
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.Project
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.ProposalKind
import org.springframework.stereotype.Component

/** 턴·권한은 API 가드가 확인합니다. 기존 승인 판과 실제 원본만 읽습니다. */
@Component
class ReadAgentKnowledgeHandler(
    private val projects: ProjectRepository,
    private val knowledge: ProjectKnowledgeQueryDao,
    private val tasks: ProjectTaskQueryDao,
) {
    fun project(projectId: String, approvalVersion: Long?): Project {
        val project = projects.findById(projectId) ?: throw ProjectNotFoundException()
        if (approvalVersion != null &&
            approvalVersion != project.approvalVersion
        ) {
            throw ProjectKnowledgeConflictException()
        }
        return project
    }

    fun item(projectId: String, itemId: String, revision: Long?, noteIds: Set<String>?): ProjectKnowledgeItem {
        val item = knowledge.itemsByIds(projectId, listOf(itemId), false, noteIds).singleOrNull()
            ?: throw AgentQueryItemNotFoundException()
        if (revision == null || revision == item.reference.revision) return item
        if (item.kind != ProposalKind.ACTION_ITEM) throw AgentQueryItemNotFoundException()
        val old = tasks.revision(projectId, itemId, revision) ?: throw AgentQueryItemNotFoundException()
        return ProjectKnowledgeItem(
            KnowledgeReference(itemId, old.revision),
            ProposalKind.ACTION_ITEM,
            old.content,
            false,
            old.taskStatus,
            old.assignee,
            old.due,
            emptyList(),
        )
    }
}
