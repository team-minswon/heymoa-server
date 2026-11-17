package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalWorkspaceNoteProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetInternalWorkspaceNotesService(private val queryDao: InternalAgentContextQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String): List<InternalWorkspaceNoteProjection> =
        queryDao.findNotesByWorkspaceId(workspaceId)
}
