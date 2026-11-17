package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class ScopeRefResolver(private val scopeQueryDao: ScopeQueryDao) {
    @Transactional(readOnly = true)
    fun resolveAll(workspaceId: String, batches: List<List<ScopeRef>?>): List<List<ScopeRef>?> {
        val noteIds = batches.filterNotNull().flatten().filter { it.kind == ScopeRefKind.NOTE }.map { it.id }.toSet()
        val projectIds =
            batches.filterNotNull().flatten().filter { it.kind == ScopeRefKind.PROJECT }.map { it.id }.toSet()
        if (noteIds.isEmpty() && projectIds.isEmpty()) return batches

        val titles = buildMap {
            scopeQueryDao.findNotesWithin(workspaceId, noteIds).forEach { put(ScopeRefKind.NOTE to it.id, it.title) }
            scopeQueryDao.findProjectsWithin(workspaceId, projectIds)
                .forEach { put(ScopeRefKind.PROJECT to it.id, it.title) }
        }
        return batches.map { batch -> batch?.map { it.copy(title = titles[it.kind to it.id]) } }
    }
}
