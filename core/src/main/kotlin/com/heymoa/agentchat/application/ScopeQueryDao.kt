package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ScopeTitleProjection

interface ScopeQueryDao {
    fun findNotesWithin(workspaceId: String, noteIds: Collection<String>): List<ScopeTitleProjection>

    fun findProjectsWithin(workspaceId: String, projectIds: Collection<String>): List<ScopeTitleProjection>

    fun findProjectIdsOfNotes(noteIds: Collection<String>): Set<String>
}
