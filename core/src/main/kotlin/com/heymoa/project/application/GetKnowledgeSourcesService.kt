package com.heymoa.project.application

import com.heymoa.project.application.dto.KnowledgeSources
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetKnowledgeSourcesService(
    private val access: WorkspaceAccessHandler,
    private val dao: ProjectKnowledgeQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        items: Collection<KnowledgeReference>,
        relationIds: Collection<String> = emptyList(),
        noteIds: Collection<String> = emptyList(),
    ): KnowledgeSources {
        access.requireMember(workspaceId, requestedBy)
        return dao.sources(workspaceId, items, relationIds, noteIds)
    }
}
