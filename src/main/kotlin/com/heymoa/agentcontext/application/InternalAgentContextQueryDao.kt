package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalWorkspaceNoteProjection

interface InternalAgentContextQueryDao {
    fun findNotesByWorkspaceId(workspaceId: String): List<InternalWorkspaceNoteProjection>
}
